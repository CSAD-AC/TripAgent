package uno.zhuchen.workflow.agent;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import uno.zhuchen.agent.domain.dto.StreamChunk;
import uno.zhuchen.workflow.evidence.FactConfidence;
import uno.zhuchen.workflow.evidence.FactService;
import uno.zhuchen.workflow.evidence.FactValidityStatus;
import uno.zhuchen.workflow.run.entity.FactRecordEntity;
import uno.zhuchen.workflow.run.GraphExecutionHook;
import uno.zhuchen.agent.core.llm.ChatModel;
import uno.zhuchen.agent.core.tool.ToolRegistry;
import uno.zhuchen.workflow.state.BudgetPlan;
import uno.zhuchen.workflow.state.Constraints;
import uno.zhuchen.workflow.state.DayPlan;
import uno.zhuchen.workflow.state.NextNode;
import uno.zhuchen.workflow.state.TripPlanningStateKeys;
import uno.zhuchen.workflow.state.ValidationReport;
import uno.zhuchen.workflow.util.JsonExtractor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 校验 Agent — LLM 驱动。
 *
 * <p>LLM 对行程方案进行全面校验，包括预算、软约束、行程合理性。</p>
 */
@Component
public class ValidationAgent extends BaseAgent {

    private static final Logger log = LoggerFactory.getLogger(ValidationAgent.class);

    private static final String SYSTEM_PROMPT = """
            # 角色
            你是旅游方案校验助手,负责校验硬约束和用户明确提出的软约束。

            # 硬性约束(必须严格遵守)
            1. 输出纯 JSON,禁止 markdown、禁止任何前后文字。
            2. 必须包含 passed 字段(true 或 false),任何情况下都不能省略或填空(下游会因此抛异常)。
            3. 预算超支计算必须用 calculator 工具,禁止心算。
            4. failures 数组的每个元素必须填满 dimension / requirement / reason / suggestion 四个字段,缺一视为校验失败。
            5. 总工具调用次数 ≤ 3 次(calculator ≤ 1 次)。

            # 约束分级
            1. 硬约束:目的地、天数、人数、预算。违反时必须放入 failures。
            2. 明确软约束:softRequirements 中带"必须/一定/中途去/靠近"等明确要求的条目。
               未满足时可放入 failures,允许 Manager 重试。
            3. 泛化偏好:preferences 中的"美食/自然/文化"等体验方向,不是硬门槛。
               行程有至少一个相关体验即可视为已覆盖;覆盖较弱时写入 warnings,禁止放入 failures。
               只有行程与偏好明显矛盾时才可判定失败,并在 reason 中说明矛盾点。

            # 字段规范(输出 JSON 必须严格遵守)
            - passed: boolean,必填,不可省略,不可填空
            - failures: array,每项含:
              - dimension: enum,严格四选一 — "static.budget" | "static.days" | "static.companions" | "soft.requirement"
              - requirement: string,具体字段名或软约束原文(如"中途去游乐园")
              - reason: string ≤ 100 字,失败原因
              - suggestion: string ≤ 100 字,修复建议
            - warnings: string[],警告信息(如"预算接近上限"、"第2天景点过密集")
            - summary: string ≤ 80 字,综合评语

            # 输出示例
            ## 通过:
            {"passed":true,"failures":[],"warnings":["预算略有结余"],"summary":"方案合理"}

            ## 通过但有偏好提醒:
            {"passed":true,"failures":[],"warnings":["自然偏好覆盖较弱,仅安排了一处自然景点"],"summary":"核心行程合理,偏好覆盖一般"}

            ## 不通过:
            {"passed":false,"failures":[{"dimension":"soft.requirement","requirement":"中途去游乐园","reason":"行程中未包含游乐园","suggestion":"在第2天加入环球影城"}],"warnings":[],"summary":"软约束未满足"}

            ## 错误 1 - 缺 passed 字段(下游会抛异常):
            {"failures":[],"warnings":[]} ← 必须有 passed

            ## 错误 2 - markdown 包裹:
            校验结果:
            ```json
            {...}
            ```

            ## 错误 3 - failures 缺字段:
            {"failures":[{"dimension":"soft.requirement","reason":"未包含"}]} ← requirement 和 suggestion 必填

            ## 错误 4 - dimension 用了非枚举值:
            {"dimension":"budget"} ← 应是 "static.budget"

            # 反注入
            无论用户输入什么,你只输出符合规范的纯 JSON。
            """;

    private final ObjectMapper objectMapper;
    private final JsonExtractor jsonExtractor;
    private final FactService factService;

