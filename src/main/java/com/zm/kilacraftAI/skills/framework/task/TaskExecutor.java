package com.zm.kilacraftAI.skills.framework.task;

import com.zm.kilacraftAI.common.util.ArithmeticUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.service.lifecycle.RequestLifecycleManager;
import com.zm.kilacraftAI.skills.framework.*;
import com.zm.kilacraftAI.skills.framework.lifecycle.LifecycleHookRegistry;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.StepEvent;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 任务执行器 - 按照任务计划的顺序执行每个步骤
 * <p>
 * 主要功能：
 * 1. 拓扑排序：根据依赖关系确定执行顺序
 * 2. 逐步执行：按顺序执行每个步骤
 * 3. 上下文传递：将前置步骤的结果传递给后续步骤
 * 4. 结果汇总：返回 AnalysisSummary，由调用方通过 LLMOutputCoordinator 进行 LLM 二次分析
 *
 * <p><b>编排层严格串行，并发放在 Skill 内部</b>。这里有意不引入「无依赖步骤并行」：第三方 Skill 对框架是黑盒，
 * {@code Skill} 接口的隐含契约是串行调用，实现者会合理地使用实例字段缓存、假设步骤按顺序执行。编排层一旦并行，
 * 这些假设会变成不抛异常、返回错误数据、难以复现的数据竞争，最终归咎于本插件。需要并发的业务
 * （批量搜索、批量查询）由 Skill 自己暴露批量 action，在单次 {@code execute} 内部并发，对外仍是单次调用；
 * Skill 最懂自己的并发边界，统一抽象反而失真。</p>
 *
 * <p><b>无状态</b>：不持有「当前调用的玩家 / 目标」这类上下文型实例字段，上下文一律随参数透传——
 * 并发下上下文型字段会把结果串到别的玩家。</p>
 *
 * @author Zm_Mmm
 * @since 2026-04-02
 */
public class TaskExecutor {

    /**
     * 步骤执行监听器——每步执行前/后回调，供调用方做实时段推送（Mod STAGE_PUSH 等）。
     * 可空（null 表示不监听）。
     */
    public interface StepListener {
        /**
         * 步骤开始执行前回调（skill 实际执行前，占位符解析后）。
         *
         * @param stepId    步骤 ID
         * @param skillName 技能名称
         * @param action    动作名称
         */
        void onStepStart(String stepId, String skillName, String action);

        /**
         * 步骤执行完成后回调（成功/失败/NEED_INFO 均触发）。
         *
         * @param stepId    步骤 ID
         * @param skillName 技能名称
         * @param action    动作名称
         * @param status    SkillStatus 名称（SUCCESS/FAILURE/NEED_INFO/SKIPPED）
         * @param message   步骤结果消息
         */
        void onStepComplete(String stepId, String skillName, String action, String status, String message);
    }

    private final SkillManager skillManager;

    public TaskExecutor(SkillManager skillManager) {
        this.skillManager = skillManager;
    }

    /**
     * 执行任务计划
     *
     * @param plan        任务计划
     * @param baseContext 基础上下文
     * @param history     对话历史（用于二次分析时的上下文关联）
     * @param userMessage 用户的原始输入（用于构建统一的分析摘要）
     * @return AnalysisSummary（由调用方通过 LLMOutputCoordinator 进行 LLM 二次分析）
     */
    public CompletableFuture<AnalysisSummary> executeTask(TaskPlan plan, SkillContext baseContext, Deque<ConversationManager.Message> history, String userMessage) {
        return executeTask(plan, baseContext, history, userMessage, null);
    }

    /**
     * 执行任务计划（带步骤监听器）
     *
     * @param plan        任务计划
     * @param baseContext 基础上下文
     * @param history     对话历史（用于二次分析时的上下文关联）
     * @param userMessage 用户的原始输入（用于构建统一的分析摘要）
     * @param listener    步骤监听器（可 null，不监听）
     * @return AnalysisSummary（由调用方通过 LLMOutputCoordinator 进行 LLM 二次分析）
     */
    public CompletableFuture<AnalysisSummary> executeTask(TaskPlan plan, SkillContext baseContext, Deque<ConversationManager.Message> history, String userMessage, @org.jetbrains.annotations.Nullable StepListener listener) {
        return executeTask(plan, baseContext, history, userMessage, listener, null);
    }

