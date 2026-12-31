package uno.zhuchen.workflow.run;

import org.junit.jupiter.api.Test;
import uno.zhuchen.workflow.run.model.GraphImpactNode;
import uno.zhuchen.workflow.run.model.GraphImpactPlan;
import uno.zhuchen.workflow.run.model.GraphImpactStatus;
import uno.zhuchen.workflow.run.model.GraphMutation;
import uno.zhuchen.workflow.run.model.GraphMutationType;
import uno.zhuchen.workflow.state.Constraints;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphImpactPlannerTest {

    private final GraphImpactPlanner planner = new GraphImpactPlanner();
    private final Map<String, String> reusable = Map.of(
            "manager", "a-manager",
            "route", "a-route",
            "itinerary", "a-itinerary",
            "budget", "a-budget",
            "validation", "a-validation",
            "report", "a-report"
    );

    @Test
    void budgetChangeReusesRouteButRecomputesBudgetAndDownstream() {
        GraphImpactPlan plan = planner.plan(
                "run-1",
                reusable,
                List.of(mutation(GraphMutationType.UPDATE_CONSTRAINT,
                        Map.of("budget", 4000))),
                constraints("北京"));

        assertEquals(GraphImpactStatus.REUSE, node(plan, "route").status());
        assertEquals(GraphImpactStatus.REUSE, node(plan, "itinerary").status());
        assertEquals(GraphImpactStatus.RERUN, node(plan, "budget").status());
        assertEquals(GraphImpactStatus.RERUN, node(plan, "validation").status());
        assertEquals(GraphImpactStatus.RERUN, node(plan, "report").status());
        assertEquals(GraphImpactStatus.RERUN, node(plan, "manager").status());
    }

    @Test
    void destinationChangeInvalidatesManagerRouteAndAllDownstream() {
        GraphImpactPlan plan = planner.plan(
                "run-1",
                reusable,
                List.of(mutation(GraphMutationType.UPDATE_CONSTRAINT,
                        Map.of("destination", "上海"))),
                constraints("北京"));

        for (String node : List.of("manager", "route", "itinerary", "budget", "validation", "report")) {
            assertEquals(GraphImpactStatus.RERUN, node(plan, node).status(), node);
        }
    }

    @Test
    void preferenceChangeOnlyReusesRoute() {
        GraphImpactPlan plan = planner.plan(
                "run-1",
                reusable,
                List.of(mutation(GraphMutationType.UPDATE_CONSTRAINT,
                        Map.of("preferences", List.of("文化")))),
                constraints("北京"));

        assertEquals(GraphImpactStatus.RERUN, node(plan, "manager").status());
        assertEquals(GraphImpactStatus.REUSE, node(plan, "route").status());
        assertEquals(GraphImpactStatus.RERUN, node(plan, "itinerary").status());
        assertEquals(GraphImpactStatus.RERUN, node(plan, "budget").status());
    }

    @Test
    void lockedEntityWithDifferentRequiredDestinationBlocksPlan() {
        GraphMutation lock = mutation(GraphMutationType.LOCK_ENTITY,
                Map.of("requiredDestination", "北京", "destination", "上海"));
        lock.setTargetEntityId("activity-123");

        GraphImpactPlan plan = planner.plan(
                "run-1", reusable, List.of(lock), constraints("北京"));

        assertTrue(plan.blocked());
        assertEquals(GraphImpactStatus.BLOCKED, node(plan, "itinerary").status());
        assertTrue(node(plan, "itinerary").reasons().contains("lock_conflict"));
    }

    @Test
    void factRefreshRecomputesFactDependentNodesButNotManager() {
        GraphImpactPlan plan = planner.plan(
                "run-1",
                reusable,
                List.of(mutation(GraphMutationType.REFRESH_FACT, Map.of("factKind", "weather"))),
                constraints("北京"));

        assertEquals(GraphImpactStatus.REUSE, node(plan, "manager").status());
        assertEquals(GraphImpactStatus.RERUN, node(plan, "route").status());
        assertEquals(GraphImpactStatus.RERUN, node(plan, "itinerary").status());
        assertEquals(GraphImpactStatus.RERUN, node(plan, "budget").status());
        assertEquals(GraphImpactStatus.RERUN, node(plan, "validation").status());
        assertEquals(GraphImpactStatus.RERUN, node(plan, "report").status());
    }

    private static GraphMutation mutation(GraphMutationType type, Map<String, Object> changes) {
        return GraphMutation.builder().type(type).changes(new LinkedHashMap<>(changes)).build();
    }

    private static Constraints constraints(String destination) {
        Constraints constraints = new Constraints();
        constraints.setDestination(destination);
        constraints.setDays(3);
        constraints.setBudget(5000);
        constraints.setCompanions(2);
        return constraints;
    }

    private static GraphImpactNode node(GraphImpactPlan plan, String nodeId) {
        return plan.nodes().stream()
                .filter(node -> node.nodeId().equals(nodeId))
                .findFirst()
                .orElseThrow();
    }
}
