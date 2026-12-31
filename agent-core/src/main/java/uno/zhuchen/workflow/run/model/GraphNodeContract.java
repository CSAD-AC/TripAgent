package uno.zhuchen.workflow.run.model;

import java.util.List;
import java.util.Set;

public record GraphNodeContract(
        String nodeId,
        String agentName,
        String nodeVersion,
        Set<String> projections,
        Set<ArtifactType> inputArtifacts,
        Set<ArtifactType> outputArtifacts,
        boolean cacheable,
        String sideEffect
) {
}