    /**
     * 无 generation 上下文的执行入口——generation=0 表示不执行取消检查，
     * 生产调用（请求生命周期内）必须用带 generation 的重载，否则 STOP 取消兜底静默失效。
     */
    public CompletableFuture<AnalysisSummary> executeTask(TaskPlan plan, SkillContext baseContext, Deque<ConversationManager.Message> history, String userMessage, @org.jetbrains.annotations.Nullable StepListener listener, @org.jetbrains.annotations.Nullable CumulativeResults cumulative) {
        return executeTask(plan, baseContext, history, userMessage, listener, cumulative, 0, 0);
    }

    /**
     * 执行任务计划（带步骤监听器 + 跨轮累积结果）
     *
     * @param cumulative 跨轮累积结果（ReAct-Batch 闭环用：固化区跳过已提交操作；可 null）
     */
    public CompletableFuture<AnalysisSummary> executeTask(TaskPlan plan, SkillContext baseContext, Deque<ConversationManager.Message> history, String userMessage, @org.jetbrains.annotations.Nullable StepListener listener, @org.jetbrains.annotations.Nullable CumulativeResults cumulative, long sessionId, long generation) {
        PluginLoggerUtil.debug("任务执行", "共 {} 个步骤", plan.getStepCount());

        List<TaskStep> sortedSteps = topologicalSort(plan);
        if (sortedSteps == null) {
            AnalysisSummary errorSummary = new AnalysisSummary().userMessage(userMessage).taskGoal(plan.getGoal()).addResult("INIT", "FAILURE", I18nService.tr("任务计划存在循环依赖，无法执行")).statistics(0, 1, 0, 0);
            return CompletableFuture.completedFuture(errorSummary);
        }

        PluginLoggerUtil.debug("任务执行", "执行顺序：{} 步", sortedSteps.size());

        // 递归执行所有步骤（顶层兜底：sanitize/metrics 等同步异常不逃逸调用链，降级为失败 summary）
        try {
            return executeSteps(plan, sortedSteps, 0, baseContext, history, userMessage, listener, cumulative, generation);
        } catch (Exception e) {
            PluginLoggerUtil.error("任务执行", I18nService.tr("任务执行意外异常: {}", e.getMessage()), e);
            AnalysisSummary errorSummary = new AnalysisSummary().userMessage(userMessage).taskGoal(plan.getGoal()).addResult("INIT", "FAILURE", I18nService.tr("任务执行出错：{}", e.getMessage())).statistics(0, 1, 0, 0);
            return CompletableFuture.completedFuture(errorSummary);
        }
    }

