package uno.zhuchen.workflow.projection;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import uno.zhuchen.workflow.run.GraphArtifactCodec;
import uno.zhuchen.workflow.run.PlanEntityIdentityService;
import uno.zhuchen.workflow.run.entity.GraphArtifactEntity;
import uno.zhuchen.workflow.run.entity.PlanVersionEntity;
import uno.zhuchen.workflow.state.BudgetPlan;
import uno.zhuchen.workflow.state.Constraints;
import uno.zhuchen.workflow.state.DayPlan;
import uno.zhuchen.workflow.state.RouteResult;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;
import uno.zhuchen.workflow.state.ValidationReport;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic user-facing projection of a PlanVersion. No model or network
 * call is allowed here.
 */
@Component
public class TripGraphProjector {

    private final GraphArtifactCodec artifactCodec;
    private final ObjectMapper objectMapper;

    public TripGraphProjector(GraphArtifactCodec artifactCodec, ObjectMapper objectMapper) {
        this.artifactCodec = artifactCodec;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> project(PlanVersionEntity version,
                                       List<GraphArtifactEntity> providedArtifacts) {
        Map<String, GraphArtifactEntity> byNode = latestArtifacts(providedArtifacts);
        Constraints constraints = decodedManager(byNode.get("manager"));
        RouteResult route = decodedRoute(byNode.get("route"));
        List<DayPlan> itinerary = decodedItinerary(byNode.get("itinerary"));
        BudgetPlan budget = decodedBudget(byNode.get("budget"));
        ValidationReport validation = decodedValidation(byNode.get("validation"));

        List<Map<String, Object>> conflicts = new ArrayList<>();
        List<Map<String, Object>> days = projectDays(itinerary, constraints, conflicts);
        List<Map<String, Object>> legs = projectLegs(route);
        List<Map<String, Object>> constraintsList = projectConstraints(constraints);
        List<Map<String, Object>> evidence = projectEvidence(byNode);
        projectValidation(validation, conflicts);
        projectBudget(budget, conflicts);
        projectRouteCoverage(byNode, route, legs, conflicts);
        projectEvidenceWarnings(validation, conflicts);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("planVersionId", version == null ? null : version.getId());
        result.put("planId", version == null ? null : version.getPlanId());
        result.put("versionNo", version == null ? null : version.getVersionNo());
        result.put("status", version == null ? null : version.getStatus());
        result.put("constraints", constraintsList);
        result.put("days", days);
        result.put("legs", legs);
        result.put("budget", budgetMap(budget));
        result.put("validation", validationMap(validation));
        result.put("evidence", evidence);
        result.put("conflicts", conflicts);
        result.put("summary", summary(days, legs, budget, validation, conflicts));
        return result;
    }

    private Map<String, GraphArtifactEntity> latestArtifacts(List<GraphArtifactEntity> artifacts) {
        Map<String, GraphArtifactEntity> result = new LinkedHashMap<>();
        if (artifacts == null) {
            return result;
        }
        artifacts.stream()
                .filter(artifact -> artifact != null && artifact.getNodeId() != null)
                .sorted(Comparator.comparing(GraphArtifactEntity::getCreatedAt,
                        Comparator.nullsFirst(Comparator.naturalOrder())))
                .forEach(artifact -> result.put(artifact.getNodeId(), artifact));
        return result;
    }

    private Constraints decodedManager(GraphArtifactEntity artifact) {
        Map<String, Object> decoded = decode(artifact);
        Object value = decoded.get(TripPlanningStateKeys.CONSTRAINTS);
        return value instanceof Constraints constraints ? constraints : null;
    }

    private RouteResult decodedRoute(GraphArtifactEntity artifact) {
        Map<String, Object> decoded = decode(artifact);
        Object value = decoded.get(TripPlanningStateKeys.WORKER_ROUTE);
        return value instanceof RouteResult route ? route : null;
    }

    @SuppressWarnings("unchecked")
    private List<DayPlan> decodedItinerary(GraphArtifactEntity artifact) {
        Map<String, Object> decoded = decode(artifact);
        Object value = decoded.get(TripPlanningStateKeys.WORKER_ITINERARY);
        if (value instanceof List<?> list) {
            return (List<DayPlan>) list;
        }
        return List.of();
    }

    private BudgetPlan decodedBudget(GraphArtifactEntity artifact) {
        Map<String, Object> decoded = decode(artifact);
        Object value = decoded.get(TripPlanningStateKeys.WORKER_BUDGET);
        return value instanceof BudgetPlan budget ? budget : null;
    }

    private ValidationReport decodedValidation(GraphArtifactEntity artifact) {
        Map<String, Object> decoded = decode(artifact);
        Object value = decoded.get(TripPlanningStateKeys.VALIDATION_REPORT);
        return value instanceof ValidationReport report ? report : null;
    }

    private Map<String, Object> decode(GraphArtifactEntity artifact) {
        if (artifact == null || artifact.getPayloadJson() == null) {
            return Map.of();
        }
        return artifactCodec.decode(artifact.getNodeId(), artifact.getPayloadJson());
    }

    private List<Map<String, Object>> projectDays(List<DayPlan> itinerary,
                                                  Constraints constraints,
                                                  List<Map<String, Object>> conflicts) {
        List<DayPlan> sorted = new ArrayList<>(itinerary == null ? List.of() : itinerary);
        sorted.sort(Comparator.comparing(day -> day.getDayIndex() == null ? 0 : day.getDayIndex()));
        if (constraints != null && constraints.getDays() != null && sorted.size() != constraints.getDays()) {
            conflicts.add(conflict("day_count_mismatch", "error", "itinerary",
                    "行程天数与用户约束不一致"));
        }

        Set<Integer> seen = new HashSet<>();
        List<Map<String, Object>> result = new ArrayList<>();
        for (DayPlan day : sorted) {
            int dayIndex = day.getDayIndex() == null ? 0 : day.getDayIndex();
            if (dayIndex <= 0 || !seen.add(dayIndex)) {
                conflicts.add(conflict("invalid_day_index", "error",
                        PlanEntityIdentityService.projectedDayId(day),
                        "存在缺失或重复的日期序号"));
            }
            Map<String, Object> dayMap = new LinkedHashMap<>();
            dayMap.put("dayId", PlanEntityIdentityService.projectedDayId(day));
            dayMap.put("dayIndex", dayIndex);
            dayMap.put("date", day.getDate());
            dayMap.put("weather", day.getWeather());
            dayMap.put("dining", day.getDining());
            dayMap.put("accommodation", day.getAccommodation());
            dayMap.put("activities", projectActivities(day));
            result.add(dayMap);
        }
        return result;
    }

    private List<Map<String, Object>> projectActivities(DayPlan day) {
        List<Map<String, Object>> activities = new ArrayList<>();
        int index = 0;
        for (DayPlan.PoiActivity activity : day.getPois() == null
                ? List.<DayPlan.PoiActivity>of() : day.getPois()) {
            index++;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("activityId", PlanEntityIdentityService.projectedActivityId(day, activity, index));
            item.put("name", activity.getName());
            item.put("type", activity.getType());
            item.put("durationMin", activity.getDurationMin());
            item.put("cost", activity.getCost());
            item.put("note", activity.getNote());
            boolean locked = Boolean.TRUE.equals(activity.getLocked());
            String origin = activity.getOrigin() == null ? "model" : activity.getOrigin();
            item.put("locked", locked);
            item.put("origin", origin);
            item.put("estimated", "model".equals(origin));
            List<String> tags = new ArrayList<>();
            if (locked) {
                tags.add("locked");
            }
            if ("model".equals(origin)) {
                tags.add("estimated");
            }
            item.put("tags", tags);
            activities.add(item);
        }
        return activities;
    }

    private List<Map<String, Object>> projectLegs(RouteResult route) {
        List<Map<String, Object>> legs = new ArrayList<>();
        if (route == null || route.getSegments() == null) {
            return legs;
        }
        int index = 0;
        for (RouteResult.RouteSegment segment : route.getSegments()) {
            index++;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("routeSegmentId", PlanEntityIdentityService.projectedRouteId(segment, index));
            item.put("mode", segment.getMode());
            item.put("from", segment.getFrom());
            item.put("to", segment.getTo());
            item.put("cost", segment.getCost());
            item.put("durationMin", segment.getDurationMin());
            item.put("description", segment.getDescription());
            boolean locked = Boolean.TRUE.equals(segment.getLocked());
            String origin = segment.getOrigin() == null ? "model" : segment.getOrigin();
            item.put("locked", locked);
            item.put("origin", origin);
            item.put("estimated", "model".equals(origin));
            item.put("tags", tags(locked, "model".equals(origin)));
            legs.add(item);
        }
        return legs;
    }

    private List<String> tags(boolean locked, boolean estimated) {
        List<String> tags = new ArrayList<>();
        if (locked) {
            tags.add("locked");
        }
        if (estimated) {
            tags.add("estimated");
        }
        return tags;
    }

    private List<Map<String, Object>> projectConstraints(Constraints constraints) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (constraints == null) {
            return result;
        }
        addConstraint(result, "destination", constraints.getDestination());
        addConstraint(result, "days", constraints.getDays());
        addConstraint(result, "budget", constraints.getBudget());
        addConstraint(result, "companions", constraints.getCompanions());
        addConstraint(result, "preferences", constraints.getPreferences());
        addConstraint(result, "softRequirements", constraints.getSoftRequirements());
        return result;
    }

