package uno.zhuchen.workflow.run;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.tool.ToolCallback;
import reactor.core.publisher.Flux;
import reactor.core.Exceptions;
import uno.zhuchen.agent.core.llm.ChatModel;
import uno.zhuchen.agent.core.tool.GraphReplayToolFactory;
import uno.zhuchen.agent.core.tool.ToolRegistry;
import uno.zhuchen.agent.domain.dto.StreamChunk;
import uno.zhuchen.workflow.agent.BudgetAgent;
import uno.zhuchen.workflow.agent.ItineraryAgent;
import uno.zhuchen.workflow.agent.ManagerAgent;
import uno.zhuchen.workflow.agent.ReportAgent;
import uno.zhuchen.workflow.agent.RouteAgent;
import uno.zhuchen.workflow.agent.ValidationAgent;
import uno.zhuchen.workflow.builder.TripPlanningGraphBuilder;
import uno.zhuchen.workflow.evidence.FactService;
import uno.zhuchen.workflow.run.entity.FactRecordEntity;
import uno.zhuchen.workflow.run.model.GraphReuseBinding;
import uno.zhuchen.workflow.state.Constraints;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;
import uno.zhuchen.workflow.state.ValidationReport;
import uno.zhuchen.workflow.util.GraphEventEmitter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Test-scope strict replay executable. It reuses the production agents and
 * Graph builder while replacing every external model/tool call with fixtures.
 */
public final class GraphReplayCli {

    private static final String CONVERSATION_ID = "00000000-0000-0000-0000-000000000001";
    private static final String TRACE_ID = "replay-fixed";

    private GraphReplayCli() {
    }

    public static void main(String[] args) {
        Map<String, String> options = parseArgs(args);
        Path casePath = requiredPath(options, "--case");
        Path bundlePath = requiredPath(options, "--bundle");
        Path outputPath = requiredPath(options, "--output");
        try {
            ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
            Map<String, Object> caseData = mapper.readValue(
                    Files.readString(casePath), new TypeReference<>() {});
            Map<String, Object> bundle = mapper.readValue(
                    Files.readString(bundlePath), new TypeReference<>() {});
            Map<String, Object> trace = replay(caseData, bundle);
            Files.createDirectories(outputPath.toAbsolutePath().getParent());
            mapper.writerWithDefaultPrettyPrinter().writeValue(outputPath.toFile(), trace);
            // Graph worker threads can outlive replay. The CLI owns this JVM.
            System.exit(0);
        } catch (Throwable e) {
            System.err.println("STRICT_REPLAY_FAILED: " + e.getMessage());
            System.exit(1);
        }
    }