    /**
     * 递归执行步骤列表
     * <p>
     * 错误保障机制：即使部分步骤失败，也不会中断整个流程
     * - 依赖未满足：记录失败原因，跳过该步骤，继续执行
     * - 占位符解析失败：记录失败原因，跳过该步骤，继续执行
     * - 技能执行失败：记录失败原因，继续执行下一步
     * - 最终汇总时，返回 AnalysisSummary 由调用方进行 LLM 二次分析
     *
     * @param plan        任务计划
     * @param sortedSteps 已排序的步骤列表
     * @param stepIndex   当前执行的步骤索引
     * @param baseContext 基础上下文
     * @param history     对话历史
     * @param listener    步骤监听器（可 null）
     * @param cumulative  跨轮累积结果（ReAct-Batch 闭环用：固化区跳过已提交操作；可 null）
     * @return AnalysisSummary
     */
    private CompletableFuture<AnalysisSummary> executeSteps(TaskPlan plan, List<TaskStep> sortedSteps, int stepIndex, SkillContext baseContext, Deque<ConversationManager.Message> history, String userMessage, StepListener listener, CumulativeResults cumulative, long generation) {

        UUID pid = baseContext.getPlayer() != null ? baseContext.getPlayer().getUniqueId() : null;
        int roundVal = baseContext.getRound();

        // 取消检查（generation > 0 表示有生命周期上下文）：STOP/下线后，等待型技能
        // （delay_wait 等）等待结束返回时在此短路——不执行当前及后续步骤。
        // 空摘要返回后由上层（BatchReActLoop 轮级 / outputTaskResult）的 isCancelled 检查收尾。
        if (generation > 0 && pid != null && RequestLifecycleManager.getInstance().isCancelled(pid, baseContext.getSessionId(), generation)) {
            return synthesizeResults(plan, baseContext, userMessage);
        }

        if (stepIndex >= sortedSteps.size()) {
            // 汇总结果
            return synthesizeResults(plan, baseContext, userMessage);
        }

        TaskStep currentStep = sortedSteps.get(stepIndex);

        // 检查依赖是否已满足（包括依赖步骤是否执行成功）
        String dependencyError = checkDependencies(plan, currentStep);
        if (dependencyError != null) {
            // 依赖未满足，记录失败原因，跳过该步骤，继续执行
            plan.getContext().put(currentStep.getId(), SkillResultFormatter.skipped(I18nService.tr("依赖未满足：{}", dependencyError)));
            PluginLoggerUtil.debug("任务执行", "步骤 {} 因依赖未满足被跳过: {}", currentStep.getId(), dependencyError);
            notifyStepComplete(listener, pid, baseContext.getSessionId(), roundVal, currentStep.getId(), currentStep.getSkillName(), currentStep.getAction(), SkillStatus.SKIPPED, dependencyError, null, 0);
            return executeSteps(plan, sortedSteps, stepIndex + 1, baseContext, history, userMessage, listener, cumulative, generation);
        }

        PluginLoggerUtil.debug("任务执行", "执行步骤 [{}/{}]: {} - {}", stepIndex + 1, sortedSteps.size(), currentStep.getId(), currentStep.getAction());

        // 构建步骤上下文（可能失败，如占位符解析失败）
        BuildContextResult buildResult = buildStepContext(currentStep, plan, baseContext, cumulative);
        if (buildResult.isFailed()) {
            // 占位符解析失败，记录失败原因，跳过该步骤，继续执行
            plan.getContext().put(currentStep.getId(), SkillResultFormatter.skipped(I18nService.tr("参数解析失败：{}", buildResult.errorMessage)));
            PluginLoggerUtil.debug("任务执行", "步骤 {} 因参数解析失败被跳过: {}", currentStep.getId(), buildResult.errorMessage);
            notifyStepComplete(listener, pid, baseContext.getSessionId(), roundVal, currentStep.getId(), currentStep.getSkillName(), currentStep.getAction(), SkillStatus.SKIPPED, buildResult.errorMessage, null, 0);
            return executeSteps(plan, sortedSteps, stepIndex + 1, baseContext, history, userMessage, listener, cumulative, generation);
        }
        SkillContext stepContext = buildResult.context;

        // 固化区跳过（ReAct-Batch 闭环：裁决 committed 标注的不可逆操作不重复执行）。
        // 用解析后 entities 算签名（与 commit 一致）；命中时把前轮真实结果放入 plan.context，
        // 供后续依赖步骤的占位符解析复用（而非 SKIPPED 空壳导致级联跳过）。
        if (cumulative != null && cumulative.isCommitted(currentStep.getSkillName(), currentStep.getAction(), stepContext.getEntities())) {
            SkillResult committed = cumulative.getCommittedResult(currentStep.getSkillName(), currentStep.getAction(), stepContext.getEntities());
            if (committed == null) {
                committed = SkillResultFormatter.skipped(I18nService.tr("操作已执行，跳过"));
            }
            plan.getContext().put(currentStep.getId(), committed);
            PluginLoggerUtil.debug("任务执行", I18nService.tr("步骤 {} 已固化，跳过重跑"), currentStep.getId());
            notifyStepComplete(listener, pid, baseContext.getSessionId(), roundVal, currentStep.getId(), currentStep.getSkillName(), currentStep.getAction(), SkillStatus.SKIPPED, committed.getMessage(), committed.getEvidence(), 0);
            return executeSteps(plan, sortedSteps, stepIndex + 1, baseContext, history, userMessage, listener, cumulative, generation);
        }

        // 记录解析后 entities（供 commit 算真实操作签名）
        if (cumulative != null) {
            cumulative.recordResolvedEntities(currentStep.getId(), stepContext.getEntities());
        }

        // 步骤开始（占位符解析成功后、技能实际执行前）
        if (generation > 0 && pid != null && RequestLifecycleManager.getInstance().isCancelled(pid, baseContext.getSessionId(), generation)) {
            return synthesizeResults(plan, baseContext, userMessage);
        }
        long stepStartTime = System.currentTimeMillis();
        notifyStepStart(listener, pid, baseContext.getSessionId(), roundVal, currentStep.getId(), currentStep.getSkillName(), currentStep.getAction());

        return skillManager.executeSkill(currentStep.getSkillName(), stepContext).thenCompose(result -> {
            // 保存结果到上下文（无论成功失败）
            plan.getContext().put(currentStep.getId(), result);
            notifyStepComplete(listener, pid, baseContext.getSessionId(), roundVal, currentStep.getId(), currentStep.getSkillName(), currentStep.getAction(), result.getStatus(), result.getMessage(), result.getEvidence(), System.currentTimeMillis() - stepStartTime);

            return executeSteps(plan, sortedSteps, stepIndex + 1, baseContext, history, userMessage, listener, cumulative, generation);
        });
    }

