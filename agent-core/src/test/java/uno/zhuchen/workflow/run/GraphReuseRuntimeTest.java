package uno.zhuchen.workflow.run;

import com.alibaba.cloud.ai.graph.OverAllState;
import org.junit.jupiter.api.Test;
import uno.zhuchen.workflow.agent.BaseAgent;
import uno.zhuchen.workflow.run.model.GraphReuseBinding;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GraphReuseRuntimeTest {

    @Test
    void matchingAgentBindingSkipsDoExecute() throws Exception {
        GraphReuseBinding binding = new GraphReuseBinding(
                "RouteAgent",
                "artifact-1",
                Map.of(TripPlanningStateKeys.OUTPUT_STATUS, "route_done")
        );
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(TripPlanningStateKeys.INPUT_REUSE_OUTPUTS, Map.of("RouteAgent", binding));
        OverAllState state = new OverAllState(values);

        ProbeAgent agent = new ProbeAgent();
        Map<String, Object> result = agent.apply(state);

        assertEquals(0, agent.executions.get());
        assertEquals("route_done", result.get(TripPlanningStateKeys.OUTPUT_STATUS));
    }

    @Test
    void nonMatchingBindingStillExecutesAgent() throws Exception {
        GraphReuseBinding binding = new GraphReuseBinding(
                "ItineraryAgent", "artifact-2", Map.of());
        Map<String, Object> values = new LinkedHashMap<>();
        values.put(TripPlanningStateKeys.INPUT_REUSE_OUTPUTS, Map.of("ItineraryAgent", binding));
        OverAllState state = new OverAllState(values);

        ProbeAgent agent = new ProbeAgent();
        Map<String, Object> result = agent.apply(state);

        assertEquals(1, agent.executions.get());
        assertEquals("executed", result.get(TripPlanningStateKeys.OUTPUT_STATUS));
    }

    private static final class ProbeAgent extends BaseAgent {
        private final AtomicInteger executions = new AtomicInteger();

        private ProbeAgent() {
            super("RouteAgent", null, null);
        }

        @Override
        protected Map<String, Object> doExecute(OverAllState state) {
            executions.incrementAndGet();
            return Map.of(TripPlanningStateKeys.OUTPUT_STATUS, "executed");
        }
    }
}
