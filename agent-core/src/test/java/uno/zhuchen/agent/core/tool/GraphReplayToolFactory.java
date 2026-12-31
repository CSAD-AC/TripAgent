package uno.zhuchen.agent.core.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;
import uno.zhuchen.workflow.run.GraphFixture;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Test-scope tool registry backed exclusively by recorded fixture responses.
 */
public final class GraphReplayToolFactory {

    private GraphReplayToolFactory() {
    }

    public static ToolRegistry create(Set<String> toolNames,
                                      GraphFixture.Session session,
                                      ObjectMapper objectMapper) {
        List<ToolCallback> callbacks = new ArrayList<>();
        for (String name : toolNames) {
            if ("askUser".equals(name) || "calculator".equals(name)) {
                continue;
            }
            callbacks.add(new FixtureToolCallback(name, session, objectMapper));
        }
        ToolCallback[] callbackArray = callbacks.toArray(new ToolCallback[0]);
        ToolCallbackProvider provider = () -> callbackArray;
        ToolRegistry registry = new ToolRegistry(
                provider,
                new FixtureAskUserToolCallback(session, objectMapper),
                new FixtureCalculatorTool(session, objectMapper));
        registry.init();
        return registry;
    }

    public static AskUserToolCallback askUserCallback(GraphFixture.Session session,
                                                       ObjectMapper objectMapper) {
        return new FixtureAskUserToolCallback(session, objectMapper);
    }

    private static String requestJson(ObjectMapper objectMapper, String toolName, String input) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("tool", toolName);
        request.put("argumentsHashInput", input == null ? "" : input);
        try {
            return objectMapper.writeValueAsString(request);
        } catch (Exception e) {
            throw new IllegalStateException("序列化回放工具请求失败", e);
        }
    }

    private static final class FixtureToolCallback implements ToolCallback {
        private final String name;
        private final GraphFixture.Session session;
        private final ObjectMapper objectMapper;
        private final ToolDefinition definition;

        private FixtureToolCallback(String name, GraphFixture.Session session,
                                    ObjectMapper objectMapper) {
            this.name = name;
            this.session = session;
            this.objectMapper = objectMapper;
            this.definition = ToolDefinition.builder()
                    .name(name)
                    .description("strict replay fixture")
                    .inputSchema("{\"type\":\"object\"}")
                    .build();
        }

        @Override
        public ToolDefinition getToolDefinition() {
            return definition;
        }

        @Override
        public String call(String toolInput) {
            GraphFixture.FixtureCall fixture = session.consume(
                    "TOOL", name, requestJson(objectMapper, name, toolInput), toolInput);
            return fixture.response();
        }
    }

    private static final class FixtureAskUserToolCallback extends AskUserToolCallback {
        private final GraphFixture.Session session;
        private final ObjectMapper objectMapper;

        private FixtureAskUserToolCallback(GraphFixture.Session session, ObjectMapper objectMapper) {
            super(null, objectMapper);
            this.session = session;
            this.objectMapper = objectMapper;
        }

        @Override
        public String call(String toolInput) {
            GraphFixture.FixtureCall fixture = session.consume(
                    "TOOL", "askUser", requestJson(objectMapper, "askUser", toolInput), toolInput);
            return fixture.response();
        }
    }

    private static final class FixtureCalculatorTool extends CalculatorTool {
        private final GraphFixture.Session session;
        private final ObjectMapper objectMapper;

        private FixtureCalculatorTool(GraphFixture.Session session, ObjectMapper objectMapper) {
            super(objectMapper);
            this.session = session;
            this.objectMapper = objectMapper;
        }

        @Override
        public String call(String toolInput) {
            GraphFixture.FixtureCall fixture = session.consume(
                    "TOOL", "calculator", requestJson(objectMapper, "calculator", toolInput), toolInput);
            return fixture.response();
        }
    }
}
