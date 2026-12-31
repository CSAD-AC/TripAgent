package uno.zhuchen.workflow.run;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uno.zhuchen.agent.common.exception.ConflictException;
import uno.zhuchen.agent.common.exception.NotFoundException;
import uno.zhuchen.agent.domain.dto.StreamChunk;
import uno.zhuchen.agent.domain.vo.GraphDiffVO;
import uno.zhuchen.agent.domain.vo.GraphImpactPreviewVO;
import uno.zhuchen.agent.domain.vo.GraphRunDetailVO;
import uno.zhuchen.workflow.run.entity.FactRecordEntity;
import uno.zhuchen.workflow.run.entity.GraphArtifactEntity;
import uno.zhuchen.workflow.run.entity.GraphEventEntity;
import uno.zhuchen.workflow.run.entity.GraphImpactPreviewEntity;
import uno.zhuchen.workflow.run.entity.GraphNodeAttemptEntity;
import uno.zhuchen.workflow.run.entity.GraphNodeCallEntity;
import uno.zhuchen.workflow.run.entity.GraphNodeInvocationEntity;
import uno.zhuchen.workflow.run.entity.GraphRunEntity;
import uno.zhuchen.workflow.run.entity.PlanVersionEntity;
import uno.zhuchen.workflow.run.entity.TripPlanEntity;
import uno.zhuchen.workflow.run.mapper.FactRecordMapper;
import uno.zhuchen.workflow.run.mapper.GraphArtifactMapper;
import uno.zhuchen.workflow.run.mapper.GraphEventMapper;
import uno.zhuchen.workflow.run.mapper.GraphImpactPreviewMapper;
import uno.zhuchen.workflow.run.mapper.GraphNodeAttemptMapper;
import uno.zhuchen.workflow.run.mapper.GraphNodeCallMapper;
import uno.zhuchen.workflow.run.mapper.GraphNodeInvocationMapper;
import uno.zhuchen.workflow.run.mapper.GraphRunMapper;
import uno.zhuchen.workflow.run.mapper.PlanVersionMapper;
import uno.zhuchen.workflow.run.mapper.TripPlanMapper;
import uno.zhuchen.workflow.run.model.ArtifactType;
import uno.zhuchen.workflow.run.model.GraphImpactNode;
import uno.zhuchen.workflow.run.model.GraphImpactPlan;
import uno.zhuchen.workflow.run.model.GraphImpactStatus;
import uno.zhuchen.workflow.run.model.GraphLaunchContext;
import uno.zhuchen.workflow.run.model.GraphMutation;
import uno.zhuchen.workflow.run.model.GraphMutationType;
import uno.zhuchen.workflow.run.model.GraphReuseBinding;
import uno.zhuchen.workflow.run.model.GraphRunPurpose;
import uno.zhuchen.workflow.run.model.InvocationStatus;
import uno.zhuchen.workflow.state.BudgetPlan;
import uno.zhuchen.workflow.state.Constraints;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;
import uno.zhuchen.workflow.state.ValidationReport;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class GraphWorkflowService {

    public static final String GRAPH_VERSION = "v1";
    public static final int MAX_ACTIVE_FORKS = 2;
    private static final int PREVIEW_TTL_MINUTES = 10;
    private static final List<String> NODE_ORDER =
            List.of("manager", "route", "itinerary", "budget", "validation", "report");
    private static final Set<String> CONSTRAINT_FIELDS = Set.of(
            "destination", "days", "budget", "companions", "preferences", "softRequirements");

    private final TripPlanMapper tripPlanMapper;
    private final PlanVersionMapper planVersionMapper;
    private final GraphRunMapper graphRunMapper;
    private final GraphImpactPreviewMapper previewMapper;
    private final GraphNodeInvocationMapper invocationMapper;
    private final GraphNodeAttemptMapper attemptMapper;
    private final GraphNodeCallMapper callMapper;
    private final GraphArtifactMapper artifactMapper;
    private final GraphEventMapper eventMapper;
    private final FactRecordMapper factRecordMapper;
    private final GraphArtifactCodec artifactCodec;
    private final GraphImpactPlanner impactPlanner;
    private final NodeFingerprintService fingerprintService;
    private final ObjectMapper objectMapper;

    public GraphWorkflowService(TripPlanMapper tripPlanMapper,
                                PlanVersionMapper planVersionMapper,
                                GraphRunMapper graphRunMapper,
                                GraphImpactPreviewMapper previewMapper,
                                GraphNodeInvocationMapper invocationMapper,
                                GraphNodeAttemptMapper attemptMapper,
                                GraphNodeCallMapper callMapper,
                                GraphArtifactMapper artifactMapper,
                                GraphEventMapper eventMapper,
                                FactRecordMapper factRecordMapper,
                                GraphArtifactCodec artifactCodec,
                                GraphImpactPlanner impactPlanner,
                                NodeFingerprintService fingerprintService,
                                ObjectMapper objectMapper) {
        this.tripPlanMapper = tripPlanMapper;
        this.planVersionMapper = planVersionMapper;
        this.graphRunMapper = graphRunMapper;
        this.previewMapper = previewMapper;
        this.invocationMapper = invocationMapper;
        this.attemptMapper = attemptMapper;
        this.callMapper = callMapper;
        this.artifactMapper = artifactMapper;
        this.eventMapper = eventMapper;
        this.factRecordMapper = factRecordMapper;
        this.artifactCodec = artifactCodec;
        this.impactPlanner = impactPlanner;
        this.fingerprintService = fingerprintService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public GraphLaunchContext createInitialRun(String userId, String conversationId,
                                               String rawRequest, String traceId) {
        LocalDateTime now = LocalDateTime.now();
        String planId = uuid();
        TripPlanEntity plan = new TripPlanEntity();
        plan.setId(planId);
        plan.setUserId(userId);
        plan.setConversationId(conversationId);
        plan.setTitle(truncate(rawRequest, 60));
        plan.setCreatedAt(now);
        plan.setUpdatedAt(now);
        tripPlanMapper.insert(plan);

        GraphRunEntity run = new GraphRunEntity();
        run.setId(uuid());
        run.setUserId(userId);
        run.setPlanId(planId);
        run.setConversationId(conversationId);
        run.setPurpose(GraphRunPurpose.INITIAL.name());
        run.setGraphVersion(GRAPH_VERSION);
        run.setStatus("RUNNING");
        run.setInputJson(json(Map.of("rawRequest", rawRequest, "traceId", value(traceId))));
        run.setContextSnapshotJson(json(Map.of("memoryVersion", "current", "knowledgeIndexVersion", "current")));
        run.setCreatedAt(now);
        graphRunMapper.insert(run);

        return GraphLaunchContext.builder()
                .runId(run.getId())
                .planId(planId)
                .conversationId(conversationId)
                .traceId(traceId)
                .rawRequest(rawRequest)
                .purpose(GraphRunPurpose.INITIAL.name())
                .build();
    }

    @Transactional
    public GraphLaunchContext createPlanRun(String userId, String planId,
                                            String rawRequest, String conversationId,
                                            String traceId) {
        TripPlanEntity plan = tripPlanMapper.selectById(planId);
        if (plan == null || !userId.equals(plan.getUserId())) {
            throw new NotFoundException("旅行计划不存在");
        }
        if (plan.getCurrentVersionId() == null) {
            throw new ConflictException("计划尚无已完成版本，不能继续规划");
        }
        List<GraphRunEntity> previousRuns = graphRunMapper.selectList(
                new QueryWrapper<GraphRunEntity>()
                        .eq("user_id", userId)
                        .eq("plan_id", planId)
                        .in("status", "COMPLETED", "COMPLETED_WITH_WARNINGS")
                        .orderByDesc("created_at")
                        .last("LIMIT 1"));
        GraphRunEntity previous = previousRuns == null || previousRuns.isEmpty()
                ? null : previousRuns.get(0);
        String effectiveConversationId = conversationId == null || conversationId.isBlank()
                ? value(plan.getConversationId()) : conversationId;
        if (effectiveConversationId.isBlank()) {
            effectiveConversationId = uuid();
        }
        LocalDateTime now = LocalDateTime.now();
        GraphRunEntity run = new GraphRunEntity();
        run.setId(uuid());
        run.setUserId(userId);
        run.setPlanId(planId);
        run.setBasePlanVersionId(plan.getCurrentVersionId());
        run.setConversationId(effectiveConversationId);
        run.setParentRunId(previous == null ? null : previous.getId());
        run.setPurpose(GraphRunPurpose.REVISE.name());
        run.setGraphVersion(GRAPH_VERSION);
        run.setStatus("RUNNING");
        run.setContextSnapshotJson(previous == null
                ? json(Map.of("memoryVersion", "current", "knowledgeIndexVersion", "current"))
                : previous.getContextSnapshotJson());
        run.setInputJson(json(Map.of(
                "rawRequest", value(rawRequest),
                "traceId", value(traceId),
                "mutations", List.of())));
        run.setReusePlanJson("{}");
        run.setCreatedAt(now);
        graphRunMapper.insert(run);
        return GraphLaunchContext.builder()
                .runId(run.getId())
                .planId(planId)
                .conversationId(effectiveConversationId)
                .traceId(traceId)
                .rawRequest(rawRequest)
                .parentRunId(run.getParentRunId())
                .basePlanVersionId(plan.getCurrentVersionId())
                .purpose(run.getPurpose())
                .build();
    }

    @Transactional
    public GraphImpactPreviewVO preview(String userId, String baseRunId,
                                        List<GraphMutation> mutations) {
        GraphRunEntity baseRun = requireRun(userId, baseRunId);
        List<GraphMutation> safeMutations = mutations == null ? List.of() : List.copyOf(mutations);
        Map<String, String> reusable = reusableArtifacts(baseRunId);
        Constraints baseConstraints = constraintsFromRun(baseRunId);
        Map<String, Map<String, Object>> removalOutputs =
                prepareEntityRemovalOutputs(safeMutations, reusable, baseConstraints);
        String currentPlanVersionId = removalOutputs.isEmpty()
                ? currentPlanVersionId(baseRun) : currentVersionOfPlan(baseRun.getPlanId());
        GraphImpactPlan impactPlan = impactPlanner.plan(
                baseRunId, reusable, safeMutations, baseConstraints);
        String baseFingerprint = baseFingerprint(baseRun, safeMutations, baseConstraints, reusable);

        LocalDateTime now = LocalDateTime.now();
        GraphImpactPreviewEntity entity = new GraphImpactPreviewEntity();
        entity.setId(uuid());
        entity.setUserId(userId);
        entity.setBaseRunId(baseRunId);
        entity.setBasePlanVersionId(currentPlanVersionId);
        entity.setMutationJson(json(safeMutations));
        entity.setImpactJson(json(impactPlan));
        entity.setBaseFingerprint(baseFingerprint);
        entity.setGraphVersion(baseRun.getGraphVersion());
        entity.setExpiresAt(now.plusMinutes(PREVIEW_TTL_MINUTES));
        entity.setCreatedAt(now);
        previewMapper.insert(entity);

        return GraphImpactPreviewVO.from(
                entity.getId(),
                baseRunId,
                currentPlanVersionId,
                baseRun.getGraphVersion(),
                entity.getExpiresAt(),
                impactPlan.blocked(),
                impactPlan.nodes()
        );
    }

    @Transactional
    public GraphLaunchContext createRerun(String userId, String baseRunId,
                                          String previewToken, String idempotencyKey) {
        return createChildRun(userId, baseRunId, previewToken, idempotencyKey,
                GraphRunPurpose.REVISE);
    }

    @Transactional
    public GraphLaunchContext createFork(String userId, String baseRunId,
                                         String previewToken, String idempotencyKey) {
        GraphRunEntity base = requireRun(userId, baseRunId);
        Long activeForks = graphRunMapper.selectCount(new QueryWrapper<GraphRunEntity>()
                .eq("user_id", userId)
                .eq("plan_id", base.getPlanId())
                .eq("purpose", GraphRunPurpose.FORK.name())
                .eq("status", "RUNNING"));
        if (activeForks != null && activeForks >= MAX_ACTIVE_FORKS) {
            throw new ConflictException("同一计划最多允许 " + MAX_ACTIVE_FORKS + " 个活跃比较分支");
        }
        return createChildRun(userId, baseRunId, previewToken, idempotencyKey,
                GraphRunPurpose.FORK);
    }

    private GraphLaunchContext createChildRun(String userId, String baseRunId,
                                              String previewToken, String idempotencyKey,
                                              GraphRunPurpose purpose) {
        requireIdempotencyKey(idempotencyKey);
        GraphRunEntity existing = graphRunMapper.findByIdempotencyKey(userId, idempotencyKey);
        if (existing != null) {
            return contextFromRun(existing);
        }

        GraphImpactPreviewEntity preview = previewMapper.selectById(previewToken);
        if (preview == null || !userId.equals(preview.getUserId())) {
            throw new NotFoundException("影响预览不存在");
        }
        if (!baseRunId.equals(preview.getBaseRunId())) {
            throw new ConflictException("预览与基准运行不匹配");
        }
        LocalDateTime now = LocalDateTime.now();
        if (preview.getConsumedAt() != null) {
            throw new ConflictException("影响预览已消费，请重新预览");
        }
        if (preview.getExpiresAt() == null || !preview.getExpiresAt().isAfter(now)) {
            throw new ConflictException("影响预览已过期，请重新预览");
        }

        GraphRunEntity baseRun = requireRun(userId, baseRunId);
        if (!GRAPH_VERSION.equals(baseRun.getGraphVersion())
                || !baseRun.getGraphVersion().equals(preview.getGraphVersion())) {
            throw new ConflictException("Graph 版本已变化，请重新预览");
        }
        TripPlanEntity plan = tripPlanMapper.selectById(baseRun.getPlanId());
        if (plan == null || !userId.equals(plan.getUserId()) || plan.getCurrentVersionId() == null) {
            throw new ConflictException("计划尚无已确认版本，不能局部重算");
        }
        PlanVersionEntity baseVersion = planVersionMapper.selectById(plan.getCurrentVersionId());
        if (baseVersion == null || !userId.equals(baseVersion.getUserId())) {
            throw new ConflictException("基准计划版本不存在");
        }

        List<GraphMutation> mutations = readMutations(preview.getMutationJson());
        Map<String, String> reusable = reusableArtifacts(baseRunId);
        Constraints baseConstraints = constraintsFromRun(baseRunId);
        String currentFingerprint = baseFingerprint(baseRun, mutations, baseConstraints, reusable);
        if (!currentFingerprint.equals(preview.getBaseFingerprint())) {
            throw new ConflictException("基准状态已变化，请重新预览");
        }
        Map<String, Map<String, Object>> removalOutputs =
                prepareEntityRemovalOutputs(mutations, reusable, baseConstraints);
        if (!removalOutputs.isEmpty() && purpose == GraphRunPurpose.REVISE
                && (!baseVersion.getId().equals(preview.getBasePlanVersionId())
                    || !baseRunId.equals(baseVersion.getCreatedByRunId()))) {
            throw new ConflictException("当前方案已变化，请从当前版本重新预览删除");
        }
        GraphImpactPlan impact = removalOutputs.isEmpty() ? readImpact(preview.getImpactJson())
                : impactPlanner.plan(baseRunId, reusable, mutations, baseConstraints);
        if (impact.blocked()) {
            throw new ConflictException("影响预览包含硬冲突，不能执行");
        }

        Map<String, Object> baseInput = readMap(baseRun.getInputJson());
        String rawRequest = value(baseInput.get("rawRequest"));
        Constraints override = applyConstraintMutations(baseConstraints, mutations);
        Map<String, GraphReuseBinding> reuseBindings = buildReuseBindings(impact);

        GraphRunEntity child = new GraphRunEntity();
        child.setId(uuid());
        child.setUserId(userId);
        child.setPlanId(plan.getId());
        child.setBasePlanVersionId(baseVersion.getId());
        child.setConversationId(baseRun.getConversationId());
        child.setParentRunId(baseRunId);
        child.setForkAfterSeq(eventMapper.maxSeq(baseRunId));
        child.setPurpose(purpose.name());
        child.setGraphVersion(GRAPH_VERSION);
        child.setStatus("RUNNING");
        child.setContextSnapshotJson(baseRun.getContextSnapshotJson());
        Map<String, Object> childInput = new LinkedHashMap<>();
        childInput.put("rawRequest", rawRequest);
        childInput.put("mutations", mutations);
        childInput.put("constraintsOverride", override == null ? Map.of() : override);
        if (!removalOutputs.isEmpty()) {
            childInput.put(GraphArtifactCodec.ENTITY_REMOVAL_OUTPUTS, removalOutputs);
        }
        child.setInputJson(json(childInput));
        Map<String, String> reusePlan = new LinkedHashMap<>();
        reuseBindings.forEach((agentName, binding) ->
                reusePlan.put(NodeCatalog.nodeIdForAgent(agentName), binding.artifactId()));
        child.setReusePlanJson(json(reusePlan));
        child.setIdempotencyKey(idempotencyKey);
        child.setCreatedAt(now);
        graphRunMapper.insert(child);

        preview.setConsumedAt(now);
        preview.setConsumedByRunId(child.getId());
        previewMapper.updateById(preview);

        return GraphLaunchContext.builder()
                .runId(child.getId())
                .planId(plan.getId())
                .conversationId(baseRun.getConversationId())
                .rawRequest(rawRequest)
                .parentRunId(baseRunId)
                .basePlanVersionId(baseVersion.getId())
                .purpose(purpose.name())
                .mutations(new ArrayList<>(mutations))
                .entityRemovalOutputs(removalOutputs)
                .reuseBindings(reuseBindings)
                .constraintsOverride(override)
                .build();
    }

    @Transactional
    public String beginInvocation(String runId, String nodeId, int iterationNo,
                                  String projectionJson, String fingerprint) {
        int invocationNo = nextInvocationNo(runId);
        GraphNodeInvocationEntity invocation = new GraphNodeInvocationEntity();
        invocation.setId(uuid());
        invocation.setRunId(runId);
        invocation.setNodeId(nodeId);
        invocation.setInvocationNo(invocationNo);
        invocation.setIterationNo(iterationNo);
        invocation.setInvocationKey(invocationKey(runId, nodeId, iterationNo));
        invocation.setNodeVersion(NodeCatalog.descriptor(nodeId).nodeVersion());
        invocation.setInputProjectionJson(projectionJson);
        invocation.setInputFingerprint(fingerprint);
        invocation.setStatus(InvocationStatus.RUNNING.name());
        invocation.setStartedAt(LocalDateTime.now());
        invocationMapper.insert(invocation);
        return invocation.getId();
    }

    @Transactional
    public String beginAttempt(String invocationId, String modelName, String promptVersion) {
        int attemptNo = nextAttemptNo(invocationId);
        GraphNodeAttemptEntity attempt = new GraphNodeAttemptEntity();
        attempt.setId(uuid());
        attempt.setInvocationId(invocationId);
        attempt.setAttemptNo(attemptNo);
        attempt.setStatus("RUNNING");
        attempt.setModelName(modelName);
        attempt.setPromptVersion(promptVersion);
        attempt.setStartedAt(LocalDateTime.now());
        attemptMapper.insert(attempt);
        return attempt.getId();
    }

    @Transactional
    public void finishAttempt(String attemptId, String status, long durationMs,
                              String errorCode, String errorMessage) {
        if (attemptId == null) {
            return;
        }
        attemptMapper.update(null, new UpdateWrapper<GraphNodeAttemptEntity>()
                .eq("id", attemptId)
                .set("status", status)
                .set("duration_ms", durationMs)
                .set("error_code", errorCode)
                .set("error_message", truncate(errorMessage, 500))
                .set("finished_at", LocalDateTime.now()));
    }

    @Transactional
    public void recordCall(String invocationId, String attemptId, String callType,
                           String provider, String name, String requestJson,
                           String responseJson, String status, long durationMs,
                           String tokenUsageJson, String errorCode) {
        if (attemptId == null) {
            attemptId = beginAttempt(invocationId, null, "v1");
        }
        int callIndex = nextCallIndex(attemptId);
        GraphNodeCallEntity call = new GraphNodeCallEntity();
        call.setId(uuid());
        call.setInvocationId(invocationId);
        call.setAttemptId(attemptId);
        call.setCallIndex(callIndex);
        call.setCallType(callType);
        call.setProvider(provider);
        call.setModelOrToolName(name == null ? "unknown" : name);
        call.setRequestHash(canonicalRequestHash(requestJson));
        call.setRequestJson(truncate(requestJson, 16_000));
        call.setResponseJson(truncate(responseJson, 32_000));
        call.setStatus(status);
        call.setDurationMs(durationMs);
        call.setTokenUsageJson(tokenUsageJson);
        call.setErrorCode(errorCode);
        call.setCreatedAt(LocalDateTime.now());
        callMapper.insert(call);
    }

    @Transactional
    public void completeInvocation(String invocationId, InvocationStatus status) {
        invocationMapper.update(null, new UpdateWrapper<GraphNodeInvocationEntity>()
                .eq("id", invocationId)
                .set("status", status.name())
                .set("finished_at", LocalDateTime.now()));
    }

    @Transactional
    public String completeLatestWithArtifact(String runId, String nodeId, String payloadJson) {
        GraphNodeInvocationEntity invocation = latestInvocation(runId, nodeId, "RUNNING");
        LocalDateTime now = LocalDateTime.now();
        if (invocation == null) {
            int invocationNo = nextInvocationNo(runId);
            invocation = new GraphNodeInvocationEntity();
            invocation.setId(uuid());
            invocation.setRunId(runId);
            invocation.setNodeId(nodeId);
            invocation.setInvocationNo(invocationNo);
            invocation.setIterationNo(0);
            invocation.setInvocationKey(nodeId + ":run:" + invocationNo);
            invocation.setNodeVersion(NodeCatalog.descriptor(nodeId).nodeVersion());
            invocation.setInputFingerprint(artifactCodec.contentHash(payloadJson));
            invocation.setStatus(InvocationStatus.RUNNING.name());
            invocation.setStartedAt(now);
            invocationMapper.insert(invocation);
        }

        ArtifactType type = NodeCatalog.descriptor(nodeId).outputArtifacts().iterator().next();
        GraphArtifactEntity artifact = new GraphArtifactEntity();
        artifact.setId(uuid());
        artifact.setRunId(runId);
        artifact.setInvocationId(invocation.getId());
        artifact.setNodeId(nodeId);
        artifact.setArtifactType(type.value());
        artifact.setSchemaVersion("1");
        artifact.setContentHash(artifactCodec.contentHash(payloadJson));
        artifact.setPayloadJson(payloadJson);
        artifact.setEvidenceRefsJson("[]");
        artifact.setAssumptionsJson("[]");
        artifact.setCreatedAt(now);
        artifactMapper.insert(artifact);

        invocation.setStatus(InvocationStatus.SUCCEEDED.name());
        invocation.setOutputArtifactId(artifact.getId());
        invocation.setFinishedAt(now);
        invocationMapper.updateById(invocation);
        GraphNodeAttemptEntity latestAttempt = latestAttempt(invocation.getId());
        if (latestAttempt != null && "RUNNING".equals(latestAttempt.getStatus())) {
            finishAttempt(latestAttempt.getId(), "SUCCEEDED",
                    latestAttempt.getStartedAt() == null ? 0
                            : java.time.Duration.between(latestAttempt.getStartedAt(), now).toMillis(),
                    null, null);
        }
        return artifact.getId();
    }

    @Transactional
    public String recordReusedNode(String runId, String nodeId, String sourceArtifactId) {
        GraphArtifactEntity source = artifactMapper.selectById(sourceArtifactId);
        if (source == null) {
            throw new NotFoundException("待复用产物不存在: " + sourceArtifactId);
        }
        GraphNodeInvocationEntity invocation = new GraphNodeInvocationEntity();
        invocation.setId(uuid());
        invocation.setRunId(runId);
        invocation.setNodeId(nodeId);
        invocation.setInvocationNo(nextInvocationNo(runId));
        invocation.setIterationNo(0);
        invocation.setInvocationKey(nodeId + ":reuse:" + invocation.getInvocationNo());
        invocation.setNodeVersion(NodeCatalog.descriptor(nodeId).nodeVersion());
        invocation.setInputFingerprint(source.getContentHash());
        invocation.setStatus(InvocationStatus.REUSED.name());
        invocation.setSourceArtifactId(sourceArtifactId);
        invocation.setStartedAt(LocalDateTime.now());
        invocation.setFinishedAt(invocation.getStartedAt());
        invocationMapper.insert(invocation);
        return invocation.getId();
    }

    @Transactional
    public void appendEvent(String runId, StreamChunk chunk) {
        long seq = eventMapper.maxSeq(runId) + 1;
        chunk.setSeq(seq);
        chunk.setRunId(runId);
        GraphEventEntity event = new GraphEventEntity();
        event.setId(uuid());
        event.setRunId(runId);
        event.setSeq(seq);
        event.setEventType(chunk.getType());
        event.setPayloadJson(json(chunk));
        event.setCreatedAt(LocalDateTime.now());
        eventMapper.insert(event);
    }

    public GraphLaunchContext launchContext(String userId, String runId) {
        GraphRunEntity run = requireRun(userId, runId);
        Map<String, Object> input = readMap(run.getInputJson());
        Constraints override = null;
        Object overrideValue = input.get("constraintsOverride");
        if (overrideValue instanceof Map<?, ?> map && !map.isEmpty()) {
            override = objectMapper.convertValue(map, Constraints.class);
        }
        List<GraphMutation> mutations = input.get("mutations") instanceof List<?>
                ? objectMapper.convertValue(input.get("mutations"),
                new TypeReference<List<GraphMutation>>() {})
                : List.of();
        Map<String, GraphReuseBinding> reuseBindings = new LinkedHashMap<>();
        Map<String, Object> reusePlan = readMap(run.getReusePlanJson());
        for (Map.Entry<String, Object> entry : reusePlan.entrySet()) {
            GraphArtifactEntity artifact = artifactMapper.selectById(value(entry.getValue()));
            if (artifact == null) {
                continue;
            }
            String nodeId = NodeCatalog.nodeIdForReuseKey(entry.getKey());
            String agentName = NodeCatalog.descriptor(nodeId).agentName();
            reuseBindings.put(agentName, new GraphReuseBinding(
                    agentName,
                    artifact.getId(),
                    artifactCodec.decode(nodeId, artifact.getPayloadJson())
            ));
        }
        return GraphLaunchContext.builder()
                .runId(run.getId())
                .planId(run.getPlanId())
                .conversationId(run.getConversationId())
                .rawRequest(value(input.get("rawRequest")))
                .parentRunId(run.getParentRunId())
                .basePlanVersionId(run.getBasePlanVersionId())
                .purpose(run.getPurpose())
                .mutations(mutations)
                .entityRemovalOutputs(artifactCodec.decodeEntityRemovalOutputs(
                        input.get(GraphArtifactCodec.ENTITY_REMOVAL_OUTPUTS)))
                .reuseBindings(reuseBindings)
                .constraintsOverride(override)
                .build();
    }

    @Transactional
    public void finishRun(String runId, String status, boolean warning) {
        GraphRunEntity run = graphRunMapper.selectById(runId);
        if (run == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        run.setStatus(status);
        run.setFinishedAt(now);
        graphRunMapper.updateById(run);

        if (!"COMPLETED".equals(status) && !"COMPLETED_WITH_WARNINGS".equals(status)) {
            return;
        }
        Map<String, String> artifactRefs = reusableArtifacts(runId);
        if (artifactRefs.isEmpty()) {
            return;
        }
        createPlanVersion(run, artifactRefs,
                warning || "COMPLETED_WITH_WARNINGS".equals(status),
                !GraphRunPurpose.FORK.name().equals(run.getPurpose()));
    }

    public List<StreamChunk> eventsAfter(String userId, String runId, long afterSeq) {
        requireRun(userId, runId);
        List<GraphEventEntity> events = eventMapper.selectList(new QueryWrapper<GraphEventEntity>()
                .eq("run_id", runId)
                .gt("seq", afterSeq)
                .orderByAsc("seq"));
        if (events == null) {
            return List.of();
        }
        List<StreamChunk> result = new ArrayList<>();
        for (GraphEventEntity event : events) {
            try {
                StreamChunk chunk = objectMapper.readValue(event.getPayloadJson(), StreamChunk.class);
                chunk.setSeq(event.getSeq());
                result.add(chunk);
            } catch (Exception e) {
                throw new IllegalStateException("反序列化 Graph 事件失败: " + event.getId(), e);
            }
        }
        return result;
    }

    public GraphRunDetailVO detail(String userId, String runId) {
        GraphRunEntity run = requireRun(userId, runId);
        List<GraphNodeInvocationEntity> invocations = invocationMapper.selectList(
                new QueryWrapper<GraphNodeInvocationEntity>()
                        .eq("run_id", runId)
                        .orderByAsc("invocation_no"));
        List<Map<String, Object>> nodes = invocations == null ? List.of() : invocations.stream()
                .map(invocation -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("invocationId", invocation.getId());
                    item.put("nodeId", invocation.getNodeId());
                    item.put("invocationNo", invocation.getInvocationNo());
                    item.put("iterationNo", invocation.getIterationNo());
                    item.put("status", invocation.getStatus());
                    item.put("sourceArtifactId", invocation.getSourceArtifactId());
                    item.put("outputArtifactId", invocation.getOutputArtifactId());
                    item.put("fingerprint", invocation.getInputFingerprint());
                    return item;
                }).toList();
        return GraphRunDetailVO.builder()
                .runId(run.getId())
                .planId(run.getPlanId())
                .basePlanVersionId(run.getBasePlanVersionId())
                .parentRunId(run.getParentRunId())
                .conversationId(run.getConversationId())
                .purpose(run.getPurpose())
                .status(run.getStatus())
                .graphVersion(run.getGraphVersion())
                .createdAt(run.getCreatedAt())
                .finishedAt(run.getFinishedAt())
                .nodes(nodes)
                .build();
    }

    public GraphDiffVO diff(String userId, String leftRunId, String rightRunId) {
        requireRun(userId, leftRunId);
        requireRun(userId, rightRunId);
        Map<String, Object> constraints = compareNode(leftRunId, rightRunId, "manager");
        Map<String, Object> route = compareNode(leftRunId, rightRunId, "route");
        Map<String, Object> itinerary = compareNode(leftRunId, rightRunId, "itinerary");
        Map<String, Object> budget = compareNode(leftRunId, rightRunId, "budget");
        Map<String, Object> validation = compareNode(leftRunId, rightRunId, "validation");
        Map<String, Object> callStats = new LinkedHashMap<>();
        callStats.put("leftInvocations", countInvocations(leftRunId));
        callStats.put("rightInvocations", countInvocations(rightRunId));
        boolean equal = Boolean.TRUE.equals(constraints.get("equal"))
                && Boolean.TRUE.equals(route.get("equal"))
                && Boolean.TRUE.equals(itinerary.get("equal"))
                && Boolean.TRUE.equals(budget.get("equal"))
                && Boolean.TRUE.equals(validation.get("equal"));
        return GraphDiffVO.builder()
                .leftRunId(leftRunId)
                .rightRunId(rightRunId)
                .equal(equal)
                .constraints(constraints)
                .route(route)
                .itinerary(itinerary)
                .budget(budget)
                .validation(validation)
                .callStats(callStats)
                .build();
    }

    @Transactional
    public PlanVersionEntity promote(String userId, String runId) {
        GraphRunEntity run = requireRun(userId, runId);
        if (!"COMPLETED".equals(run.getStatus()) && !"COMPLETED_WITH_WARNINGS".equals(run.getStatus())) {
            throw new ConflictException("只有已完成的运行可以设为当前方案");
        }
        Map<String, String> artifacts = reusableArtifacts(runId);
        if (artifacts.isEmpty()) {
            throw new ConflictException("运行没有可提升的产物");
        }
        return createPlanVersion(run, artifacts, "COMPLETED_WITH_WARNINGS".equals(run.getStatus()), true);
    }

    public List<PlanVersionEntity> versions(String userId, String planId) {
        TripPlanEntity plan = tripPlanMapper.selectById(planId);
        if (plan == null || !userId.equals(plan.getUserId())) {
            throw new NotFoundException("旅行计划不存在");
        }
        List<PlanVersionEntity> versions = planVersionMapper.selectList(
                new QueryWrapper<PlanVersionEntity>()
                        .eq("user_id", userId)
                        .eq("plan_id", planId)
                        .orderByDesc("version_no"));
        return versions == null ? List.of() : versions;
    }

    public List<FactRecordEntity> facts(String userId, String logicalKey, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        QueryWrapper<FactRecordEntity> query = new QueryWrapper<FactRecordEntity>()
                .eq("user_id", userId)
                .orderByDesc("created_at")
                .last("LIMIT " + safeLimit);
        if (logicalKey != null && !logicalKey.isBlank()) {
            query.eq("logical_key", logicalKey);
        }
        List<FactRecordEntity> facts = factRecordMapper.selectList(query);
        return facts == null ? List.of() : facts;
    }

    private PlanVersionEntity createPlanVersion(GraphRunEntity run,
                                                Map<String, String> artifacts,
                                                boolean warning,
                                                boolean makeCurrent) {
        TripPlanEntity plan = tripPlanMapper.selectForUpdate(run.getPlanId());
        if (plan == null) {
            throw new NotFoundException("运行关联计划不存在");
        }
        // 比较分支和修订要求已有当前版本；初始版本直接从 1 开始。
        int versionNo = plan.getCurrentVersionId() == null ? 1 : nextVersionNo(plan.getId());
        LocalDateTime now = LocalDateTime.now();
        PlanVersionEntity version = new PlanVersionEntity();
        version.setId(uuid());
        version.setPlanId(plan.getId());
        version.setUserId(run.getUserId());
        version.setVersionNo(versionNo);
        version.setParentVersionId(plan.getCurrentVersionId());
        version.setCreatedByRunId(run.getId());
        version.setArtifactRefsJson(json(artifacts));
        version.setSummaryJson(json(summaryForRun(run.getId())));
        version.setStatus(!makeCurrent ? "draft"
                : warning ? "completed_with_warnings" : "completed");
        version.setCreatedAt(now);
        planVersionMapper.insert(version);

        if (makeCurrent) {
            plan.setCurrentVersionId(version.getId());
            plan.setUpdatedAt(now);
            tripPlanMapper.updateById(plan);
        }
        return version;
    }

    private String currentPlanVersionId(GraphRunEntity run) {
        if (run.getBasePlanVersionId() != null) {
            return run.getBasePlanVersionId();
        }
        return currentVersionOfPlan(run.getPlanId());
    }

    private String currentVersionOfPlan(String planId) {
        TripPlanEntity plan = planId == null ? null : tripPlanMapper.selectById(planId);
        return plan == null ? null : plan.getCurrentVersionId();
    }

    private Map<String, Object> summaryForRun(String runId) {
        Map<String, Object> summary = new LinkedHashMap<>();
        try {
            GraphArtifactEntity constraintsArtifact = artifactForNode(runId, "manager");
            if (constraintsArtifact != null) {
                Map<String, Object> decoded = artifactCodec.decode("manager", constraintsArtifact.getPayloadJson());
                Constraints constraints = (Constraints) decoded.get(TripPlanningStateKeys.CONSTRAINTS);
                if (constraints != null) {
                    summary.put("destination", constraints.getDestination());
                    summary.put("days", constraints.getDays());
                    summary.put("budget", constraints.getBudget());
                }
            }
            GraphArtifactEntity budgetArtifact = artifactForNode(runId, "budget");
            if (budgetArtifact != null) {
                Map<String, Object> decoded = artifactCodec.decode("budget", budgetArtifact.getPayloadJson());
                BudgetPlan budget = (BudgetPlan) decoded.get(TripPlanningStateKeys.WORKER_BUDGET);
                if (budget != null) {
                    summary.put("totalCost", budget.getTotalCost());
                    summary.put("isOverBudget", budget.getIsOverBudget());
                }
            }
            GraphArtifactEntity validationArtifact = artifactForNode(runId, "validation");
            if (validationArtifact != null) {
                Map<String, Object> decoded =
                        artifactCodec.decode("validation", validationArtifact.getPayloadJson());
                ValidationReport validation =
                        (ValidationReport) decoded.get(TripPlanningStateKeys.VALIDATION_REPORT);
                if (validation != null) {
                    summary.put("validationPassed", validation.getPassed());
                    summary.put("warningCount", validation.getWarnings() == null
                            ? 0 : validation.getWarnings().size());
                }
            }
        } catch (Exception ignored) {
            summary.put("partial", true);
        }
        return summary;
    }

    private Map<String, Object> compareNode(String leftRunId, String rightRunId, String nodeId) {
        JsonNode left = artifactJson(leftRunId, nodeId);
        JsonNode right = artifactJson(rightRunId, nodeId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("left", left);
        result.put("right", right);
        result.put("equal", left != null && left.equals(right));
        return result;
    }

    private JsonNode artifactJson(String runId, String nodeId) {
        GraphArtifactEntity artifact = artifactForNode(runId, nodeId);
        if (artifact == null) {
            return null;
        }
        try {
            return objectMapper.readTree(artifact.getPayloadJson());
        } catch (Exception e) {
            throw new IllegalStateException("解析产物失败: " + artifact.getId(), e);
        }
    }

    private long countInvocations(String runId) {
        Long count = invocationMapper.selectCount(
                new QueryWrapper<GraphNodeInvocationEntity>().eq("run_id", runId));
        return count == null ? 0 : count;
    }

    private String baseFingerprint(GraphRunEntity baseRun,
                                                List<GraphMutation> mutations,
                                                Constraints constraints,
                                                Map<String, String> reusable) {
        Map<String, Object> material = new LinkedHashMap<>();
        material.put("baseRunId", baseRun.getId());
        material.put("graphVersion", baseRun.getGraphVersion());
        material.put("mutations", mutations);
        material.put("constraints", constraints);
        material.put("artifacts", reusable);
        material.put("context", baseRun.getContextSnapshotJson());
        return fingerprintService.contentHash(material);
    }

    private Constraints constraintsFromRun(String runId) {
        GraphArtifactEntity artifact = artifactForNode(runId, "manager");
        if (artifact == null) {
            return null;
        }
        Map<String, Object> decoded = artifactCodec.decode("manager", artifact.getPayloadJson());
        Object constraints = decoded.get(TripPlanningStateKeys.CONSTRAINTS);
        return constraints instanceof Constraints value ? value : null;
    }

    private Map<String, Map<String, Object>> prepareEntityRemovalOutputs(
            List<GraphMutation> mutations, Map<String, String> artifacts, Constraints constraints) {
        Map<String, Set<String>> targetsByNode = GraphEntityRemoval.targetsByNode(mutations);
        Map<String, Map<String, Object>> outputs = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> entry : targetsByNode.entrySet()) {
            String node = entry.getKey();
            String artifactId = artifacts.get(node);
            GraphArtifactEntity artifact = artifactId == null ? null : artifactMapper.selectById(artifactId);
            if (artifact == null || !node.equals(artifact.getNodeId())) {
                throw new ConflictException("缺少待移除实体的基准产物: " + node);
            }
            outputs.put(node, GraphEntityRemoval.apply(node,
                    artifactCodec.decode(node, artifact.getPayloadJson()), entry.getValue()));
        }
        if (!outputs.isEmpty() && (constraints == null || !constraints.isComplete())) {
            throw new ConflictException("缺少基准约束，不能移除行程实体");
        }
        return outputs;
    }

    private Constraints applyConstraintMutations(Constraints base, List<GraphMutation> mutations) {
        Constraints result = null;
        if (base != null) {
            result = copyConstraints(base);
        }
        for (GraphMutation mutation : mutations) {
            if (mutation.getType() != GraphMutationType.UPDATE_CONSTRAINT) {
                continue;
            }
            for (Object key : mutation.getChanges().keySet()) {
                if (!CONSTRAINT_FIELDS.contains(key.toString())) {
                    throw new IllegalArgumentException("不支持的约束字段: " + key);
                }
            }
            if (result == null) {
                throw new ConflictException("缺少基准约束，不能修改约束");
            }
            applyConstraintChanges(result, mutation.getChanges());
        }
        return result;
    }

    private void applyConstraintChanges(Constraints target, Map<String, Object> changes) {
        if (changes.containsKey("destination")) {
            target.setDestination(value(changes.get("destination")));
        }
        if (changes.containsKey("days")) {
            target.setDays(positiveInt(changes.get("days"), "days"));
        }
        if (changes.containsKey("budget")) {
            target.setBudget(positiveInt(changes.get("budget"), "budget"));
        }
        if (changes.containsKey("companions")) {
            target.setCompanions(positiveInt(changes.get("companions"), "companions"));
        }
        if (changes.containsKey("preferences")) {
            target.setPreferences(stringList(changes.get("preferences"), "preferences"));
        }
        if (changes.containsKey("softRequirements")) {
            target.setSoftRequirements(stringList(changes.get("softRequirements"), "softRequirements"));
        }
    }

    private static Constraints copyConstraints(Constraints source) {
        Constraints copy = new Constraints();
        copy.setDestination(source.getDestination());
        copy.setDays(source.getDays());
        copy.setBudget(source.getBudget());
        copy.setCompanions(source.getCompanions());
        copy.setPreferences(source.getPreferences() == null
                ? new ArrayList<>() : new ArrayList<>(source.getPreferences()));
        copy.setSoftRequirements(source.getSoftRequirements() == null
                ? new ArrayList<>() : new ArrayList<>(source.getSoftRequirements()));
        return copy;
    }

    private Map<String, GraphReuseBinding> buildReuseBindings(GraphImpactPlan impact) {
        Map<String, GraphReuseBinding> result = new LinkedHashMap<>();
        for (GraphImpactNode node : impact.nodes()) {
            if (node.status() != GraphImpactStatus.REUSE || node.sourceArtifactId() == null) {
                continue;
            }
            GraphArtifactEntity artifact = artifactMapper.selectById(node.sourceArtifactId());
            if (artifact == null) {
                continue;
            }
            String agentName = NodeCatalog.descriptor(node.nodeId()).agentName();
            result.put(agentName, new GraphReuseBinding(
                    agentName,
                    artifact.getId(),
                    artifactCodec.decode(node.nodeId(), artifact.getPayloadJson())
            ));
        }
        return result;
    }

    private Map<String, String> reusableArtifacts(String runId) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String nodeId : NODE_ORDER) {
            GraphArtifactEntity artifact = artifactForNode(runId, nodeId);
            if (artifact != null) {
                result.put(nodeId, artifact.getId());
            }
        }
        return result;
    }

    private GraphArtifactEntity artifactForNode(String runId, String nodeId) {
        GraphNodeInvocationEntity invocation = latestInvocation(runId, nodeId, null);
        if (invocation == null) {
            return null;
        }
        String artifactId = invocation.getOutputArtifactId() != null
                ? invocation.getOutputArtifactId() : invocation.getSourceArtifactId();
        return artifactId == null ? null : artifactMapper.selectById(artifactId);
    }

    private GraphNodeInvocationEntity latestInvocation(String runId, String nodeId, String status) {
        QueryWrapper<GraphNodeInvocationEntity> query = new QueryWrapper<GraphNodeInvocationEntity>()
                .eq("run_id", runId)
                .eq("node_id", nodeId);
        if (status != null) {
            query.eq("status", status);
        }
        query.orderByDesc("invocation_no").last("LIMIT 1");
        List<GraphNodeInvocationEntity> rows = invocationMapper.selectList(query);
        return rows == null || rows.isEmpty() ? null : rows.get(0);
    }

    private int nextInvocationNo(String runId) {
        Long count = invocationMapper.selectCount(
                new QueryWrapper<GraphNodeInvocationEntity>().eq("run_id", runId));
        return (count == null ? 0 : count.intValue()) + 1;
    }

    private String invocationKey(String runId, String nodeId, int iterationNo) {
        Long previousNodeInvocations = invocationMapper.selectCount(
                new QueryWrapper<GraphNodeInvocationEntity>()
                        .eq("run_id", runId)
                        .eq("node_id", nodeId));
        if (previousNodeInvocations == null || previousNodeInvocations == 0) {
            return nodeId;
        }
        if ("manager".equals(nodeId)) {
            return nodeId + ":fallback:" + iterationNo;
        }
        return nodeId + ":retry:" + previousNodeInvocations;
    }

    private String canonicalRequestHash(String requestJson) {
        if (requestJson == null || requestJson.isBlank()) {
            return fingerprintService.contentHash("");
        }
        try {
            return fingerprintService.contentHash(objectMapper.readTree(requestJson));
        } catch (Exception ignored) {
            return fingerprintService.contentHash(requestJson);
        }
    }

    private int nextAttemptNo(String invocationId) {
        Long count = attemptMapper.selectCount(
                new QueryWrapper<GraphNodeAttemptEntity>().eq("invocation_id", invocationId));
        return (count == null ? 0 : count.intValue()) + 1;
    }

    private int nextCallIndex(String attemptId) {
        Long count = callMapper.selectCount(
                new QueryWrapper<GraphNodeCallEntity>().eq("attempt_id", attemptId));
        return (count == null ? 0 : count.intValue()) + 1;
    }

    private GraphNodeAttemptEntity latestAttempt(String invocationId) {
        List<GraphNodeAttemptEntity> rows = attemptMapper.selectList(
                new QueryWrapper<GraphNodeAttemptEntity>()
                        .eq("invocation_id", invocationId)
                        .orderByDesc("attempt_no")
                        .last("LIMIT 1"));
        return rows == null || rows.isEmpty() ? null : rows.get(0);
    }

    private int nextVersionNo(String planId) {
        // 事务可能已建立快照，使用锁定读获取等待计划行锁期间提交的版本。
        List<PlanVersionEntity> versions = planVersionMapper.selectList(
                new QueryWrapper<PlanVersionEntity>()
                        .select("version_no")
                        .eq("plan_id", planId)
                        .orderByDesc("version_no")
                        .last("LIMIT 1 FOR UPDATE"));
        return versions == null || versions.isEmpty() ? 1 : versions.get(0).getVersionNo() + 1;
    }

    private GraphRunEntity requireRun(String userId, String runId) {
        GraphRunEntity run = graphRunMapper.selectById(runId);
        if (run == null || !run.getUserId().equals(userId)) {
            throw new NotFoundException("Graph 运行不存在");
        }
        return run;
    }

    private GraphLaunchContext contextFromRun(GraphRunEntity run) {
        Map<String, Object> input = readMap(run.getInputJson());
        Constraints override = null;
        Object overrideValue = input.get("constraintsOverride");
        if (overrideValue instanceof Map<?, ?> map && !map.isEmpty()) {
            override = objectMapper.convertValue(map, Constraints.class);
        }
        return GraphLaunchContext.builder()
                .runId(run.getId())
                .planId(run.getPlanId())
                .conversationId(run.getConversationId())
                .rawRequest(value(input.get("rawRequest")))
                .parentRunId(run.getParentRunId())
                .basePlanVersionId(run.getBasePlanVersionId())
                .purpose(run.getPurpose())
                .mutations(readMutationsFromInput(input))
                .constraintsOverride(override)
                .replayed(true)
                .build();
    }

    private List<GraphMutation> readMutationsFromInput(Map<String, Object> input) {
        Object value = input.get("mutations");
        if (!(value instanceof List<?>)) {
            return List.of();
        }
        return objectMapper.convertValue(value, new TypeReference<List<GraphMutation>>() {});
    }

    private List<GraphMutation> readMutations(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<List<GraphMutation>>() {});
        } catch (Exception e) {
            throw new IllegalStateException("读取 Mutation 失败", e);
        }
    }

    private GraphImpactPlan readImpact(String json) {
        try {
            return objectMapper.readValue(json, GraphImpactPlan.class);
        } catch (Exception e) {
            throw new IllegalStateException("读取影响预览失败", e);
        }
    }

    private Map<String, Object> readMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    private static void requireIdempotencyKey(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("写操作必须提供 Idempotency-Key");
        }
        if (key.length() > 128) {
            throw new IllegalArgumentException("Idempotency-Key 不能超过 128 字符");
        }
    }

    private static int positiveInt(Object value, String field) {
        if (value instanceof Number number && number.intValue() > 0) {
            return number.intValue();
        }
        try {
            int parsed = Integer.parseInt(value(value));
            if (parsed > 0) {
                return parsed;
            }
        } catch (Exception ignored) {
            // fall through
        }
        throw new IllegalArgumentException(field + " 必须是正整数");
    }

    private static List<String> stringList(Object value, String field) {
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException(field + " 必须是字符串数组");
        }
        return list.stream().map(item -> {
            if (item == null) {
                throw new IllegalArgumentException(field + " 不允许 null");
            }
            return item.toString();
        }).toList();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String value(Object value) {
        return value == null ? "" : value.toString();
    }

    private static String uuid() {
        return UUID.randomUUID().toString();
    }
}
