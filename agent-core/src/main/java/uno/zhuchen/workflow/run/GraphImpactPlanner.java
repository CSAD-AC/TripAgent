package uno.zhuchen.workflow.run;

import org.springframework.stereotype.Component;
import uno.zhuchen.workflow.run.model.GraphImpactNode;
import uno.zhuchen.workflow.run.model.GraphImpactPlan;
import uno.zhuchen.workflow.run.model.GraphImpactStatus;
import uno.zhuchen.workflow.run.model.GraphMutation;
import uno.zhuchen.workflow.run.model.GraphMutationType;
import uno.zhuchen.workflow.state.Constraints;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class GraphImpactPlanner {

    private static final List<String> NODE_ORDER =
            List.of("manager", "route", "itinerary", "budget", "validation", "report");

    public GraphImpactPlan plan(String baseRunId,
                                Map<String, String> reusableArtifacts,
                                List<GraphMutation> mutations,
                                Constraints baseConstraints) {
        Map<String, Set<String>> dirty = new LinkedHashMap<>();
        Map<String, Set<String>> reasons = new LinkedHashMap<>();
        NODE_ORDER.forEach(node -> {
            dirty.put(node, new LinkedHashSet<>());
            reasons.put(node, new LinkedHashSet<>());
        });

        String finalDestination = baseConstraints == null ? "" : value(baseConstraints.getDestination());
        for (GraphMutation mutation : mutations == null ? List.<GraphMutation>of() : mutations) {
            if (mutation.getChanges() != null && mutation.getChanges().get("destination") != null) {
                finalDestination = value(mutation.getChanges().get("destination"));
            }
        }

        boolean blocked = false;
        Set<String> editedNodes = new LinkedHashSet<>();
        for (GraphMutation mutation : mutations == null ? List.<GraphMutation>of() : mutations) {
            if (mutation.getChanges() == null) {
                mutation.setChanges(new LinkedHashMap<>());
            }
            switch (mutation.getType()) {
                case UPDATE_CONSTRAINT -> applyConstraintMutation(mutation, dirty, reasons);
                case REMOVE_ENTITY -> {
                    mark(dirty, reasons, "manager", "entity_removal");
                    String worker = entityNode(mutation);
                    mark(dirty, reasons, worker, "entity_removal");
                    mark(dirty, reasons, "validation", "input_changed");
                    mark(dirty, reasons, "report", "input_changed");
                    editedNodes.add("manager");
                    editedNodes.add(worker);
                }
                case LOCK_ENTITY, UNLOCK_ENTITY, REPLACE_ENTITY ->
                        applyEntityMutation(mutation, dirty, reasons);
                case REFRESH_FACT -> {
                    for (String node : List.of("route", "itinerary", "budget", "validation", "report")) {
                        mark(dirty, reasons, node, "explicit_refresh");
                    }
                }
            }
            if (mutation.getType() == GraphMutationType.LOCK_ENTITY
                    && mutation.getChanges().get("requiredDestination") != null
                    && !value(mutation.getChanges().get("requiredDestination")).equals(finalDestination)) {
                blocked = true;
                mark(dirty, reasons, "itinerary", "lock_conflict");
            }
        }

        propagate(dirty, reasons);

        Map<String, String> reusable = reusableArtifacts == null ? Map.of() : reusableArtifacts;
        List<GraphImpactNode> nodes = new ArrayList<>();
        for (String node : NODE_ORDER) {
            boolean lockedConflict = reasons.get(node).contains("lock_conflict");
            if (lockedConflict) {
                nodes.add(new GraphImpactNode(node, GraphImpactStatus.BLOCKED,
                        List.copyOf(reasons.get(node)), null, 0));
            } else if (dirty.get(node).contains(node) && !reasons.get(node).isEmpty()) {
                nodes.add(new GraphImpactNode(node, GraphImpactStatus.RERUN,
                        List.copyOf(reasons.get(node)), null, editedNodes.contains(node) ? 0 : 1));
            } else if (reusable.containsKey(node)) {
                nodes.add(new GraphImpactNode(node, GraphImpactStatus.REUSE,
                        List.of("upstream_unchanged"), reusable.get(node), 0));
            } else {
                nodes.add(new GraphImpactNode(node, GraphImpactStatus.RERUN,
                        List.of("artifact_missing"), null, 1));
            }
        }
        return new GraphImpactPlan(baseRunId, nodes, blocked);
    }

    private void applyConstraintMutation(GraphMutation mutation,
                                         Map<String, Set<String>> dirty,
                                         Map<String, Set<String>> reasons) {
        Set<String> keys = mutation.getChanges().keySet();
        mark(dirty, reasons, "manager", "input_changed");
        if (keys.contains("destination") || keys.contains("origin")) {
            mark(dirty, reasons, "route", "input_changed");
        }
        if (keys.contains("destination") || keys.contains("days") || keys.contains("companions")
                || keys.contains("preferences") || keys.contains("softRequirements")) {
            mark(dirty, reasons, "itinerary", "input_changed");
        }
        if (keys.contains("destination") || keys.contains("days") || keys.contains("budget")
                || keys.contains("companions")) {
            mark(dirty, reasons, "budget", "input_changed");
        }
        if (!keys.isEmpty()) {
            mark(dirty, reasons, "validation", "input_changed");
            mark(dirty, reasons, "report", "input_changed");
        }
    }

    private void applyEntityMutation(GraphMutation mutation,
                                     Map<String, Set<String>> dirty,
                                     Map<String, Set<String>> reasons) {
        mark(dirty, reasons, entityNode(mutation), "input_changed");
        mark(dirty, reasons, "validation", "input_changed");
        mark(dirty, reasons, "report", "input_changed");
    }

    private static String entityNode(GraphMutation mutation) {
        return value(mutation.getTargetEntityId()).startsWith("route") ? "route" : "itinerary";
    }

    private void propagate(Map<String, Set<String>> dirty, Map<String, Set<String>> reasons) {
        if (!dirty.get("route").isEmpty()) {
            mark(dirty, reasons, "budget", "upstream_rerun");
        }
        if (!dirty.get("itinerary").isEmpty()) {
            mark(dirty, reasons, "budget", "upstream_rerun");
        }
        if (!dirty.get("budget").isEmpty()) {
            mark(dirty, reasons, "validation", "upstream_rerun");
        }
        if (!dirty.get("validation").isEmpty()) {
            mark(dirty, reasons, "report", "upstream_rerun");
        }
    }

    private static void mark(Map<String, Set<String>> dirty,
                             Map<String, Set<String>> reasons,
                             String node,
                             String reason) {
        dirty.get(node).add(node);
        reasons.get(node).add(reason);
    }

    private static String value(Object value) {
        return value == null ? "" : value.toString();
    }
}
