package uno.zhuchen.workflow.run;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;
import uno.zhuchen.workflow.state.Constraints;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class NodeFingerprintService {

    private final ObjectMapper canonicalMapper;

    public NodeFingerprintService() {
        this.canonicalMapper = new ObjectMapper().copy()
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    }

    public String fingerprint(String nodeId, Object projectedInputs, List<String> factVersionIds) {
        String nodeVersion = NodeCatalog.descriptor(nodeId).nodeVersion();
        List<String> facts = factVersionIds == null ? List.of() : new ArrayList<>(factVersionIds);
        facts.sort(Comparator.naturalOrder());

        Map<String, Object> material = new LinkedHashMap<>();
        material.put("nodeId", nodeId);
        material.put("nodeVersion", nodeVersion);
        material.put("input", projectedInputs);
        material.put("factVersionIds", facts);
        material.put("replayPolicyVersion", "v1");
        return sha256(canonicalJson(material));
    }

    public Map<String, Object> projectInputs(String nodeId, Map<String, Object> inputs) {
        Map<String, Object> projected = new LinkedHashMap<>();
        Object contextSnapshot = inputs.get("context_snapshot");
        if (contextSnapshot != null) {
            projected.put("context_snapshot", contextSnapshot);
        }
        Constraints constraints = asConstraints(inputs.get(TripPlanningStateKeys.CONSTRAINTS));

        switch (nodeId) {
            case "manager" -> projectManager(projected, inputs);
            case "route" -> {
                projected.put("destination", value(constraints == null ? null : constraints.getDestination()));
                Object raw = inputs.get(TripPlanningStateKeys.INPUT_RAW_REQUEST);
                if (raw != null) {
                    projected.put("raw_request", raw.toString());
                }
            }
            case "itinerary" -> projectItinerary(projected, constraints);
            case "budget" -> projectBudget(projected, constraints, inputs);
            case "validation", "report" -> {
                projectConstraints(projected, constraints, true);
                putUpstream(projected, inputs);
            }
            default -> throw new IllegalArgumentException("未知 Graph 节点: " + nodeId);
        }
        if (inputs.get(TripPlanningStateKeys.INPUT_ENTITY_REMOVAL_OUTPUTS) instanceof Map<?, ?> edits
                && edits.containsKey(nodeId)) {
            projected.put(TripPlanningStateKeys.INPUT_ENTITY_REMOVAL_OUTPUTS, edits.get(nodeId));
        }
        return projected;
    }

    @SuppressWarnings("unchecked")
    public String fingerprintForState(String nodeId, Map<String, Object> inputs, List<String> factVersionIds) {
        return fingerprint(nodeId, projectInputs(nodeId, inputs), factVersionIds);
    }

    public String contentHash(Object value) {
        return sha256(canonicalJson(value));
    }

    private void projectManager(Map<String, Object> projected, Map<String, Object> inputs) {
        projected.put("raw_request", value(inputs.get(TripPlanningStateKeys.INPUT_RAW_REQUEST)));
        projected.put("memory", value(inputs.get(TripPlanningStateKeys.INPUT_USER_MEMORY)));
        int iteration = inputs.get(TripPlanningStateKeys.CONTROL_ITERATION_COUNT) instanceof Number n
                ? n.intValue() : 0;
        projected.put("iteration", iteration);
        if (iteration > 0) {
            projected.put("validation", inputs.get(TripPlanningStateKeys.VALIDATION_REPORT));
            projected.put("warnings", inputs.get(TripPlanningStateKeys.CONTROL_WARNINGS));
        }
    }

    private void projectItinerary(Map<String, Object> projected, Constraints constraints) {
        if (constraints == null) {
            projected.put("constraints", Map.of());
            return;
        }
        Map<String, Object> preferenceProjection = new LinkedHashMap<>();
        preferenceProjection.put("destination", value(constraints.getDestination()));
        preferenceProjection.put("days", constraints.getDays());
        preferenceProjection.put("companions", constraints.getCompanions());
        preferenceProjection.put("preferences", sorted(constraints.getPreferences()));
        preferenceProjection.put("softRequirements", sorted(constraints.getSoftRequirements()));
        projected.put("constraints", preferenceProjection);
    }

    private void projectBudget(Map<String, Object> projected, Constraints constraints, Map<String, Object> inputs) {
        if (constraints != null) {
            Map<String, Object> budgetProjection = new LinkedHashMap<>();
            budgetProjection.put("destination", value(constraints.getDestination()));
            budgetProjection.put("days", constraints.getDays());
            budgetProjection.put("budget", constraints.getBudget());
            budgetProjection.put("companions", constraints.getCompanions());
            projected.put("constraints", budgetProjection);
        }
        putUpstream(projected, inputs);
    }

    private void projectConstraints(Map<String, Object> projected, Constraints constraints, boolean includeAll) {
        if (constraints == null) {
            projected.put("constraints", Map.of());
            return;
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("destination", value(constraints.getDestination()));
        value.put("days", constraints.getDays());
        value.put("companions", constraints.getCompanions());
        value.put("budget", constraints.getBudget());
        value.put("preferences", sorted(constraints.getPreferences()));
        value.put("softRequirements", sorted(constraints.getSoftRequirements()));
        projected.put("constraints", value);
    }

    private void putUpstream(Map<String, Object> projected, Map<String, Object> inputs) {
        copyIfPresent(projected, inputs, "route", TripPlanningStateKeys.WORKER_ROUTE);
        copyIfPresent(projected, inputs, "itinerary", TripPlanningStateKeys.WORKER_ITINERARY);
        copyIfPresent(projected, inputs, "budget", TripPlanningStateKeys.WORKER_BUDGET);
        copyIfPresent(projected, inputs, "validation", TripPlanningStateKeys.VALIDATION_REPORT);
    }

    private static void copyIfPresent(Map<String, Object> target, Map<String, Object> source,
                                      String targetKey, String sourceKey) {
        Object value = source.get(sourceKey);
        if (value != null) {
            target.put(targetKey, value);
        }
    }

    private static Constraints asConstraints(Object value) {
        return value instanceof Constraints constraints ? constraints : null;
    }

    private static List<String> sorted(List<String> values) {
        if (values == null) {
            return List.of();
        }
        List<String> result = new ArrayList<>(values);
        result.sort(Comparator.naturalOrder());
        return result;
    }

    private static String value(Object value) {
        return value == null ? "" : value.toString();
    }

    private String canonicalJson(Object value) {
        try {
            JsonNode sorted = sortJson(canonicalMapper.valueToTree(value));
            return canonicalMapper.writeValueAsString(sorted);
        } catch (Exception e) {
            throw new IllegalStateException("规范化节点输入失败", e);
        }
    }

    private void sortNode(JsonNode node) {
        if (node instanceof ObjectNode object) {
            List<String> names = new ArrayList<>();
            object.fieldNames().forEachRemaining(names::add);
            names.sort(Comparator.naturalOrder());
            List<Map.Entry<String, JsonNode>> fields = new ArrayList<>();
            for (String name : names) {
                fields.add(Map.entry(name, object.get(name)));
            }
            object.removeAll();
            for (Map.Entry<String, JsonNode> field : fields) {
                sortNode(field.getValue());
                object.set(field.getKey(), field.getValue());
            }
        } else if (node instanceof ArrayNode array) {
            array.forEach(this::sortNode);
        }
    }

    private JsonNode sortJson(JsonNode node) {
        sortNode(node);
        return node;
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