    private static void addConstraint(List<Map<String, Object>> target, String field, Object value) {
        if (value == null) {
            return;
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("field", field);
        item.put("value", value);
        item.put("sourceNode", "manager");
        target.add(item);
    }

    private List<Map<String, Object>> projectEvidence(Map<String, GraphArtifactEntity> byNode) {
        List<Map<String, Object>> evidence = new ArrayList<>();
        byNode.forEach((nodeId, artifact) -> {
            if (artifact.getEvidenceRefsJson() == null || artifact.getEvidenceRefsJson().isBlank()) {
                return;
            }
            try {
                JsonNode root = objectMapper.readTree(artifact.getEvidenceRefsJson());
                if (root != null && root.isArray()) {
                    for (JsonNode ref : root) {
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("nodeId", nodeId);
                        item.put("artifactId", artifact.getId());
                        item.put("ref", ref.isTextual() ? ref.asText() : ref);
                        evidence.add(item);
                    }
                }
            } catch (Exception ignored) {
                // Malformed evidence metadata must not break plan projection.
            }
        });
        return evidence;
    }

    private void projectBudget(BudgetPlan budget, List<Map<String, Object>> conflicts) {
        if (budget != null && Boolean.TRUE.equals(budget.getIsOverBudget())) {
            conflicts.add(conflict("budget_overrun", "error", "budget",
                    "预算超出限制 " + value(budget.getOverageAmount()) + " 元"));
        }
    }

    private void projectValidation(ValidationReport validation, List<Map<String, Object>> conflicts) {
        if (validation == null || validation.getFailures() == null) {
            return;
        }
        for (ValidationReport.Failure failure : validation.getFailures()) {
            conflicts.add(conflict(
                    failure.getDimension() == null ? "validation_failure" : failure.getDimension(),
                    "error",
                    "validation",
                    failure.getReason() == null ? "方案校验未通过" : failure.getReason()));
        }
    }

    private void projectRouteCoverage(Map<String, GraphArtifactEntity> byNode,
                                      RouteResult route,
                                      List<Map<String, Object>> legs,
                                      List<Map<String, Object>> conflicts) {
        if (byNode.containsKey("route") && (route == null || legs.isEmpty())) {
            conflicts.add(conflict("route_missing", "warning", "route",
                    "路线节点没有可执行的交通段"));
        }
    }

    private void projectEvidenceWarnings(ValidationReport validation,
                                         List<Map<String, Object>> conflicts) {
        if (validation == null || validation.getWarnings() == null) {
            return;
        }
        for (String warning : validation.getWarnings()) {
            if (warning == null) {
                continue;
            }
            if (warning.startsWith("evidence:stale:")) {
                conflicts.add(conflict("evidence_stale", "warning",
                        "evidence", "事实已过期: " + warning.substring("evidence:stale:".length())));
            } else if (warning.startsWith("evidence:conflict:")) {
                conflicts.add(conflict("evidence_conflict", "warning",
                        "evidence", "事实来源冲突: " + warning.substring("evidence:conflict:".length())));
            } else if (warning.startsWith("evidence:unverified:")) {
                conflicts.add(conflict("evidence_unverified", "info",
                        "evidence", "事实尚未验证: " + warning.substring("evidence:unverified:".length())));
            }
        }
    }

    private Map<String, Object> budgetMap(BudgetPlan budget) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (budget == null) {
            return result;
        }
        result.put("breakdown", budget.getBreakdown());
        result.put("totalCost", budget.getTotalCost());
        result.put("budget", budget.getBudget());
        result.put("isOverBudget", budget.getIsOverBudget());
        result.put("overageAmount", budget.getOverageAmount());
        return result;
    }

