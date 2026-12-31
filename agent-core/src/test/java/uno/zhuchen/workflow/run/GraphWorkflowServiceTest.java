package uno.zhuchen.workflow.run;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import uno.zhuchen.agent.common.exception.ConflictException;
import uno.zhuchen.agent.common.exception.NotFoundException;
import uno.zhuchen.agent.domain.vo.GraphImpactPreviewVO;
import uno.zhuchen.workflow.run.entity.GraphArtifactEntity;
import uno.zhuchen.workflow.run.entity.GraphImpactPreviewEntity;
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
import uno.zhuchen.workflow.run.model.GraphLaunchContext;
import uno.zhuchen.workflow.run.model.GraphMutation;
import uno.zhuchen.workflow.run.model.GraphMutationType;
import uno.zhuchen.workflow.state.DayPlan;
import uno.zhuchen.workflow.state.RouteResult;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GraphWorkflowServiceTest {

    @Mock private TripPlanMapper tripPlanMapper;
    @Mock private PlanVersionMapper planVersionMapper;
    @Mock private GraphRunMapper graphRunMapper;
    @Mock private GraphImpactPreviewMapper previewMapper;
    @Mock private GraphNodeInvocationMapper invocationMapper;
    @Mock private GraphNodeAttemptMapper attemptMapper;
    @Mock private GraphNodeCallMapper callMapper;
    @Mock private GraphArtifactMapper artifactMapper;
    @Mock private GraphEventMapper eventMapper;
    @Mock private FactRecordMapper factRecordMapper;

    private GraphWorkflowService service;
    private AtomicReference<GraphImpactPreviewEntity> storedPreview;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        GraphArtifactCodec codec = new GraphArtifactCodec(
                objectMapper,
                new NodeFingerprintService(),
                new PlanEntityIdentityService()
        );
        service = new GraphWorkflowService(
                tripPlanMapper,
                planVersionMapper,
                graphRunMapper,
                previewMapper,
                invocationMapper,
                attemptMapper,
                callMapper,
                artifactMapper,
                eventMapper,
                factRecordMapper,
                codec,
                new GraphImpactPlanner(),
                new NodeFingerprintService(),
                objectMapper
        );
        storedPreview = new AtomicReference<>();
    }

    @Test
    void previewRejectsRunOwnedByAnotherUser() {
        GraphRunEntity run = GraphRunEntityBuilder.create("base", "other");
        when(graphRunMapper.selectById("base")).thenReturn(run);

        assertThrows(NotFoundException.class,
                () -> service.preview("u-1", "base", List.of(budgetMutation())));
    }

    @Test
    void previewPersistsBoundTokenAndImpact() {
        GraphRunEntity run = GraphRunEntityBuilder.create("base", "u-1");
        when(graphRunMapper.selectById("base")).thenReturn(run);
        when(previewMapper.insert(any(GraphImpactPreviewEntity.class))).thenAnswer(invocation -> {
            GraphImpactPreviewEntity entity = invocation.getArgument(0);
            storedPreview.set(entity);
            return 1;
        });

        GraphImpactPreviewVO preview = service.preview(
                "u-1", "base", List.of(budgetMutation()));

        assertNotNull(preview.getPreviewToken());
        assertTrue(preview.getNodes().stream()
                .anyMatch(node -> node.getNodeId().equals("budget")
                        && node.getStatus().equals("RERUN")));
        assertEquals("u-1", storedPreview.get().getUserId());
        assertEquals("base", storedPreview.get().getBaseRunId());
        assertEquals(64, storedPreview.get().getBaseFingerprint().length());
    }

    @Test
    void createRerunRejectsExpiredPreview() {
        GraphImpactPreviewEntity preview = preview("u-1", "base");
        preview.setExpiresAt(LocalDateTime.now().minusSeconds(1));
        when(previewMapper.selectById("token")).thenReturn(preview);

        assertThrows(ConflictException.class,
                () -> service.createRerun("u-1", "base", "token", "idem-1"));
    }

    @Test
    void createRerunRejectsPreviewOwnedByAnotherUser() {
        GraphImpactPreviewEntity preview = preview("u-2", "base");
        when(previewMapper.selectById("token")).thenReturn(preview);

        assertThrows(NotFoundException.class,
                () -> service.createRerun("u-1", "base", "token", "idem-1"));
    }

    @Test
    void budgetRerunRestoresReusedRouteAfterPersistingTheChildRun() throws Exception {
        GraphRunEntity base = GraphRunEntityBuilder.create("base", "u-1");
        base.setPlanId("plan-1");
        base.setInputJson("{\"rawRequest\":\"北京3天\"}");
        when(graphRunMapper.selectById("base")).thenReturn(base);
        when(previewMapper.insert(any(GraphImpactPreviewEntity.class))).thenAnswer(invocation -> {
            GraphImpactPreviewEntity entity = invocation.getArgument(0);
            storedPreview.set(entity);
            return 1;
        });
        when(previewMapper.selectById(any())).thenAnswer(invocation -> storedPreview.get());
        when(graphRunMapper.findByIdempotencyKey("u-1", "idem-1")).thenReturn(null);

        TripPlanEntity plan = new TripPlanEntity();
        plan.setId("plan-1");
        plan.setUserId("u-1");
        plan.setCurrentVersionId("v-1");
        plan.setCreatedAt(LocalDateTime.now());
        plan.setUpdatedAt(LocalDateTime.now());
        when(tripPlanMapper.selectById("plan-1")).thenReturn(plan);

        PlanVersionEntity version = new PlanVersionEntity();
        version.setId("v-1");
        version.setPlanId("plan-1");
        version.setUserId("u-1");
        version.setVersionNo(1);
        version.setArtifactRefsJson("{}");
        when(planVersionMapper.selectById("v-1")).thenReturn(version);

        GraphArtifactEntity constraints = artifact("constraints-1", "manager",
                "{\"constraints\":{\"destination\":\"Beijing\",\"budget\":5000}}");
        GraphArtifactEntity route = artifact("route-1", "route",
                "{\"route\":{\"summary\":\"Direct train\"}}");
        when(artifactMapper.selectById("constraints-1")).thenReturn(constraints);
        when(artifactMapper.selectById("route-1")).thenReturn(route);
        when(invocationMapper.selectList(any())).thenAnswer(call -> {
            QueryWrapper<?> query = call.getArgument(0);
            query.getSqlSegment();
            var values = query.getParamNameValuePairs().values();
            if (values.contains("manager")) {
                return List.of(invocationFor(constraints));
            }
            return values.contains("route") ? List.of(invocationFor(route)) : List.of();
        });

        GraphImpactPreviewVO preview = service.preview(
                "u-1", "base", List.of(budgetMutation()));
        GraphLaunchContext context = service.createRerun(
                "u-1", "base", preview.getPreviewToken(), "idem-1");

        assertNotNull(context.getRunId());
        assertEquals("plan-1", context.getPlanId());
        assertEquals("v-1", context.getBasePlanVersionId());
        assertEquals("REVISE", context.getPurpose());
        verify(previewMapper).updateById(any(GraphImpactPreviewEntity.class));
        assertNotNull(storedPreview.get().getConsumedAt());
        assertEquals(context.getRunId(), storedPreview.get().getConsumedByRunId());
        ArgumentCaptor<GraphRunEntity> inserted = ArgumentCaptor.forClass(GraphRunEntity.class);
        verify(graphRunMapper).insert(inserted.capture());
        assertEquals("base", inserted.getValue().getParentRunId());
        assertEquals("REVISE", inserted.getValue().getPurpose());
        when(graphRunMapper.selectById(context.getRunId())).thenReturn(inserted.getValue());

        GraphLaunchContext restored = service.launchContext("u-1", context.getRunId());

        assertEquals(4000, restored.getConstraintsOverride().getBudget());
        var reusedRoute = restored.getReuseBindings().get("RouteAgent");
        assertNotNull(reusedRoute);
        assertEquals("route-1", reusedRoute.artifactId());
        assertEquals("Direct train", ((RouteResult) reusedRoute.output().get("route")).getSummary());
    }

    @Test
    void launchContextRestoresLegacyAgentNameReuseKeys() {
        GraphRunEntity run = GraphRunEntityBuilder.create("child", "u-1");
        run.setReusePlanJson("{\"RouteAgent\":\"route-1\"}");
        when(graphRunMapper.selectById("child")).thenReturn(run);
        when(artifactMapper.selectById("route-1")).thenReturn(artifact(
                "route-1", "route", "{\"route\":{\"summary\":\"Direct train\"}}"));

        GraphLaunchContext launch = service.launchContext("u-1", "child");

        assertEquals("route-1", launch.getReuseBindings().get("RouteAgent").artifactId());
    }

    @Test
    void createRerunReturnsExistingRunForSameIdempotencyKey() {
        GraphRunEntity existing = GraphRunEntityBuilder.create("existing", "u-1");
        existing.setPlanId("plan-1");
        existing.setPurpose("REVISE");
        when(graphRunMapper.findByIdempotencyKey("u-1", "same-key")).thenReturn(existing);

        GraphLaunchContext context =
                service.createRerun("u-1", "base", "token", "same-key");

        assertEquals("existing", context.getRunId());
        assertEquals("plan-1", context.getPlanId());
    }

    @Test
    void removalRestoresEditedArtifactsAndPreservesSurvivingDuplicateIds() {
        GraphRunEntity base = GraphRunEntityBuilder.create("base", "u-1");
        base.setPlanId("plan-1");
        when(graphRunMapper.selectById("base")).thenReturn(base);
        TripPlanEntity plan = new TripPlanEntity();
        plan.setId("plan-1");
        plan.setUserId("u-1");
        plan.setCurrentVersionId("version-1");
        when(tripPlanMapper.selectById("plan-1")).thenReturn(plan);
        PlanVersionEntity version = new PlanVersionEntity();
        version.setId("version-1");
        version.setUserId("u-1");
        version.setPlanId("plan-1");
        version.setCreatedByRunId("base");
        when(planVersionMapper.selectById("version-1")).thenReturn(version);
        when(previewMapper.insert(any(GraphImpactPreviewEntity.class))).thenAnswer(invocation -> {
            storedPreview.set(invocation.getArgument(0));
            return 1;
        });
        when(previewMapper.selectById(any())).thenAnswer(invocation -> storedPreview.get());

        ObjectMapper mapper = new ObjectMapper();
        GraphArtifactCodec codec = new GraphArtifactCodec(
                mapper, new NodeFingerprintService(), new PlanEntityIdentityService());
        RouteResult originalRoute = RouteResult.builder().segments(List.of(
                new RouteResult.RouteSegment("train", "A", "B", 300, 60, "G1"),
                new RouteResult.RouteSegment("train", "A", "B", 100, 40, "G1")))
                .totalCost(400).totalDurationMin(100).summary("两段交通，共 400 元").build();
        List<DayPlan> originalDays = List.of(DayPlan.builder().dayIndex(1).pois(List.of(
                new DayPlan.PoiActivity("公园", "attraction", 30, 20, "上午"),
                new DayPlan.PoiActivity("公园", "attraction", 60, 40, "下午"))).build());
        GraphArtifactEntity route = artifact("route-1", "route", codec.encode(
                "route", Map.of("route", originalRoute, "route_raw", "旧交通")));
        GraphArtifactEntity itinerary = artifact("itinerary-1", "itinerary", codec.encode(
                "itinerary", Map.of("itinerary", originalDays, "itinerary_raw", "旧行程")));
        GraphArtifactEntity manager = artifact("manager-1", "manager",
                """
                {"constraints":{"destination":"北京","days":1,"budget":5000,"companions":2}}
                """);
        Map<String, GraphArtifactEntity> baseArtifacts = Map.of(
                "route", route, "itinerary", itinerary, "manager", manager);
        List<GraphArtifactEntity> artifacts = new java.util.ArrayList<>(baseArtifacts.values());
        when(artifactMapper.selectById(any())).thenAnswer(invocation -> artifacts.stream()
                .filter(item -> item.getId().equals(invocation.getArgument(0)))
                .findFirst().orElse(null));
        AtomicReference<GraphArtifactEntity> editedRouteArtifact = new AtomicReference<>();
        AtomicReference<String> childRunId = new AtomicReference<>();
        when(invocationMapper.selectList(any())).thenAnswer(invocation -> {
            QueryWrapper<?> query = invocation.getArgument(0);
            query.getSqlSegment();
            var values = query.getParamNameValuePairs().values();
            if (childRunId.get() != null && values.contains(childRunId.get()) && values.contains("route")) {
                return List.of(invocationFor(editedRouteArtifact.get()));
            }
            return baseArtifacts.entrySet().stream()
                    .filter(item -> values.contains(item.getKey()))
                    .map(item -> invocationFor(item.getValue())).toList();
        });
        RouteResult sourceRoute = (RouteResult) codec.decode("route", route.getPayloadJson()).get("route");
        @SuppressWarnings("unchecked")
        List<DayPlan> sourceDays = (List<DayPlan>) codec.decode(
                "itinerary", itinerary.getPayloadJson()).get("itinerary");
        GraphMutation removeLeg = removeEntity(sourceRoute.getSegments().get(0).getRouteSegmentId());
        GraphMutation removePoi = removeEntity(sourceDays.get(0).getPois().get(0).getActivityId());

        GraphImpactPreviewVO preview = service.preview(
                "u-1", "base", List.of(removeLeg, removeLeg, removePoi));
        assertEquals(3, preview.getEstimatedCalls());
        GraphLaunchContext created = service.createRerun(
                "u-1", "base", preview.getPreviewToken(), "remove-1");
        ArgumentCaptor<GraphRunEntity> inserted = ArgumentCaptor.forClass(GraphRunEntity.class);
        verify(graphRunMapper).insert(inserted.capture());
        when(graphRunMapper.selectById(created.getRunId())).thenReturn(inserted.getValue());

        GraphLaunchContext restored = service.launchContext("u-1", created.getRunId());
        Map<String, Object> editedRoute = restored.getEntityRemovalOutputs().get("route");
        Map<String, Object> editedItinerary = restored.getEntityRemovalOutputs().get("itinerary");
        assertEquals(false, editedRoute.containsKey("route_raw"));
        assertEquals(false, editedItinerary.containsKey("itinerary_raw"));
        String roundTrippedRoute = codec.encode("route", editedRoute);
        RouteResult survivingRoute = (RouteResult) codec.decode("route", roundTrippedRoute).get("route");
        assertEquals(sourceRoute.getSegments().subList(1, 2), survivingRoute.getSegments());
        assertEquals(100, survivingRoute.getTotalCost());
        assertEquals(40, survivingRoute.getTotalDurationMin());
        @SuppressWarnings("unchecked")
        List<DayPlan> survivingDays = (List<DayPlan>) codec.decode("itinerary",
                codec.encode("itinerary", editedItinerary)).get("itinerary");
        assertEquals(sourceDays.get(0).getDayId(), survivingDays.get(0).getDayId());
        assertEquals(sourceDays.get(0).getPois().subList(1, 2), survivingDays.get(0).getPois());

        childRunId.set(created.getRunId());
        editedRouteArtifact.set(artifact("edited-route", "route", roundTrippedRoute));
        artifacts.add(editedRouteArtifact.get());
        assertThrows(ConflictException.class,
                () -> service.preview("u-1", created.getRunId(), List.of(removeLeg)));
    }

    @Test
    void removalRejectsSyntheticConflictTargetsBeforeIssuingPreview() {
        when(graphRunMapper.selectById("base")).thenReturn(GraphRunEntityBuilder.create("base", "u-1"));
        assertThrows(ConflictException.class,
                () -> service.preview("u-1", "base", List.of(removeEntity("budget"))));
        verify(previewMapper, never()).insert(any(GraphImpactPreviewEntity.class));
    }

    private static GraphMutation removeEntity(String id) {
        return GraphMutation.builder().type(GraphMutationType.REMOVE_ENTITY).targetEntityId(id).build();
    }

    private static GraphMutation budgetMutation() {
        return GraphMutation.builder()
                .type(GraphMutationType.UPDATE_CONSTRAINT)
                .changes(new LinkedHashMap<>(Map.of("budget", 4000)))
                .build();
    }

    private static GraphArtifactEntity artifact(String id, String nodeId, String payload) {
        GraphArtifactEntity artifact = new GraphArtifactEntity();
        artifact.setId(id);
        artifact.setRunId("base");
        artifact.setNodeId(nodeId);
        artifact.setPayloadJson(payload);
        return artifact;
    }

    private static GraphNodeInvocationEntity invocationFor(GraphArtifactEntity artifact) {
        GraphNodeInvocationEntity invocation = new GraphNodeInvocationEntity();
        invocation.setOutputArtifactId(artifact.getId());
        return invocation;
    }

    private static GraphImpactPreviewEntity preview(String userId, String baseRunId) {
        GraphImpactPreviewEntity preview = new GraphImpactPreviewEntity();
        preview.setId("token");
        preview.setUserId(userId);
        preview.setBaseRunId(baseRunId);
        preview.setBaseFingerprint("a".repeat(64));
        preview.setGraphVersion("v1");
        preview.setExpiresAt(LocalDateTime.now().plusMinutes(5));
        preview.setMutationJson("[]");
        preview.setImpactJson("{\"baseRunId\":\"base\",\"nodes\":[],\"blocked\":false}");
        preview.setCreatedAt(LocalDateTime.now());
        return preview;
    }

    private static final class GraphRunEntityBuilder {
        private static GraphRunEntity create(String id, String userId) {
            GraphRunEntity run = new GraphRunEntity();
            run.setId(id);
            run.setUserId(userId);
            run.setConversationId("conv-1");
            run.setPurpose("INITIAL");
            run.setGraphVersion("v1");
            run.setStatus("COMPLETED");
            run.setInputJson("{}");
            run.setCreatedAt(LocalDateTime.now());
            return run;
        }
    }
}
