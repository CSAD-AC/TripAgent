package uno.zhuchen.agent.domain.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import uno.zhuchen.workflow.run.model.GraphMutation;
import uno.zhuchen.workflow.run.model.GraphMutationType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Data
@NoArgsConstructor
public class GraphMutationRequest {

    private static final Set<String> CONSTRAINT_FIELDS = Set.of(
            "destination", "days", "budget", "companions", "preferences", "softRequirements");
    private static final Set<String> POSITIVE_FIELDS = Set.of(
            "days", "budget", "companions");
    private static final Set<String> LIST_FIELDS = Set.of(
            "preferences", "softRequirements");
    private static final Set<String> TARGET_REQUIRED = Set.of(
            "LOCK_ENTITY", "UNLOCK_ENTITY", "REMOVE_ENTITY", "REPLACE_ENTITY");

    private String type;
    private String targetEntityId;
    private Map<String, Object> changes;
    private String reason;

    public GraphMutation toMutation() {
        GraphMutationType mutationType = parseType();
        String target = targetEntityId == null ? null : targetEntityId.trim();
        if (TARGET_REQUIRED.contains(mutationType.name())
                && (target == null || target.isBlank())) {
            throw new IllegalArgumentException("该变更必须提供 targetEntityId");
        }
        if (target != null && target.length() > 128) {
            throw new IllegalArgumentException("targetEntityId 不能超过 128 字符");
        }
        String safeReason = reason == null ? null : reason.trim();
        if (safeReason != null && safeReason.length() > 200) {
            throw new IllegalArgumentException("reason 不能超过 200 字符");
        }
        Map<String, Object> safeChanges = validateChanges(mutationType, changes);
        return GraphMutation.builder()
                .type(mutationType)
                .targetEntityId(target == null || target.isBlank() ? null : target)
                .changes(safeChanges)
                .reason(safeReason)
                .build();
    }

    private GraphMutationType parseType() {
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("type 必填");
        }
        try {
            return GraphMutationType.valueOf(type.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("未知变更类型: " + type);
        }
    }

    private Map<String, Object> validateChanges(GraphMutationType mutationType,
                                                Map<String, Object> changes) {
        Map<String, Object> source = changes == null ? Map.of() : changes;
        if (mutationType == GraphMutationType.UPDATE_CONSTRAINT && source.isEmpty()) {
            throw new IllegalArgumentException("UPDATE_CONSTRAINT 必须提供 changes");
        }
        if (mutationType == GraphMutationType.UPDATE_CONSTRAINT) {
            for (String key : source.keySet()) {
                if (!CONSTRAINT_FIELDS.contains(key)) {
                    throw new IllegalArgumentException("不支持的约束字段: " + key);
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            Object value = entry.getValue();
            if (value == null) {
                throw new IllegalArgumentException("changes 不允许 null: " + entry.getKey());
            }
            if (POSITIVE_FIELDS.contains(entry.getKey())) {
                result.put(entry.getKey(), positiveInt(value, entry.getKey()));
            } else if (LIST_FIELDS.contains(entry.getKey())) {
                result.put(entry.getKey(), stringList(value, entry.getKey()));
            } else if ("destination".equals(entry.getKey())) {
                String destination = value.toString().trim();
                if (destination.isBlank() || destination.length() > 64) {
                    throw new IllegalArgumentException("destination 必须是 1..64 字符");
                }
                result.put(entry.getKey(), destination);
            } else if ("factKind".equals(entry.getKey())) {
                String factKind = value.toString().trim();
                if (factKind.isBlank() || factKind.length() > 32) {
                    throw new IllegalArgumentException("factKind 必须是 1..32 字符");
                }
                result.put(entry.getKey(), factKind);
            } else {
                result.put(entry.getKey(), value);
            }
        }
        return result;
    }

    private static int positiveInt(Object value, String field) {
        if (value instanceof Number number && number.intValue() > 0) {
            return number.intValue();
        }
        throw new IllegalArgumentException(field + " 必须是正整数");
    }

    private static List<String> stringList(Object value, String field) {
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException(field + " 必须是字符串数组");
        }
        List<String> result = new ArrayList<>();
        for (Object item : list) {
            if (item == null || item.toString().isBlank() || item.toString().length() > 100) {
                throw new IllegalArgumentException(field + " 包含非法元素");
            }
            result.add(item.toString().trim());
        }
        return result;
    }
}
