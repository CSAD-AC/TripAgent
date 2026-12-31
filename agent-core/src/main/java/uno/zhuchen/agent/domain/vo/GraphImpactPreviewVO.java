package uno.zhuchen.agent.domain.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import uno.zhuchen.workflow.run.model.GraphImpactNode;

import java.time.LocalDateTime;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GraphImpactPreviewVO {

    private String previewToken;
    private String baseRunId;
    private String basePlanVersionId;
    private String graphVersion;
    private boolean blocked;
    private int estimatedCalls;
    private LocalDateTime expiresAt;
    private List<NodeVO> nodes;

    public static GraphImpactPreviewVO from(String token, String baseRunId, String basePlanVersionId,
                                            String graphVersion, LocalDateTime expiresAt,
                                            boolean blocked, List<GraphImpactNode> nodes) {
        List<NodeVO> items = nodes.stream().map(NodeVO::from).toList();
        return GraphImpactPreviewVO.builder()
                .previewToken(token)
                .baseRunId(baseRunId)
                .basePlanVersionId(basePlanVersionId)
                .graphVersion(graphVersion)
                .blocked(blocked)
                .estimatedCalls(items.stream().mapToInt(NodeVO::getEstimatedCalls).sum())
                .expiresAt(expiresAt)
                .nodes(items)
                .build();
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class NodeVO {
        private String nodeId;
        private String status;
        private List<String> reasons;
        private String sourceArtifactId;
        private int estimatedCalls;

        public static NodeVO from(GraphImpactNode node) {
            return NodeVO.builder()
                    .nodeId(node.nodeId())
                    .status(node.status().name())
                    .reasons(node.reasons())
                    .sourceArtifactId(node.sourceArtifactId())
                    .estimatedCalls(node.estimatedCalls())
                    .build();
        }
    }
}
