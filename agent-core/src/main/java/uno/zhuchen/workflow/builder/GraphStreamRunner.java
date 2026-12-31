package uno.zhuchen.workflow.builder;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.NodeOutput;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;
import uno.zhuchen.agent.config.McpClientProperties;
import uno.zhuchen.agent.config.ModelRouter;
import uno.zhuchen.agent.core.memory.ChatMemory;
import uno.zhuchen.agent.core.memory.block.LongTermMemoryContextBuilder;
import uno.zhuchen.agent.core.memory.block.MemoryKeywordTrigger;
import uno.zhuchen.agent.core.memory.block.MemoryRawEventService;
import uno.zhuchen.agent.domain.dto.StreamChunk;
import uno.zhuchen.workflow.agent.BaseAgent;
import uno.zhuchen.workflow.run.GraphArtifactCodec;
import uno.zhuchen.workflow.run.GraphWorkflowService;
import uno.zhuchen.workflow.run.NodeCatalog;
import uno.zhuchen.workflow.run.model.GraphLaunchContext;
import uno.zhuchen.workflow.run.model.GraphReuseBinding;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;
import uno.zhuchen.workflow.state.WorkflowConstants;
import uno.zhuchen.workflow.state.ValidationReport;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Graph 流式执行器 — 实时事件推送版
 *
 * <p>使用 Sinks.Many 作为事件管道，Graph 在 boundedElastic 线程上串行执行，
 * 每步结果实时推入 sink。事件模型：
 * <ul>
 *   <li>框架每个节点完成时发射一个 NodeOutput</li>
 *   <li>收到 output 即知道该节点已完成 → 发射 node_status(node, "done")</li>
 *   <li>从 state 读取 next_node 映射到物理节点 → 发射 branch_taken + node_status(next, "running")</li>
 *   <li>最终节点（report）后不发射 running，后续由 graph 框架自然结束</li>
 * </ul>
 *
 * <p>事件序列:
 * <pre>
 *   session_init
 *     → graph_topology
 *     → node_status(manager, "running")        (来自 topology 的 startNode)
 *     → (node_status(node, "done")             (节点完成)
 *        → branch_taken(node, next, condition) (边激活)
 *        → node_status(next, "running"))ⁿ      (下一个节点开始)
 *     → (graph_iteration)?                     (回退时)
 *     → final
 * </pre>
 */
@Component
public class GraphStreamRunner {

    private static final Logger log = LoggerFactory.getLogger(GraphStreamRunner.class);

    private final TripPlanningGraphBuilder graphBuilder;
    private final ChatMemory chatMemory;
    private final ModelRouter modelRouter;
    private final LongTermMemoryContextBuilder memoryContextBuilder;
    private final MemoryRawEventService rawEventService;
    private final GraphWorkflowService graphWorkflowService;
    private final GraphArtifactCodec artifactCodec;
    /** 指向 mcp-server, 用于 Graph 报告自动沉淀进知识库(graph_report) */
    private final WebClient mcpClient;

    public GraphStreamRunner(TripPlanningGraphBuilder graphBuilder,
                             ChatMemory chatMemory,
                             ModelRouter modelRouter,
                             McpClientProperties mcp,
                             LongTermMemoryContextBuilder memoryContextBuilder,
                             MemoryRawEventService rawEventService,
                             GraphWorkflowService graphWorkflowService,
                             GraphArtifactCodec artifactCodec) {
        this.graphBuilder = graphBuilder;
        this.chatMemory = chatMemory;
        this.modelRouter = modelRouter;
        this.memoryContextBuilder = memoryContextBuilder;
        this.rawEventService = rawEventService;
        this.graphWorkflowService = graphWorkflowService;
        this.artifactCodec = artifactCodec;
        this.mcpClient = WebClient.builder().baseUrl(mcp.getServerUrl()).build();
    }

