package uno.zhuchen.workflow.run;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import uno.zhuchen.workflow.run.entity.GraphArtifactEntity;
import uno.zhuchen.workflow.run.entity.GraphNodeInvocationEntity;
import uno.zhuchen.workflow.run.mapper.GraphArtifactMapper;
import uno.zhuchen.workflow.run.mapper.GraphNodeInvocationMapper;
import uno.zhuchen.workflow.run.mapper.GraphRunMapper;
import uno.zhuchen.workflow.run.mapper.PlanVersionMapper;
import uno.zhuchen.workflow.run.mapper.TripPlanMapper;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GraphPlanVersionConcurrencyTest {

    @Test
    void concurrentForkCompletionsAllocateDistinctDraftVersions() throws Exception {
        var dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:graph-plan-version-lock;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=15000",
                "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("db/dev/schema.sql")).execute(dataSource);
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        jdbc.update("""
                INSERT INTO trip_plan (id, user_id, created_at, updated_at)
                VALUES ('plan', 'owner', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """);
        for (String runId : List.of("initial", "first", "second")) {
            jdbc.update("""
                    INSERT INTO graph_run (id, plan_id, user_id, purpose, graph_version, status, input_json,
                                           reuse_plan_json, created_at)
                    VALUES (?, 'plan', 'owner', ?, 'v1', 'RUNNING', '{}', '{}', CURRENT_TIMESTAMP)
                    """, runId, "initial".equals(runId) ? "INITIAL" : "FORK");
        }
        GraphWorkflowService service = service(dataSource);
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transaction.executeWithoutResult(ignored -> service.finishRun("initial", "COMPLETED", false));
        String initialVersion = jdbc.queryForObject("""
                SELECT id FROM plan_version WHERE plan_id = 'plan' AND version_no = 1 AND status = 'completed'
                """, String.class);
        var executor = Executors.newFixedThreadPool(2);
        var firstInserted = new CountDownLatch(1);
        var allowFirstCommit = new CountDownLatch(1);
        var firstSessionId = new AtomicInteger();
        try {
            var first = executor.submit(() -> transaction.executeWithoutResult(ignored -> {
                firstSessionId.set(jdbc.queryForObject("SELECT SESSION_ID()", Integer.class));
                service.finishRun("first", "COMPLETED", false);
                firstInserted.countDown();
                waitFor(allowFirstCommit);
            }));
            waitFor(firstInserted);
            var second = executor.submit(() -> transaction.executeWithoutResult(ignored ->
                    service.finishRun("second", "COMPLETED", false)));
            await().atMost(Duration.ofSeconds(5)).until(() -> second.isDone() || jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM INFORMATION_SCHEMA.SESSIONS
                    WHERE SESSION_ID <> SESSION_ID() AND
                          (BLOCKER_ID = ? OR LOWER(EXECUTING_STATEMENT) LIKE 'insert into plan_version %'
                           OR LOWER(EXECUTING_STATEMENT) LIKE '%from trip_plan%for update%'))
                    """, Boolean.class, firstSessionId.get()));
            allowFirstCommit.countDown();
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
        } finally {
            allowFirstCommit.countDown();
            executor.shutdownNow();
        }
        assertThat(jdbc.queryForList("""
                SELECT version_no FROM plan_version WHERE plan_id = 'plan' AND status = 'draft'
                AND parent_version_id = ? ORDER BY version_no
                """, Integer.class, initialVersion)).containsExactly(2, 3);
        assertThat(jdbc.queryForObject("SELECT current_version_id FROM trip_plan WHERE id = 'plan'", String.class))
                .isEqualTo(initialVersion);
    }

    private static GraphWorkflowService service(DriverManagerDataSource dataSource) throws Exception {
        MybatisConfiguration config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(TripPlanMapper.class);
        config.addMapper(PlanVersionMapper.class);
        config.addMapper(GraphRunMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(config);
        var session = new SqlSessionTemplate(factory.getObject());

        GraphNodeInvocationMapper invocationMapper = mock(GraphNodeInvocationMapper.class);
        GraphNodeInvocationEntity invocation = new GraphNodeInvocationEntity();
        invocation.setOutputArtifactId("artifact");
        when(invocationMapper.selectList(any())).thenReturn(List.of(invocation));
        GraphArtifactMapper artifactMapper = mock(GraphArtifactMapper.class);
        GraphArtifactEntity artifact = new GraphArtifactEntity();
        artifact.setId("artifact");
        when(artifactMapper.selectById("artifact")).thenReturn(artifact);
        return new GraphWorkflowService(session.getMapper(TripPlanMapper.class),
                session.getMapper(PlanVersionMapper.class), session.getMapper(GraphRunMapper.class),
                null, invocationMapper, null, null, artifactMapper, null, null,
                mock(GraphArtifactCodec.class), null, null, new ObjectMapper());
    }

    private static void waitFor(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }
}
