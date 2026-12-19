package com.zm.kilacraftAI.handler;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.enums.ConversationSourceEnum;
import com.zm.kilacraftAI.common.enums.OutputChannelEnum;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.common.util.AIRequestValidatorUtil;
import com.zm.kilacraftAI.common.util.LLMResponseUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.handler.impl.PlayerResponseHandler;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.llm.DeepSeekServerTools;
import com.zm.kilacraftAI.llm.GenericLLMProvider;
import com.zm.kilacraftAI.llm.LLMProvider;
import com.zm.kilacraftAI.metrics.MetricsCollector;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.service.lifecycle.CommittedActionCache;
import com.zm.kilacraftAI.service.lifecycle.LifecycleEventDispatcher;
import com.zm.kilacraftAI.service.lifecycle.LifecycleEventPublisher;
import com.zm.kilacraftAI.service.lifecycle.RequestLifecycleManager;
import com.zm.kilacraftAI.service.lifecycle.RequestTraceCollector;
import com.zm.kilacraftAI.service.mod.ModChannelHandler;
import com.zm.kilacraftAI.service.output.AIResponsePipeline;
import com.zm.kilacraftAI.service.suggestion.SuggestionService;
import com.zm.kilacraftAI.skills.framework.SkillContext;
import com.zm.kilacraftAI.skills.framework.SkillResultFormatter;
import com.zm.kilacraftAI.skills.framework.SkillStatus;
import com.zm.kilacraftAI.skills.framework.lifecycle.LifecycleHookRegistry;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.ExecutionEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.RecognitionEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.RequestEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.ResponseEvent;
import com.zm.kilacraftAI.skills.framework.resume.PendingAction;
import com.zm.kilacraftAI.skills.framework.resume.PendingResume;
import com.zm.kilacraftAI.skills.framework.resume.PendingResumeManager;
import com.zm.kilacraftAI.skills.framework.task.*;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * AI 请求统一处理器
 *
 * <p>封装 LLM 意图识别和技能执行的通用逻辑，供 ChatListener 和 KilacraftCommand 复用</p>
 *
 * @author Zm_Mmm
 * @since 2026-03-31
 */
public class AIRequestHandler {

    private final KilacraftAI plugin;
    private final AIRequestValidatorUtil validator;
    private final LanguageManager languageManager;

    public AIRequestHandler(KilacraftAI plugin) {
        this.plugin = plugin;
        this.validator = new AIRequestValidatorUtil(plugin);
        this.languageManager = plugin.getLanguageManager();
        // 注册执行轨迹收集器（addIfAbsent 幂等——多实例构造只注册一次）：
        // 收集所有阶段 reasoning + 技能执行 + 裁决，终态序列化为 trace 随对话持久化
        LifecycleHookRegistry reg = LifecycleHookRegistry.getInstance();
        RequestTraceCollector traceCollector = RequestTraceCollector.getInstance();
        reg.registerLlmHook(traceCollector);
        reg.registerSkillHook(traceCollector);
        reg.registerRequestHook(traceCollector);
        // 注册生命周期事件发布器：内部钩子 → 公开 Bukkit 事件（异步分发，第三方订阅）。
        // Server/PluginManager 缺失时跳过（无 Bukkit 运行时）
        if (plugin.getServer() != null && plugin.getServer().getPluginManager() != null) {
            LifecycleEventDispatcher dispatcher = LifecycleEventDispatcher.init(plugin.getServer().getPluginManager()::callEvent);
            LifecycleEventPublisher publisher = new LifecycleEventPublisher(dispatcher);
            reg.registerLlmHook(publisher);
            reg.registerSkillHook(publisher);
            reg.registerRequestHook(publisher);
        }
    }

    /**
     * 处理玩家 AI 请求
     *
     * @param publicReply 是否将 AI 回复广播给所有在线玩家（公屏回复）
     * @param source      来源标识
     */
    public void handleAIRequest(Player player, String message, Deque<ConversationManager.Message> playerHistory, boolean enableAgent, boolean publicReply, ConversationSourceEnum source, long sessionId, long generation) {
        RequestContext ctx = buildPlayerContext(player, sessionId, message, playerHistory, publicReply, source, null, generation);
        LifecycleHookRegistry.getInstance().fireRequestBegin(new RequestEvent(player.getUniqueId(), sessionId, message, source, generation, 0));
        handleAIRequestInternal(message, ctx, enableAgent);
    }

    /**
     * 玩家冷却是否就绪（Mod 输入入口复用聊天/命令同一冷却器）。
     */
    public boolean isCooldownReady(UUID playerId) {
        return validator.isCooldownReady(playerId);
    }

    /**
     * 启动玩家冷却计时。
     */
    public void startCooldown(UUID playerId) {
        validator.startCooldown(playerId);
    }

    /**
     * 获取冷却剩余秒数。
     */
    public long getRemainingCooldownSeconds(UUID playerId) {
        return validator.getRemainingCooldownSeconds(playerId);
    }