    /**
     * 执行 Graph 并返回实时 SSE 流
     */
    /**
     * 执行 Graph 并返回实时 SSE 流（带 traceId）
     *
     * @param traceId 链路追踪 ID（trace_id 优化 #8），用于贯穿 Graph 执行的所有日志
     *
     * <p>traceId 链路追踪: 本方法签名接收 traceId 后透传, 并通过
     * {@link uno.zhuchen.workflow.state.TripPlanningStateKeys#INPUT_TRACE_ID}
     * 写入 Graph state 供 BaseAgent.apply 读取. 不依赖 MDC/ThreadLocal.
     */
    public Flux<StreamChunk> runStream(String userId, String rawRequest, String conversationId, String traceId) {
        if (conversationId == null || conversationId.isBlank()) {
            conversationId = UUID.randomUUID().toString();
        }
        if (traceId == null || traceId.isBlank()) {
            traceId = UUID.randomUUID().toString().substring(0, 8);
        }
        GraphLaunchContext launch = graphWorkflowService.createInitialRun(
                userId, conversationId, rawRequest, traceId);
        return startRun(launch, userId, traceId);
    }

    public Flux<StreamChunk> runExisting(String userId, String runId, String traceId) {
        GraphLaunchContext launch = graphWorkflowService.launchContext(userId, runId);
        String trace = traceId == null || traceId.isBlank()
                ? UUID.randomUUID().toString().substring(0, 8) : traceId;
        return startRun(launch, userId, trace);
    }

    public Flux<StreamChunk> runForPlan(String userId, String planId, String rawRequest,
                                        String conversationId, String traceId) {
        String trace = traceId == null || traceId.isBlank()
                ? UUID.randomUUID().toString().substring(0, 8) : traceId;
        GraphLaunchContext launch = graphWorkflowService.createPlanRun(
                userId, planId, rawRequest, conversationId, trace);
        return startRun(launch, userId, trace);
    }

    private Flux<StreamChunk> startRun(GraphLaunchContext launch, String userId, String traceId) {
        Sinks.Many<StreamChunk> sink = Sinks.many().unicast().onBackpressureBuffer();
        long startMs = System.currentTimeMillis();

        publish(launch.getRunId(), sink, StreamChunk.sessionInit(
                launch.getConversationId(), traceId, launch.getRunId(), launch.getPlanId()));
        publish(launch.getRunId(), sink, buildTopologyEvent(launch.getConversationId()));

        Mono.fromRunnable(() -> runGraphAndEmit(launch, userId, traceId, sink))
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe(null,
                        err -> {
                            log.error("[traceId={}] [GraphStreamRunner] 异步异常: {}",
                                    traceId, err.getMessage(), err);
                            long asyncDuration = System.currentTimeMillis() - startMs;
                            publish(launch.getRunId(), sink, StreamChunk.error(
                                    launch.getConversationId(),
                                    "Graph 执行异常: " + err.getMessage(), asyncDuration));
                            sink.tryEmitComplete();
                        },
                        () -> { /* sink 已在 runGraphAndEmit 中完成 */ });

        return sink.asFlux();
    }

