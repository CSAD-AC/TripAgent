package uno.zhuchen.workflow.run.model;

import java.util.List;

public record GraphImpactPlan(
        String baseRunId,
        List<GraphImpactNode> nodes,
        boolean blocked
) {
    public GraphImpactNode node(String nodeId) {
        return nodes.stream()
                .filter(node -> node.nodeId().equals(nodeId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知节点: " + nodeId));
    }
}
