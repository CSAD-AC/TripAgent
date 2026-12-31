package uno.zhuchen.workflow.builder;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import uno.zhuchen.agent.config.McpClientProperties;
import uno.zhuchen.agent.config.ModelRouter;
import uno.zhuchen.agent.core.memory.ChatMemory;
import uno.zhuchen.agent.core.memory.block.LongTermMemoryContextBuilder;
import uno.zhuchen.agent.core.memory.block.MemoryRawEventService;
import uno.zhuchen.agent.domain.dto.StreamChunk;
import uno.zhuchen.workflow.agent.BudgetAgent;
import uno.zhuchen.workflow.agent.ItineraryAgent;
import uno.zhuchen.workflow.agent.ManagerAgent;
import uno.zhuchen.workflow.agent.ReportAgent;
import uno.zhuchen.workflow.agent.RouteAgent;
import uno.zhuchen.workflow.agent.ValidationAgent;
import uno.zhuchen.workflow.run.GraphArtifactCodec;
import uno.zhuchen.workflow.run.GraphExecutionHook;
import uno.zhuchen.workflow.run.GraphWorkflowService;
import uno.zhuchen.workflow.run.model.GraphLaunchContext;
import uno.zhuchen.workflow.state.NextNode;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GraphRunEventIsolationTest {

    private static final String CONVERSATION = "shared-conversation";
    private static final String FIRST = "first-run";
    private static final String SECOND = "second-run";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @Test
    void concurrentRunsOfOneConversationStreamAndPersistOnlyTheirOwnNodeEvents() {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch secondEntered = new CountDownLatch(1);
        CountDownLatch firstEmitted = new CountDownLatch(1);
        TripPlanningGraphBuilder builder = builder(request -> {
            if (FIRST.equals(request)) {
                firstEntered.countDown();
                await(secondEntered);
            } else {
                secondEntered.countDown();
                await(firstEmitted);
            }
        }, request -> {
            if (FIRST.equals(request)) {
                firstEmitted.countDown();
            }
        });
        GraphWorkflowService workflow = mock(GraphWorkflowService.class);
        when(workflow.launchContext("owner", FIRST)).thenReturn(launch(FIRST));
        when(workflow.launchContext("owner", SECOND)).thenReturn(launch(SECOND));
        Map<String, List<StreamChunk>> persisted = new ConcurrentHashMap<>();
        doAnswer(invocation -> {
            String id = invocation.getArgument(0);
            persisted.computeIfAbsent(id, ignored -> new CopyOnWriteArrayList<>())
                    .add(invocation.getArgument(1));
            return null;
        }).when(workflow).appendEvent(anyString(), any(StreamChunk.class));
        GraphStreamRunner runner = new GraphStreamRunner(builder,
                mock(ChatMemory.class), mock(ModelRouter.class), new McpClientProperties(),
                mock(LongTermMemoryContextBuilder.class), mock(MemoryRawEventService.class),
                workflow, mock(GraphArtifactCodec.class));

        var first = runner.runExisting("owner", FIRST, "trace-1");
        await(firstEntered);
        var second = runner.runExisting("owner", SECOND, "trace-2");

        List<StreamChunk> firstEvents = first.collectList().block(TIMEOUT);
        List<StreamChunk> secondEvents = second.collectList().block(TIMEOUT);
        assertRunEvents(firstEvents, FIRST);
        assertRunEvents(secondEvents, SECOND);
        assertThat(persisted.get(FIRST)).containsExactlyElementsOf(firstEvents);
        assertThat(persisted.get(SECOND)).containsExactlyElementsOf(secondEvents);
    }

    @Test
    void compiledGraphsKeepTheirOwnEventCallbackWhenTheBuilderIsShared() throws Exception {
        TripPlanningGraphBuilder builder = builder(request -> {}, request -> {});
        List<StreamChunk> first = new CopyOnWriteArrayList<>();
        List<StreamChunk> second = new CopyOnWriteArrayList<>();
        var firstGraph = builder.build(first::add);
        var secondGraph = builder.build(second::add);
        RunnableConfig config = RunnableConfig.builder().threadId(CONVERSATION).build();

        firstGraph.stream(inputs(FIRST), config).blockLast(TIMEOUT);
        secondGraph.stream(inputs(SECOND), config).blockLast(TIMEOUT);

        assertProgressEvents(first, FIRST);
        assertProgressEvents(second, SECOND);
    }

    private static TripPlanningGraphBuilder builder(Consumer<String> beforeEmit, Consumer<String> afterEmit) {
        ObjectMapper mapper = new ObjectMapper();
        GraphExecutionHook hook = mock(GraphExecutionHook.class);
        ManagerAgent manager = new ManagerAgent(null, null, null, mapper, hook) {
            @Override
            protected Map<String, Object> doExecute(OverAllState state) {
                String request = request(state);
                beforeEmit.accept(request);
                emitEvent(StreamChunk.nodeProgress("manager", "thinking", request, CONVERSATION));
                afterEmit.accept(request);
                return Map.of(TripPlanningStateKeys.CONTROL_NEXT_NODE, NextNode.WORKER_GROUP.key());
            }
        };
        RouteAgent route = new RouteAgent(null, null, mapper, hook) {
            @Override
            protected Map<String, Object> doExecute(OverAllState state) {
                emitEvent(StreamChunk.nodeProgress("route", "thinking", request(state) + ":route", CONVERSATION));
                return Map.of();
            }
        };
        ItineraryAgent itinerary = new ItineraryAgent(null, null, mapper, hook) {
            @Override
            protected Map<String, Object> doExecute(OverAllState state) {
                emitEvent(StreamChunk.nodeProgress("itinerary", "thinking", request(state) + ":itinerary", CONVERSATION));
                return Map.of();
            }
        };
        BudgetAgent budget = new BudgetAgent(null, null, mapper, hook) {
            @Override
            protected Map<String, Object> doExecute(OverAllState state) {
                return Map.of();
            }
        };
        ValidationAgent validation = new ValidationAgent(null, null, mapper, hook) {
            @Override
            protected Map<String, Object> doExecute(OverAllState state) {
                return Map.of(TripPlanningStateKeys.CONTROL_NEXT_NODE, NextNode.REPORT.key());
            }
        };
        ReportAgent report = new ReportAgent(null, null, mapper, hook) {
            @Override
            protected Map<String, Object> doExecute(OverAllState state) {
                return Map.of(TripPlanningStateKeys.OUTPUT_FINAL_REPORT, "");
            }
        };
        return new TripPlanningGraphBuilder(manager, route, itinerary, budget, validation, report);
    }

    private static String request(OverAllState state) {
        return state.<String>value(TripPlanningStateKeys.INPUT_RAW_REQUEST).orElseThrow();
    }

    private static Map<String, Object> inputs(String runId) {
        return Map.of(TripPlanningStateKeys.INPUT_RAW_REQUEST, runId,
                TripPlanningStateKeys.INPUT_CONVERSATION_ID, CONVERSATION);
    }

    private static GraphLaunchContext launch(String runId) {
        return GraphLaunchContext.builder().runId(runId).planId("some-plan")
                .conversationId(CONVERSATION).rawRequest(runId).build();
    }

    private static void assertRunEvents(List<StreamChunk> events, String expectedContent) {
        assertThat(events).allMatch(chunk -> expectedContent.equals(chunk.getRunId())
                && CONVERSATION.equals(chunk.getConversationId()));
        assertThat(events).anyMatch(chunk -> StreamChunk.TYPE_FINAL.equals(chunk.getType()));
        assertProgressEvents(events, expectedContent);
    }

    private static void assertProgressEvents(List<StreamChunk> events, String run) {
        assertThat(events).filteredOn(chunk -> StreamChunk.TYPE_NODE_PROGRESS.equals(chunk.getType()))
                .extracting(StreamChunk::getContent).containsExactlyInAnyOrder(run, run + ":route", run + ":itinerary");
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