    /**
     * 构建玩家请求上下文（sendResponse/sendError 回调 + RequestContext），
     * 供 {@link #handleAIRequest} 与 {@link #handleForcedSkillResult} 复用。
     */
    private RequestContext buildPlayerContext(Player player, long sessionId, String message, Deque<ConversationManager.Message> history, boolean publicReply, ConversationSourceEnum source, String executionSource, long generation) {
        // 使用统一的响应管线
        AIResponsePipeline pipeline = plugin.getResponsePipeline();

        // 触发者输出统一经此回调：流式开启时走 completeStream 终结状态机，否则走 send。
        // 公屏广播不内嵌于此——由 handleNormalAIRequest/handleTaskPlan
        // 在 LLM 完成后按 ctx.isBroadcast() 显式补，保证触发者的流式状态机被正确终结。
        Consumer<String> sendResponse = response -> {
            // 流式开启（Mod 玩家恒流式）时走 completeStream 终结状态机，否则走 send
            if (pipeline.streamActiveFor(player)) {
                pipeline.completeStream(player, response, OutputScenarioEnum.NORMAL_CHAT, sessionId);
            } else {
                pipeline.send(player, response, OutputScenarioEnum.NORMAL_CHAT, sessionId);
            }
        };
        Consumer<String> sendError = error -> {
            // 错误回调统一取消流式占位符（非流式时 cancelStream 是 no-op），避免卡在"正在思考中"
            pipeline.cancelStream(player, sessionId);
            pipeline.sendError(player, languageManager.getPluginCommandError() + error);
        };
        return new RequestContext(player.getName(), player, sessionId, message, history, sendResponse, sendError, OutputScenarioEnum.NORMAL_CHAT, publicReply, source, executionSource, generation, System.currentTimeMillis());
    }

    /**
     * /kila run 强制技能入口：复用正常流程的"执行 + AI 二次总结 / 失败回退"，仅省略 Phase 1 意图识别。
     * recognized 为 recognizeForcedSkill 的结果（TaskPlan），由 {@link #dispatchIntentResult} 统一分发。
     */
    public void handleForcedSkillResult(Player player, TaskPlan recognized, String message, Deque<ConversationManager.Message> history, ConversationSourceEnum source, long sessionId, long generation) {
        RequestContext ctx = buildPlayerContext(player, sessionId, message, history, false, source, "manual_run", generation);
        LifecycleHookRegistry.getInstance().fireRequestBegin(new RequestEvent(player.getUniqueId(), sessionId, message, source, generation, 0));
        dispatchIntentResult(recognized, message, ctx);
    }

    /**
     * 本请求是否已被取消（生命周期：Mod STOP / 玩家下线 / 新请求取代）。
     */
    private boolean isCancelled(RequestContext ctx) {
        return ctx.player() != null && RequestLifecycleManager.getInstance().isCancelled(ctx.player().getUniqueId(), ctx.sessionId(), ctx.generation());
    }

    /**
     * 请求终态：中断兜底写历史（收集器有内容时）+ 释放互斥。
     */
    private void endRequest(RequestContext ctx) {
        if (ctx.player() != null) {
            UUID pid = ctx.player().getUniqueId();
            // 中断兜底：请求未正常完成（未走 saveToHistory 消费收集器），但收集器有执行进度/思考——
            // 写入中断记录（user + 执行进度摘要 + trace），供下次 LLM 从历史续读断点续传。
            // 正常完成路径 saveToHistory 已消费收集器（hasContent=false），不会重复写。
            RequestTraceCollector collector = RequestTraceCollector.getInstance();
            if (collector.hasContent(pid, ctx.sessionId())) {
                PluginLoggerUtil.debug("AI请求", "请求中断，写入执行进度摘要兜底");
                String summary = collector.buildInterruptSummary(pid, ctx.sessionId());
                String trace = collector.getAndSerialize(pid, ctx.sessionId());
                if (summary != null) {
                    validator.saveToHistory(ctx.history(), ctx.message(), summary, pid, null, ctx.source(), trace, System.currentTimeMillis() - ctx.requestStartedAt(), ctx.sessionId());
                }
            }
        }
        finishRequest(ctx);
    }

    /**
     * 释放互斥并通知请求结束。控制流短路（如续体取消/槽位失效）只走此处——
     * 分类 LLM 残留的思考内容不构成可续传的执行进度，不写中断历史。
     */
    private void finishRequest(RequestContext ctx) {
        if (ctx.player() == null) return;
        UUID pid = ctx.player().getUniqueId();
        RequestLifecycleManager.getInstance().end(pid, ctx.sessionId(), ctx.generation());
        PluginLoggerUtil.debug("AI请求", "请求结束，耗时 {} ms", System.currentTimeMillis() - ctx.requestStartedAt());
        LifecycleHookRegistry.getInstance().fireRequestEnd(new RequestEvent(pid, ctx.sessionId(), ctx.message(), ctx.source(), ctx.generation(), System.currentTimeMillis() - ctx.requestStartedAt()));
    }