    /**
     * 同步执行 Graph 并实时发射事件到 sink
     */
    private void runGraphAndEmit(GraphLaunchContext launch, String userId, String traceId,
                                  Sinks.Many<StreamChunk> sink) {
        String rawRequest = launch.getRawRequest();
        String conversationId = launch.getConversationId();
        String runId = launch.getRunId();
        // 单一错误发射入口:doOnError / catch / subscribe 三条路径之间用 AtomicBoolean 把关,
        // 避免同一个异常被推三次 error 事件 (C5 修复)
        AtomicBoolean errorEmitted = new AtomicBoolean(false);
        long startMs = System.currentTimeMillis();
        try {
            chatMemory.claim(userId, conversationId, "graph", modelRouter.resolveModelName(null));
            CompiledGraph graph = graphBuilder.build(chunk -> {
                chunk.setConversationId(conversationId);
                publish(runId, sink, chunk);
            });

            Map<String, Object> input = new HashMap<>();
            input.put(TripPlanningStateKeys.INPUT_RAW_REQUEST, rawRequest);
            input.put(TripPlanningStateKeys.INPUT_CONVERSATION_ID, conversationId);
            input.put(TripPlanningStateKeys.INPUT_TRACE_ID, traceId);
            input.put(TripPlanningStateKeys.INPUT_RUN_ID, runId);
            input.put(TripPlanningStateKeys.INPUT_USER_ID, userId);
            input.put(TripPlanningStateKeys.INPUT_REUSE_OUTPUTS, launch.getReuseBindings());
            if (!launch.getEntityRemovalOutputs().isEmpty()) {
                input.put(TripPlanningStateKeys.INPUT_ENTITY_REMOVAL_OUTPUTS, launch.getEntityRemovalOutputs());
            }
            if (launch.getConstraintsOverride() != null) {
                input.put(TripPlanningStateKeys.INPUT_CONSTRAINTS_OVERRIDE,
                        launch.getConstraintsOverride());
            }
            try {
                String memorySection = memoryContextBuilder.render(userId);
                if (memorySection != null && !memorySection.isBlank()) {
                    input.put(TripPlanningStateKeys.INPUT_USER_MEMORY, memorySection);
                }
            } catch (Exception e) {
                log.warn("[traceId={}] [GraphStreamRunner] 加载长期记忆失败: {}", traceId, e.getMessage());
            }

            RunnableConfig config = RunnableConfig.builder()
                    .threadId(runId)
                    .build();

            // 初始状态：startNode（manager）开始运行
            publish(runId, sink, StreamChunk.nodeStatus("manager", "running", conversationId));

            // 迭代跟踪 + 并行 join 计数
            AtomicInteger lastIteration = new AtomicInteger(0);
            AtomicInteger parallelCompletionCount = new AtomicInteger(0);

            // 逐个处理 Graph 节点输出
            graph.stream(input, config)
                    .doOnNext(output -> {
                        persistNodeOutput(launch, output, sink);
                        processOutput(runId, output, conversationId,
                                lastIteration, parallelCompletionCount, sink);
                    })
                    .doOnError(err -> {
                        // 不在这里发射 error 事件，统一交给下方 catch 块 (C5 修复)
                        log.debug("[traceId={}] [GraphStreamRunner] Graph stream 异常已上抛: {}",
                                traceId, err.getMessage());
                    })
                    .blockLast();

            // Graph 正常结束: 先落库(可回看/续聊), 再沉淀到知识库, 最后发射最终报告事件(M1)
            String finalReport = extractReport(graph, config, traceId);
            boolean validationWarning = validationWarning(graph, config);
            String runStatus = validationWarning ? "COMPLETED_WITH_WARNINGS" : "COMPLETED";
            graphWorkflowService.finishRun(runId, runStatus, validationWarning);
            persistGraph(userId, conversationId, rawRequest, finalReport, traceId);
            remember(userId, conversationId, rawRequest);
            precipitateReport(conversationId, finalReport);
            publish(runId, sink, StreamChunk.final_(conversationId, finalReport,
                    System.currentTimeMillis() - startMs));

        } catch (Exception e) {
            log.error("[traceId={}] [GraphStreamRunner] Graph 执行异常: {}", traceId, e.getMessage(), e);
            graphWorkflowService.finishRun(runId, "FAILED", false);
            if (errorEmitted.compareAndSet(false, true)) {
                publish(runId, sink, StreamChunk.error(conversationId,
                        "Graph 执行失败: " + e.getMessage(),
                        System.currentTimeMillis() - startMs));
            }
        } finally {
            sink.tryEmitComplete();
        }
    }

    private void persistNodeOutput(GraphLaunchContext launch, NodeOutput output,
                                   Sinks.Many<StreamChunk> sink) {
        String nodeId = output.node();
        if (nodeId == null || nodeId.startsWith("__") || "parallel_group".equals(nodeId)) {
            return;
        }
        String runId = launch.getRunId();
        String conversationId = launch.getConversationId();
        String agentName = NodeCatalog.descriptor(nodeId).agentName();
        GraphReuseBinding binding = launch.getReuseBindings() == null
                ? null : launch.getReuseBindings().get(agentName);
        if (binding != null) {
            graphWorkflowService.recordReusedNode(runId, nodeId, binding.artifactId());
            publish(runId, sink, StreamChunk.nodeReused(
                    nodeId, binding.artifactId(), conversationId));
            return;
        }
        Map<String, Object> extracted = artifactCodec.extractOutput(nodeId, output.state());
        String payload = artifactCodec.encode(nodeId, extracted);
        String artifactId = graphWorkflowService.completeLatestWithArtifact(
                runId, nodeId, payload);
        publish(runId, sink, StreamChunk.artifactSaved(
                nodeId, artifactId, artifactCodec.contentHash(payload), conversationId));
    }

