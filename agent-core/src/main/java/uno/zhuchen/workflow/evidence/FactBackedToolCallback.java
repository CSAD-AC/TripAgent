package uno.zhuchen.workflow.evidence;

import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

/**
 * Transparent wrapper for MCP tools. It records a fact only when a Graph node
 * has opened a GraphToolContext and always returns the original tool output.
 */
public class FactBackedToolCallback implements ToolCallback {

    private final ToolCallback delegate;
    private final FactService factService;

    public FactBackedToolCallback(ToolCallback delegate, FactService factService) {
        if (delegate == null) {
            throw new IllegalArgumentException("delegate 不能为空");
        }
        this.delegate = delegate;
        this.factService = factService;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return delegate.getToolDefinition();
    }

    @Override
    public String call(String toolInput) {
        String result = delegate.call(toolInput);
        GraphToolContext.Context context = GraphToolContext.current();
        if (context != null && factService != null) {
            String toolName = delegate.getToolDefinition().name();
            if (FactPolicy.shouldCapture(toolName)) {
                try {
                    factService.captureToolResult(
                            context.userId(),
                            context.runId(),
                            context.nodeId(),
                            toolName,
                            toolInput,
                            result);
                } catch (Exception ignored) {
                    // Evidence capture is observational and must not hide the tool result.
                }
            }
        }
        return result;
    }
}
