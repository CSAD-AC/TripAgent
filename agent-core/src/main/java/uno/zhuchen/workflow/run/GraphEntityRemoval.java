package uno.zhuchen.workflow.run;

import uno.zhuchen.agent.common.exception.ConflictException;
import uno.zhuchen.workflow.run.model.GraphMutation;
import uno.zhuchen.workflow.run.model.GraphMutationType;
import uno.zhuchen.workflow.state.DayPlan;
import uno.zhuchen.workflow.state.NextNode;
import uno.zhuchen.workflow.state.RouteResult;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

final class GraphEntityRemoval {

    private GraphEntityRemoval() {
    }

    static Map<String, Set<String>> targetsByNode(List<GraphMutation> mutations) {
        Map<String, Set<String>> targets = new LinkedHashMap<>();
        for (GraphMutation mutation : mutations) {
            if (mutation.getType() != GraphMutationType.REMOVE_ENTITY) {
                continue;
            }
            String target = mutation.getTargetEntityId();
            if (target == null || !(target.startsWith("route-")
                    || target.startsWith("day-") || target.startsWith("activity-"))) {
                throw new ConflictException("无法移除不存在的行程实体: " + target);
            }
            String node = target.startsWith("route-") ? "route" : "itinerary";
            targets.computeIfAbsent(node, key -> new LinkedHashSet<>()).add(target);
        }
        return targets;
    }

    static Map<String, Object> apply(String nodeId, Map<String, Object> base, Set<String> targets) {
        Set<String> remaining = new LinkedHashSet<>(targets);
        Map<String, Object> output;
        if ("route".equals(nodeId)) {
            output = removeSegments(base, targets, remaining);
        } else {
            output = removeItineraryEntities(base, targets, remaining);
        }
        if (!remaining.isEmpty()) {
            throw new ConflictException("基准方案中找不到待移除的实体: " + String.join("、", remaining));
        }
        return output;
    }

    private static Map<String, Object> removeSegments(Map<String, Object> base, Set<String> targets,
                                                       Set<String> remaining) {
        List<RouteResult.RouteSegment> kept = new ArrayList<>();
        if (base.get(TripPlanningStateKeys.WORKER_ROUTE) instanceof RouteResult route
                && route.getSegments() != null) {
            int position = 0;
            for (RouteResult.RouteSegment segment : route.getSegments()) {
                String id = PlanEntityIdentityService.projectedRouteId(segment, ++position);
                if (!matches(id, targets, remaining)) {
                    segment.setRouteSegmentId(id);
                    kept.add(segment);
                }
            }
        }
        RouteResult route = new RouteResult(kept, sum(kept, RouteResult.RouteSegment::getCost),
                sum(kept, RouteResult.RouteSegment::getDurationMin), null);
        return Map.of(TripPlanningStateKeys.WORKER_ROUTE, route,
                TripPlanningStateKeys.CONTROL_NEXT_NODE, NextNode.ITINERARY.key(),
                TripPlanningStateKeys.OUTPUT_STATUS, "route_done");
    }

    private static Map<String, Object> removeItineraryEntities(
            Map<String, Object> base, Set<String> targets, Set<String> remaining) {
        List<DayPlan> keptDays = new ArrayList<>();
        if (base.get(TripPlanningStateKeys.WORKER_ITINERARY) instanceof List<?> days) {
            for (Object value : days) {
                DayPlan day = (DayPlan) value;
                String dayId = PlanEntityIdentityService.projectedDayId(day);
                boolean removeDay = matches(dayId, targets, remaining);
                List<DayPlan.PoiActivity> keptActivities = new ArrayList<>();
                int position = 0;
                if (day.getPois() != null) {
                    for (DayPlan.PoiActivity activity : day.getPois()) {
                        String id = PlanEntityIdentityService.projectedActivityId(day, activity, ++position);
                        if (!matches(id, targets, remaining)) {
                            activity.setActivityId(id);
                            keptActivities.add(activity);
                        }
                    }
                }
                if (!removeDay) {
                    day.setDayId(dayId);
                    day.setPois(keptActivities);
                    keptDays.add(day);
                }
            }
        }
        return Map.of(TripPlanningStateKeys.WORKER_ITINERARY, keptDays,
                TripPlanningStateKeys.CONTROL_NEXT_NODE, NextNode.BUDGET.key(),
                TripPlanningStateKeys.OUTPUT_STATUS, "itinerary_done");
    }

    private static boolean matches(String id, Set<String> targets, Set<String> remaining) {
        if (!targets.contains(id)) {
            return false;
        }
        if (!remaining.remove(id)) {
            throw new ConflictException("基准方案包含重复实体 ID: " + id);
        }
        return true;
    }

    private static Integer sum(List<RouteResult.RouteSegment> segments,
                               Function<RouteResult.RouteSegment, Integer> field) {
        int total = 0;
        for (RouteResult.RouteSegment segment : segments) {
            Integer value = field.apply(segment);
            if (value == null) {
                return null;
            }
            total += value;
        }
        return total;
    }
}
