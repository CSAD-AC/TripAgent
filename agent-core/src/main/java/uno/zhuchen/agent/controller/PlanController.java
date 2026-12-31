package uno.zhuchen.agent.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import uno.zhuchen.agent.common.Result;
import uno.zhuchen.agent.security.UserPrincipal;
import uno.zhuchen.workflow.projection.PlanProjectionService;

import java.util.Map;

@RestController
@RequestMapping("/api/plans")
public class PlanController {

    private final PlanProjectionService projectionService;

    public PlanController(PlanProjectionService projectionService) {
        this.projectionService = projectionService;
    }

    @GetMapping("/{planId}/versions/{versionId}/trip-graph")
    public Result<Map<String, Object>> tripGraph(
            @PathVariable String planId,
            @PathVariable String versionId,
            @AuthenticationPrincipal UserPrincipal user) {
        return Result.success(projectionService.projectTripGraph(
                user.userId(), planId, versionId));
    }
}
