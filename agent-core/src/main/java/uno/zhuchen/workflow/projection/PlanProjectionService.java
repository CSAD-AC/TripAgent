package uno.zhuchen.workflow.projection;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import uno.zhuchen.agent.common.exception.NotFoundException;
import uno.zhuchen.workflow.run.entity.GraphArtifactEntity;
import uno.zhuchen.workflow.run.entity.GraphRunEntity;
import uno.zhuchen.workflow.run.entity.PlanVersionEntity;
import uno.zhuchen.workflow.run.entity.TripPlanEntity;
import uno.zhuchen.workflow.run.mapper.GraphArtifactMapper;
import uno.zhuchen.workflow.run.mapper.GraphRunMapper;
import uno.zhuchen.workflow.run.mapper.PlanVersionMapper;
import uno.zhuchen.workflow.run.mapper.TripPlanMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class PlanProjectionService {

    private final TripPlanMapper tripPlanMapper;
    private final PlanVersionMapper planVersionMapper;
    private final GraphArtifactMapper artifactMapper;
    private final GraphRunMapper runMapper;
    private final TripGraphProjector projector;
    private final ObjectMapper objectMapper;

    public PlanProjectionService(TripPlanMapper tripPlanMapper,
                                 PlanVersionMapper planVersionMapper,
                                 GraphArtifactMapper artifactMapper,
                                 GraphRunMapper runMapper,
                                 TripGraphProjector projector,
                                 ObjectMapper objectMapper) {
        this.tripPlanMapper = tripPlanMapper;
        this.planVersionMapper = planVersionMapper;
        this.artifactMapper = artifactMapper;
        this.runMapper = runMapper;
        this.projector = projector;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> projectTripGraph(String userId, String planId, String versionId) {
        TripPlanEntity plan = tripPlanMapper.selectById(planId);
        if (plan == null || !userId.equals(plan.getUserId())) {
            throw new NotFoundException("旅行计划不存在");
        }
        PlanVersionEntity version = planVersionMapper.selectById(versionId);
        if (version == null || !userId.equals(version.getUserId())
                || !planId.equals(version.getPlanId())) {
            throw new NotFoundException("计划版本不存在");
        }
        List<GraphArtifactEntity> artifacts = new ArrayList<>();
        for (String artifactId : artifactRefs(version).values()) {
            GraphArtifactEntity artifact = artifactMapper.selectById(artifactId);
            if (artifact == null) {
                continue;
            }
            GraphRunEntity run = runMapper.selectById(artifact.getRunId());
            if (run != null && userId.equals(run.getUserId())) {
                artifacts.add(artifact);
            }
        }
        return projector.project(version, artifacts);
    }

    private Map<String, String> artifactRefs(PlanVersionEntity version) {
        if (version.getArtifactRefsJson() == null || version.getArtifactRefsJson().isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(version.getArtifactRefsJson(),
                    new TypeReference<Map<String, String>>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }
}