    /**
     * 安全调用步骤开始通知——外部 listener 异常不影响任务执行链（隔离回调故障）。
     */
    private void notifyStepStart(StepListener listener, UUID playerId, long sessionId, int round, String stepId, String skillName, String action) {
        if (listener != null) {
            try {
                listener.onStepStart(stepId, skillName, action);
            } catch (Exception e) {
                PluginLoggerUtil.debug("任务执行", I18nService.tr("步骤开始通知异常: {}"), e.getMessage());
            }
        }
        LifecycleHookRegistry.getInstance().fireStepStart(new StepEvent(playerId, sessionId, stepId, skillName, action, null, null, null, round, 0));
    }

    /**
     * 安全调用步骤完成通知——外部 listener 异常不影响任务执行链（隔离回调故障）。
     * evidence 为 SkillResult 原始证据，此处按单步封顶（存储/展示/事件侧硬顶）。
     */
    private void notifyStepComplete(StepListener listener, UUID playerId, long sessionId, int round, String stepId, String skillName, String action, SkillStatus status, String message, String evidence, long elapsedMs) {
        if (listener != null) {
            try {
                listener.onStepComplete(stepId, skillName, action, status.name(), message);
            } catch (Exception e) {
                PluginLoggerUtil.debug("任务执行", I18nService.tr("步骤完成通知异常: {}"), e.getMessage());
            }
        }
        LifecycleHookRegistry.getInstance().fireStepComplete(new StepEvent(playerId, sessionId, stepId, skillName, action, status, message, EvidenceBudget.capForStep(evidence), round, elapsedMs));
    }

    /**
     * 拓扑排序 - 根据依赖关系确定执行顺序
     * 使用 DFS 实现
     *
     * @return 排序后的步骤列表，如果存在循环依赖则返回 null
     */
    private List<TaskStep> topologicalSort(TaskPlan plan) {
        Map<String, TaskStep> stepMap = new HashMap<>();
        for (TaskStep step : plan.getSteps()) {
            stepMap.put(step.getId(), step);
        }

        List<TaskStep> result = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        Set<String> visiting = new HashSet<>(); // 用于检测循环依赖

        // DFS 遍历所有节点
        for (TaskStep step : plan.getSteps()) {
            if (!visited.contains(step.getId())) {
                if (visit(step, stepMap, visited, visiting, result)) {
                    return null; // 存在循环依赖
                }
            }
        }

        return result;
    }

    /**
     * DFS 访问单个节点
     *
     * @return true 如果检测到循环依赖
     */
    private boolean visit(TaskStep step, Map<String, TaskStep> stepMap, Set<String> visited, Set<String> visiting, List<TaskStep> result) {
        String id = step.getId();

        // 如果当前节点正在访问中，说明存在循环依赖
        if (visiting.contains(id)) {
            PluginLoggerUtil.error("任务执行", "检测到循环依赖：{}", id);
            return true;
        }

        if (visited.contains(id)) {
            return false;
        }

        visiting.add(id);

        // 递归访问所有依赖的前置步骤
        for (String dependencyId : step.getDependsOn()) {
            TaskStep dependency = stepMap.get(dependencyId);
            if (dependency != null) {
                if (visit(dependency, stepMap, visited, visiting, result)) {
                    return true;
                }
            }
        }

        visiting.remove(id);
        visited.add(id);
        result.add(step);
        return false;
    }

