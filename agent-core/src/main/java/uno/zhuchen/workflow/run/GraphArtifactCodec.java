package uno.zhuchen.workflow.run;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import uno.zhuchen.workflow.state.BudgetPlan;
import uno.zhuchen.workflow.state.Constraints;
import uno.zhuchen.workflow.state.DayPlan;
import uno.zhuchen.workflow.state.RouteResult;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;
import uno.zhuchen.workflow.state.ValidationReport;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class GraphArtifactCodec {

    public static final String ENTITY_REMOVAL_OUTPUTS = "entityRemovalOutputs";

    private static final List<String> STATE_KEYS = List.of(
            TripPlanningStateKeys.INPUT_RAW_REQUEST,
            TripPlanningStateKeys.INPUT_USER_MEMORY,
            TripPlanningStateKeys.INPUT_ENTITY_REMOVAL_OUTPUTS,
            TripPlanningStateKeys.CONSTRAINTS,
            TripPlanningStateKeys.WORKER_ROUTE,
            TripPlanningStateKeys.WORKER_ROUTE_RAW,
            TripPlanningStateKeys.WORKER_ITINERARY,
            TripPlanningStateKeys.WORKER_ITINERARY_RAW,
            TripPlanningStateKeys.WORKER_BUDGET,
            TripPlanningStateKeys.WORKER_BUDGET_RAW,
            TripPlanningStateKeys.VALIDATION_REPORT,
            TripPlanningStateKeys.CONTROL_NEXT_NODE,
            TripPlanningStateKeys.CONTROL_ITERATION_COUNT,
            TripPlanningStateKeys.CONTROL_WARNINGS,
            TripPlanningStateKeys.OUTPUT_FINAL_REPORT,
            TripPlanningStateKeys.OUTPUT_STATUS
    );

    private final ObjectMapper objectMapper;
    private final NodeFingerprintService fingerprintService;
    private final PlanEntityIdentityService identityService;

    public GraphArtifactCodec(ObjectMapper objectMapper,
                              NodeFingerprintService fingerprintService,
                              PlanEntityIdentityService identityService) {
        this.objectMapper = objectMapper.copy()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        this.fingerprintService = fingerprintService;
        this.identityService = identityService;
    }

    public Map<String, Object> extractOutput(String nodeId, OverAllState state) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (String key : STATE_KEYS) {
            state.value(key).ifPresent(value -> values.put(key, value));
        }
        return extractOutput(nodeId, values);
    }

    public Map<String, Object> extractOutput(String nodeId, Map<String, Object> stateValues) {
        Map<String, Object> output = new LinkedHashMap<>();
        switch (nodeId) {
            case "manager" -> copy(stateValues, output,
                    TripPlanningStateKeys.CONSTRAINTS,
                    TripPlanningStateKeys.CONTROL_NEXT_NODE,
                    TripPlanningStateKeys.CONTROL_ITERATION_COUNT,
                    TripPlanningStateKeys.OUTPUT_STATUS);
            case "route" -> copy(stateValues, output,
                    TripPlanningStateKeys.WORKER_ROUTE,
                    TripPlanningStateKeys.WORKER_ROUTE_RAW,
                    TripPlanningStateKeys.CONTROL_NEXT_NODE,
                    TripPlanningStateKeys.OUTPUT_STATUS);
            case "itinerary" -> copy(stateValues, output,
                    TripPlanningStateKeys.WORKER_ITINERARY,
                    TripPlanningStateKeys.WORKER_ITINERARY_RAW,
                    TripPlanningStateKeys.CONTROL_NEXT_NODE,
                    TripPlanningStateKeys.OUTPUT_STATUS);
            case "budget" -> copy(stateValues, output,
                    TripPlanningStateKeys.WORKER_BUDGET,
                    TripPlanningStateKeys.WORKER_BUDGET_RAW,
                    TripPlanningStateKeys.CONTROL_NEXT_NODE,
                    TripPlanningStateKeys.OUTPUT_STATUS);
            case "validation" -> copy(stateValues, output,
                    TripPlanningStateKeys.VALIDATION_REPORT,
                    TripPlanningStateKeys.CONTROL_NEXT_NODE,
                    TripPlanningStateKeys.OUTPUT_STATUS);
            case "report" -> copy(stateValues, output,
                    TripPlanningStateKeys.OUTPUT_FINAL_REPORT,
                    TripPlanningStateKeys.OUTPUT_STATUS);
            default -> throw new IllegalArgumentException("未知 Graph 节点: " + nodeId);
        }
        return output;
    }

    public String encode(String nodeId, Map<String, Object> output) {
        Map<String, Object> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : output.entrySet()) {
            Object value = entry.getValue();
            if (TripPlanningStateKeys.WORKER_ITINERARY.equals(entry.getKey()) && value instanceof List<?> days) {
                @SuppressWarnings("unchecked")
                List<DayPlan> typedDays = (List<DayPlan>) days;
                value = identityService.enrichItinerary(typedDays, List.of());
            } else if (TripPlanningStateKeys.WORKER_ROUTE.equals(entry.getKey())
                    && value instanceof RouteResult route) {
                value = identityService.enrichRoute(route, null);
            }
            normalized.put(entry.getKey(), value);
        }
        try {
            return objectMapper.writeValueAsString(normalized);
        } catch (Exception e) {
            throw new IllegalStateException("序列化节点产物失败", e);
        }
    }

    public Map<String, Object> decode(String nodeId, String payload) {
        try {
            return decodeOutput(objectMapper.readTree(payload));
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("反序列化节点产物失败", e);
        }
    }

    public Map<String, Map<String, Object>> decodeEntityRemovalOutputs(Object snapshots) {
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        if (snapshots instanceof Map<?, ?> nodes) {
            nodes.forEach((nodeId, output) -> result.put(
                    nodeId.toString(), decodeOutput(objectMapper.valueToTree(output))));
        }
        return result;
    }

    private Map<String, Object> decodeOutput(JsonNode root) {
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("节点产物不是 JSON 对象");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        root.fields().forEachRemaining(entry -> {
            JsonNode value = entry.getValue();
            if (value != null && !value.isNull()) {
                result.put(entry.getKey(), decodeValue(entry.getKey(), value));
            }
        });
        return result;
    }

    public String fingerprint(String nodeId, OverAllState state) {
        return fingerprintService.fingerprint(
                nodeId,
                fingerprintProjection(nodeId, state),
                factVersionIds(stateValues(state).get("fact_version_ids"))
        );
    }

    public Map<String, Object> fingerprintProjection(String nodeId, OverAllState state) {
        return fingerprintService.projectInputs(nodeId, stateValues(state));
    }

    public String fingerprintForState(String nodeId, Map<String, Object> values) {
        Map<String, Object> projected = fingerprintService.projectInputs(nodeId, values);
        List<String> factVersionIds = factVersionIds(values.get("fact_version_ids"));
        return fingerprintService.fingerprint(nodeId, projected, factVersionIds);
    }

    public String contentHash(String payload) {
        try {
            return fingerprintService.contentHash(objectMapper.readTree(payload));
        } catch (Exception e) {
            throw new IllegalStateException("计算产物内容哈希失败", e);
        }
    }

    private Object decodeValue(String key, JsonNode value) {
        return switch (key) {
            case TripPlanningStateKeys.CONSTRAINTS ->
                    objectMapper.convertValue(value, Constraints.class);
            case TripPlanningStateKeys.WORKER_ROUTE ->
                    objectMapper.convertValue(value, RouteResult.class);
            case TripPlanningStateKeys.WORKER_ITINERARY ->
                    objectMapper.convertValue(value, new TypeReference<List<DayPlan>>() {});
            case TripPlanningStateKeys.WORKER_BUDGET ->
                    objectMapper.convertValue(value, BudgetPlan.class);
            case TripPlanningStateKeys.VALIDATION_REPORT ->
                    objectMapper.convertValue(value, ValidationReport.class);
            default -> objectMapper.convertValue(value, Object.class);
        };
    }

    private static List<String> factVersionIds(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(Object::toString).toList();
        }
        return List.of();
    }

    public Map<String, Object> stateValues(OverAllState state) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (String key : STATE_KEYS) {
            state.value(key).ifPresent(value -> values.put(key, value));
        }
        return values;
    }

    private static void copy(Map<String, Object> source, Map<String, Object> target, String... keys) {
        for (String key : keys) {
            if (source.containsKey(key) && source.get(key) != null) {
                target.put(key, source.get(key));
            }
        }
    }
}