    /**
     * 处理 AI 请求（内部统一逻辑）。
     */
    private void handleAIRequestInternal(String message, RequestContext ctx, boolean enableAgent) {
        // 生命周期取消检查：STOP/下线/新请求取代后，整链短路不再发起任何 LLM 调用或技能执行
        if (isCancelled(ctx)) {
            endRequest(ctx);
            return;
        }
        // 校验 API Key 是否已配置
        if (!plugin.getConfigManager().isApiKeyConfigured()) {
            String hint = I18nService.tr("§c[AI请求] API Key 未配置！请编辑 plugins/Kilacraft-AI/llm.yml 中的 llm.api_key 后重启服务器或执行 /kila reload");
            ctx.sendError.accept(hint);
            PluginLoggerUtil.warn("AI请求", "拒绝请求：API Key 未配置");
            // 短路路径必须释放互斥（否则该玩家后续请求被永久拒绝）
            endRequest(ctx);
            return;
        }

        if (!enableAgent) {
            PluginLoggerUtil.debug("AI请求", "Agent 能力已禁用，进入普通 AI 处理");
            MetricsCollector.getInstance().recordRequestType("normal_chat");
            handleNormalAIRequest(message, ctx, null);
            return;
        }

        PluginLoggerUtil.debug("AI请求", "开始 LLM 意图识别，用户：{}, 消息：{}", ctx.name(), message);

        var intentRecognizer = plugin.getIntentRecognizer();
        if (intentRecognizer == null) {
            MetricsCollector.getInstance().recordRequestType("normal_chat");
            handleNormalAIRequest(message, ctx, null);
            return;
        }

        // 待确认续体恢复短路：玩家存在活跃槽位时，先分类本轮回复是否针对待确认操作
        if (ctx.player() != null) {
            PendingResume slot = PendingResumeManager.getInstance().get(ctx.player().getUniqueId(), ctx.sessionId());
            if (slot != null) {
                PluginLoggerUtil.debug("AI请求", "检测到待确认续体：{}.{}，进入恢复分类", slot.getSkillName(), slot.getAction());
                intentRecognizer.classifyPendingResponse(message, slot, ctx.player(), ctx.sessionId()).orTimeout(60, TimeUnit.SECONDS).thenAccept(pa -> {
                    if (pa != null) {
                        // 恢复/补值/取消 → 计为一次 skill_execution（仅在此记一次，避免与 runNormalRecognition 双计）
                        MetricsCollector.getInstance().recordRequestType("skill_execution");
                        handlePendingAction(pa, message, ctx);
                    } else {
                        // 无关回复 → 正常两阶段识别（runNormalRecognition 内部记一次），槽位不动（靠 TTL 兜底）
                        runNormalRecognition(message, ctx);
                    }
                }).exceptionally(throwable -> {
                    PluginLoggerUtil.warn("AI请求", "待确认续体分类失败: {}", throwable.getMessage());
                    ctx.sendError.accept(I18nService.tr("待确认续体分类失败: {}", formatAsyncError(throwable)));
                    // 异步链中断：释放互斥
                    endRequest(ctx);
                    return null;
                });
                return;
            }
        }

        runNormalRecognition(message, ctx);
    }

    /**
     * 正常两阶段意图识别 + 分发（TaskPlan / 单意图 / 回退普通 AI）。
     */
    private void runNormalRecognition(String message, RequestContext ctx) {
        var intentRecognizer = plugin.getIntentRecognizer();
        if (intentRecognizer == null) {
            MetricsCollector.getInstance().recordRequestType("normal_chat");
            handleNormalAIRequest(message, ctx, null);
            return;
        }
        intentRecognizer.recognizeIntent(message, ctx.history(), ctx.player(), ctx.sessionId()).orTimeout(180, TimeUnit.SECONDS).thenAccept(result -> {
            dispatchIntentResult(result, message, ctx);
        }).exceptionally(throwable -> {
            PluginLoggerUtil.warn("AI请求", "意图识别失败: {}", throwable.getMessage());
            ctx.sendError.accept(I18nService.tr("意图识别失败: {}", formatAsyncError(throwable)));
            // 异步链中断：释放互斥
            endRequest(ctx);
            return null;
        });
    }

    /**
     * 分发意图识别结果：有效 TaskPlan → {@link #handleTaskPlan}；无效 → 回退普通 AI。
     */
    private void dispatchIntentResult(TaskPlan taskPlan, String message, RequestContext ctx) {
        if (taskPlan == null) {
            taskPlan = TaskPlan.createInvalid(I18nService.tr("识别器不可用"), false, null);
        }
        // 生命周期钩子：意图识别完成
        LifecycleHookRegistry.getInstance().fireRecognitionComplete(new RecognitionEvent(ctx.player() != null ? ctx.player().getUniqueId() : null, ctx.sessionId(), message, taskPlan, taskPlan.isValid()));
        if (taskPlan.isValid()) {
            MetricsCollector.getInstance().recordRequestType("skill_execution");
            handleTaskPlan(taskPlan, message, ctx, false, false);
        } else {
            PluginLoggerUtil.debug("AI请求", "意图识别结束，回退到普通 AI 处理");
            MetricsCollector.getInstance().recordRequestType("normal_chat");
            if (taskPlan.isSkillFailed()) {
                String enrichedMessage = message + "\n[系统提示：" + SkillResultFormatter.toLlmText(SkillStatus.FAILURE.name(), I18nService.tr("技能系统未能处理此请求")) + "]";
                handleNormalAIRequest(enrichedMessage, ctx, message);
            } else if (taskPlan.getReasoning() != null && !taskPlan.getReasoning().isEmpty()) {
                String enrichedMessage = message + "\n" + I18nService.tr("[识别说明]") + "\n" + taskPlan.getReasoning();
                handleNormalAIRequest(enrichedMessage, ctx, message);
            } else {
                handleNormalAIRequest(message, ctx, null);
            }
        }
    }