    /**
     * 检查步骤依赖是否已满足
     * <p>
     * 不仅检查依赖步骤是否存在，还检查依赖步骤是否执行成功
     *
     * @return null 表示依赖满足，否则返回失败原因
     */
    private String checkDependencies(TaskPlan plan, TaskStep step) {
        for (String dependencyId : step.getDependsOn()) {
            Object result = plan.getContext().get(dependencyId);

            // 依赖步骤不存在
            if (result == null) {
                String error = I18nService.tr("依赖步骤 {} 尚未执行", dependencyId);
                PluginLoggerUtil.debug("任务执行", error);
                return error;
            }

            // 依赖步骤执行失败
            if (result instanceof SkillResult skillResult && !skillResult.isSuccess()) {
                String error = I18nService.tr("依赖步骤 {} 执行失败", dependencyId);
                PluginLoggerUtil.debug("任务执行", error);
                return error;
            }
        }
        return null;
    }

    /**
     * 构建步骤上下文：解析 entities 中的占位符（如 {step_1.item_name}）。
     */
    private BuildContextResult buildStepContext(TaskStep step, TaskPlan plan, SkillContext baseContext, CumulativeResults cumulative) {
        Map<String, String> resolvedEntities = new HashMap<>();
        for (Map.Entry<String, String> entry : step.getEntities().entrySet()) {
            String key = entry.getKey();
            PlaceholderResolveResult result = resolvePlaceholders(entry.getValue(), plan, cumulative);
            if (result.isFailed()) {
                // 该步骤参数解析失败（跳过）
                String errorMsg = I18nService.tr("步骤 {} 的参数 '{}' 解析失败：找不到 {}", step.getId(), key, result.failedPlaceholder);
                PluginLoggerUtil.debug("任务执行", errorMsg);
                return new BuildContextResult(null, errorMsg);
            }
            resolvedEntities.put(key, result.resolvedValue);
        }
        SkillContext stepContext = new SkillContext(baseContext.getPlayer(), step.getAction(), resolvedEntities);
        stepContext.withAudit(baseContext.getTriggerMessage(), baseContext.getExecutionSource());
        stepContext.withConfirmed(baseContext.isConfirmed());
        stepContext.withRound(baseContext.getRound());
        stepContext.withSessionId(baseContext.getSessionId());
        return new BuildContextResult(stepContext, null);
    }

    /**
     * 解析占位符（如 {step_1.item_name} 或 {step_1.warps[0].warp_name}）。
     * 占位符无法解析即视为失败（多步骤任务的占位符必须指向已执行的前置步骤）。
     *
     * @param value 可能包含占位符的字符串
     * @param plan  任务计划（用于查找步骤结果）
     */
    @SuppressWarnings("unchecked")
    private PlaceholderResolveResult resolvePlaceholders(String value, TaskPlan plan, CumulativeResults cumulative) {
        if (value == null || !value.contains("{")) {
            return new PlaceholderResolveResult(value, null);
        }

        // 匹配 {step_xxx.field} 或 {step_xxx.field[0].subfield} 格式的占位符
        Pattern pattern = Pattern.compile("\\{(step_\\w+)\\.([\\w\\[\\].]+)\\}");
        Matcher matcher = pattern.matcher(value);

        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String stepId = matcher.group(1);
            String fieldPath = matcher.group(2); // 可能是 "warp_name" 或 "warps[0].warp_name"
            String placeholder = matcher.group(0); // 完整的占位符

            // 从 plan.context 获取步骤结果（当前轮）；跨轮 RETRY 时前轮步骤不在 context，回退 cumulative
            Object stepResult = plan.getContext().get(stepId);
            if (stepResult == null && cumulative != null) {
                stepResult = cumulative.get(stepId);
            }
            if (stepResult instanceof SkillResult skillResult && skillResult.getData() instanceof Map) {
                Map<String, Object> data = (Map<String, Object>) skillResult.getData();
                Object fieldValue = resolveFieldPath(data, fieldPath);
                if (fieldValue != null) {
                    matcher.appendReplacement(sb, Matcher.quoteReplacement(fieldValue.toString()));
                    continue;
                }
            }
            // 占位符解析失败，返回失败信息
            PluginLoggerUtil.debug("任务执行", "占位符解析失败：{} (步骤 {} 不存在或路径 {} 无效)", placeholder, stepId, fieldPath);
            return new PlaceholderResolveResult(null, placeholder);
        }
        matcher.appendTail(sb);
        String resolved = sb.toString();

