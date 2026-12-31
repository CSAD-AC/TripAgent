package uno.zhuchen.agent.controller;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import uno.zhuchen.agent.common.Result;
import uno.zhuchen.agent.domain.dto.GraphMutationRequest;
import uno.zhuchen.agent.domain.dto.StreamChunk;
import uno.zhuchen.agent.domain.vo.GraphDiffVO;
import uno.zhuchen.agent.domain.vo.GraphImpactPreviewVO;
import uno.zhuchen.agent.security.UserPrincipal;
import uno.zhuchen.workflow.builder.GraphStreamRunner;
import uno.zhuchen.workflow.run.GraphWorkflowService;
import uno.zhuchen.workflow.run.model.GraphLaunchContext;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GraphRunControllerTest {

    private GraphWorkflowService workflowService;
    private GraphStreamRunner streamRunner;
    private GraphRunController controller;
    private UserPrincipal user;

    @BeforeEach
    void setUp() {
        workflowService = mock(GraphWorkflowService.class);
        streamRunner = mock(GraphStreamRunner.class);
        controller = new GraphRunController(workflowService, streamRunner);
        user = new UserPrincipal("u-1", "alice", "Alice", "hash", true, true);
    }

    @Test
    void rerunRequiresIdempotencyKey() {
        GraphRunController.RerunRequest request =
                new GraphRunController.RerunRequest("preview-1");

        assertThrows(IllegalArgumentException.class,
                () -> controller.rerun("run-1", " ", request, user));
        verify(workflowService, org.mockito.Mockito.never())
                .createRerun(org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void rerunStartsExistingRunAndReturnsItsFlux() {
        GraphLaunchContext context = GraphLaunchContext.builder()
                .runId("child-1").purpose("REVISE").build();
        Flux<StreamChunk> flux = Flux.empty();
        when(workflowService.createRerun("u-1", "run-1", "preview-1", "idem-1"))
                .thenReturn(context);
        when(streamRunner.runExisting(
                org.mockito.ArgumentMatchers.eq("u-1"),
                org.mockito.ArgumentMatchers.eq("child-1"),
                org.mockito.ArgumentMatchers.anyString())).thenReturn(flux);

        Flux<StreamChunk> result = controller.rerun(
                "run-1", "idem-1",
                new GraphRunController.RerunRequest("preview-1"), user);

        assertSame(flux, result);
    }

    @Test
    void impactMapsMutationRequestsAndDelegatesToOwnedRun() {
        GraphImpactPreviewVO preview = GraphImpactPreviewVO.builder()
                .previewToken("preview-1").build();
        GraphMutationRequest mutation = new GraphMutationRequest();
        mutation.setType("REFRESH_FACT");
        mutation.setChanges(java.util.Map.of("factKind", "weather"));
        when(workflowService.preview(org.mockito.ArgumentMatchers.eq("u-1"),
                org.mockito.ArgumentMatchers.eq("run-1"),
                org.mockito.ArgumentMatchers.anyList())).thenReturn(preview);

        Result<GraphImpactPreviewVO> result =
                controller.impact("run-1", List.of(mutation), user);

        assertEquals(200, result.getCode());
        assertSame(preview, result.getData());
    }

    @Test
    void diffDelegatesRunAndAgainstInOrder() {
        GraphDiffVO diff = GraphDiffVO.builder().leftRunId("run-1").rightRunId("run-2").build();
        when(workflowService.diff("u-1", "run-1", "run-2")).thenReturn(diff);

        Result<GraphDiffVO> result = controller.diff("run-1", "run-2", user);

        assertSame(diff, result.getData());
    }
}