    /**
     * 处理任务计划（1 步或多步统一路径）。
     */
    private void handleTaskPlan(TaskPlan taskPlan, String message, RequestContext ctx, boolean resume, boolean confirmed) {
        PluginLoggerUtil.debug("AI请求", "识别到任务计划：{}（{}步）", taskPlan.getGoal(), taskPlan.getStepCount());

        SkillContext context = new SkillContext(ctx.player(), null, new HashMap<>());
        context.withSessionId(ctx.sessionId());
        if (ctx.executionSource() != null) {
            context.withAudit(message, ctx.executionSource());
        }
        if (confirmed) {
            context.withConfirmed(true);
        }

        // Mod 通知（STAGE_PUSH 实时段）已移至 SkillExecutionHook 钩子消费者，listener 传 null

        // ReAct-Batch 闭环：max_rounds >= 2 时走迭代（执行→裁决→修正），否则退化 PAE 开环
        int maxRounds = plugin.getConfigManager().getReactBatchMaxRounds();
        // 生命周期钩子：技能执行开始
        if (ctx.player() != null) {
            LifecycleHookRegistry.getInstance().fireExecutionStart(new ExecutionEvent(ctx.player().getUniqueId(), ctx.sessionId(), taskPlan, maxRounds));
        }
        if (maxRounds <= 1) {
            PluginLoggerUtil.debug("AI请求", "max_rounds={}，闭环关闭，走 PAE 开环", maxRounds);
            TaskExecutor taskExecutor = new TaskExecutor(plugin.getSkillManager());
            taskExecutor.executeTask(taskPlan, context, ctx.history(), message, null, null, ctx.sessionId(), ctx.generation()).thenAccept(summary -> {
                // 先于 NEED_INFO 判断：改由原生搜索处理时，不再向 Mod 玩家发「需要补充信息」信号
                if (nativeSearchTakesOver(taskPlan, summary)) {
                    takeOverWithNativeSearch(taskPlan.getSteps().get(0).getSkillName(), message, ctx);
                    return;
                }
                boolean hasNeedInfo = summary.getResults().stream().anyMatch(r -> SkillStatus.NEED_INFO.name().equals(r.status()));
                if (resume && ctx.player() != null && !hasNeedInfo) {
                    PendingResumeManager.getInstance().clear(ctx.player().getUniqueId(), ctx.sessionId());
                }
                if (hasNeedInfo && ctx.player() != null) {
                    notifyModNeedInfo(ctx.player(), ctx.sessionId());
                }
                outputTaskResult(summary, null, context, message, ctx);
            }).exceptionally(throwable -> {
                if (resume && ctx.player() != null) {
                    PendingResumeManager.getInstance().clear(ctx.player().getUniqueId(), ctx.sessionId());
                }
                ctx.sendError.accept(formatAsyncError(throwable));
                PluginLoggerUtil.error("AI请求", I18nService.tr("任务执行异常: {}", throwable.getMessage()), throwable);
                // 异步链中断：释放互斥
                endRequest(ctx);
                return null;
            });
            return;
        }

        // 内置联网搜索没能完成而对话模型自带联网搜索时，不让闭环继续裁决、重试：这一轮执行完就回退，由下方接管。
        // 记下触发接管的那一步技能名——闭环里重规划过的计划可能已经不是最初那个
        AtomicReference<String> takeoverSkill = new AtomicReference<>();
        plugin.getBatchReActLoop().execute(taskPlan, context, ctx.history(), message, ctx.player(), null, ctx.sessionId(), ctx.generation(), (roundPlan, summary) -> {
            if (!nativeSearchTakesOver(roundPlan, summary)) {
                return false;
            }
            takeoverSkill.set(roundPlan.getSteps().get(0).getSkillName());
            return true;
        }).thenAccept(batchResult -> {
            // 生命周期取消守卫：STOP 后闭环完成也不输出（中断兜底由 endRequest 处理）。
            // endRequest 必须只在 cancel 分支调——正常终态（DONE/FALLBACK/NEED_INFO）由下游
            // outputTaskResult/handleNormalAIRequest 内部 saveToHistory 消费收集器后再 endRequest，
            // 否则提前 endRequest 会误触发中断兜底（收集器未消费→hasContent=true→双写+trace 错位）
            if (isCancelled(ctx)) {
                endRequest(ctx);
                return;
            }
            PluginLoggerUtil.debug("AI请求", "闭环终态 {}（第 {} 轮）", batchResult.terminal(), batchResult.roundsCompleted());
            switch (batchResult.terminal()) {
                case DONE -> {
                    // 续体恢复终局清槽位（NEED_INFO 已由 executeRound 处理中断）
                    if (resume && ctx.player() != null) {
                        PendingResumeManager.getInstance().clear(ctx.player().getUniqueId(), ctx.sessionId());
                    }
                    outputTaskResult(batchResult.summary(), batchResult.verdictReasoning(), context, message, ctx);
                }
                case FALLBACK -> {
                    if (resume && ctx.player() != null) {
                        PendingResumeManager.getInstance().clear(ctx.player().getUniqueId(), ctx.sessionId());
                    }
                    if (takeoverSkill.get() != null) {
                        takeOverWithNativeSearch(takeoverSkill.get(), message, ctx);
                    } else {
                        String enrichedMessage = buildFallbackMessage(message, batchResult);
                        handleNormalAIRequest(enrichedMessage, ctx, message);
                    }
                }
                case NEED_INFO -> {
                    if (ctx.player() != null) {
                        notifyModNeedInfo(ctx.player(), ctx.sessionId());
                    }
                    // 非 Mod 玩家：走二次分析把 [NEED_INFO] 转成自然语言询问（与 PAE 开环路径对称）。
                    // Mod 玩家已收结构化信号，此处二次分析同样生成自然语言（Mod 也走聊天流），不冲突。
                    outputTaskResult(batchResult.summary(), null, context, message, ctx);
                }
            }
        }).exceptionally(throwable -> {
            endRequest(ctx);
            if (resume && ctx.player() != null) {
                PendingResumeManager.getInstance().clear(ctx.player().getUniqueId(), ctx.sessionId());
            }
            ctx.sendError.accept(formatAsyncError(throwable));
            PluginLoggerUtil.error("AI请求", I18nService.tr("ReAct 闭环异常: {}", throwable.getMessage()), throwable);
            return null;
        });
    }