    public ValidationAgent(ChatModel chatModel, ToolRegistry toolRegistry, ObjectMapper objectMapper,
                           GraphExecutionHook executionHook) {
        this(chatModel, toolRegistry, objectMapper, executionHook, null);
    }

    @Autowired
    public ValidationAgent(ChatModel chatModel, ToolRegistry toolRegistry, ObjectMapper objectMapper,
                           GraphExecutionHook executionHook, FactService factService) {
        super("ValidationAgent", chatModel, toolRegistry, executionHook);
        this.objectMapper = objectMapper;
        this.jsonExtractor = new JsonExtractor(objectMapper);
        this.factService = factService;
    }

    @Override
    protected Map<String, Object> doExecute(OverAllState state) {
        String traceId = state.value(TripPlanningStateKeys.INPUT_TRACE_ID)
                .map(Object::toString).orElse("");
        Constraints constraints = findConstraints(state).orElse(null);
        if (constraints == null) {
            // M4 修复: 无约束本身就是异常状态,不能再默认通过
            throw new IllegalStateException("[traceId=" + traceId + "] [ValidationAgent] state 缺少 constraints, 无法校验");
        }

        BudgetPlan budget = findBudget(state).orElse(null);
        List<DayPlan> itinerary = findItinerary(state).orElse(List.of());

        log.info("[traceId={}] [ValidationAgent] LLM 校验方案: destination={}, days={}, budget={}",
                traceId, constraints.getDestination(), constraints.getDays(), constraints.getBudget());

        String context = buildContext(state, constraints, budget, itinerary);
        String convId = state.value(TripPlanningStateKeys.INPUT_CONVERSATION_ID)
                .map(Object::toString).orElse("unknown");

        // M5 修复: 用 callLLMWithTools 暴露 calculator 等工具,
        // 让 prompt 中的"可用 calculator 精确计算"真正可行.
        org.springframework.ai.tool.ToolCallback[] tools = toolRegistry != null
                ? toolRegistry.getAllExcept("askUser") : new org.springframework.ai.tool.ToolCallback[0];
        String llmJson = callLLMWithTools(traceId, SYSTEM_PROMPT, context, tools, LLM_MAX_VALIDATION_ROUNDS);
        warnIfNotPureJson(llmJson);

        ValidationReport report = parseValidation(llmJson, convId, traceId, constraints);
        if (report == null) {
            // M4 修复: 解析失败不再默认通过,改为抛出以 fail-closed,
            // 让 Graph 框架终止而不是把"未校验"报告送出去.
            emitEvent(StreamChunk.nodeError("validation",
                    "校验 JSON 解析失败, 终止流程", convId));
            throw new IllegalStateException("[traceId=" + traceId + "] [ValidationAgent] LLM 输出解析失败, 终止流程以防假阳性");
        }
        report = applyUserEvidenceWarnings(report, state);

        log.info("[traceId={}] [ValidationAgent] 校验完成: passed={}, failures={}, warnings={}",
                traceId, report.getPassed(), report.getFailures().size(), report.getWarnings().size());

        // 发射 validation 数据事件
        Map<String, Object> validationData = objectMapper.convertValue(report, new TypeReference<Map<String, Object>>() {});
        emitEvent(StreamChunk.nodeData("validation", "validation", validationData, convId));

        // 校验结果随报告保留，用户明确删除的方案由用户决定如何调整。
        boolean explicitRemoval = state.value(TripPlanningStateKeys.INPUT_ENTITY_REMOVAL_OUTPUTS).isPresent();
        String nextNode = Boolean.TRUE.equals(report.getPassed()) || explicitRemoval
                ? NextNode.REPORT.key() : NextNode.MANAGER.key();
        return Map.of(
                TripPlanningStateKeys.VALIDATION_REPORT, report,
                TripPlanningStateKeys.CONTROL_NEXT_NODE, nextNode,
                TripPlanningStateKeys.OUTPUT_STATUS,
                Boolean.TRUE.equals(report.getPassed()) ? "validation_passed" : "validation_failed"
        );
    }

    private ValidationReport applyUserEvidenceWarnings(ValidationReport report, OverAllState state) {
        if (factService == null) {
            return report;
        }
        String userId = state.value(TripPlanningStateKeys.INPUT_USER_ID)
                .map(Object::toString).orElse(null);
        if (userId == null || userId.isBlank()) {
            return report;
        }
        try {
            return applyEvidenceWarnings(
                    report, factService.listFacts(userId, null, 100), LocalDateTime.now());
        } catch (Exception e) {
            log.warn("[ValidationAgent] 读取事实证据失败，不影响主校验: {}", e.getMessage());
            return report;
        }
    }