    private void remember(String userId, String conversationId, String rawRequest) {
        try {
            if (MemoryKeywordTrigger.matches(rawRequest)) {
                rawEventService.appendKeyword(userId, conversationId, rawRequest);
            }
        } catch (Exception e) {
            log.warn("[GraphStreamRunner] 长期记忆入队失败: userId={}, conversationId={}, error={}",
                    userId, conversationId, e.getMessage());
        }
    }

    /**
     * 处理单个节点输出 — 框架在每个节点完成后 emit 一个 NodeOutput
     *
     * <p>处理逻辑（按节点类型分三支）：
     * <ul>
     *   <li>当前节点完成 → {@code node_status(node, "done")}</li>
     *   <li>{@code parallel_group} 完成 → 显式 fan-out 到 route + itinerary,
     *       各发 {@code branch_taken} + {@code node_status(running)}</li>
     *   <li>{@code route} / {@code itinerary} 完成 → 累加计数;达到 2 时对称发两条 join 边
     *       + {@code node_status(budget, running)},count<2 时不发任何 join 事件</li>
     *   <li>其他节点（manager / budget / validation / report）→ 走常规 resolveNextRunning</li>
     *   <li>检测迭代计数变化 → {@code graph_iteration}</li>
     * </ul>
     */
    private void processOutput(String runId, NodeOutput output, String conversationId,
                                AtomicInteger lastIteration,
                                AtomicInteger parallelCompletionCount,
                                Sinks.Many<StreamChunk> sink) {
        String node = output.node();
        if (node == null || node.startsWith("__")) return;

        OverAllState outputState = output.state();

        // 0. parallel_group 完成时重置并行计数器,新一轮并行重新计数
        if ("parallel_group".equals(node)) {
            parallelCompletionCount.set(0);
        }

        // 1. 当前节点完成
        publish(runId, sink, StreamChunk.nodeStatus(node, "done", conversationId));

        // ───────── 分支 A:parallel_group 完成 → fan-out 两路并行 ─────────
        if ("parallel_group".equals(node)) {
            // 两条 fan-out 边同时点亮,前端 DAG 立即可见
            publish(runId, sink, StreamChunk.branchTaken(
                    "parallel_group", "route", "fanout_route", conversationId));
            publish(runId, sink, StreamChunk.nodeStatus("route", "running", conversationId));
            publish(runId, sink, StreamChunk.branchTaken(
                    "parallel_group", "itinerary", "fanout_itinerary", conversationId));
            publish(runId, sink, StreamChunk.nodeStatus("itinerary", "running", conversationId));
            // fan-out 跳过常规 next-node 解析,直接返回
            emitIterationIfChanged(runId, outputState, lastIteration, conversationId, sink);
            return;
        }

        // ───────── 分支 B:并行节点 done(route / itinerary) → join 判定 ─────────
        boolean isParallelNode = "route".equals(node) || "itinerary".equals(node);
        if (isParallelNode) {
            parallelCompletionCount.incrementAndGet();
            if (parallelCompletionCount.get() >= 2) {
                // 两边都完成,触发 join:对称发两条 join 边 + budget running
                publish(runId, sink, StreamChunk.branchTaken(
                        "route", "budget", "joined", conversationId));
                publish(runId, sink, StreamChunk.branchTaken(
                        "itinerary", "budget", "joined", conversationId));
                publish(runId, sink, StreamChunk.nodeStatus("budget", "running", conversationId));
            }
            // count<2 时不发任何 join/budget 事件,等待另一边
            return;
        }

        // ───────── 分支 C:其他节点 → 常规 next-node 路由 ─────────
        String nextPhysical = resolveNextRunning(node, outputState);
        if (!nextPhysical.isEmpty()) {
            String condition = resolveConditionLabel(node, nextPhysical, outputState);
            publish(runId, sink, StreamChunk.branchTaken(
                    node, nextPhysical, condition, conversationId));
            publish(runId, sink, StreamChunk.nodeStatus(nextPhysical, "running", conversationId));
        }

        // iteration 跟踪（Manager 回退场景）
        emitIterationIfChanged(runId, outputState, lastIteration, conversationId, sink);
    }

