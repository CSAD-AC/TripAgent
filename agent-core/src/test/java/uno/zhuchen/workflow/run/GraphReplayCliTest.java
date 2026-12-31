package uno.zhuchen.workflow.run;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GraphReplayCliTest {

    private static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules();
    private static final NodeFingerprintService FINGERPRINTS = new NodeFingerprintService();

    @Test
    void executesProductionGraphStrictlyAndRejectsMissingFixtures() throws Exception {
        Map<String, Object> caseData = caseData();
        Map<String, Object> bundle = bundleWithAllCalls();

        Map<String, Object> trace = GraphReplayCli.replay(caseData, bundle);

        assertThat(trace.get("finalAnswer").toString()).contains("北京旅行报告");
        assertThat((List<Object>) ((Map<?, ?>) trace.get("graph")).get("rerunNodes"))
                .containsExactly("budget", "itinerary", "manager", "report", "route", "validation");
        assertThat(((Map<?, ?>) trace.get("graph")).get("consumedCalls")).isEqualTo(6);
        assertThat(trace.get("nodeErrors")).isEqualTo(0);
        assertThat((List<Object>) trace.get("factWarnings")).contains("stale");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> calls =
                (List<Map<String, Object>>) bundle.get("calls");
        calls.remove(calls.size() - 1);
        assertThatThrownBy(() -> GraphReplayCli.replay(caseData, bundle))
                .isInstanceOf(GraphFixture.StrictReplayException.class)
                .hasMessageContaining("缺少 fixture");
    }

    @Test
    @SuppressWarnings("unchecked")
    void replaysEntityRemovalWithoutRegeneratingWorkerOutputs() throws Exception {
        Map<String, Object> bundle = bundleWithAllCalls();
        List<Map<String, Object>> calls = (List<Map<String, Object>>) bundle.get("calls");
        calls.removeIf(call -> List.of("route", "itinerary", "manager").contains(call.get("nodeId")));
        calls.set(1, modelCall("validation", "validation", 2, 2, """
                {"passed":false,"failures":[{"dimension":"static.days",
                  "requirement":"完整行程","reason":"用户删除了最后一天","suggestion":"补充一天"}],
                  "warnings":[],"summary":"行程不足"}
                """));
        Map<String, Object> startState = (Map<String, Object>) bundle.get("startState");
        startState.put("constraintsOverride", Map.of(
                "destination", "北京", "days", 2, "budget", 5000, "companions", 2));
        startState.put("entityRemovalOutputs", Map.of(
                "route", Map.of("route", Map.of("segments", List.of(), "totalCost", 0, "totalDurationMin", 0)),
                "itinerary", Map.of("itinerary", List.of())));

        Map<String, Object> trace = GraphReplayCli.replay(caseData(), bundle);

        assertThat(trace.get("finalAnswer").toString()).contains("北京旅行报告");
        Map<?, ?> graph = (Map<?, ?>) trace.get("graph");
        assertThat((List<Object>) graph.get("rerunNodes"))
                .containsExactly("budget", "itinerary", "manager", "report", "route", "validation");
        assertThat(graph.get("consumedCalls")).isEqualTo(3);
        Map<?, ?> nodeData = (Map<?, ?>) trace.get("nodeData");
        assertThat(((Map<?, ?>) nodeData.get("route")).get("totalCost")).isEqualTo(0);
        assertThat(((Map<?, ?>) nodeData.get("dayplans")).get("days")).isEqualTo(List.of());
        assertThat(((Map<?, ?>) nodeData.get("validation")).get("passed")).isEqualTo(false);
    }

    private static Map<String, Object> caseData() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("message", "北京2天，预算5000，2人");
        Map<String, Object> expect = new LinkedHashMap<>();
        expect.put("requiresTool", false);
        expect.put("answerNotContains", List.of());
        Map<String, Object> replay = new LinkedHashMap<>();
        replay.put("sourceRunId", "run-replay-1");
        replay.put("strict", true);
        replay.put("fixtureBundle", "fixtures/run-replay-1.json");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", "graph-replay-test");
        result.put("mode", "graph");
        result.put("tier", "regression");
        result.put("input", input);
        result.put("expect", expect);
        result.put("replay", replay);
        return result;
    }

    private static Map<String, Object> bundleWithAllCalls() {
        List<Map<String, Object>> calls = new ArrayList<>();
        calls.add(modelCall("manager", "manager", 2, 1, """
                {"destination":"北京","days":2,"budget":5000,"companions":2,
                 "preferences":["文化"],"softRequirements":[]}
                """));
        calls.add(modelCall("route", "route", 2, 2, """
                {"segments":[{"mode":"train","from":"上海","to":"北京",
                 "cost":500,"durationMin":300,"description":"高铁 G1"}],
                 "totalCost":500,"totalDurationMin":300,"summary":"高铁往返"}
                """));
        calls.add(modelCall("itinerary", "itinerary", 2, 2, """
                {"days":[{"dayIndex":1,"pois":[{"name":"故宫","type":"attraction",
                 "durationMin":180,"cost":60,"note":"需预约"}],
                 "weather":"晴","dining":"当地特色","accommodation":"市中心酒店"},
                 {"dayIndex":2,"pois":[{"name":"颐和园","type":"attraction",
                 "durationMin":150,"cost":30,"note":"上午前往"}],
                 "weather":"晴","dining":"京味餐厅","accommodation":"市中心酒店"}]}
                """));
        calls.add(modelCall("budget", "budget", 2, 2, """
                {"breakdown":{"交通":500,"住宿":600,"餐饮":300,"门票":100,"其他":100},
                 "totalCost":1600,"budget":5000,"isOverBudget":false,"overageAmount":0}
                """));
        calls.add(modelCall("validation", "validation", 2, 2, """
                {"passed":true,"failures":[],"warnings":[],"summary":"方案合理"}
                """));
        calls.add(modelCall("report", "report", 2, 0, "# 北京旅行报告\n\n已按预算安排。"));

        Map<String, Object> startState = new LinkedHashMap<>();
        startState.put("rawRequest", "北京2天，预算5000，2人");
        startState.put("purpose", "INITIAL");
        startState.put("contextSnapshot", Map.of());

        Map<String, Object> bundle = new LinkedHashMap<>();
        bundle.put("runId", "run-replay-1");
        bundle.put("graphVersion", "v1");
        bundle.put("startState", startState);
        bundle.put("facts", List.of(Map.of(
                "id", "fact-stale",
                "logicalKey", "price:hotel",
                "version", 1,
                "kind", "price",
                "sourceType", "live_tool",
                "sourceRef", "amapPrice",
                "fetchedAt", "2000-01-01T00:00:00",
                "validUntil", "2000-01-02T00:00:00",
                "validityStatus", "fresh",
                "confidence", "verified"
        )));
        bundle.put("artifacts", List.of());
        bundle.put("availableTools", List.of("mockWeatherTool", "askUser", "calculator"));
        bundle.put("calls", calls);
        return bundle;
    }

    private static Map<String, Object> modelCall(String nodeId, String invocationKey,
                                                 int messageCount, int toolCount,
                                                 String response) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("messageCount", messageCount);
        request.put("toolCount", toolCount);
        String requestJson;
        String requestHash;
        try {
            requestJson = MAPPER.writeValueAsString(request);
            requestHash = FINGERPRINTS.contentHash(MAPPER.readTree(requestJson));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        Map<String, Object> call = new LinkedHashMap<>();
        call.put("nodeId", nodeId);
        call.put("invocationKey", invocationKey);
        call.put("attemptNo", 1);
        call.put("callType", "MODEL");
        call.put("callIndex", 1);
        call.put("requestHash", requestHash);
        call.put("name", "fixture-model");
        call.put("request", requestJson);
        call.put("response", response);
        call.put("metadata", Map.of("toolCalls", List.of()));
        call.put("status", "SUCCESS");
        return call;
    }
}