    /**
     * 任务结果转述输出（DONE 终态：二次分析 → 历史 → 推荐 → 广播）。
     */
    private void outputTaskResult(AnalysisSummary summary, String verdictReasoning, SkillContext context, String message, RequestContext ctx) {
        // 合并裁决说明而非覆盖——summary.reasoning 已含识别阶段 reasoning（能力缺口说明），
        // 强制 DONE 的样板文案（"达到最大轮次"等）不得冲掉原始识别说明
        if (verdictReasoning != null && !verdictReasoning.isEmpty()) {
            String existing = summary.getReasoning();
            summary.reasoning((existing != null && !existing.isEmpty()) ? existing + "\n" + verdictReasoning : verdictReasoning);
        }
        // 生命周期取消检查：STOP 后不发起二次分析（避免"停止后收到新回复"）
        if (isCancelled(ctx)) {
            endRequest(ctx);
            return;
        }
        // 玩家已离线：不发起二次分析（避免幻影回复 + "玩家不在线"入库）
        if (ctx.player() == null || !ctx.player().isOnline()) {
            endRequest(ctx);
            return;
        }
        plugin.getLlmOutputCoordinator().outputAnalysisResult(ctx.player(), summary, context, ctx.history(), OutputScenarioEnum.TASK_RESULT, false, CacheCallTypeEnum.SECONDARY_ANALYSIS, ctx.sessionId()).thenAccept(result -> {
            // 生命周期取消守卫：STOP 后迟到响应不输出、不写历史（中断兜底由 endRequest 处理）
            if (isCancelled(ctx)) {
                endRequest(ctx);
                return;
            }
            // 只写成功回复进历史——"玩家不在线"/"LLM 预算熔断"等失败文案不入库（防假历史条目污染上下文）
            if (!result.isSuccess()) {
                PluginLoggerUtil.debug("AI请求", "二次分析未成功，跳过历史写入: {}", result.getMessage());
                endRequest(ctx);
                return;
            }
            // 生命周期钩子：回复完成
            LifecycleHookRegistry.getInstance().fireResponseComplete(new ResponseEvent(ctx.player().getUniqueId(), ctx.sessionId(), OutputScenarioEnum.TASK_RESULT, result.getMessage(), null));
            // 正常完成：saveToHistory 消费收集器（getAndSerialize），然后 endRequest——收集器此时已空
            // （hasContent=false），中断兜底不会重复写。endRequest 必须在 saveToHistory 之后，否则兜底误触发双写
            UUID pid = ctx.player().getUniqueId();
            validator.saveToHistory(ctx.history(), message, result.getMessage(), pid, null, ctx.source(), RequestTraceCollector.getInstance().getAndSerialize(pid, ctx.sessionId()), System.currentTimeMillis() - ctx.requestStartedAt(), ctx.sessionId());
            // 任务正常完成（DONE 转述成功）：清空该玩家跨请求 committed 签名（逻辑任务边界）。
            // 中断路径不清（保留供续传兜底）；普通对话不清（非任务，不影响上次中断任务的 committed）
            CommittedActionCache.getInstance().clearOnRequestComplete(pid, ctx.sessionId());
            triggerSuggestion(ctx, OutputScenarioEnum.TASK_RESULT);

            if (ctx.isBroadcast()) {
                boolean isChatChannel = (plugin.getResponsePipeline().getChannelForScenario(OutputScenarioEnum.TASK_RESULT) == OutputChannelEnum.CHAT);
                plugin.getResponsePipeline().broadcast(result.getMessage(), isChatChannel ? ctx.player() : null);
            }
            endRequest(ctx);
        }).exceptionally(throwable -> {
            Throwable cause = throwable.getCause() != null ? throwable.getCause() : throwable;
            if (cause instanceof TimeoutException) {
                // 二次分析超时（LLM future orTimeout 兜底）：此路径 handler 未被通知，
                // 玩家无任何输出——补错误提示（sendError 带 §c 前缀，不写历史）
                ctx.sendError.accept(I18nService.tr("AI 分析超时，请重试"));
            } else {
                // 其他失败：错误已由 handler 上抛（handleError → pipeline.sendError）过一次，
                // 这里不再重复 sendError，只记日志（§c "stopped" 静默路径不走 handleError，由
                // LLMAnalysisService 内部兜底，本分支仅为编程错误兜底）
                PluginLoggerUtil.error("AI请求", I18nService.tr("二次分析输出失败: {}", throwable.getMessage()), throwable);
            }
            // 异步链中断：释放互斥
            endRequest(ctx);
            return null;
        });
    }

