package com.zm.kilacraftAI.skills.framework.task;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.MessageUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.service.lifecycle.RequestLifecycleManager;
import com.zm.kilacraftAI.skills.framework.SkillContext;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import com.zm.kilacraftAI.skills.framework.SkillResultFormatter;
import com.zm.kilacraftAI.skills.framework.lifecycle.LifecycleHookRegistry;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.ReplanEvent;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BiPredicate;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * ReAct-Batch 闭环控制器——以整链轮次为单位的迭代执行。
 *
 * <p>流程：执行 plan → 裁决判定需求满足度 → DONE 收尾 / RETRY 修订重跑 / REPLAN 重规划 / FALLBACK 回退。
 * 操作型防重复两层保障：第一层 REPLAN 注入"前轮尝试记录"让意图识别 LLM 不重新编排；
 * 第二层裁决 committed 标注 → {@link CumulativeResults} 操作签名固化 → TaskExecutor 执行前查签名跳过。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public class BatchReActLoop {

    private final KilacraftAI plugin;

    public BatchReActLoop(KilacraftAI plugin) {
        this.plugin = plugin;
    }

    /**
     * 执行 ReAct-Batch 闭环。
     *
     * @param firstPlan   首轮 TaskPlan
     * @param baseContext 基础上下文
     * @param history     对话历史
     * @param userMessage 玩家原始输入
     * @param player      发起玩家
     * @param listener    步骤监听器（Mod STAGE_PUSH）
     */
    public CompletableFuture<BatchResult> execute(TaskPlan firstPlan, SkillContext baseContext, Deque<ConversationManager.Message> history, String userMessage, @Nullable Player player, @Nullable TaskExecutor.StepListener listener, long sessionId, long generation) {
        return execute(firstPlan, baseContext, history, userMessage, player, listener, sessionId, generation, null);
    }

    /**
     * 执行 ReAct-Batch 闭环，带提前回退判定。
     *
     * @param earlyFallback 每一轮执行完、裁决之前调用：返回 true 时不再裁决与重试，直接按 FALLBACK 结束。
     *                      用于「这一轮的结果已经说明继续下去没有意义」的场合，例如内置联网搜索没完成、
     *                      而对话模型自带原生联网搜索——由调用方决定回退后怎么处理
     */
    public CompletableFuture<BatchResult> execute(TaskPlan firstPlan, SkillContext baseContext, Deque<ConversationManager.Message> history, String userMessage, @Nullable Player player, @Nullable TaskExecutor.StepListener listener, long sessionId, long generation, @Nullable BiPredicate<TaskPlan, AnalysisSummary> earlyFallback) {

        int maxRounds = Math.max(1, plugin.getConfigManager().getReactBatchMaxRounds());
        int timeoutSeconds = Math.max(1, plugin.getConfigManager().getReactBatchTimeoutSeconds());
        PluginLoggerUtil.debug("ReAct闭环", "闭环启动：max_rounds={}，总超时 {} 秒", maxRounds, timeoutSeconds);
        // per-execution 持有最近 summary（超时降级用）——实例字段会被并发玩家请求共享串扰
        AtomicReference<AnalysisSummary> lastKnownSummary = new AtomicReference<>();
        // 取消令牌：超时置位后，孤儿链在每轮入口自行收敛（orTimeout 不取消底层链）；
        // 玩家主动取消（Mod STOP）由全局生命周期信号覆盖（generation 失效）
        AtomicBoolean cancelled = new AtomicBoolean(false);
        CompletableFuture<BatchResult> chain = executeRound(firstPlan, baseContext, history, userMessage, player, listener, new CumulativeResults(player != null ? player.getUniqueId() : null, sessionId), 1, maxRounds, null, null, lastKnownSummary, cancelled, sessionId, generation, earlyFallback);
        // 全局总超时（含所有修正轮次），超时降级 DONE 输出当前结果
        return chain.orTimeout(timeoutSeconds, TimeUnit.SECONDS).exceptionally(ex -> {
            // 兼容 CompletionException 包装的 TimeoutException（深层超时经 thenCompose 包装）
            boolean timeout = ex instanceof TimeoutException || (ex instanceof CompletionException ce && ce.getCause() instanceof TimeoutException);
            if (timeout) {
                cancelled.set(true);
                AnalysisSummary summary = lastKnownSummary.get();
                PluginLoggerUtil.warn("ReAct闭环", I18nService.tr("ReAct 闭环执行超时，输出当前结果"));
                if (summary == null) {
                    // 首轮都没完成：无结果可输出，回退普通 AI
                    summary = new AnalysisSummary().userMessage(userMessage).addResult("INIT", "FAILURE", I18nService.tr("执行超时")).statistics(0, 1, 0, 0);
                }
                return BatchResult.done(summary, I18nService.tr("执行超时，输出当前结果"), maxRounds);
            }
            // 非超时异常（编程错误等）：记录日志，回退普通 AI 而非伪装 DONE
            PluginLoggerUtil.error("ReAct闭环", I18nService.tr("ReAct 闭环异常: {}", ex.getMessage()), ex);
            AnalysisSummary summary = lastKnownSummary.get();
            if (summary == null) {
                summary = new AnalysisSummary().userMessage(userMessage).addResult("INIT", "FAILURE", I18nService.tr("执行异常")).statistics(0, 1, 0, 0);
            }
            return BatchResult.fallback(summary, I18nService.tr("执行异常，回退普通 AI"), maxRounds);
        });
    }

    /**
     * 递归驱动闭环：每轮执行 → 裁决 → DONE/FALLBACK/NEED_INFO 收尾或 CONTINUE 进入下一轮。
     * 状态（cumulative/round/指纹）作为参数传递，天然 final，无 lambda 捕获问题。
     */
    private CompletableFuture<BatchResult> executeRound(TaskPlan plan, SkillContext baseContext, Deque<ConversationManager.Message> history, String userMessage, @Nullable Player player, @Nullable TaskExecutor.StepListener listener, CumulativeResults cumulative, int round, int maxRounds, String prevRerunFp, String prevPlanFp, AtomicReference<AnalysisSummary> lastKnownSummary, AtomicBoolean cancelled, long sessionId, long generation, @Nullable BiPredicate<TaskPlan, AnalysisSummary> earlyFallback) {

        TaskExecutor executor = new TaskExecutor(plugin.getSkillManager());
        // 审计轮次标记（round 从 1 开始：首轮 1，修正轮 2+；与 verdict/replan 的 round 同基）
        baseContext.withRound(round);
        PluginLoggerUtil.debug("ReAct闭环", "第 {}/{} 轮开始执行（{} 步）", round, maxRounds, plan.getStepCount());
        return executor.executeTask(plan, baseContext, history, userMessage, listener, cumulative, sessionId, generation).thenCompose(summary -> {
            lastKnownSummary.set(summary);
            // 调用方判定这一轮已无继续的意义：不裁决、不重试，直接按回退收尾，后续由调用方接管
            if (earlyFallback != null && earlyFallback.test(plan, summary)) {
                PluginLoggerUtil.debug("ReAct闭环", "调用方要求提前回退，第 {} 轮后结束", round);
                return CompletableFuture.completedFuture(BatchResult.fallback(summary, I18nService.tr("改由其他方式处理，提前结束"), round));
            }
            boolean hasNeedInfo = summary.getResults().stream().anyMatch(r -> "NEED_INFO".equals(r.status()));
            cumulative.mergeRound(plan, round);

            // NEED_INFO 中断闭环（玩家需介入补全/确认）——合并前轮成果，玩家看到全部已执行结果
            if (hasNeedInfo) {
                PluginLoggerUtil.debug("ReAct闭环", "步骤 NEED_INFO，中断闭环等待玩家补全");
                mergeCumulativeInto(summary, cumulative);
                return CompletableFuture.completedFuture(BatchResult.needInfo(summary, round));
            }

            // 取消令牌/生命周期取消/离线/关服快速短路：超时已置位、玩家主动取消（STOP）、
            // 玩家下线或插件关闭时停止链（不再执行 skill / 发起 LLM 调用，孤儿链自行收敛）
            boolean lifecycleCancelled = player != null && RequestLifecycleManager.getInstance().isCancelled(player.getUniqueId(), sessionId, generation);
            if (cancelled.get() || lifecycleCancelled || (player != null && !player.isOnline()) || !plugin.isEnabled()) {
                PluginLoggerUtil.debug("ReAct闭环", "闭环中止（取消/离线/关服），第 {} 轮后停止", round);
                // 取消/离线/关服返回 done（非 needInfo——取消≠需要信息，避免向已 STOP 玩家发 spurious NEED_INFO 包；
                // 下游 outputTaskResult 的 isCancelled 短路兜住不写历史）
                return CompletableFuture.completedFuture(BatchResult.done(summary, null, round));
            }

            // 达上限强制 DONE（不再裁决）——合并前轮成果，最终输出含全部执行结果
            if (round >= maxRounds) {
                PluginLoggerUtil.debug("ReAct闭环", "达到最大轮次 {}，合并累积结果强制结束", maxRounds);
                mergeCumulativeInto(summary, cumulative);
                // 末轮无任何 SUCCESS → 回退普通 AI（二次分析只能解释失败）
                boolean hasSuccess = summary.getResults().stream().anyMatch(r -> "SUCCESS".equals(r.status()));
                if (!hasSuccess) {
                    return CompletableFuture.completedFuture(BatchResult.fallback(summary, I18nService.tr("达到最大轮次，输出当前结果"), round));
                }
                return CompletableFuture.completedFuture(BatchResult.done(summary, I18nService.tr("达到最大轮次，输出当前结果"), round));
            }

            // 裁决前合并跨轮结果：裁决需看到全部步骤（前轮 + 当轮），否则 RETRY 轮只看到
            // rerun 步骤、缺失前轮 SUCCESS 成果，会误判或丢失信息
            mergeCumulativeInto(summary, cumulative);

            return plugin.getVerdictService().verdict(summary, round, maxRounds, player, sessionId).thenCompose(verdict -> {
                // 裁决调用期间可能 STOP——switch 前复查取消，避免 REPLAN/RETRY 分支在 STOP 后
                // 仍发起新 LLM 调用（recognizeIntentWithRetry）或向 STOP 玩家发进度消息
                boolean cancelledAfterVerdict = cancelled.get() || (player != null && RequestLifecycleManager.getInstance().isCancelled(player.getUniqueId(), sessionId, generation));
                if (cancelledAfterVerdict) {
                    return CompletableFuture.completedFuture(BatchResult.done(summary, verdict.reasoning(), round));
                }
                // committed 标注 → 固化区（防重复执行不可逆操作）
                if (verdict.committed() != null && !verdict.committed().isEmpty()) {
                    cumulative.commit(plan, verdict.committed());
                }

                return switch (verdict.mode()) {
                    case DONE ->
                            CompletableFuture.completedFuture(BatchResult.done(summary, verdict.reasoning(), round));
                    case FALLBACK ->
                            CompletableFuture.completedFuture(BatchResult.fallback(summary, verdict.reasoning(), round));
                    case RETRY -> {
                        TaskPlan retryPlan = buildRetryPlan(plan, cumulative, verdict.reruns());
                        PluginLoggerUtil.debug("ReAct闭环", "RETRY：重跑 {} 步（{}）", retryPlan.getStepCount(), verdict.reruns().stream().map(r -> r.originStepId() + "->" + r.newStepId()).collect(java.util.stream.Collectors.joining(", ")));
                        // 空修订 plan（reruns 全被过滤）→ 无步骤可重跑，回退普通 AI
                        if (retryPlan.getStepCount() == 0) {
                            yield CompletableFuture.completedFuture(BatchResult.fallback(summary, I18nService.tr("重试指令无效，回退普通 AI"), round));
                        }
                        String fingerprint = rerunFingerprint(verdict.reruns());
                        // 循环检测：连续 2 轮相似 rerun → 强制 DONE
                        if (fingerprint != null && fingerprint.equals(prevRerunFp)) {
                            PluginLoggerUtil.debug("ReAct闭环", I18nService.tr("检测到 reruns 行为循环，强制结束闭环"));
                            yield CompletableFuture.completedFuture(BatchResult.done(summary, I18nService.tr("重试循环，输出当前结果"), round));
                        }
                        // 进度提示（第 N+1 轮修正）
                        sendRetryProgress(player, round + 1);
                        yield executeRound(retryPlan, baseContext, history, userMessage, player, listener, cumulative, round + 1, maxRounds, fingerprint, null, lastKnownSummary, cancelled, sessionId, generation, earlyFallback);
                    }
                    case REPLAN -> {
                        // REPLAN 重跑 Phase1/2（注入前轮尝试记录）
                        String attemptRecord = buildAttemptRecord(cumulative, verdict.reasoning());
                        PluginLoggerUtil.debug("ReAct闭环", "REPLAN：重跑两阶段意图识别（前轮记录 {} 字）", attemptRecord.length());
                        String planFp = planFingerprint(plan);
                        if (planFp != null && planFp.equals(prevPlanFp)) {
                            PluginLoggerUtil.debug("ReAct闭环", I18nService.tr("检测到 plan 级循环，强制结束闭环"));
                            yield CompletableFuture.completedFuture(BatchResult.done(summary, I18nService.tr("重规划循环，输出当前结果"), round));
                        }
                        // 进度提示（第 N+1 轮重规划）
                        sendRetryProgress(player, round + 1);
                        // 生命周期钩子：REPLAN 重规划
                        if (player != null) {
                            LifecycleHookRegistry.getInstance().fireReplan(new ReplanEvent(player.getUniqueId(), sessionId, attemptRecord, null, round));
                        }
                        yield plugin.getIntentRecognizer().recognizeIntentWithRetry(userMessage, history, player, attemptRecord, sessionId)
                                // 轮内超时：REPLAN 重规划单次上限（总超时 240s 粒度太粗，重规划卡死会耗尽整链预算）
                                .orTimeout(180, TimeUnit.SECONDS).exceptionally(ex -> {
                                    // LLM 瞬时故障不击穿整链，降级 FALLBACK 回退普通 AI
                                    PluginLoggerUtil.warn("ReAct闭环", I18nService.tr("重规划调用失败: {}"), ex.getMessage());
                                    return null;
                                }).thenCompose(newPlan -> {
                                    if (newPlan == null || !newPlan.isValid()) {
                                        PluginLoggerUtil.debug("ReAct闭环", "重规划返回无效 plan，回退普通 AI");
                                        return CompletableFuture.completedFuture(BatchResult.fallback(summary, I18nService.tr("重规划失败，回退普通 AI"), round));
                                    }
                                    PluginLoggerUtil.debug("ReAct闭环", "重规划产出新 plan：{} 步", newPlan.getStepCount());
                                    return executeRound(newPlan, baseContext, history, userMessage, player, listener, cumulative, round + 1, maxRounds, null, planFingerprint(plan), lastKnownSummary, cancelled, sessionId, generation, earlyFallback);
                                });
                    }
                };
            });
        });
    }

    /**
     * 把累积结果（前轮独有步骤）合并进 summary，并重算统计。
     * 当轮已有的 stepId 不重复追加（累积以当轮为准）。供裁决/终态看全部执行成果。
     */
    private void mergeCumulativeInto(AnalysisSummary summary, CumulativeResults cumulative) {
        Set<String> roundStepIds = new HashSet<>();
        for (AnalysisSummary.StepResult r : summary.getResults()) {
            if (r.stepId() != null) roundStepIds.add(r.stepId());
        }
        int merged = 0;
        for (Map.Entry<String, SkillResult> e : cumulative.getAllResultsWithStepIds().entrySet()) {
            String stepId = e.getKey();
            if (stepId == null || roundStepIds.contains(stepId)) continue;
            SkillResult sr = e.getValue();
            // 前轮累积步骤带其原始执行轮次与实参元数据（裁决输入需据此标注轮次、追溯参数）
            CumulativeResults.StepInfo info = cumulative.getStep(stepId);
            if (info != null) {
                summary.addResult(stepId, info.skillName(), info.action(), info.entities(), info.round(), sr.getStatus().name(), sr.getMessage(), sr.getEvidence());
            } else {
                summary.addResult(stepId, sr.getStatus().name(), sr.getMessage(), sr.getEvidence());
            }
            merged++;
        }
        PluginLoggerUtil.debug("ReAct闭环", "合并前轮累积 {} 步进本轮摘要", merged);
        // 重算统计（合并后结果数变化）
        int success = 0, failure = 0, skipped = 0, needInfo = 0;
        for (AnalysisSummary.StepResult r : summary.getResults()) {
            switch (r.status()) {
                case "SUCCESS" -> success++;
                case "SKIPPED" -> skipped++;
                case "NEED_INFO" -> needInfo++;
                default -> failure++;
            }
        }
        summary.statistics(success, failure, skipped, needInfo);
    }

    /**
     * 发送 ReAct 修正轮进度提示（thinking_channel，玩家可感知"仍在迭代"而非卡死）。
     * AFK 等后台场景 player 为 null 时静默跳过。
     */
    private void sendRetryProgress(@Nullable Player player, int nextRound) {
        if (player == null || !player.isOnline()) {
            return;
        }
        MessageUtil.sendThinkingMessage(player, I18nService.tr("🔄 仍在寻找更好的答案...（第 {} 轮）", nextRound));
    }

    /**
     * 从裁决 reruns 构建修订 plan（只含需要重跑的步骤，从原 plan 继承 skill/action，合并 entities）。
     *
     * <p>entities = 原步骤 entities + entityOverrides 覆盖（裁决只给修正参数，其余参数必须继承原值，
     * 否则重跑会丢失参数甚至以空参重放不可逆操作）。originStepId 可能指向更早轮的 step
     * （多轮 RETRY 时当前 plan 的 stepId 已变），找不到时从 cumulative 步骤索引回溯。</p>
     */
    private TaskPlan buildRetryPlan(TaskPlan originalPlan, CumulativeResults cumulative, List<ExecutionVerdict.RerunInstruction> reruns) {
        TaskPlan plan = new TaskPlan(originalPlan.getGoal(), null);
        for (ExecutionVerdict.RerunInstruction r : reruns) {
            if (r.newStepId() == null || r.originStepId() == null) continue;
            // 从原 plan 找 originStepId 对应的步骤（继承 skill/action + 原 entities）
            TaskStep origin = originalPlan.getSteps().stream().filter(s -> s.getId().equals(r.originStepId())).findFirst().orElse(null);
            if (origin == null) {
                // 跨轮回溯：originStepId 可能指向更早轮执行的 step
                CumulativeResults.StepInfo info = cumulative != null ? cumulative.getStep(r.originStepId()) : null;
                if (info != null) {
                    origin = new TaskStep(r.originStepId(), info.skillName(), info.action(), info.entities(), List.of());
                }
            }
            if (origin == null) continue;
            // 合并：原 entities 为底，entityOverrides 覆盖修正值
            Map<String, String> entities = new HashMap<>(origin.getEntities());
            if (r.entityOverrides() != null) {
                entities.putAll(r.entityOverrides());
            }
            plan.addStep(new TaskStep(r.newStepId(), origin.getSkillName(), origin.getAction(), entities, List.of()));
        }
        return plan;
    }

    /**
     * 构建 REPLAN 重跑的"前轮尝试记录"（注入意图识别 user 端）。
     */
    private String buildAttemptRecord(CumulativeResults cumulative, String verdictReasoning) {
        StringBuilder sb = new StringBuilder();
        sb.append(I18nService.tr("[前轮执行结果]")).append("\n");
        cumulative.getAllResults().forEach(r ->
                // 复用全局统一标记约定 [STATUS] message（与裁决输入/二次分析同构）
                sb.append("- ").append(SkillResultFormatter.toLlmText(r.getStatus().name(), r.getMessage())).append("\n"));
        if (verdictReasoning != null && !verdictReasoning.isEmpty()) {
            sb.append("\n").append(I18nService.tr("[裁决说明]")).append("\n").append(verdictReasoning);
        }
        return sb.toString();
    }

    /**
     * reruns 行为指纹（循环检测用）。只取 originStepId + 排序后的 entityOverrides——
     * newStepId 每轮必全新（提示词强制），若纳入指纹则"连续相似 rerun"永不命中。
     */
    private static String rerunFingerprint(List<ExecutionVerdict.RerunInstruction> reruns) {
        if (reruns == null || reruns.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (ExecutionVerdict.RerunInstruction r : reruns) {
            sb.append(r.originStepId()).append("|").append(r.entityOverrides() != null ? new java.util.TreeMap<>(r.entityOverrides()) : "{}").append(";");
        }
        return sb.toString();
    }

    /**
     * plan 语义指纹（循环检测用）。按步骤顺序拼接 skill.action + entities——
     * 顺序有意义（依赖链重排是不同计划），entities 变化（改参数的重规划）也是不同计划。
     */
    private static String planFingerprint(TaskPlan plan) {
        if (plan == null || plan.getSteps().isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (TaskStep s : plan.getSteps()) {
            sb.append(s.getSkillName()).append(".").append(s.getAction()).append(new java.util.TreeMap<>(s.getEntities())).append(";");
        }
        return sb.toString();
    }

}
