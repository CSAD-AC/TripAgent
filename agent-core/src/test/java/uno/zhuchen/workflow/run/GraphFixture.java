package uno.zhuchen.workflow.run;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import uno.zhuchen.workflow.evidence.GraphToolContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Strict fixture store used only by the test-scope replay CLI.
 */
public final class GraphFixture {

    private GraphFixture() {
    }

    public static final class Session {

        private final ObjectMapper objectMapper;
        private final NodeFingerprintService fingerprintService;
        private final Map<String, FixtureCall> fixtures = new LinkedHashMap<>();
        private final Set<String> consumed = new LinkedHashSet<>();
        private final List<ConsumedCall> consumedCalls = new ArrayList<>();
        private final Set<String> invokedNodes = new LinkedHashSet<>();
        private final ThreadLocal<InvocationContext> current = new ThreadLocal<>();
        private final Map<String, InvocationContext> activeByNode = new ConcurrentHashMap<>();
        private final Object lock = new Object();

        public Session(Map<String, Object> bundle,
                       ObjectMapper objectMapper,
                       NodeFingerprintService fingerprintService) {
            this.objectMapper = objectMapper;
            this.fingerprintService = fingerprintService;
            Object callsValue = bundle == null ? null : bundle.get("calls");
            if (!(callsValue instanceof List<?> calls)) {
                throw new StrictReplayException("fixture bundle 缺少 calls[]");
            }
            for (Object value : calls) {
                if (!(value instanceof Map<?, ?> map)) {
                    throw new StrictReplayException("fixture call 必须是对象");
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> callMap = (Map<String, Object>) map;
                FixtureCall call = FixtureCall.from(callMap);
                FixtureCall previous = fixtures.putIfAbsent(call.key(), call);
                if (previous != null) {
                    throw new StrictReplayException("fixture 调用键存在歧义: " + call.key());
                }
            }
        }

        public void beginInvocation(String nodeId, String invocationKey) {
            synchronized (lock) {
                invokedNodes.add(nodeId);
            }
            InvocationContext context = new InvocationContext(nodeId, invocationKey, 1);
            current.set(context);
            activeByNode.put(nodeId, context);
        }

        public void endInvocation() {
            InvocationContext context = current.get();
            current.remove();
            if (context != null) {
                activeByNode.remove(context.nodeId, context);
            }
        }

        public InvocationContext currentInvocation() {
            return current.get();
        }

        public FixtureCall consume(String callType, String name, String requestJson, String input) {
            InvocationContext context = current.get();
            if (context == null) {
                GraphToolContext.Context toolContext = GraphToolContext.current();
                if (toolContext != null && toolContext.nodeId() != null) {
                    String nodeId = NodeCatalog.nodeIdForAgent(toolContext.nodeId());
                    context = activeByNode.get(nodeId);
                }
            }
            if (context == null) {
                throw new StrictReplayException("fixture 调用缺少节点上下文: " + callType + ":" + name);
            }
            int callIndex = context.nextCallIndex.getAndIncrement();
            String hash = requestHash(requestJson);
            String key = key(context.nodeId, context.invocationKey, context.attemptNo,
                    callType, callIndex, hash);
            FixtureCall fixture = fixtures.get(key);
            if (fixture == null) {
                throw new StrictReplayException("缺少 fixture: " + key);
            }
            synchronized (lock) {
                if (!consumed.add(key)) {
                    throw new StrictReplayException("fixture 被重复消费: " + key);
                }
                consumedCalls.add(new ConsumedCall(
                        fixture.nodeId(), callType, name, fixture.response(), input));
            }
            return fixture;
        }

        public void assertAllConsumed() {
            synchronized (lock) {
                if (consumed.size() == fixtures.size()) {
                    return;
                }
                List<String> unused = fixtures.keySet().stream()
                        .filter(key -> !consumed.contains(key))
                        .toList();
                throw new StrictReplayException("fixture 未被消费: " + unused);
            }
        }

        public List<ConsumedCall> consumedCalls() {
            synchronized (lock) {
                return List.copyOf(consumedCalls);
            }
        }

        public Set<String> invokedNodes() {
            synchronized (lock) {
                return Set.copyOf(invokedNodes);
            }
        }

        public int fixtureCount() {
            return fixtures.size();
        }

        public int consumedCount() {
            synchronized (lock) {
                return consumed.size();
            }
        }

        private String requestHash(String requestJson) {
            if (requestJson == null || requestJson.isBlank()) {
                return fingerprintService.contentHash("");
            }
            try {
                JsonNode node = objectMapper.readTree(requestJson);
                return fingerprintService.contentHash(node);
            } catch (Exception ignored) {
                return fingerprintService.contentHash(requestJson);
            }
        }

        public static String key(String nodeId, String invocationKey, int attemptNo,
                                 String callType, int callIndex, String requestHash) {
            return nodeId + "|" + invocationKey + "|" + attemptNo + "|"
                    + callType + "|" + callIndex + "|" + requestHash;
        }
    }

    public static final class InvocationContext {
        private final String nodeId;
        private final String invocationKey;
        private final int attemptNo;
        private final AtomicInteger nextCallIndex = new AtomicInteger(1);

        private InvocationContext(String nodeId, String invocationKey, int attemptNo) {
            this.nodeId = nodeId;
            this.invocationKey = invocationKey;
            this.attemptNo = attemptNo;
        }

        public String nodeId() {
            return nodeId;
        }

        public String invocationKey() {
            return invocationKey;
        }

        public int attemptNo() {
            return attemptNo;
        }
    }

    public record FixtureCall(
            String nodeId,
            String invocationKey,
            int attemptNo,
            String callType,
            int callIndex,
            String requestHash,
            String name,
            String response,
            Map<String, Object> metadata) {

        static FixtureCall from(Map<String, Object> map) {
            String nodeId = required(map, "nodeId");
            String invocationKey = required(map, "invocationKey");
            String callType = required(map, "callType").toUpperCase();
            String requestHash = required(map, "requestHash");
            int attemptNo = positiveInt(map.get("attemptNo"), "attemptNo");
            int callIndex = positiveInt(map.get("callIndex"), "callIndex");
            String name = value(map.get("name"));
            String response = value(map.get("response"));
            Map<String, Object> metadata = map.get("metadata") instanceof Map<?, ?> raw
                    ? copyMap(raw) : Map.of();
            return new FixtureCall(nodeId, invocationKey, attemptNo, callType,
                    callIndex, requestHash, name, response, metadata);
        }

        public String key() {
            return Session.key(nodeId, invocationKey, attemptNo, callType, callIndex, requestHash);
        }

        private static String required(Map<String, Object> map, String field) {
            String value = value(map.get(field));
            if (value.isBlank()) {
                throw new StrictReplayException("fixture 缺少字段: " + field);
            }
            return value;
        }

        private static int positiveInt(Object raw, String field) {
            if (raw instanceof Number number && number.intValue() > 0) {
                return number.intValue();
            }
            throw new StrictReplayException("fixture 字段必须为正整数: " + field);
        }

        private static Map<String, Object> copyMap(Map<?, ?> raw) {
            Map<String, Object> result = new LinkedHashMap<>();
            raw.forEach((key, value) -> result.put(value(key), value(value)));
            return result;
        }

        private static String value(Object value) {
            return value == null ? "" : value.toString();
        }
    }

    public record ConsumedCall(String nodeId, String callType,
                               String name, String response, String input) {
    }

    public static class StrictReplayException extends Error {
        public StrictReplayException(String message) {
            super(message);
        }
    }
}
