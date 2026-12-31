package uno.zhuchen.workflow.run.model;

import java.util.Map;

public record GraphReuseBinding(
        String agentName,
        String artifactId,
        Map<String, Object> output
) {
}
