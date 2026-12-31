package uno.zhuchen.workflow.run;

import uno.zhuchen.workflow.run.model.ArtifactType;
import uno.zhuchen.workflow.run.model.GraphNodeContract;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public final class NodeCatalog {

    private static final Map<String, GraphNodeContract> CONTRACTS = new LinkedHashMap<>();

    static {
        register(new GraphNodeContract(
                "manager", "ManagerAgent", "1",
                Set.of("raw_request", "context_snapshot", "validation_feedback"),
                Set.of(), Set.of(ArtifactType.CONSTRAINTS), true, "MODEL_COST"));
        register(new GraphNodeContract(
                "route", "RouteAgent", "1",
                Set.of("constraints.routeProjection", "context_snapshot"),
                Set.of(ArtifactType.CONSTRAINTS), Set.of(ArtifactType.ROUTE), true, "MODEL_COST"));
        register(new GraphNodeContract(
                "itinerary", "ItineraryAgent", "1",
                Set.of("constraints.preferenceProjection", "context_snapshot"),
                Set.of(ArtifactType.CONSTRAINTS), Set.of(ArtifactType.ITINERARY), true, "MODEL_COST"));
        register(new GraphNodeContract(
                "budget", "BudgetAgent", "1",
                Set.of("constraints.budgetProjection", "route", "itinerary", "context_snapshot"),
                Set.of(ArtifactType.CONSTRAINTS, ArtifactType.ROUTE, ArtifactType.ITINERARY),
                Set.of(ArtifactType.BUDGET), true, "MODEL_COST"));
        register(new GraphNodeContract(
                "validation", "ValidationAgent", "1",
                Set.of("constraints", "route", "itinerary", "budget", "context_snapshot"),
                Set.of(ArtifactType.CONSTRAINTS, ArtifactType.ROUTE,
                        ArtifactType.ITINERARY, ArtifactType.BUDGET),
                Set.of(ArtifactType.VALIDATION), true, "MODEL_COST"));
        register(new GraphNodeContract(
                "report", "ReportAgent", "1",
                Set.of("constraints", "route", "itinerary", "budget", "validation", "context_snapshot"),
                Set.of(ArtifactType.CONSTRAINTS, ArtifactType.ROUTE, ArtifactType.ITINERARY,
                        ArtifactType.BUDGET, ArtifactType.VALIDATION),
                Set.of(ArtifactType.REPORT), true, "MODEL_COST"));
    }

    private NodeCatalog() {
    }

    private static void register(GraphNodeContract contract) {
        CONTRACTS.put(contract.nodeId(), contract);
    }

    public static GraphNodeContract descriptor(String nodeId) {
        GraphNodeContract contract = CONTRACTS.get(nodeId);
        if (contract == null) {
            throw new IllegalArgumentException("未知 Graph 节点: " + nodeId);
        }
        return contract;
    }

    public static Map<String, GraphNodeContract> all() {
        return Map.copyOf(CONTRACTS);
    }

    public static Map<String, Set<String>> dependencies() {
        Map<String, Set<String>> dependencies = new LinkedHashMap<>();
        dependencies.put("manager", Set.of());
        dependencies.put("route", Set.of());
        dependencies.put("itinerary", Set.of());
        dependencies.put("budget", new LinkedHashSet<>(Set.of("route", "itinerary")));
        dependencies.put("validation", Set.of("budget"));
        dependencies.put("report", Set.of("validation"));
        return dependencies;
    }

    public static String nodeIdForAgent(String agentName) {
        return CONTRACTS.values().stream()
                .filter(contract -> contract.agentName().equals(agentName))
                .map(GraphNodeContract::nodeId)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知 Agent: " + agentName));
    }

    static String nodeIdForReuseKey(String key) {
        // Older runs persisted agent names instead of node IDs.
        return CONTRACTS.containsKey(key) ? key : nodeIdForAgent(key);
    }
}