    /**
     * 检测 iteration_count 变化并发射 graph_iteration 事件
     */
    private void emitIterationIfChanged(String runId, OverAllState outputState, AtomicInteger lastIteration,
                                         String conversationId, Sinks.Many<StreamChunk> sink) {
        if (outputState == null) return;
        int currentIteration = outputState.value(TripPlanningStateKeys.CONTROL_ITERATION_COUNT)
                .map(v -> ((Number) v).intValue())
                .orElse(0);
        int previousIteration = lastIteration.get();
        if (currentIteration > previousIteration) {
            lastIteration.set(currentIteration);
            // iteration_count=1 表示首次进入 WorkerGroup, 不是一次回退.
            if (previousIteration == 0 && currentIteration == 1) return;
            String reason = outputState.value(TripPlanningStateKeys.CONTROL_WARNINGS)
                    .map(Object::toString)
                    .orElse("第 " + currentIteration + " 次回退");
            publish(runId, sink, StreamChunk.graphIteration(
                    currentIteration, WorkflowConstants.MAX_ITERATIONS, reason, conversationId));
        }
    }

    /**
     * 从当前节点 + state.next_node 确定下一个物理节点
     *
     * <p>对固定边直接返回；对条件边（manager / validation）查 state。
     * <p>并行节点（route / itinerary）的 join 由调用方根据 parallelCompletionCount 控制,
     * 本方法总是返回 "budget" 让框架语义正确,调用方在未达到 join 阈值时不会发射 running 事件。
     */
    private String resolveNextRunning(String fromNode, OverAllState state) {
        // ── 固定边 ──
        switch (fromNode) {
            case "route":     return "budget";   // join 到 budget,实际触发由调用方根据并行计数控制
            case "itinerary": return "budget";   // 同上
            case "budget":    return "validation";
            case "report":    return ""; // → END
        }

        // ── 条件边：需要读 state.next_node ──
        if (state == null) return "";
        String nextNode = state.value(TripPlanningStateKeys.CONTROL_NEXT_NODE)
                .map(Object::toString)
                .orElse("");

        if ("manager".equals(fromNode)) {
            return switch (nextNode) {
                case "worker_group" -> "parallel_group";  // 虚拟 fan-out 入口
                case "route"        -> "route";            // 部分重跑 route
                case "itinerary"    -> "itinerary";        // 部分重跑 itinerary
                case "budget"       -> "budget";
                case "first"        -> "manager";
                case "report"       -> "report";
                default -> "";
            };
        }
        if ("validation".equals(fromNode)) {
            return "report".equals(nextNode) ? "report" : "manager";
        }
        return "";
    }

    /**
     * 确定条件边标签（如 "confirmed" / "passed" / "failed" 等）
     */
    private String resolveConditionLabel(String from, String to, OverAllState state) {
        if ("manager".equals(from)) {
            if (state == null) return "";
            String nextNode = state.value(TripPlanningStateKeys.CONTROL_NEXT_NODE)
                    .map(Object::toString)
                    .orElse("");
            return switch (nextNode) {
                case "worker_group" -> "confirmed";
                case "route"        -> "retry_route";
                case "itinerary"    -> "retry_itinerary";
                case "budget"       -> "retry_budget";
                case "first"        -> "reject";
                case "report"       -> "give_up";
                default -> nextNode;
            };
        }
        if ("validation".equals(from)) {
            return "report".equals(to) ? "passed" : "failed";
        }
        if ("parallel_group".equals(from)) {
            // fan-out 到 route / itinerary 两个分支都是无条件触发
            return "route".equals(to) ? "fanout_route" : "fanout_itinerary";
        }
        // route / itinerary → budget 的 join 边
        if ("route".equals(from) || "itinerary".equals(from)) {
            return "joined";
        }
        return "";
    }

