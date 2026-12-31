package uno.zhuchen.agent.core.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;
import uno.zhuchen.workflow.evidence.FactBackedToolCallback;
import uno.zhuchen.workflow.evidence.FactService;
import uno.zhuchen.workflow.evidence.GraphToolContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ToolRegistryFactTest {

    @Test
    void graphContextCapturesMcpResultWithoutChangingReturnValue() {
        FactService factService = mock(FactService.class);
        ToolRegistry registry = new ToolRegistry(
                ToolCallbackProvider.from(new FakeToolCallback()),
                new AskUserToolCallback(mock(AskUserTool.class), new ObjectMapper()),
                new CalculatorTool(new ObjectMapper()),
                factService);
        registry.init();

        ToolCallback tool = registry.getByName("amapDrivingRoute");
        assertThat(tool).isInstanceOf(FactBackedToolCallback.class);
        assertThat(registry.getByName("calculator")).isNotInstanceOf(FactBackedToolCallback.class);

        try (GraphToolContext.Scope ignored = GraphToolContext.open("u-1", "run-1", "route")) {
            assertThat(tool.call("{\"origin\":\"A\"}")).isEqualTo("{\"duration\":30}");
        }
        assertThat(tool.call("{\"origin\":\"A\"}")).isEqualTo("{\"duration\":30}");

        verify(factService, times(1)).captureToolResult(
                "u-1", "run-1", "route", "amapDrivingRoute",
                "{\"origin\":\"A\"}", "{\"duration\":30}");
    }

    @Test
    void reactPathWithoutGraphContextDoesNotTouchFactService() {
        FactService factService = mock(FactService.class);
        ToolRegistry registry = new ToolRegistry(
                ToolCallbackProvider.from(new FakeToolCallback()),
                new AskUserToolCallback(mock(AskUserTool.class), new ObjectMapper()),
                new CalculatorTool(new ObjectMapper()),
                factService);
        registry.init();

        registry.getByName("amapDrivingRoute").call("{\"origin\":\"A\"}");

        verifyNoInteractions(factService);
    }

    private static final class FakeToolCallback implements ToolCallback {
        private final ToolDefinition definition = ToolDefinition.builder()
                .name("amapDrivingRoute")
                .description("fake")
                .inputSchema("{\"type\":\"object\"}")
                .build();

        @Override
        public ToolDefinition getToolDefinition() {
            return definition;
        }

        @Override
        public String call(String toolInput) {
            return "{\"duration\":30}";
        }
    }
}
