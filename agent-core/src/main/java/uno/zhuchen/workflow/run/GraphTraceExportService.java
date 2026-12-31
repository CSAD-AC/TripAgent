package uno.zhuchen.workflow.run;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import uno.zhuchen.agent.core.tool.ToolRegistry;
import uno.zhuchen.agent.common.exception.NotFoundException;
import uno.zhuchen.workflow.run.entity.FactRecordEntity;
import uno.zhuchen.workflow.run.entity.GraphArtifactEntity;
import uno.zhuchen.workflow.run.entity.GraphNodeAttemptEntity;
import uno.zhuchen.workflow.run.entity.GraphNodeCallEntity;
import uno.zhuchen.workflow.run.entity.GraphNodeInvocationEntity;
import uno.zhuchen.workflow.run.entity.GraphRunEntity;
import uno.zhuchen.workflow.run.mapper.FactRecordMapper;
import uno.zhuchen.workflow.run.mapper.GraphArtifactMapper;
import uno.zhuchen.workflow.run.mapper.GraphNodeAttemptMapper;
import uno.zhuchen.workflow.run.mapper.GraphNodeCallMapper;
import uno.zhuchen.workflow.run.mapper.GraphNodeInvocationMapper;
import uno.zhuchen.workflow.run.mapper.GraphRunMapper;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;
import uno.zhuchen.workflow.state.ValidationReport;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class GraphTraceExportService {

    private static final Pattern SENSITIVE_KEY = Pattern.compile(
            "(?i).*(api[_-]?key|cookie|csrf|password|passwd|secret|authorization|credential|token).*");
    private static final Pattern SENSITIVE_TEXT = Pattern.compile(
            "(?i)(api[_-]?key|cookie|csrf(?:[_-]?token)?|authorization|password|secret)"
                    + "\\s*[:=]\\s*[^\\s,;\"']+");
    private static final int MAX_STRING = 32_000;

    private final GraphRunMapper graphRunMapper;
    private final GraphNodeInvocationMapper invocationMapper;
    private final GraphNodeAttemptMapper attemptMapper;
    private final GraphNodeCallMapper callMapper;
    private final GraphArtifactMapper artifactMapper;
    private final FactRecordMapper factRecordMapper;
    private final GraphArtifactCodec artifactCodec;
    private final ToolRegistry toolRegistry;
    private final ObjectMapper objectMapper;

    public GraphTraceExportService(GraphRunMapper graphRunMapper,
                                   GraphNodeInvocationMapper invocationMapper,
                                   GraphNodeAttemptMapper attemptMapper,
                                   GraphNodeCallMapper callMapper,
                                   GraphArtifactMapper artifactMapper,
                                   FactRecordMapper factRecordMapper,
                                   GraphArtifactCodec artifactCodec,
                                   ToolRegistry toolRegistry,
                                   ObjectMapper objectMapper) {
        this.graphRunMapper = graphRunMapper;
        this.invocationMapper = invocationMapper;
        this.attemptMapper = attemptMapper;
        this.callMapper = callMapper;
        this.artifactMapper = artifactMapper;
        this.factRecordMapper = factRecordMapper;
        this.artifactCodec = artifactCodec;
        this.toolRegistry = toolRegistry;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> export(String userId, String runId) {
        GraphRunEntity run = requireRun(userId, runId);
        List<GraphNodeInvocationEntity> invocations = invocations(runId);
        List<FixtureCall> calls = calls(invocations);
        Map<String, Object> reusePlan = new LinkedHashMap<>();
        readMap(run.getReusePlanJson()).forEach((key, artifactId) ->
                reusePlan.put(NodeCatalog.nodeIdForReuseKey(key), artifactId));
        List<GraphArtifactEntity> artifacts = startArtifacts(run, reusePlan);
        Set<String> factRunIds = new LinkedHashSet<>();
        factRunIds.add(runId);
        artifacts.forEach(artifact -> factRunIds.add(artifact.getRunId()));
        List<Map<String, Object>> facts = facts(userId, factRunIds);

        Map<String, Object> startState = new LinkedHashMap<>();
        Map<String, Object> input = readMap(run.getInputJson());
        startState.put("rawRequest", input.get("rawRequest"));
        startState.put("purpose", run.getPurpose());
        startState.put("parentRunId", run.getParentRunId());
        startState.put("basePlanVersionId", run.getBasePlanVersionId());
        startState.put("conversationId", run.getConversationId());
        startState.put("mutations", input.get("mutations"));
        startState.put("constraintsOverride", input.get("constraintsOverride"));
        if (input.containsKey(GraphArtifactCodec.ENTITY_REMOVAL_OUTPUTS)) {
            startState.put(GraphArtifactCodec.ENTITY_REMOVAL_OUTPUTS,
                    input.get(GraphArtifactCodec.ENTITY_REMOVAL_OUTPUTS));
        }
        startState.put("contextSnapshot", readMap(run.getContextSnapshotJson()));
        startState.put("reusePlan", reusePlan);

        Set<String> reusedNodes = reusePlan.keySet();
        Set<String> rerunNodes = new LinkedHashSet<>();
        for (GraphNodeInvocationEntity invocation : invocations) {
            if (!reusedNodes.contains(invocation.getNodeId())) {
                rerunNodes.add(invocation.getNodeId());
            }
        }
        List<String> factWarnings = factWarnings(runId);

        Map<String, Object> fixtureBundle = new LinkedHashMap<>();
        fixtureBundle.put("runId", runId);
        fixtureBundle.put("graphVersion", run.getGraphVersion());
        fixtureBundle.put("startState", sanitize(startState));
        fixtureBundle.put("facts", facts);
        fixtureBundle.put("artifacts", artifacts.stream().map(this::artifactMap).toList());
        fixtureBundle.put("calls", calls.stream().map(FixtureCall::toMap).toList());
        fixtureBundle.put("availableTools", availableTools());
        fixtureBundle.put("reusedNodes", new ArrayList<>(reusedNodes));
        fixtureBundle.put("rerunNodes", new ArrayList<>(rerunNodes));

        Map<String, Object> expect = new LinkedHashMap<>();
        expect.put("requiresTool", !calls.stream()
                .noneMatch(call -> "TOOL".equals(call.callType())));
        expect.put("answerNotContains", List.of());
        expect.put("factWarnings", factWarnings);
        expect.put("graph", Map.of(
                "reusedNodes", new ArrayList<>(reusedNodes),
                "rerunNodes", new ArrayList<>(rerunNodes)));

        Map<String, Object> replay = new LinkedHashMap<>();
        replay.put("sourceRunId", runId);
        replay.put("fixtureBundle", "fixtures/" + runId + ".json");
        replay.put("strict", true);

        Map<String, Object> caseData = new LinkedHashMap<>();
        caseData.put("id", "graph-regression-" + runId.substring(0, Math.min(8, runId.length())));
        caseData.put("mode", "graph");
        caseData.put("tier", "regression");
        caseData.put("input", Map.of("message", sanitizeString(value(input.get("rawRequest")))));
        caseData.put("expect", expect);
        caseData.put("replay", replay);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("case", caseData);
        result.put("fixtureBundle", fixtureBundle);
        return result;
    }

    private GraphRunEntity requireRun(String userId, String runId) {
        GraphRunEntity run = graphRunMapper.selectById(runId);
        if (run == null || !value(userId).equals(run.getUserId())) {
            throw new NotFoundException("Graph 运行不存在");
        }
        return run;
    }

    private List<GraphNodeInvocationEntity> invocations(String runId) {
        List<GraphNodeInvocationEntity> rows = invocationMapper.selectList(
                new QueryWrapper<GraphNodeInvocationEntity>()
                        .eq("run_id", runId)
                        .orderByAsc("invocation_no"));
        return rows == null ? List.of() : rows;
    }

    private List<FixtureCall> calls(List<GraphNodeInvocationEntity> invocations) {
        List<FixtureCall> result = new ArrayList<>();
        for (GraphNodeInvocationEntity invocation : invocations) {
            List<GraphNodeAttemptEntity> attempts = attemptMapper.selectList(
                    new QueryWrapper<GraphNodeAttemptEntity>()
                            .eq("invocation_id", invocation.getId())
                            .orderByAsc("attempt_no"));
            if (attempts == null) {
                attempts = List.of();
            }
            Map<String, GraphNodeAttemptEntity> attemptsById = new HashMap<>();
            attempts.forEach(attempt -> attemptsById.put(attempt.getId(), attempt));
            List<GraphNodeCallEntity> calls = callMapper.selectList(
                    new QueryWrapper<GraphNodeCallEntity>()
                            .eq("invocation_id", invocation.getId())
                            .orderByAsc("call_index"));
            if (calls == null) {
                calls = List.of();
            }
            for (GraphNodeCallEntity call : calls) {
                GraphNodeAttemptEntity attempt = attemptsById.get(call.getAttemptId());
                int attemptNo = attempt == null || attempt.getAttemptNo() == null
                        ? 1 : attempt.getAttemptNo();
                result.add(new FixtureCall(
                        invocation.getNodeId(),
                        invocation.getInvocationKey(),
                        attemptNo,
                        call.getCallType(),
                        call.getCallIndex(),
                        call.getRequestHash(),
                        call.getModelOrToolName(),
                        sanitizeJsonOrText(call.getRequestJson()),
                        sanitizeJsonOrText(call.getResponseJson()),
                        sanitizeMap(readMap(call.getTokenUsageJson())),
                        call.getStatus(),
                        call.getDurationMs()
                ));
            }
        }
        result.sort((left, right) -> {
            int node = value(left.nodeId()).compareTo(value(right.nodeId()));
            if (node != 0) {
                return node;
            }
            int invocation = value(left.invocationKey()).compareTo(value(right.invocationKey()));
            if (invocation != 0) {
                return invocation;
            }
            int attempt = Integer.compare(left.attemptNo(), right.attemptNo());
            if (attempt != 0) {
                return attempt;
            }
            return Integer.compare(left.callIndex(), right.callIndex());
        });
        return result;
    }

    private List<GraphArtifactEntity> startArtifacts(GraphRunEntity run, Map<String, Object> reusePlan) {
        List<GraphArtifactEntity> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Object artifactId : reusePlan.values()) {
            String id = value(artifactId);
            if (id.isBlank() || !seen.add(id)) {
                continue;
            }
            GraphArtifactEntity artifact = artifactMapper.selectById(id);
            if (artifact != null && value(run.getUserId()).equals(ownerOf(artifact))) {
                result.add(artifact);
            }
        }
        return result;
    }

    private String ownerOf(GraphArtifactEntity artifact) {
        GraphRunEntity ownerRun = graphRunMapper.selectById(artifact.getRunId());
        return ownerRun == null ? null : ownerRun.getUserId();
    }

    private List<Map<String, Object>> facts(String userId, Set<String> runIds) {
        List<FactRecordEntity> rows = factRecordMapper.selectList(
                new QueryWrapper<FactRecordEntity>()
                        .eq("user_id", userId)
                        .orderByDesc("created_at")
                        .last("LIMIT 500"));
        if (rows == null) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (FactRecordEntity fact : rows) {
            if (!userId.equals(fact.getUserId())) {
                continue;
            }
            Map<String, Object> scope = readMap(fact.getScopeJson());
            if (!runIds.contains(value(scope.get("_runId")))) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", fact.getId());
            item.put("logicalKey", fact.getLogicalKey());
            item.put("version", fact.getVersion());
            item.put("kind", fact.getFactKind());
            item.put("scope", sanitize(scope));
            item.put("value", sanitize(readObject(fact.getValueJson())));
            item.put("sourceType", fact.getSourceType());
            item.put("sourceRef", sanitizeString(fact.getSourceRef()));
            item.put("fetchedAt", fact.getFetchedAt() == null ? null : fact.getFetchedAt().toString());
            item.put("validUntil", fact.getValidUntil() == null ? null : fact.getValidUntil().toString());
            item.put("validityStatus", fact.getValidityStatus());
            item.put("confidence", fact.getConfidence());
            result.add(item);
        }
        return result;
    }

    private List<String> factWarnings(String runId) {
        List<GraphArtifactEntity> validationRows = artifactMapper.selectList(
                new QueryWrapper<GraphArtifactEntity>()
                        .eq("run_id", runId)
                        .eq("node_id", "validation")
                        .orderByDesc("created_at")
                        .last("LIMIT 1"));
        GraphArtifactEntity validation = validationRows == null || validationRows.isEmpty()
                ? null : validationRows.get(0);
        if (validation == null) {
            return List.of();
        }
        Map<String, Object> decoded = artifactCodec.decode("validation", validation.getPayloadJson());
        Object raw = decoded.get(TripPlanningStateKeys.VALIDATION_REPORT);
        if (!(raw instanceof ValidationReport report) || report.getWarnings() == null) {
            return List.of();
        }
        Set<String> warnings = new LinkedHashSet<>();
        for (String warning : report.getWarnings()) {
            if (warning == null) {
                continue;
            }
            if (warning.startsWith("evidence:stale:")) {
                warnings.add("stale");
            } else if (warning.startsWith("evidence:unverified:")) {
                warnings.add("unverified");
            } else if (warning.startsWith("evidence:conflict:")) {
                warnings.add("conflict");
            }
        }
        return new ArrayList<>(warnings);
    }

    private List<String> availableTools() {
        if (toolRegistry == null) {
            return List.of();
        }
        return java.util.Arrays.stream(toolRegistry.getAll())
                .map(tool -> tool.getToolDefinition().name())
                .distinct()
                .sorted()
                .toList();
    }

    private Map<String, Object> artifactMap(GraphArtifactEntity artifact) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", artifact.getId());
        item.put("runId", artifact.getRunId());
        item.put("nodeId", artifact.getNodeId());
        item.put("artifactType", artifact.getArtifactType());
        item.put("schemaVersion", artifact.getSchemaVersion());
        item.put("contentHash", artifact.getContentHash());
        item.put("payload", sanitize(readObject(artifact.getPayloadJson())));
        item.put("evidenceRefs", sanitize(readObject(artifact.getEvidenceRefsJson())));
        item.put("assumptions", sanitize(readObject(artifact.getAssumptionsJson())));
        return item;
    }

    private Object sanitize(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = value(entry.getKey());
                result.put(key, SENSITIVE_KEY.matcher(key).matches()
                        ? "[REDACTED]" : sanitize(entry.getValue()));
            }
            return result;
        }
        if (value instanceof List<?> list) {
            return list.stream().map(this::sanitize).toList();
        }
        if (value instanceof String text) {
            return sanitizeString(text);
        }
        return value;
    }

    private Map<String, Object> sanitizeMap(Map<String, Object> map) {
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) sanitize(map);
        return result;
    }

    private String sanitizeString(String text) {
        if (text == null) {
            return null;
        }
        String redacted = SENSITIVE_TEXT.matcher(text).replaceAll("$1=[REDACTED]");
        return redacted.length() <= MAX_STRING ? redacted : redacted.substring(0, MAX_STRING);
    }

    private String sanitizeJsonOrText(String text) {
        if (text == null) {
            return null;
        }
        try {
            Object parsed = objectMapper.readValue(text, Object.class);
            String sanitized = objectMapper.writeValueAsString(sanitize(parsed));
            return sanitized.length() <= MAX_STRING
                    ? sanitized : sanitized.substring(0, MAX_STRING);
        } catch (Exception ignored) {
            return sanitizeString(text);
        }
    }

    private Map<String, Object> readMap(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private Object readObject(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, Object.class);
        } catch (Exception e) {
            return json;
        }
    }

    private static String value(Object value) {
        return value == null ? "" : value.toString();
    }

    private record FixtureCall(
            String nodeId,
            String invocationKey,
            int attemptNo,
            String callType,
            int callIndex,
            String requestHash,
            String name,
            String requestJson,
            String responseJson,
            Map<String, Object> metadata,
            String status,
            Long durationMs) {

        private Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("nodeId", nodeId);
            map.put("invocationKey", invocationKey);
            map.put("attemptNo", attemptNo);
            map.put("callType", callType);
            map.put("callIndex", callIndex);
            map.put("requestHash", requestHash);
            map.put("name", name);
            map.put("request", requestJson);
            map.put("response", responseJson);
            map.put("metadata", metadata);
            map.put("status", status);
            map.put("durationMs", durationMs);
            return map;
        }
    }
}