    /**
     * 从 Graph state 提取最终报告
     */
    private String extractReport(CompiledGraph graph, RunnableConfig config, String traceId) {
        try {
            OverAllState state = graph.getState(config).state();
            Object report = state.value(TripPlanningStateKeys.OUTPUT_FINAL_REPORT).orElse(null);
            return report != null ? report.toString() : "(无报告)";
        } catch (Exception e) {
            log.warn("[traceId={}] [GraphStreamRunner] 提取报告失败: {}", traceId, e.getMessage());
            return "(报告提取失败)";
        }
    }

    /**
     * 将 Graph 规划会话落库: 用户请求 + 最终报告, 模式记 graph, 模型记注册表默认模型(M1).
     *
     * <p>此前 Graph 路径零 chatMemory 调用, 规划会话全程不留痕; 落库后前端可回看/续聊.
     * 落库失败仅记日志, 不阻断事件发射.
     */
    private void persistGraph(String userId, String conversationId, String rawRequest,
                              String report, String traceId) {
        try {
            List<Message> messages = List.of(
                    new UserMessage(rawRequest),
                    new AssistantMessage(report));
            chatMemory.save(userId, conversationId, messages, traceId,
                    modelRouter.resolveModelName(null), "graph");
            log.info("[traceId={}] Graph 规划已落库: conversationId={}", traceId, conversationId);
        } catch (Exception e) {
            log.warn("[traceId={}] [GraphStreamRunner] Graph 落库失败: {}", traceId, e.getMessage());
        }
    }

    /**
     * 将 Graph 最终报告自动沉淀进知识库(sourceType=graph_report, sourceRef=conversationId).
     *
     * <p>打通"规划报告 → 知识库 → 被 knowledgeSearch 复用"闭环; 异步 best-effort,
     * 失败仅记日志不阻断 Graph 主流程(与报告落库解耦).
     */
    private void precipitateReport(String conversationId, String report) {
        if (report == null || report.isBlank()) {
            return;
        }
        try {
            String title = report.length() > 60 ? report.substring(0, 60) + "…" : report;
            Map<String, Object> body = new HashMap<>();
            body.put("title", title);
            body.put("content", report);
            body.put("sourceType", "graph_report");
            body.put("sourceRef", conversationId);
            mcpClient.post().uri("/api/knowledge/documents")
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .retrieve().bodyToMono(String.class)
                    .subscribe(null,
                            err -> log.warn("[GraphStreamRunner] Graph 报告沉淀失败: conversationId={}, error={}",
                                    conversationId, err.getMessage()));
        } catch (Exception e) {
            log.warn("[GraphStreamRunner] Graph 报告沉淀异常: conversationId={}, error={}",
                    conversationId, e.getMessage());
        }
    }

    // ============ 拓扑定义 ============

