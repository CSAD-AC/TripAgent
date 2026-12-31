package uno.zhuchen.agent.core.tool;

import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.stereotype.Component;
import uno.zhuchen.agent.core.tool.mock.MockWeatherToolCallback;
import uno.zhuchen.workflow.evidence.FactBackedToolCallback;
import uno.zhuchen.workflow.evidence.FactService;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
@Slf4j
public class ToolRegistry {
    private final Map<String, ToolCallback> toolMap = new ConcurrentHashMap<>();
    private ToolCallbackProvider toolCallbackProvider;
    private final AskUserToolCallback askUserToolCallback;
    private final CalculatorTool calculatorTool;
    private final FactService factService;

    ToolRegistry(ToolCallbackProvider toolCallbackProvider, AskUserToolCallback askUserToolCallback,
                 CalculatorTool calculatorTool) {
        this(toolCallbackProvider, askUserToolCallback, calculatorTool, null);
    }

    @Autowired
    ToolRegistry(ToolCallbackProvider toolCallbackProvider, AskUserToolCallback askUserToolCallback,
                 CalculatorTool calculatorTool, FactService factService) {
        this.toolCallbackProvider = toolCallbackProvider;
        this.askUserToolCallback = askUserToolCallback;
        this.calculatorTool = calculatorTool;
        this.factService = factService;
    }

    @PostConstruct
    public void init() {
        // 1. 尝试从 MCP 获取真实工具
        try {
            ToolCallback[] mcpTools = toolCallbackProvider.getToolCallbacks();
            if (mcpTools != null && mcpTools.length > 0) {
                for (ToolCallback tool : mcpTools) {
                    String toolName = tool.getToolDefinition().name();
                    ToolCallback registered = factService == null
                            ? tool : new FactBackedToolCallback(tool, factService);
                    toolMap.put(toolName, registered);
                    log.info("注册 MCP 工具: {}", toolName);
                }
                log.info("成功加载 {} 个 MCP 工具", mcpTools.length);
            } else {
                log.warn("MCP 返回空工具列表，使用 Mock 工具");
                loadMockTools();
            }
        } catch (Exception e) {
            log.warn("MCP 工具加载失败: {}", e.getMessage(), e);
            // 2. 加载 Mock 工具
            loadMockTools();
        }

        // 3. 注册反问工具(本地内置,不走 MCP)
        registerLocalTools();
    }

    /**
     * 注册本地内置工具（不走 MCP）
     *
     * 必须在 MCP 工具加载之后调用,优先级最高
     */
    private void registerLocalTools() {
        toolMap.put(askUserToolCallback.getToolDefinition().name(), askUserToolCallback);
        log.info("注册本地内置工具: {}", askUserToolCallback.getToolDefinition().name());

        toolMap.put(calculatorTool.getToolDefinition().name(), calculatorTool);
        log.info("注册本地内置工具: {}", calculatorTool.getToolDefinition().name());
    }

    private void loadMockTools() {
        log.info("加载 Mock 工具作为兜底方案");
         toolMap.put("mockWeatherTool", new MockWeatherToolCallback());
    }

    public ToolCallback[] getAll() {
        return toolMap.values().toArray(new ToolCallback[0]);
    }

    /**
     * 获取除指定名称外的全部工具.
     *
     * <p>Graph Worker 只允许使用领域工具, 不允许直接反问用户.
     */
    public ToolCallback[] getAllExcept(String... excludedNames) {
        Set<String> excluded = Set.of(excludedNames);
        return toolMap.entrySet().stream()
                .filter(entry -> !excluded.contains(entry.getKey()))
                .map(Map.Entry::getValue)
                .toArray(ToolCallback[]::new);
    }

    public ToolCallback getByName(String name) {
        return toolMap.get(name);
    }

    public boolean containsTool(String name) {
        return toolMap.containsKey(name);
    }

    public int getToolCount() {
        return toolMap.size();
    }
}