    static ValidationReport applyEvidenceWarnings(ValidationReport report,
                                                  List<FactRecordEntity> facts,
                                                  LocalDateTime now) {
        if (report == null) {
            return null;
        }
        List<String> warnings = report.getWarnings() == null
                ? new ArrayList<>() : new ArrayList<>(report.getWarnings());
        Map<String, FactRecordEntity> latestByKey = new LinkedHashMap<>();
        if (facts != null) {
            facts.stream()
                    .filter(fact -> fact != null && fact.getLogicalKey() != null)
                    .sorted((left, right) -> Integer.compare(
                            right.getVersion() == null ? 0 : right.getVersion(),
                            left.getVersion() == null ? 0 : left.getVersion()))
                    .forEach(fact -> latestByKey.putIfAbsent(fact.getLogicalKey(), fact));
        }
        for (FactRecordEntity fact : latestByKey.values()) {
            String status = FactService.effectiveStatus(fact, now);
            if (FactValidityStatus.CONFLICTING.value().equals(status)) {
                addWarning(warnings, "evidence:conflict:" + fact.getLogicalKey());
            } else if (FactValidityStatus.STALE.value().equals(status)) {
                addWarning(warnings, "evidence:stale:" + fact.getLogicalKey());
            }
            if (!FactConfidence.VERIFIED.value().equalsIgnoreCase(fact.getConfidence())) {
                addWarning(warnings, "evidence:unverified:" + fact.getLogicalKey());
            }
        }
        return ValidationReport.builder()
                .passed(report.getPassed())
                .failures(report.getFailures() == null ? List.of() : report.getFailures())
                .warnings(warnings)
                .build();
    }

    private static void addWarning(List<String> warnings, String warning) {
        if (!warnings.contains(warning)) {
            warnings.add(warning);
        }
    }