    private Map<String, Object> validationMap(ValidationReport validation) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (validation == null) {
            return result;
        }
        result.put("passed", validation.getPassed());
        result.put("failures", validation.getFailures());
        result.put("warnings", validation.getWarnings());
        return result;
    }

    private Map<String, Object> summary(List<Map<String, Object>> days,
                                        List<Map<String, Object>> legs,
                                        BudgetPlan budget,
                                        ValidationReport validation,
                                        List<Map<String, Object>> conflicts) {
        Map<String, Object> summary = new LinkedHashMap<>();
        int activities = days.stream()
                .mapToInt(day -> ((List<?>) day.get("activities")).size())
                .sum();
        summary.put("dayCount", days.size());
        summary.put("activityCount", activities);
        summary.put("legCount", legs.size());
        summary.put("totalCost", budget == null ? null : budget.getTotalCost());
        summary.put("validationPassed", validation == null ? null : validation.getPassed());
        summary.put("conflictCount", conflicts.size());
        return summary;
    }

    private static Map<String, Object> conflict(String code, String severity,
                                                String entityId, String message) {
        Map<String, Object> conflict = new LinkedHashMap<>();
        conflict.put("code", code);
        conflict.put("severity", severity);
        conflict.put("entityId", entityId);
        conflict.put("message", message);
        return conflict;
    }

    private static String value(Object value) {
        return value == null ? "0" : value.toString();
    }
}
