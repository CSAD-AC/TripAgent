package uno.zhuchen.workflow.projection;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import uno.zhuchen.workflow.run.GraphArtifactCodec;
import uno.zhuchen.workflow.run.NodeFingerprintService;
import uno.zhuchen.workflow.run.PlanEntityIdentityService;
import uno.zhuchen.workflow.run.entity.GraphArtifactEntity;
import uno.zhuchen.workflow.run.entity.PlanVersionEntity;
import uno.zhuchen.workflow.state.BudgetPlan;
import uno.zhuchen.workflow.state.Constraints;
import uno.zhuchen.workflow.state.DayPlan;
import uno.zhuchen.workflow.state.RouteResult;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;
import uno.zhuchen.workflow.state.ValidationReport;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TripGraphProjectorTest {

    @Test
    void projectsStableIdsConstraintsEvidenceAndDeterministicConflicts() {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        GraphArtifactCodec codec = new GraphArtifactCodec(
                mapper, new NodeFingerprintService(), new PlanEntityIdentityService());
        TripGraphProjector projector = new TripGraphProjector(codec, mapper);

        Constraints constraints = Constraints.builder()
                .destination("北京")
                .days(1)
                .budget(300)
                .companions(2)
                .preferences(List.of("文化"))
                .build();
        RouteResult route = RouteResult.builder()
                .segments(List.of(RouteResult.RouteSegment.builder()
                        .mode("train").from("上海").to("北京")
                        .cost(500).durationMin(300).build()))
                .totalCost(500).totalDurationMin(300).build();
        DayPlan day = DayPlan.builder()
                .dayIndex(1)
                .pois(List.of(DayPlan.PoiActivity.builder()
                        .name("故宫").type("attraction").cost(60).durationMin(180).build()))
                .build();
        BudgetPlan budget = BudgetPlan.builder()
                .breakdown(new LinkedHashMap<>(Map.of("交通", 500, "门票", 60)))
                .totalCost(560).budget(300).isOverBudget(true).overageAmount(260)
                .build();
        ValidationReport validation = ValidationReport.builder()
                .passed(true)
                .warnings(List.of("evidence:stale:price:hotel"))
                .build();

        List<GraphArtifactEntity> artifacts = List.of(
                artifact("manager", codec.encode("manager",
                        Map.of(TripPlanningStateKeys.CONSTRAINTS, constraints))),
                artifact("route", codec.encode("route",
                        Map.of(TripPlanningStateKeys.WORKER_ROUTE, route))),
                artifact("itinerary", codec.encode("itinerary",
                        Map.of(TripPlanningStateKeys.WORKER_ITINERARY, List.of(day)))),
                artifact("budget", codec.encode("budget",
                        Map.of(TripPlanningStateKeys.WORKER_BUDGET, budget))),
                artifact("validation", codec.encode("validation",
                        Map.of(TripPlanningStateKeys.VALIDATION_REPORT, validation)))
        );
        PlanVersionEntity version = new PlanVersionEntity();
        version.setId("pv-1");
        version.setPlanId("plan-1");
        version.setVersionNo(1);
        version.setStatus("completed_with_warnings");

        Map<String, Object> graph = projector.project(version, artifacts);

        assertThat(graph.get("planVersionId")).isEqualTo("pv-1");
        assertThat((List<?>) graph.get("days")).hasSize(1);
        @SuppressWarnings("unchecked")
        Map<String, Object> projectedDay = ((List<Map<String, Object>>) graph.get("days")).get(0);
        @SuppressWarnings("unchecked")
        Map<String, Object> activity =
                ((List<Map<String, Object>>) projectedDay.get("activities")).get(0);
        assertThat(activity.get("activityId").toString()).startsWith("activity-");
        assertThat((List<Object>) activity.get("tags")).contains("estimated");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> conflicts =
                (List<Map<String, Object>>) graph.get("conflicts");
        assertThat(conflicts)
                .map(conflict -> conflict.get("code").toString())
                .contains("budget_overrun", "evidence_stale");
    }

    private static GraphArtifactEntity artifact(String nodeId, String payload) {
        GraphArtifactEntity artifact = new GraphArtifactEntity();
        artifact.setId(nodeId + "-artifact");
        artifact.setNodeId(nodeId);
        artifact.setPayloadJson(payload);
        artifact.setCreatedAt(LocalDateTime.now());
        return artifact;
    }
}
