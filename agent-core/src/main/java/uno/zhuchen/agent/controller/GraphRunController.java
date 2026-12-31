package uno.zhuchen.agent.controller;

import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import uno.zhuchen.agent.common.Result;
import uno.zhuchen.agent.domain.dto.GraphMutationRequest;
import uno.zhuchen.agent.domain.dto.StreamChunk;
import uno.zhuchen.agent.domain.vo.GraphDiffVO;
import uno.zhuchen.agent.domain.vo.GraphImpactPreviewVO;
import uno.zhuchen.agent.domain.vo.GraphRunDetailVO;
import uno.zhuchen.agent.security.UserPrincipal;
import uno.zhuchen.workflow.builder.GraphStreamRunner;
import uno.zhuchen.workflow.run.GraphWorkflowService;
import uno.zhuchen.workflow.run.GraphTraceExportService;
import uno.zhuchen.workflow.run.entity.PlanVersionEntity;
import uno.zhuchen.workflow.run.model.GraphLaunchContext;
import uno.zhuchen.workflow.run.model.GraphMutation;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class GraphRunController {

    private final GraphWorkflowService workflowService;
    private final GraphStreamRunner graphStreamRunner;
    private final GraphTraceExportService traceExportService;

    public GraphRunController(GraphWorkflowService workflowService,
                              GraphStreamRunner graphStreamRunner) {
        this(workflowService, graphStreamRunner, null);
    }

    @Autowired
    public GraphRunController(GraphWorkflowService workflowService,
                              GraphStreamRunner graphStreamRunner,
                              GraphTraceExportService traceExportService) {
        this.workflowService = workflowService;
        this.graphStreamRunner = graphStreamRunner;
        this.traceExportService = traceExportService;
    }

    @PostMapping("/graph/runs/{runId}/impact")
    public Result<GraphImpactPreviewVO> impact(
            @PathVariable String runId,
            @RequestBody(required = false) List<GraphMutationRequest> requests,
            @AuthenticationPrincipal UserPrincipal user) {
        List<GraphMutationRequest> safeRequests = requests == null ? List.of() : requests;
        List<GraphMutation> mutations = safeRequests.stream()
                .map(GraphMutationRequest::toMutation)
                .toList();
        if (mutations.isEmpty()) {
            throw new IllegalArgumentException("至少提供一个 Mutation");
        }
        return Result.success(workflowService.preview(user.userId(), runId, mutations));
    }

    @PostMapping(value = "/graph/runs/{runId}/rerun", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<StreamChunk> rerun(
            @PathVariable String runId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody RerunRequest request,
            @AuthenticationPrincipal UserPrincipal user) {
        requireIdempotencyKey(idempotencyKey);
        String token = requirePreviewToken(request);
        GraphLaunchContext context = workflowService.createRerun(
                user.userId(), runId, token, idempotencyKey.trim());
        return streamFor(context, user.userId());
    }

    @PostMapping(value = "/graph/runs/{runId}/fork", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<StreamChunk> fork(
            @PathVariable String runId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody RerunRequest request,
            @AuthenticationPrincipal UserPrincipal user) {
        requireIdempotencyKey(idempotencyKey);
        String token = requirePreviewToken(request);
        GraphLaunchContext context = workflowService.createFork(
                user.userId(), runId, token, idempotencyKey.trim());
        return streamFor(context, user.userId());
    }

    @GetMapping("/graph/runs/{runId}")
    public Result<GraphRunDetailVO> detail(@PathVariable String runId,
                                           @AuthenticationPrincipal UserPrincipal user) {
        return Result.success(workflowService.detail(user.userId(), runId));
    }

    @GetMapping("/graph/runs/{runId}/events")
    public Result<List<StreamChunk>> events(
            @PathVariable String runId,
            @RequestParam(defaultValue = "0") long afterSeq,
            @AuthenticationPrincipal UserPrincipal user) {
        if (afterSeq < 0) {
            throw new IllegalArgumentException("afterSeq 不能为负数");
        }
        return Result.success(workflowService.eventsAfter(user.userId(), runId, afterSeq));
    }

    @GetMapping("/graph/runs/{runId}/diff")
    public Result<GraphDiffVO> diff(@PathVariable String runId,
                                    @RequestParam("against") String againstRunId,
                                    @AuthenticationPrincipal UserPrincipal user) {
        return Result.success(workflowService.diff(user.userId(), runId, againstRunId));
    }

    @PostMapping("/graph/runs/{runId}/promote")
    public Result<PlanVersionEntity> promote(@PathVariable String runId,
                                             @AuthenticationPrincipal UserPrincipal user) {
        return Result.success(workflowService.promote(user.userId(), runId));
    }

    @GetMapping("/plans/{planId}/versions")
    public Result<List<PlanVersionEntity>> versions(@PathVariable String planId,
                                                    @AuthenticationPrincipal UserPrincipal user) {
        return Result.success(workflowService.versions(user.userId(), planId));
    }

    @PostMapping("/graph/runs/{runId}/export-eval")
    public Result<java.util.Map<String, Object>> exportEval(
            @PathVariable String runId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @AuthenticationPrincipal UserPrincipal user) {
        requireIdempotencyKey(idempotencyKey);
        if (traceExportService == null) {
            throw new IllegalStateException("Trace 导出服务未启用");
        }
        return Result.success(traceExportService.export(user.userId(), runId));
    }

    private Flux<StreamChunk> streamFor(GraphLaunchContext context, String userId) {
        if (context.isReplayed()) {
            return Flux.fromIterable(workflowService.eventsAfter(userId, context.getRunId(), 0));
        }
        String traceId = UUID.randomUUID().toString().substring(0, 16);
        return graphStreamRunner.runExisting(userId, context.getRunId(), traceId);
    }

    private static void requireIdempotencyKey(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("缺少 Idempotency-Key");
        }
    }

    private static String requirePreviewToken(RerunRequest request) {
        if (request == null || request.previewToken() == null
                || request.previewToken().isBlank()) {
            throw new IllegalArgumentException("previewToken 必填");
        }
        return request.previewToken().trim();
    }

    public record RerunRequest(String previewToken) {
    }
}