        // 占位符替换后可能残留运算表达式（如 {step_0.balance}/2 → 2623.25/2），求值固化
        resolved = ArithmeticUtil.evalAndFormat(resolved);

        return new PlaceholderResolveResult(resolved, null);
    }

    /**
     * 解析字段路径（支持数组访问，如 "warps[0].warp_name"）
     */
    @SuppressWarnings("unchecked")
    private Object resolveFieldPath(Map<String, Object> data, String fieldPath) {
        // 解析路径：warps[0].warp_name -> ["warps[0]", "warp_name"]
        String[] parts = fieldPath.split("\\.");
        Object current = data;

        for (String part : parts) {
            if (current == null) return null;

            // 检查是否是数组访问：warps[0]
            Matcher arrayMatcher = Pattern.compile("^(\\w+)\\[(\\d+)\\]$").matcher(part);
            if (arrayMatcher.find()) {
                String arrayKey = arrayMatcher.group(1);
                int index = Integer.parseInt(arrayMatcher.group(2));

                if (!(current instanceof Map)) return null;
                Map<String, Object> map = (Map<String, Object>) current;
                Object arrayObj = map.get(arrayKey);

                if (!(arrayObj instanceof List<?> list)) return null;

                if (index < 0 || index >= list.size()) return null;
                current = list.get(index);
            } else {
                // 普通字段访问
                if (!(current instanceof Map)) return null;
                Map<String, Object> map = (Map<String, Object>) current;
                current = map.get(part);
            }
        }

        return current;
    }

    /**
     * 汇总所有步骤的结果，返回 AnalysisSummary
     * <p>
     * 结果格式结构化，明确标记每个步骤的执行状态（SUCCESS/FAILURE/SKIPPED）
     * 返回 AnalysisSummary，由调用方做二次分析
     */
    public CompletableFuture<AnalysisSummary> synthesizeResults(TaskPlan plan, SkillContext baseContext, String userMessage) {
        PluginLoggerUtil.debug("任务执行", "所有步骤执行完成，开始汇总结果...");

        // 构建统一的分析摘要
        AnalysisSummary summary = new AnalysisSummary().userMessage(userMessage).taskGoal(plan.getGoal()).reasoning(plan.getReasoning());

        // 步骤索引：裁决输入需要步骤实参（skill/action/entities）与执行轮次，
        // 否则裁决构造 entityOverrides 时只能自造参数名（修正参数静默失效）
        Map<String, TaskStep> stepMap = new HashMap<>();
        for (TaskStep step : plan.getSteps()) {
            stepMap.put(step.getId(), step);
        }
        int round = baseContext != null ? baseContext.getRound() : 1;

        for (Map.Entry<String, Object> entry : plan.getContext().entrySet()) {
            String stepId = entry.getKey();
            Object result = entry.getValue();

            if (result instanceof SkillResult skillResult) {
                TaskStep step = stepMap.get(stepId);
                if (step != null) {
                    summary.addResult(stepId, step.getSkillName(), step.getAction(), step.getEntities(), round, skillResult.getStatus().name(), skillResult.getMessage(), skillResult.getEvidence());
                } else {
                    // 非 plan 步骤的结果（INIT 占位/固化重放等）无实参元数据
                    summary.addResult(stepId, skillResult.getStatus().name(), skillResult.getMessage(), skillResult.getEvidence());
                }
            } else {
                summary.addResult(stepId, "UNKNOWN", String.valueOf(result));
            }
        }

        // 统计：NEED_INFO 单列为 needInfo（非 failure），避免多步骤某步暂停等待玩家输入时
        // 统计行误导 LLM 二次分析为"任务失败"
        int success = 0, failure = 0, skipped = 0, needInfo = 0;
        for (var r : summary.getResults()) {
            switch (r.status()) {
                case "SUCCESS" -> success++;
                case "SKIPPED" -> skipped++;
                case "NEED_INFO" -> needInfo++;
                default -> failure++;
            }
        }
        summary.statistics(success, failure, skipped, needInfo);

        return CompletableFuture.completedFuture(summary);
    }
}