    /**
     * 构建 FALLBACK 回退普通 AI 的 enrichedMessage（多步结果聚合 + 裁决说明）。
     */
    private String buildFallbackMessage(String message, BatchResult batchResult) {
        StringBuilder sb = new StringBuilder(message);
        sb.append("\n[系统提示：").append(SkillResultFormatter.toLlmText(SkillStatus.FAILURE.name(), I18nService.tr("技能执行未满足需求，以下为执行结果供参考"))).append("]");
        sb.append("\n").append(I18nService.tr("[执行结果]")).append("\n");
        for (AnalysisSummary.StepResult r : batchResult.summary().getResults()) {
            sb.append("- ").append(SkillResultFormatter.toLlmText(r.status(), r.message())).append("\n");
        }
        if (batchResult.verdictReasoning() != null && !batchResult.verdictReasoning().isEmpty()) {
            // 裁决 reasoning 用 [裁决说明] 标记（[识别说明] 有"能力缺口"语义绑定，裁决说明 ≠ 识别说明）
            sb.append("\n").append(I18nService.tr("[裁决说明]")).append("\n").append(batchResult.verdictReasoning());
        }
        return sb.toString();
    }

    /**
     * 处理待确认续体的恢复动作。CONFIRM/RESPOND 构建单步 TaskPlan 走统一执行路径，
     * CANCEL 清槽位。终局清理由 {@link #handleTaskPlan} 的 resume 参数控制。
     */
    private void handlePendingAction(PendingAction pa, String message, RequestContext ctx) {
        UUID pid = ctx.player().getUniqueId();

        PendingResume slot = PendingResumeManager.getInstance().claim(pid, ctx.sessionId());
        if (slot == null) {
            PluginLoggerUtil.debug("续体", "玩家 {} 的待确认续体已被并发认领/过期/取消", ctx.name());
            ctx.sendResponse.accept(I18nService.tr("该操作正在处理或已失效，请重新描述你的需求。"));
            // 短路路径必须释放互斥（否则该玩家后续请求被永久拒绝）
            finishRequest(ctx);
            return;
        }

        if (pa.getType() == PendingAction.Type.CANCEL) {
            PendingResumeManager.getInstance().clear(pid, ctx.sessionId());
            PluginLoggerUtil.debug("续体", "玩家 {} 取消待确认操作", ctx.name());
            ctx.sendResponse.accept(I18nService.tr("已取消该操作。"));
            // 短路路径必须释放互斥（否则该玩家后续请求被永久拒绝）
            finishRequest(ctx);
            return;
        }

        Map<String, String> entities = new HashMap<>(slot.getEntities());
        boolean confirmed = (pa.getType() == PendingAction.Type.CONFIRM);
        if (pa.getType() == PendingAction.Type.RESPOND && pa.getEntities() != null) {
            entities.putAll(pa.getEntities());
        }

        PluginLoggerUtil.debug("续体", "恢复执行：{}.{}（confirmed={}）", slot.getSkillName(), slot.getAction(), confirmed);
        TaskPlan plan = new TaskPlan(slot.getSkillName() + "." + slot.getAction(), null);
        plan.addStep(new TaskStep("step_0", slot.getSkillName(), slot.getAction(), entities, List.of()));
        handleTaskPlan(plan, message, ctx, true, confirmed);
    }

    /**
     * 向安装了 Mod 的玩家推送结构化 NEED_INFO 信号（skill 请求补充信息）。
     * 未装 Mod 的玩家不受影响——其 NEED_INFO 体验走 Pipeline 的自然语言回复。
     */
    private void notifyModNeedInfo(Player player, long sessionId) {
        ModChannelHandler handler = plugin.getModChannelHandler();
        if (handler == null || plugin.getModConnectionManager() == null || !plugin.getModConnectionManager().isModReady(player.getUniqueId())) {
            return;
        }
        PendingResume pending = PendingResumeManager.getInstance().get(player.getUniqueId(), sessionId);
        if (pending != null) {
            handler.sendNeedInfo(player, sessionId, pending);
        }
    }

    @Nullable
    private LLMProvider currentLlmProvider() {
        return plugin.getLlmManager() != null ? plugin.getLlmManager().getCurrentProvider() : null;
    }