    public static Map<String, Object> replay(Map<String, Object> caseData,
                                             Map<String, Object> bundle) throws Exception {
        if (!"graph".equals(caseData.get("mode"))) {
            throw new GraphFixture.StrictReplayException("strict replay 只支持 graph 模式");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> replayConfig =
                caseData.get("replay") instanceof Map<?, ?> map
                        ? (Map<String, Object>) map : Map.of();
        if (!Boolean.TRUE.equals(replayConfig.get("strict"))) {
            throw new GraphFixture.StrictReplayException("replay.strict 必须为 true");
        }
        String sourceRunId = value(replayConfig.get("sourceRunId"));
        if (!sourceRunId.isBlank() && !sourceRunId.equals(value(bundle.get("runId")))) {
            throw new GraphFixture.StrictReplayException("case 与 fixture bundle 的 runId 不一致");
        }
        if (!GraphWorkflowService.GRAPH_VERSION.equals(value(bundle.get("graphVersion")))) {
            throw new GraphFixture.StrictReplayException(
                    "Graph 版本不匹配: " + bundle.get("graphVersion"));
        }

        long started = System.nanoTime();
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        NodeFingerprintService fingerprintService = new NodeFingerprintService();
        GraphArtifactCodec artifactCodec = new GraphArtifactCodec(
                mapper, fingerprintService, new PlanEntityIdentityService());
        GraphFixture.Session session = new GraphFixture.Session(
                bundle, mapper, fingerprintService);
        FixtureExecutionHook hook = new FixtureExecutionHook(session);
        FixtureChatModel chatModel = new FixtureChatModel(session, mapper);
        FactService replayFacts = new FixtureFactService(
                bundle, mapper, fingerprintService);
        Set<String> toolNames = fixtureToolNames(bundle);
        ToolRegistry toolRegistry = GraphReplayToolFactory.create(toolNames, session, mapper);

        ManagerAgent manager = new ManagerAgent(
                chatModel, null, GraphReplayToolFactory.askUserCallback(session, mapper), mapper, hook);
        RouteAgent route = new RouteAgent(chatModel, toolRegistry, mapper, hook);
        ItineraryAgent itinerary = new ItineraryAgent(chatModel, toolRegistry, mapper, hook);
        BudgetAgent budget = new BudgetAgent(chatModel, toolRegistry, mapper, hook);
        ValidationAgent validation = new ValidationAgent(
                chatModel, toolRegistry, mapper, hook, replayFacts);
        ReportAgent report = new ReportAgent(chatModel, toolRegistry, mapper, hook);
        TripPlanningGraphBuilder builder = new TripPlanningGraphBuilder(
                manager, route, itinerary, budget, validation, report);

        List<StreamChunk> chunks = Collections.synchronizedList(new ArrayList<>());
        GraphEventEmitter emitter = chunks::add;
        CompiledGraph graph = builder.build(emitter);

        Map<String, Object> startState = map(bundle.get("startState"));
        Map<String, GraphReuseBinding> reuseBindings = reuseBindings(bundle, artifactCodec, mapper);
        Map<String, Object> input = new HashMap<>();
        input.put(TripPlanningStateKeys.INPUT_RAW_REQUEST,
                firstNonBlank(value(startState.get("rawRequest")),
                        value(map(caseData.get("input")).get("message"))));
        input.put(TripPlanningStateKeys.INPUT_CONVERSATION_ID, CONVERSATION_ID);
        input.put(TripPlanningStateKeys.INPUT_TRACE_ID, TRACE_ID);
        input.put(TripPlanningStateKeys.INPUT_RUN_ID, value(bundle.get("runId")));
        input.put(TripPlanningStateKeys.INPUT_USER_ID, "strict-replay-user");
        input.put(TripPlanningStateKeys.INPUT_REUSE_OUTPUTS, reuseBindings);
        Map<String, Map<String, Object>> removalOutputs = artifactCodec.decodeEntityRemovalOutputs(
                startState.get(GraphArtifactCodec.ENTITY_REMOVAL_OUTPUTS));
        if (!removalOutputs.isEmpty()) {
            input.put(TripPlanningStateKeys.INPUT_ENTITY_REMOVAL_OUTPUTS, removalOutputs);
        }
        Object overrideValue = startState.get("constraintsOverride");
        if (overrideValue instanceof Map<?, ?> overrideMap && !overrideMap.isEmpty()) {
            input.put(TripPlanningStateKeys.INPUT_CONSTRAINTS_OVERRIDE,
                    mapper.convertValue(overrideMap, Constraints.class));
        }

        RunnableConfig config = RunnableConfig.builder()
                .threadId(CONVERSATION_ID)
                .build();
        try {
            graph.stream(input, config).blockLast();
        } catch (RuntimeException e) {
            Throwable cause = Exceptions.unwrap(e);
            if (cause instanceof Error error) {
                throw error;
            }
            throw e;
        }
        session.assertAllConsumed();

        OverAllState finalState = graph.getState(config).state();
        Map<String, Object> trace = buildTrace(
                caseData, bundle, chunks, session, finalState, reuseBindings, started);
        return trace;
    }

    private static Map<String, Object> buildTrace(
            Map<String, Object> caseData,
            Map<String, Object> bundle,
            List<StreamChunk> chunks,
            GraphFixture.Session session,
            OverAllState state,
            Map<String, GraphReuseBinding> reuseBindings,
            long started) {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        Map<String, Object> trace = new LinkedHashMap<>();
        List<Map<String, Object>> events = new ArrayList<>();
        Map<String, Object> nodeData = new LinkedHashMap<>();
        int nodeErrors = 0;
        int graphIterations = 0;
        boolean clarified = false;
        String finalAnswer = "";
        for (StreamChunk chunk : List.copyOf(chunks)) {
            Map<String, Object> event = mapper.convertValue(chunk, new TypeReference<>() {});
            events.add(event);
            switch (value(chunk.getType())) {
                case StreamChunk.TYPE_NODE_DATA -> {
                    if (chunk.getDataType() != null) {
                        nodeData.put(chunk.getDataType(),
                                chunk.getData() == null ? Map.of() : chunk.getData());
                    }
                }
                case "node_error" -> nodeErrors++;
                case StreamChunk.TYPE_GRAPH_ITERATION -> graphIterations++;
                case StreamChunk.TYPE_CLARIFICATION_REQUEST -> clarified = true;
                case StreamChunk.TYPE_FINAL -> finalAnswer = value(chunk.getContent());
                default -> {
                }
            }
        }
        if (finalAnswer.isBlank()) {
            finalAnswer = state.value(TripPlanningStateKeys.OUTPUT_FINAL_REPORT)
                    .map(Object::toString).orElse("");
        }
        int iterationCount = state.value(TripPlanningStateKeys.CONTROL_ITERATION_COUNT)
                .filter(Number.class::isInstance)
                .map(Number.class::cast)
                .map(Number::intValue)
                .orElse(0);

        List<Map<String, Object>> toolCalls = new ArrayList<>();
        int toolId = 1;
        for (GraphFixture.ConsumedCall call : session.consumedCalls()) {
            if (!"TOOL".equals(call.callType())) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", "replay-tool-" + toolId++);
            item.put("name", call.name());
            item.put("arguments", call.input() == null ? "" : call.input());
            toolCalls.add(item);
            if ("askUser".equals(call.name())) {
                clarified = true;
            }
        }

        List<String> factWarnings = new ArrayList<>();
        ValidationReport validation = state.value(TripPlanningStateKeys.VALIDATION_REPORT)
                .filter(ValidationReport.class::isInstance)
                .map(ValidationReport.class::cast)
                .orElse(null);
        if (validation != null && validation.getWarnings() != null) {
            for (String warning : validation.getWarnings()) {
                if (warning == null) {
                    continue;
                }
                if (warning.startsWith("evidence:stale:")) {
                    addDistinct(factWarnings, "stale");
                } else if (warning.startsWith("evidence:unverified:")) {
                    addDistinct(factWarnings, "unverified");
                } else if (warning.startsWith("evidence:conflict:")) {
                    addDistinct(factWarnings, "conflict");
                }
            }
        }

        Set<String> reusedNodes = new LinkedHashSet<>();
        for (GraphReuseBinding binding : reuseBindings.values()) {
            reusedNodes.add(NodeCatalog.nodeIdForAgent(binding.agentName()));
        }
        List<String> rerunNodes = new ArrayList<>(session.invokedNodes());
        Collections.sort(rerunNodes);
        List<String> reused = new ArrayList<>(reusedNodes);
        Collections.sort(reused);

        Map<String, Object> graphStats = new LinkedHashMap<>();
        graphStats.put("reusedNodes", reused);
        graphStats.put("rerunNodes", rerunNodes);
        graphStats.put("fixtureCalls", session.fixtureCount());
        graphStats.put("consumedCalls", session.consumedCount());

        trace.put("caseId", value(caseData.get("id")));
        trace.put("conversationId", CONVERSATION_ID);
        trace.put("traceId", TRACE_ID);
        trace.put("events", events);
        trace.put("toolCalls", toolCalls);
        trace.put("finalAnswer", finalAnswer);
        trace.put("clarified", clarified);
        trace.put("clarificationQuestion", null);
        trace.put("iterationCount", iterationCount);
        trace.put("nodeErrors", nodeErrors);
        trace.put("graphIterations", graphIterations);
        trace.put("nodeData", nodeData);
        trace.put("foreignEventCount", 0);
        trace.put("factWarnings", factWarnings);
        trace.put("graph", graphStats);
        trace.put("error", null);
        trace.put("exception", null);
        trace.put("durationMs", (System.nanoTime() - started) / 1_000_000L);
        trace.put("replaySourceRunId", bundle.get("runId"));
        return trace;
    }

    private static Map<String, GraphReuseBinding> reuseBindings(
            Map<String, Object> bundle,
            GraphArtifactCodec codec,
            ObjectMapper mapper) {
        Map<String, GraphReuseBinding> result = new LinkedHashMap<>();
        Object artifactsValue = bundle.get("artifacts");
        if (!(artifactsValue instanceof List<?> artifacts)) {
            return result;
        }
        for (Object value : artifacts) {
            if (!(value instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> artifact = map(raw);
            String nodeId = value(artifact.get("nodeId"));
            String artifactId = value(artifact.get("id"));
            if (nodeId.isBlank() || artifactId.isBlank()) {
                continue;
            }
            String payload;
            try {
                payload = mapper.writeValueAsString(artifact.get("payload"));
            } catch (Exception e) {
                throw new GraphFixture.StrictReplayException("fixture artifact payload 无法序列化");
            }
            String agentName = NodeCatalog.descriptor(nodeId).agentName();
            result.put(agentName, new GraphReuseBinding(
                    agentName, artifactId, codec.decode(nodeId, payload)));
        }
        return result;
    }

    private static Set<String> fixtureToolNames(Map<String, Object> bundle) {
        Set<String> names = new LinkedHashSet<>();
        Object available = bundle.get("availableTools");
        if (available instanceof List<?> tools) {
            for (Object tool : tools) {
                String name = value(tool);
                if (!name.isBlank()) {
                    names.add(name);
                }
            }
        }
        Object callsValue = bundle.get("calls");
        if (callsValue instanceof List<?> calls) {
            for (Object value : calls) {
                if (value instanceof Map<?, ?> raw) {
                    Map<String, Object> call = map(raw);
                    if ("TOOL".equalsIgnoreCase(value(call.get("callType")))) {
                        String name = value(call.get("name"));
                        if (!name.isBlank()) {
                            names.add(name);
                        }
                    }
                }
            }
        }
        return names;
    }

    private static final class FixtureExecutionHook extends GraphExecutionHook {
        private final GraphFixture.Session session;
        private final Map<String, Integer> counts = new ConcurrentHashMap<>();

        private FixtureExecutionHook(GraphFixture.Session session) {
            super(null, null, null);
            this.session = session;
        }

        @Override
        public InvocationHandle begin(OverAllState state, String agentName, String traceId) {
            String nodeId = NodeCatalog.nodeIdForAgent(agentName);
            int count = counts.merge(nodeId, 1, Integer::sum);
            int iteration = state.value(TripPlanningStateKeys.CONTROL_ITERATION_COUNT)
                    .filter(Number.class::isInstance)
                    .map(Number.class::cast)
                    .map(Number::intValue)
                    .orElse(0);
            String invocationKey;
            if (count == 1) {
                invocationKey = nodeId;
            } else if ("manager".equals(nodeId)) {
                invocationKey = nodeId + ":fallback:" + iteration;
            } else {
                invocationKey = nodeId + ":retry:" + (count - 1);
            }
            session.beginInvocation(nodeId, invocationKey);
            return new InvocationHandle(
                    "replay-" + nodeId + "-" + count,
                    "replay-attempt-" + nodeId + "-" + count);
        }

        @Override
        public void finish(InvocationHandle handle, boolean success,
                           long durationMs, String errorCode, String errorMessage) {
            session.endInvocation();
        }
    }

    private static final class FixtureChatModel implements ChatModel {
        private final GraphFixture.Session session;
        private final ObjectMapper objectMapper;

        private FixtureChatModel(GraphFixture.Session session, ObjectMapper objectMapper) {
            this.session = session;
            this.objectMapper = objectMapper;
        }

        @Override
        public AssistantMessage call(List<Message> messages, String modelName,
                                     ToolCallback... tools) {
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("messageCount", messages.size());
            request.put("toolCount", tools == null ? 0 : tools.length);
            String requestJson;
            try {
                requestJson = objectMapper.writeValueAsString(request);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            GraphFixture.FixtureCall fixture = session.consume(
                    "MODEL", "fixtureChatModel", requestJson, null);
            return assistantMessage(fixture);
        }

        @Override
        public Flux<ChatResponse> stream(List<Message> messages, String modelName,
                                         ToolCallback... tools) {
            return Flux.error(new UnsupportedOperationException("strict replay 不支持流式模型调用"));
        }

        private AssistantMessage assistantMessage(GraphFixture.FixtureCall fixture) {
            Object rawCalls = fixture.metadata().get("toolCalls");
            List<AssistantMessage.ToolCall> calls = new ArrayList<>();
            if (rawCalls instanceof List<?> list) {
                for (Object value : list) {
                    if (!(value instanceof Map<?, ?> map)) {
                        continue;
                    }
                    String id = firstNonBlank(value(map.get("id")), "call-" + (calls.size() + 1));
                    String name = value(map.get("name"));
                    String arguments = value(map.get("arguments"));
                    String type = firstNonBlank(value(map.get("type")), "function");
                    calls.add(new AssistantMessage.ToolCall(id, type, name, arguments));
                }
            }
            if (calls.isEmpty()) {
                return new AssistantMessage(fixture.response() == null ? "" : fixture.response());
            }
            return AssistantMessage.builder()
                    .content(fixture.response() == null ? "" : fixture.response())
                    .toolCalls(calls)
                    .build();
        }
    }

    private static final class FixtureFactService extends FactService {
        private final List<FactRecordEntity> facts;

        private FixtureFactService(Map<String, Object> bundle,
                                   ObjectMapper objectMapper,
                                   NodeFingerprintService fingerprintService) {
            super(null, objectMapper, fingerprintService);
            List<FactRecordEntity> parsed = new ArrayList<>();
            if (bundle.get("facts") instanceof List<?> rawFacts) {
                for (Object value : rawFacts) {
                    if (!(value instanceof Map<?, ?> raw)) {
                        continue;
                    }
                    parsed.add(toFact(map(raw), objectMapper));
                }
            }
            this.facts = List.copyOf(parsed);
        }

        @Override
        public List<FactRecordEntity> listFacts(String userId, String logicalKey, int limit) {
            int safeLimit = Math.max(1, Math.min(limit, 100));
            return facts.stream()
                    .filter(fact -> logicalKey == null || logicalKey.isBlank()
                            || logicalKey.equals(fact.getLogicalKey()))
                    .limit(safeLimit)
                    .toList();
        }

        private static FactRecordEntity toFact(Map<String, Object> item,
                                               ObjectMapper objectMapper) {
            FactRecordEntity fact = new FactRecordEntity();
            fact.setId(value(item.get("id")));
            fact.setUserId("strict-replay-user");
            fact.setLogicalKey(value(item.get("logicalKey")));
            fact.setVersion(item.get("version") instanceof Number number
                    ? number.intValue() : 1);
            fact.setFactKind(value(item.get("kind")));
            fact.setScopeJson(json(objectMapper, item.get("scope")));
            fact.setValueJson(json(objectMapper, item.get("value")));
            fact.setSourceType(value(item.get("sourceType")));
            fact.setSourceRef(value(item.get("sourceRef")));
            fact.setFetchedAt(parseTime(item.get("fetchedAt")));
            fact.setValidUntil(parseTime(item.get("validUntil")));
            fact.setValidityStatus(firstNonBlank(value(item.get("validityStatus")), "fresh"));
            fact.setConfidence(firstNonBlank(value(item.get("confidence")), "unknown"));
            fact.setCreatedAt(fact.getFetchedAt());
            return fact;
        }

        private static LocalDateTime parseTime(Object value) {
            String text = value(value);
            if (text.isBlank()) {
                return null;
            }
            try {
                return LocalDateTime.parse(text);
            } catch (Exception ignored) {
                return null;
            }
        }

        private static String json(ObjectMapper objectMapper, Object value) {
            try {
                return objectMapper.writeValueAsString(value);
            } catch (Exception e) {
                return "null";
            }
        }
    }

    private static Map<String, String> parseArgs(String[] args) {
        Map<String, String> result = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].startsWith("--") && i + 1 < args.length) {
                result.put(args[i], args[++i]);
            }
        }
        return result;
    }

    private static Path requiredPath(Map<String, String> options, String key) {
        String value = options.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("缺少参数 " + key);
        }
        return Path.of(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> raw ? (Map<String, Object>) raw : Map.of();
    }

    private static String value(Object value) {
        return value == null ? "" : value.toString();
    }

    private static String firstNonBlank(String first, String second) {
        return first == null || first.isBlank() ? second : first;
    }

    private static void addDistinct(List<String> values, String value) {
        if (!values.contains(value)) {
            values.add(value);
        }
    }
}