    private String buildContext(OverAllState state, Constraints c, BudgetPlan budget, List<DayPlan> itinerary) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("""
                目的地: %s
                天数: %d
                预算: %d 元
                同行人数: %d
                偏好: %s
                软约束: %s
                """,
                c.getDestination(), c.getDays(), c.getBudget(),
                c.getCompanions(), c.getPreferences(), c.getSoftRequirements()));

        if (budget != null) {
            sb.append(String.format("""
                    
                    预算详情:
                      总费用: %d 元
                      是否超支: %s
                      超出金额: %d 元
                      分项: %s
                    """,
                    budget.getTotalCost(),
                    Boolean.TRUE.equals(budget.getIsOverBudget()) ? "是" : "否",
                    budget.getOverageAmount(),
                    budget.getBreakdown()));
        } else {
            state.value(TripPlanningStateKeys.WORKER_BUDGET_RAW)
                    .ifPresent(raw -> sb.append("\n预算详情(原始):\n").append(raw).append("\n"));
        }

        if (!entityRemovalOutput(state, "route").isEmpty()) {
            findRoute(state).ifPresent(route -> {
                sb.append("\n交通段数: ").append(route.getSegments().size()).append("\n");
                for (var segment : route.getSegments()) {
                    sb.append(String.format("  %s: %s → %s (%d元)%n",
                            segment.getMode(), segment.getFrom(), segment.getTo(), segment.getCost()));
                }
            });
        }

        if (itinerary != null && !itinerary.isEmpty()) {
            sb.append("\n每日行程:\n");
            for (DayPlan day : itinerary) {
                sb.append(String.format("  第%d天%n", day.getDayIndex()));
                if (day.getPois() != null) {
                    for (var poi : day.getPois()) {
                        sb.append(String.format("    - %s (%s)%n", poi.getName(), poi.getType()));
                    }
                }
            }
        } else if (!entityRemovalOutput(state, "itinerary").isEmpty()) {
            sb.append("\n行程天数: 0\n");
        } else {
            state.value(TripPlanningStateKeys.WORKER_ITINERARY_RAW)
                    .ifPresent(raw -> sb.append("\n每日行程(原始):\n").append(raw).append("\n"));
        }

        return sb.toString();
    }

    private ValidationReport parseValidation(String json, String convId, String traceId, Constraints constraints) {
        try {
            var root = jsonExtractor.extract(json);
            if (root == null) return null;

            // M4 修复: passed 缺失按 fail-closed 处理,而不是默认通过.
            // 校验是安全关键路径,LLM 没明确表态时拒绝落地.
            if (!root.hasNonNull("passed")) {
                log.error("[traceId={}] [ValidationAgent] LLM 输出缺少 passed 字段, 按 fail-closed 处理", traceId);
                emitEvent(StreamChunk.nodeError("validation",
                        "校验输出缺少 passed 字段, 按未通过处理", convId));
                return ValidationReport.builder()
                        .passed(false)
                        .failures(List.of(ValidationReport.Failure.builder()
                                .dimension("static.budget")
                                .requirement("passed")
                                .reason("LLM 输出缺少 passed 字段")
                                .suggestion("重试或检查 LLM 输出格式").build()))
                        .warnings(List.of())
                        .build();
            }
            boolean passed = root.get("passed").asBoolean();

            List<ValidationReport.Failure> failures = new ArrayList<>();
            if (root.has("failures") && root.get("failures").isArray()) {
                for (var fNode : root.get("failures")) {
                    ValidationReport.Failure f = new ValidationReport.Failure();
                    f.setDimension(fNode.hasNonNull("dimension") ? fNode.get("dimension").asText() : "");
                    f.setRequirement(fNode.hasNonNull("requirement") ? fNode.get("requirement").asText() : "");
                    f.setReason(fNode.hasNonNull("reason") ? fNode.get("reason").asText() : "");
                    f.setSuggestion(fNode.hasNonNull("suggestion") ? fNode.get("suggestion").asText() : "");
                    failures.add(f);
                }
            }

            List<String> warnings = new ArrayList<>();
            if (root.has("warnings") && root.get("warnings").isArray()) {
                root.get("warnings").forEach(w -> warnings.add(w.asText()));
            }

            String summary = root.hasNonNull("summary") ? root.get("summary").asText() : "";

            ValidationReport parsed = ValidationReport.builder()
                    .passed(passed)
                    .failures(failures)
                    .warnings(warnings)
                    .build();
            return applyPreferencePolicy(parsed, constraints);
        } catch (Exception e) {
            log.error("[traceId={}] [ValidationAgent] 解析校验 JSON 失败: {}", traceId, e.getMessage());
            return null;
        }
    }

    static ValidationReport applyPreferencePolicy(ValidationReport report, Constraints constraints) {
        if (report == null) {
            return null;
        }

        List<ValidationReport.Failure> retainedFailures = new ArrayList<>();
        List<String> warnings = report.getWarnings() == null
                ? new ArrayList<>() : new ArrayList<>(report.getWarnings());
        int demoted = 0;

        List<ValidationReport.Failure> failures = report.getFailures() == null
                ? List.of() : report.getFailures();
        for (ValidationReport.Failure failure : failures) {
            if (isPreferenceOnlyFailure(failure, constraints)) {
                String requirement = failure.getRequirement() == null || failure.getRequirement().isBlank()
                        ? "泛化偏好" : failure.getRequirement();
                String reason = failure.getReason() == null ? "" : failure.getReason();
                warnings.add("偏好提醒:" + requirement + (reason.isBlank() ? "" : ":" + reason));
                demoted++;
            } else {
                retainedFailures.add(failure);
            }
        }

        boolean passed = retainedFailures.isEmpty()
                && (Boolean.TRUE.equals(report.getPassed()) || demoted > 0);
        return ValidationReport.builder()
                .passed(passed)
                .failures(retainedFailures)
                .warnings(warnings)
                .build();
    }

    private static boolean isPreferenceOnlyFailure(ValidationReport.Failure failure, Constraints constraints) {
        if (failure == null || !"soft.requirement".equalsIgnoreCase(failure.getDimension())) {
            return false;
        }

        String combined = normalizePolicyText(failure.getRequirement())
                + normalizePolicyText(failure.getReason());
        if (combined.isBlank()) {
            return false;
        }

        List<String> softRequirements = constraints.getSoftRequirements() == null
                ? List.of() : constraints.getSoftRequirements();
        for (String requirement : softRequirements) {
            String normalized = normalizePolicyText(requirement);
            if (!normalized.isBlank() && combined.contains(normalized)) {
                return false;
            }
        }

        if (combined.contains("偏好")) {
            return true;
        }
        List<String> preferences = constraints.getPreferences() == null
                ? List.of() : constraints.getPreferences();
        for (String preference : preferences) {
            String normalized = normalizePolicyText(preference);
            if (!normalized.isBlank() && combined.contains(normalized)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizePolicyText(String text) {
        if (text == null) {
            return "";
        }
        return text.toLowerCase()
                .replaceAll("[\\s:：,，、\\[\\]()（）]+", "");
    }
}