    /**
     * 构建 graph_topology 事件
     *
     * <p>拓扑结构与 {@link TripPlanningGraphBuilder} 保持同步（并行版）：
     * manager → parallel_group → {route, itinerary} → budget → validation → report
     */
    private StreamChunk buildTopologyEvent(String conversationId) {
        List<Map<String, Object>> nodes = new ArrayList<>();

        nodes.add(nodeDef("manager",        "主管",       "supervisor", "提取需求约束，决策回退/重试"));
        nodes.add(nodeDef("parallel_group", "并行中转",   "fanout",     "虚拟 fan-out 节点,触发 Route + Itinerary 并行"));
        nodes.add(nodeDef("route",          "路线",       "worker",     "规划交通路线方案"));
        nodes.add(nodeDef("itinerary",      "行程",       "worker",     "编排每日景点和活动"));
        nodes.add(nodeDef("budget",         "预算",       "worker",     "精算分解各项费用"));
        nodes.add(nodeDef("validation",     "校验",       "validator",  "检查预算/约束是否满足"));
        nodes.add(nodeDef("report",         "报告",       "report",     "生成最终旅行报告"));

        List<Map<String, Object>> edges = new ArrayList<>();
        edges.add(edgeDef("__start__",       "manager",        "",        List.of()));
        edges.add(edgeDef("manager",         "parallel_group", "确认",    List.of("worker_group")));
        edges.add(edgeDef("manager",         "route",          "重试路线", List.of("route")));
        edges.add(edgeDef("manager",         "itinerary",      "重试行程", List.of("itinerary")));
        edges.add(edgeDef("manager",         "budget",         "重试预算", List.of("budget")));
        edges.add(edgeDef("manager",         "manager",        "重提取",  List.of("first")));
        edges.add(edgeDef("manager",         "report",         "放弃",    List.of("report")));
        // parallel_group fan-out:无条件下发到 route 和 itinerary
        edges.add(edgeDef("parallel_group", "route",          "fan-out",  List.of()));
        edges.add(edgeDef("parallel_group", "itinerary",      "fan-out",  List.of()));
        // route / itinerary → budget 并行 join
        edges.add(edgeDef("route",          "budget",         "join",     List.of()));
        edges.add(edgeDef("itinerary",      "budget",         "join",     List.of()));
        edges.add(edgeDef("budget",         "validation",     "",         List.of()));
        edges.add(edgeDef("validation",     "report",         "通过",     List.of("report")));
        edges.add(edgeDef("validation",     "manager",        "失败",     List.of("manager")));
        edges.add(edgeDef("report",         "__end__",        "",         List.of()));

        return StreamChunk.graphTopology(nodes, edges, "manager", "report", conversationId);
    }

    private static Map<String, Object> nodeDef(String id, String label, String type, String description) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("label", label);
        m.put("type", type);
        m.put("description", description);
        try {
            var contract = NodeCatalog.descriptor(id);
            m.put("version", contract.nodeVersion());
            m.put("cacheable", contract.cacheable());
            m.put("reads", contract.projections());
            m.put("writes", contract.outputArtifacts().stream()
                    .map(artifact -> artifact.value()).toList());
        } catch (IllegalArgumentException ignored) {
            // 虚拟 fan-out 节点不属于持久化节点目录
        }
        return m;
    }

    private static Map<String, Object> edgeDef(String from, String to, String label, List<String> conditions) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("from", from);
        m.put("to", to);
        m.put("label", label);
        m.put("conditions", conditions);
        return m;
    }

    // ============ 安全发射 ============

    private boolean validationWarning(CompiledGraph graph, RunnableConfig config) {
        try {
            OverAllState state = graph.getState(config).state();
            ValidationReport report = state.value(TripPlanningStateKeys.VALIDATION_REPORT)
                    .filter(ValidationReport.class::isInstance)
                    .map(ValidationReport.class::cast)
                    .orElse(null);
            return report != null && !Boolean.TRUE.equals(report.getPassed());
        } catch (Exception e) {
            log.warn("[GraphStreamRunner] 读取校验状态失败: {}", e.getMessage());
            return true;
        }
    }

    private void publish(String runId, Sinks.Many<StreamChunk> sink, StreamChunk event) {
        synchronized (sink) {
            event.setRunId(runId);
            try {
                graphWorkflowService.appendEvent(runId, event);
            } catch (Exception e) {
                log.error("[GraphStreamRunner] 持久化事件失败: runId={}, type={}, error={}",
                        runId, event.getType(), e.getMessage());
            }
            safelyEmit(sink, event);
        }
    }

    private static void safelyEmit(Sinks.Many<StreamChunk> sink, StreamChunk event) {
        Sinks.EmitResult result;
        synchronized (sink) {
            result = sink.tryEmitNext(event);
        }
        if (result != Sinks.EmitResult.OK) {
            log.warn("[GraphStreamRunner] 事件发射失败: type={}, result={}", event.getType(), result);
        }
    }
}
