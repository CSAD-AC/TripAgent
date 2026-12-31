package uno.zhuchen.workflow.run.model;

import java.util.List;

public record GraphImpactNode(
        String nodeId,
        GraphImpactStatus status,
        List<String> reasons,
        String sourceArtifactId,
        int estimatedCalls
) {
}