    /**
     * 内置搜索技能没能完成时，是否改由对话模型自带的原生联网搜索处理。
     *
     * <p>只看能力探测的结论：已确认或正在确认支持才接管，其余情况照旧把技能失败如实告知。</p>
     *
     * @param skillName 刚执行过的技能名
     * @param provider  当前 LLM 提供商，可为 null
     */
    static boolean nativeSearchTakesOver(String skillName, @Nullable LLMProvider provider) {
        if (!"web_search".equals(skillName) || !(provider instanceof GenericLLMProvider generic)) {
            return false;
        }
        DeepSeekServerTools.State state = generic.nativeSearchStatus().state();
        return state == DeepSeekServerTools.State.SUPPORTED || state == DeepSeekServerTools.State.PROBING;
    }

    /**
     * 内置搜索技能没能完成，改由对话模型自带的原生联网搜索处理：不转述失败，把玩家的原话原样交给普通对话。
     * 注入失败提示的话，模型会照着提示向玩家复述「联网搜索未配置」，哪怕它自己刚搜到了结果
     */
    private void takeOverWithNativeSearch(String skillName, String message, RequestContext ctx) {
        PluginLoggerUtil.debug("技能执行", "{} 未完成，改由原生联网搜索处理", skillName);
        if (ctx.player() != null) {
            // 这一步若是 NEED_INFO（如缺少关键词），技能层已经存下续体槽位；改由原生搜索处理后用不上，清掉，
            // 否则玩家的下一句话会被当成对这次追问的补值。清空槽位对不是 NEED_INFO 的情况无副作用
            PendingResumeManager.getInstance().clear(ctx.player().getUniqueId(), ctx.sessionId());
        }
        handleNormalAIRequest(message, ctx, null);
    }

    private boolean nativeSearchTakesOver(TaskPlan plan, AnalysisSummary summary) {
        return nativeSearchTakesOver(plan, summary, currentLlmProvider());
    }

    /**
     * 任务计划只是一次内置联网搜索、而这次搜索没有成功时，是否改由原生联网搜索处理。
     *
     * <p>只看单步计划：多步任务里的一步没完成，交由裁决与回退逻辑照常处理。</p>
     */
    static boolean nativeSearchTakesOver(TaskPlan plan, AnalysisSummary summary, @Nullable LLMProvider provider) {
        if (plan == null || summary == null || plan.getStepCount() != 1 || summary.getResults().size() != 1) {
            return false;
        }
        if (SkillStatus.SUCCESS.name().equals(summary.getResults().get(0).status())) {
            return false;
        }
        return nativeSearchTakesOver(plan.getSteps().get(0).getSkillName(), provider);
    }

