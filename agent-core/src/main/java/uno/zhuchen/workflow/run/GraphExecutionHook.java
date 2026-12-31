package uno.zhuchen.workflow.run;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import uno.zhuchen.workflow.run.model.InvocationStatus;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bridges existing singleton Agents to persisted Graph invocation/call records.
 * ThreadLocal is scoped to one node execution and cleared in BaseAgent.apply.
 */
@Component
public class GraphExecutionHook {

    private static final ThreadLocal<InvocationHandle> CURRENT = new ThreadLocal<>();

    private final GraphWorkflowService workflowService;
    private final GraphArtifactCodec artifactCodec;
    private final ObjectMapper objectMapper;

    public GraphExecutionHook(GraphWorkflowService workflowService,
                              GraphArtifactCodec artifactCodec,
                              ObjectMapper objectMapper) {
        this.workflowService = workflowService;
        this.artifactCodec = artifactCodec;
        this.objectMapper = objectMapper;
    }

    public InvocationHandle begin(OverAllState state, String agentName, String traceId) {
        String runId = state.value(TripPlanningStateKeys.INPUT_RUN_ID)
                .map(Object::toString)
                .orElse(null);
        if (runId == null || runId.isBlank()) {
            CURRENT.remove();
            return null;
        }
        String nodeId = NodeCatalog.nodeIdForAgent(agentName);
        int iteration = state.value(TripPlanningStateKeys.CONTROL_ITERATION_COUNT)
                .filter(Number.class::isInstance)
                .map(Number.class::cast)
                .map(Number::intValue)
                .orElse(0);
        Map<String, Object> projection = artifactCodec.fingerprintProjection(nodeId, state);
        String projectionJson = json(projection);
        String fingerprint = artifactCodec.fingerprint(nodeId, state);
        String invocationId = workflowService.beginInvocation(
                runId, nodeId, iteration, projectionJson, fingerprint);
        String attemptId = workflowService.beginAttempt(invocationId, null, "v1");
        InvocationHandle handle = new InvocationHandle(invocationId, attemptId);
        CURRENT.set(handle);
        return handle;
    }

    public InvocationHandle current() {
        return CURRENT.get();
    }

    public void recordModelCall(String modelName, Object requestSummary,
                                String responseText, String status, long durationMs,
                                Map<String, Object> tokenUsage, String errorCode) {
        InvocationHandle handle = CURRENT.get();
        if (handle == null || workflowService == null) {
            return;
        }
        long callStart = System.currentTimeMillis();
        try {
            workflowService.recordCall(
                    handle.invocationId(),
                    handle.attemptId(),
                    "MODEL",
                    "llm",
                    modelName == null ? "default" : modelName,
                    json(requestSummary),
                    responseText,
                    status,
                    durationMs,
                    tokenUsage == null ? null : json(tokenUsage),
                    errorCode
            );
        } catch (Exception ignored) {
            // Tracing must not turn a completed model call into a business failure.
        }
    }

    public void recordToolCall(String toolName, String arguments, String result,
                               String status, long durationMs, String errorCode) {
        InvocationHandle handle = CURRENT.get();
        if (handle == null || workflowService == null) {
            return;
        }
        try {
            Map<String, Object> request = new LinkedHashMap<>();
            request.put("tool", toolName);
            request.put("argumentsHashInput", arguments == null ? "" : arguments);
            workflowService.recordCall(
                    handle.invocationId(),
                    handle.attemptId(),
                    "TOOL",
                    "mcp",
                    toolName,
                    json(request),
                    result,
                    status,
                    durationMs,
                    null,
                    errorCode
            );
        } catch (Exception ignored) {
            // Observability failure must not mask the actual tool response.
        }
    }

    public void finish(InvocationHandle handle, boolean success,
                       long durationMs, String errorCode, String errorMessage) {
        try {
            if (handle == null || workflowService == null) {
                return;
            }
            if (!success) {
                workflowService.finishAttempt(
                        handle.attemptId(), "FAILED", durationMs, errorCode, errorMessage);
                workflowService.completeInvocation(handle.invocationId(), InvocationStatus.FAILED);
            }
        } finally {
            CURRENT.remove();
        }
    }

    private String json(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return String.valueOf(value);
        }
    }

    public record InvocationHandle(String invocationId, String attemptId) {
    }
}
