package uno.zhuchen.workflow.run;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import uno.zhuchen.agent.common.exception.NotFoundException;
import uno.zhuchen.workflow.run.entity.FactRecordEntity;
import uno.zhuchen.workflow.run.entity.GraphArtifactEntity;
import uno.zhuchen.workflow.run.entity.GraphNodeAttemptEntity;
import uno.zhuchen.workflow.run.entity.GraphNodeCallEntity;
import uno.zhuchen.workflow.run.entity.GraphNodeInvocationEntity;
import uno.zhuchen.workflow.run.entity.GraphRunEntity;
import uno.zhuchen.workflow.run.mapper.FactRecordMapper;
import uno.zhuchen.workflow.run.mapper.GraphArtifactMapper;
import uno.zhuchen.workflow.run.mapper.GraphNodeAttemptMapper;
import uno.zhuchen.workflow.run.mapper.GraphNodeCallMapper;
import uno.zhuchen.workflow.run.mapper.GraphNodeInvocationMapper;
import uno.zhuchen.workflow.run.mapper.GraphRunMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GraphTraceExportServiceTest {

    @Mock private GraphRunMapper runMapper;
    @Mock private GraphNodeInvocationMapper invocationMapper;
    @Mock private GraphNodeAttemptMapper attemptMapper;
    @Mock private GraphNodeCallMapper callMapper;
    @Mock private GraphArtifactMapper artifactMapper;
    @Mock private FactRecordMapper factMapper;

    private GraphTraceExportService service;
    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper().findAndRegisterModules();
        GraphArtifactCodec codec = new GraphArtifactCodec(
                mapper, new NodeFingerprintService(), new PlanEntityIdentityService());
        service = new GraphTraceExportService(
                runMapper, invocationMapper, attemptMapper, callMapper,
                artifactMapper, factMapper, codec, null, mapper);
    }

    @Test
    void rejectsTraceExportOwnedByAnotherUser() {
        GraphRunEntity run = run("run-1", "u-2");
        when(runMapper.selectById("run-1")).thenReturn(run);

        assertThatThrownBy(() -> service.export("u-1", "run-1"))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void exportsStartClosureSanitizesSecretsAndSkipsParentPrompt() throws Exception {
        GraphRunEntity run = run("run-1", "u-1");
        run.setParentRunId("parent-1");
        run.setBasePlanVersionId("version-1");
        run.setReusePlanJson("{\"RouteAgent\":\"reuse-route\"}");
        run.setContextSnapshotJson("{\"memoryVersion\":\"m1\"}");
        run.setInputJson("""
                {"rawRequest":"北京3天 api_key=secret-request",
                 "mutations":[{"type":"UPDATE_CONSTRAINT","changes":{"budget":4000}}]}
                """);
        when(runMapper.selectById("run-1")).thenReturn(run);
        when(runMapper.selectById("parent-1")).thenReturn(run("parent-1", "u-1"));

        GraphArtifactEntity reused = artifact("reuse-route", "parent-1", "route",
                "{\"route\":{\"summary\":\"safe\",\"token\":\"secret-artifact\"}}");
        when(artifactMapper.selectById("reuse-route")).thenReturn(reused);
        when(artifactMapper.selectList(any())).thenReturn(List.of());

        GraphNodeInvocationEntity invocation = new GraphNodeInvocationEntity();
        invocation.setId("inv-1");
        invocation.setRunId("run-1");
        invocation.setNodeId("route");
        invocation.setInvocationNo(1);
        invocation.setInvocationKey("route");
        when(invocationMapper.selectList(any())).thenReturn(List.of(invocation));

        GraphNodeAttemptEntity attempt = new GraphNodeAttemptEntity();
        attempt.setId("attempt-1");
        attempt.setInvocationId("inv-1");
        attempt.setAttemptNo(1);
        when(attemptMapper.selectList(any())).thenReturn(List.of(attempt));

        GraphNodeCallEntity call = new GraphNodeCallEntity();
        call.setId("call-1");
        call.setInvocationId("inv-1");
        call.setAttemptId("attempt-1");
        call.setCallIndex(1);
        call.setCallType("MODEL");
        call.setModelOrToolName("fixture-model");
        call.setRequestHash("a".repeat(64));
        call.setRequestJson("{\"apiKey\":\"secret-key\"}");
        call.setResponseJson("Cookie: session=secret-cookie; normal output");
        call.setTokenUsageJson("{\"csrfToken\":\"secret-csrf\"}");
        call.setStatus("SUCCESS");
        when(callMapper.selectList(any())).thenReturn(List.of(call));

        when(factMapper.selectList(any())).thenReturn(List.of(
                fact("fact-current", "run-1"),
                fact("fact-parent", "parent-1")));

        Map<String, Object> exported = service.export("u-1", "run-1");
        @SuppressWarnings("unchecked")
        Map<String, Object> bundle = (Map<String, Object>) exported.get("fixtureBundle");
        @SuppressWarnings("unchecked")
        Map<String, Object> caseData = (Map<String, Object>) exported.get("case");
        String serialized = mapper.writeValueAsString(exported);

        assertThat((List<?>) bundle.get("artifacts")).hasSize(1);
        assertThat((List<?>) bundle.get("calls")).hasSize(1);
        assertThat((List<?>) bundle.get("facts")).hasSize(2);
        assertThat(bundle.get("reusedNodes")).isEqualTo(List.of("route"));
        assertThat(bundle.get("rerunNodes")).isEqualTo(List.of());
        assertThat(((Map<?, ?>) bundle.get("startState")).get("reusePlan"))
                .isEqualTo(Map.of("route", "reuse-route"));
        assertThat(((Map<?, ?>) caseData.get("replay")).get("strict")).isEqualTo(true);
        assertThat(serialized)
                .doesNotContain("secret-request")
                .doesNotContain("secret-cookie")
                .doesNotContain("secret-key")
                .doesNotContain("secret-artifact")
                .doesNotContain("secret-csrf");
        assertThat(serialized).doesNotContain("parentPrompt");
    }

    private static GraphRunEntity run(String id, String userId) {
        GraphRunEntity run = new GraphRunEntity();
        run.setId(id);
        run.setUserId(userId);
        run.setConversationId("00000000-0000-0000-0000-000000000001");
        run.setPurpose("REVISE");
        run.setGraphVersion("v1");
        run.setStatus("FAILED");
        run.setInputJson("{\"rawRequest\":\"北京3天\"}");
        run.setContextSnapshotJson("{}");
        run.setReusePlanJson("{}");
        run.setCreatedAt(LocalDateTime.now());
        return run;
    }

    private static GraphArtifactEntity artifact(String id, String runId, String node,
                                                String payload) {
        GraphArtifactEntity artifact = new GraphArtifactEntity();
        artifact.setId(id);
        artifact.setRunId(runId);
        artifact.setNodeId(node);
        artifact.setArtifactType(node);
        artifact.setSchemaVersion("v1");
        artifact.setContentHash("b".repeat(64));
        artifact.setPayloadJson(payload);
        artifact.setCreatedAt(LocalDateTime.now());
        return artifact;
    }

    private static FactRecordEntity fact(String id, String runId) {
        FactRecordEntity fact = new FactRecordEntity();
        fact.setId(id);
        fact.setUserId("u-1");
        fact.setLogicalKey("weather:beijing");
        fact.setVersion(1);
        fact.setFactKind("weather");
        fact.setScopeJson("{\"_runId\":\"" + runId + "\",\"city\":\"北京\"}");
        fact.setValueJson("{\"temperature\":20}");
        fact.setSourceType("live_tool");
        fact.setSourceRef("amapWeather");
        fact.setValidityStatus("fresh");
        fact.setConfidence("verified");
        fact.setFetchedAt(LocalDateTime.now());
        fact.setCreatedAt(LocalDateTime.now());
        return fact;
    }
}
