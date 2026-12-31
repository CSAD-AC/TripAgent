package uno.zhuchen.workflow.evidence;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import uno.zhuchen.workflow.run.NodeFingerprintService;
import uno.zhuchen.workflow.run.entity.FactRecordEntity;
import uno.zhuchen.workflow.run.mapper.FactRecordMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class FactService {

    private static final int MAX_STORED_JSON = 256_000;

    private final FactRecordMapper factRecordMapper;
    private final ObjectMapper objectMapper;
    private final NodeFingerprintService fingerprintService;

    public FactService(FactRecordMapper factRecordMapper,
                       ObjectMapper objectMapper,
                       NodeFingerprintService fingerprintService) {
        this.factRecordMapper = factRecordMapper;
        this.objectMapper = objectMapper;
        this.fingerprintService = fingerprintService;
    }

    @Transactional
    public FactRecordEntity captureToolResult(String userId,
                                              String runId,
                                              String nodeId,
                                              String toolName,
                                              String arguments,
                                              String result) {
        requireUser(userId);
        if (!FactPolicy.shouldCapture(toolName)) {
            throw new IllegalArgumentException("该工具结果不进入事实存储: " + toolName);
        }
        LocalDateTime now = LocalDateTime.now();
        FactKind kind = FactPolicy.kindOfTool(toolName);
        Map<String, Object> argumentMap = parseArguments(arguments);
        Map<String, Object> scope = new LinkedHashMap<>(argumentMap);
        scope.put("_runId", value(runId));
        scope.put("_nodeId", value(nodeId));
        scope.put("_toolName", value(toolName));

        String logicalKey = buildLogicalKey(kind, toolName, argumentMap);
        FactRecordEntity previous = latest(userId, logicalKey);
        FactRecordEntity fact = new FactRecordEntity();
        fact.setId(UUID.randomUUID().toString());
        fact.setUserId(userId);
        fact.setLogicalKey(logicalKey);
        fact.setVersion(previous == null || previous.getVersion() == null ? 1 : previous.getVersion() + 1);
        fact.setFactKind(kind.value());
        fact.setScopeJson(json(scope));
        fact.setValueJson(storedValueJson(result));
        fact.setSourceType(FactPolicy.sourceTypeOfTool(toolName));
        fact.setSourceRef(value(toolName));
        fact.setFetchedAt(now);
        fact.setValidUntil(FactPolicy.validUntil(kind, toolName, now));
        fact.setValidityStatus(FactValidityStatus.FRESH.value());
        fact.setConfidence(FactPolicy.confidenceOfTool(toolName).value());
        fact.setSupersedesFactId(previous == null ? null : previous.getId());
        fact.setCreatedAt(now);
        factRecordMapper.insert(fact);
        return fact;
    }

    @Transactional
    public FactRecordEntity recordManualFact(String userId,
                                             FactKind kind,
                                             String logicalKey,
                                             Map<String, Object> scope,
                                             Object value,
                                             String source,
                                             LocalDateTime validUntil) {
        requireUser(userId);
        if (logicalKey == null || logicalKey.isBlank()) {
            throw new IllegalArgumentException("logicalKey 不能为空");
        }
        LocalDateTime now = LocalDateTime.now();
        FactKind safeKind = kind == null ? FactKind.GENERAL : kind;
        String safeSource = source == null || source.isBlank() ? "manual:user" : source.trim();
        String sourceType = safeSource.contains(":")
                ? safeSource.substring(0, safeSource.indexOf(':')).toLowerCase(Locale.ROOT)
                : "manual";
        String sourceRef = safeSource.contains(":")
                ? safeSource.substring(safeSource.indexOf(':') + 1) : safeSource;
        FactRecordEntity previous = latest(userId, logicalKey.trim());

        FactRecordEntity fact = new FactRecordEntity();
        fact.setId(UUID.randomUUID().toString());
        fact.setUserId(userId);
        fact.setLogicalKey(logicalKey.trim());
        fact.setVersion(previous == null || previous.getVersion() == null ? 1 : previous.getVersion() + 1);
        fact.setFactKind(safeKind.value());
        fact.setScopeJson(json(scope == null ? Map.of() : scope));
        fact.setValueJson(storedValueJson(value));
        fact.setSourceType(sourceType);
        fact.setSourceRef(sourceRef);
        fact.setFetchedAt(now);
        fact.setValidUntil(validUntil);
        fact.setValidityStatus(FactValidityStatus.FRESH.value());
        fact.setConfidence(FactPolicy.confidenceOfSource(sourceType, sourceRef).value());
        fact.setSupersedesFactId(previous == null ? null : previous.getId());
        fact.setCreatedAt(now);
        factRecordMapper.insert(fact);
        return fact;
    }

    public List<FactRecordEntity> listFacts(String userId, String logicalKey, int limit) {
        requireUser(userId);
        int safeLimit = Math.max(1, Math.min(limit, 100));
        QueryWrapper<FactRecordEntity> query = new QueryWrapper<FactRecordEntity>()
                .eq("user_id", userId)
                .orderByDesc("created_at")
                .orderByDesc("version")
                .last("LIMIT " + safeLimit);
        if (logicalKey != null && !logicalKey.isBlank()) {
            query.eq("logical_key", logicalKey.trim());
        }
        List<FactRecordEntity> rows = factRecordMapper.selectList(query);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        LocalDateTime now = LocalDateTime.now();
        return rows.stream()
                .filter(row -> userId.equals(row.getUserId()))
                .filter(row -> logicalKey == null || logicalKey.isBlank()
                        || logicalKey.trim().equals(row.getLogicalKey()))
                .sorted(Comparator.comparing(FactRecordEntity::getVersion,
                                Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(FactRecordEntity::getCreatedAt,
                                Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(safeLimit)
                .peek(row -> row.setValidityStatus(effectiveStatus(row, now)))
                .toList();
    }

    public static String effectiveStatus(FactRecordEntity fact, LocalDateTime now) {
        if (fact == null) {
            return FactValidityStatus.UNAVAILABLE.value();
        }
        if (FactValidityStatus.CONFLICTING.value().equalsIgnoreCase(fact.getValidityStatus())) {
            return FactValidityStatus.CONFLICTING.value();
        }
        if (fact.getValidUntil() != null && now != null && !fact.getValidUntil().isAfter(now)) {
            return FactValidityStatus.STALE.value();
        }
        return FactValidityStatus.FRESH.value();
    }

    private FactRecordEntity latest(String userId, String logicalKey) {
        QueryWrapper<FactRecordEntity> query = new QueryWrapper<FactRecordEntity>()
                .eq("user_id", userId)
                .eq("logical_key", logicalKey)
                .orderByDesc("version")
                .last("LIMIT 1");
        List<FactRecordEntity> rows = factRecordMapper.selectList(query);
        if (rows == null) {
            return null;
        }
        return rows.stream()
                .filter(row -> userId.equals(row.getUserId()))
                .filter(row -> logicalKey.equals(row.getLogicalKey()))
                .max(Comparator.comparing(row -> row.getVersion() == null ? 0 : row.getVersion()))
                .orElse(null);
    }

    private String buildLogicalKey(FactKind kind, String toolName, Map<String, Object> arguments) {
        String argumentHash = fingerprintService.contentHash(arguments).substring(0, 24);
        return kind.value() + ":" + normalizeTool(toolName) + ":" + argumentHash;
    }

    private Map<String, Object> parseArguments(String arguments) {
        if (arguments == null || arguments.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode node = objectMapper.readTree(arguments);
            if (node != null && node.isObject()) {
                return objectMapper.convertValue(node, new TypeReference<LinkedHashMap<String, Object>>() {});
            }
        } catch (Exception ignored) {
            // Raw non-JSON arguments are still represented deterministically.
        }
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("raw", arguments);
        return raw;
    }

    private String storedValueJson(Object value) {
        try {
            JsonNode node = value instanceof String text
                    ? tryReadTree(text) : objectMapper.valueToTree(value);
            if (node == null) {
                node = objectMapper.nullNode();
            }
            String serialized = objectMapper.writeValueAsString(node);
            if (serialized.length() <= MAX_STORED_JSON) {
                return serialized;
            }
            Map<String, Object> truncated = new LinkedHashMap<>();
            truncated.put("truncated", true);
            truncated.put("preview", serialized.substring(0, MAX_STORED_JSON / 2));
            return objectMapper.writeValueAsString(truncated);
        } catch (Exception e) {
            return "{\"truncated\":true,\"preview\":\"[unserializable]\"}";
        }
    }

    private JsonNode tryReadTree(String text) {
        try {
            return objectMapper.readTree(text);
        } catch (Exception ignored) {
            return objectMapper.getNodeFactory().textNode(text);
        }
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? Map.of() : value);
        } catch (Exception e) {
            throw new IllegalStateException("序列化事实失败", e);
        }
    }

    private static void requireUser(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("事实查询必须绑定已认证用户");
        }
    }

    private static String normalizeTool(String toolName) {
        return value(toolName).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
    }

    private static String value(Object value) {
        return value == null ? "" : value.toString();
    }
}