    /**
     * 处理普通 AI 请求（无技能调用）。
     *
     * @param message         发给 LLM 的消息（失败/需确认回退时会注入 [STATUS] 系统提示）
     * @param ctx             请求上下文
     * @param originalMessage 存入对话历史的用户原话；为 null 时存 message。
     *                        技能失败/需确认回退路径传入"未污染的原始消息"，避免把 [STATUS] 系统提示写进历史
     */
    private void handleNormalAIRequest(String message, RequestContext ctx, String originalMessage) {
        // 生命周期取消检查：STOP 后不再发起新的 LLM 调用
        if (isCancelled(ctx)) {
            endRequest(ctx);
            return;
        }
        // 玩家已离线：不发起 LLM 调用（避免幻影回复 + 离线 UUID 写历史）
        if (ctx.player() == null || !ctx.player().isOnline()) {
            endRequest(ctx);
            return;
        }
        // 生命周期钩子：回复生成开始
        LifecycleHookRegistry.getInstance().fireResponseStart(new ResponseEvent(ctx.player().getUniqueId(), ctx.sessionId(), ctx.scenario(), null, null));
        PluginLoggerUtil.debug("AI请求", "{} 的历史记录数量：{}", ctx.name(), ctx.history().size());

        String historyMessage = (originalMessage != null) ? originalMessage : message;

        // 流式起点：与 LLMOutputCoordinator 路径对齐发 STREAM_START（Mod 玩家主动对话恒流式，
        // 非 Mod 按全局配置），保证客户端 START/CHUNK/END 配对。缺失会导致客户端 STREAM_END 时
        // streaming 未置位、整段回复残留在流式缓冲，下一次请求的最终正文位置直接显示旧回复。
        if (plugin.getResponsePipeline().streamActiveFor(ctx.player(), ctx.scenario())) {
            plugin.getResponsePipeline().startStream(ctx.player(), plugin.getResponsePipeline().getChannelForScenario(ctx.scenario()), true, ctx.sessionId());
        }

        // RequestContext 仅由玩家流程构建，ctx.player() 非空
        // 持有 PlayerResponseHandler 引用：thenAccept 里取 getReasoning() 持久化思考内容
        PlayerResponseHandler handler = new PlayerResponseHandler(plugin, ctx.player(), ctx.scenario(), ctx.sendResponse, ctx.sessionId());

        // system 保持纯静态（人格 + langDirective）；动态上下文（画像/元数据/时间）由 Provider 统一注入 user 消息
        String systemPrompt = plugin.getConfigManager().getSystemPrompt();

        plugin.getLlmManager().getCurrentProvider().processRequestWithCustomSystemPrompt(message, ctx.player(), ctx.history(), handler, systemPrompt, true, true, false, CacheCallTypeEnum.NORMAL_CHAT).orTimeout(180, TimeUnit.SECONDS).thenAccept(fullResponse -> {
            // 生命周期取消守卫：STOP 后迟到响应不输出、不写历史（中断兜底由 endRequest 处理）
            if (isCancelled(ctx)) {
                endRequest(ctx);
                return;
            }
            // 错误响应已由 handleError 提示玩家；跳过避免错误串污染对话历史
            if (LLMResponseUtil.isErrorResponse(fullResponse)) {
                endRequest(ctx);
                return;
            }
            // 生命周期钩子：回复完成
            LifecycleHookRegistry.getInstance().fireResponseComplete(new ResponseEvent(ctx.player().getUniqueId(), ctx.sessionId(), ctx.scenario(), fullResponse, handler.getReasoning()));
            // 正常完成：saveToHistory 消费收集器（getAndSerialize），然后 endRequest——收集器此时已空
            // （hasContent=false），中断兜底不会重复写。endRequest 必须在 saveToHistory 之后
            UUID pid = ctx.player().getUniqueId();
            validator.saveToHistory(ctx.history(), historyMessage, fullResponse, pid, null, ctx.source(), RequestTraceCollector.getInstance().getAndSerialize(pid, ctx.sessionId()), System.currentTimeMillis() - ctx.requestStartedAt(), ctx.sessionId());
            triggerSuggestion(ctx, OutputScenarioEnum.NORMAL_CHAT);
            // 公屏广播（与 handleTaskPlan 对称）：
            // 触发者的流式状态机已由 sendResponse 回调终结，此处仅给其他玩家补 CHAT 广播
            if (ctx.isBroadcast()) {
                boolean isChatChannel = (plugin.getResponsePipeline().getChannelForScenario(OutputScenarioEnum.NORMAL_CHAT) == OutputChannelEnum.CHAT);
                plugin.getResponsePipeline().broadcast(fullResponse, isChatChannel ? ctx.player() : null);
            }
            endRequest(ctx);
        }).exceptionally(throwable -> {
            endRequest(ctx);
            PluginLoggerUtil.warn("AI请求", "LLM 请求失败: {}", throwable.getMessage());
            ctx.sendError.accept(I18nService.tr("LLM 请求失败: {}", formatAsyncError(throwable)));
            return null;
        });
    }

    /**
     * 把 {@code .exceptionally} 链路里的异常格式化为玩家友好消息：超时→"AI 响应超时"，
     * message 为 null/空→兜底提示（避免裸露 "LLM 请求失败: null" 或异常类名）。
     */
    private static String formatAsyncError(Throwable throwable) {
        if (throwable == null) {
            return I18nService.tr("AI 请求失败，请稍后重试");
        }
        // 沿 cause 链查找超时（CompletableFuture 可能把 TimeoutException 包在 CompletionException 里）
        Throwable t = throwable;
        while (t != null) {
            if (t instanceof TimeoutException) {
                return I18nService.tr("AI 响应超时，请稍后重试");
            }
            t = (t.getCause() == t) ? null : t.getCause();
        }
        // CompletionException 自身 message 通常是 null，优先用 cause 的 message
        Throwable cause = throwable.getCause();
        String msg = (cause != null && cause.getMessage() != null && !cause.getMessage().isBlank()) ? cause.getMessage() : throwable.getMessage();
        if (msg == null || msg.isBlank()) {
            return I18nService.tr("AI 请求失败，请稍后重试");
        }
        return msg;
    }

    /**
     * 触发对话推荐。须在 saveToHistory 之后调用：此时 history 末尾已含本轮 user/assistant，
     * 推荐服务从截断 history 获取完整多轮上下文。门控与来源过滤集中在 SuggestionService。
     */
    private void triggerSuggestion(RequestContext ctx, OutputScenarioEnum scenario) {
        SuggestionService ss = plugin.getSuggestionService();
        if (ss == null || ctx.player() == null) {
            return;
        }
        ss.generateAsync(ctx.player(), ctx.history(), ctx.name(), scenario, ctx.source(), ctx.sessionId());
    }

    /**
     * 请求上下文：一次玩家请求的输入与输出口。
     *
     * <p>{@code sessionId} 是这次请求归属会话的唯一真源——执行、裁决、执行轨迹、流式输出、写历史
     * 全链路只认这里携带的会话，与玩家当前在面板里查看哪个会话无关。上下文只由玩家流程构建；
     * 控制台直接与 AI 对话的路径不存在，不要重建。</p>
     */
    private record RequestContext(String name, Player player, long sessionId, String message,
                                  Deque<ConversationManager.Message> history, Consumer<String> sendResponse,
                                  Consumer<String> sendError, OutputScenarioEnum scenario, boolean isBroadcast,
                                  ConversationSourceEnum source, String executionSource, long generation,
                                  long requestStartedAt) {
    }
}
