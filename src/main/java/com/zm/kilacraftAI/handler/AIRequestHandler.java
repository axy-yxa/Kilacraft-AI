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
import com.zm.kilacraftAI.service.output.AIResponsePipeline;
import com.zm.kilacraftAI.service.suggestion.SuggestionService;
import com.zm.kilacraftAI.skills.framework.*;
import com.zm.kilacraftAI.skills.framework.resume.PendingAction;
import com.zm.kilacraftAI.skills.framework.resume.PendingResume;
import com.zm.kilacraftAI.skills.framework.resume.PendingResumeManager;
import com.zm.kilacraftAI.skills.framework.task.AnalysisSummary;
import com.zm.kilacraftAI.skills.framework.task.TaskExecutor;
import com.zm.kilacraftAI.skills.framework.task.TaskPlan;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
    }

    /**
     * 处理玩家 AI 请求
     *
     * @param publicReply 是否将 AI 回复广播给所有在线玩家（公屏回复）
     * @param source      来源标识
     */
    public void handleAIRequest(Player player, String message, Deque<ConversationManager.Message> playerHistory, boolean enableAgent, boolean publicReply, ConversationSourceEnum source) {
        RequestContext ctx = buildPlayerContext(player, playerHistory, publicReply, source, null);
        handleAIRequestInternal(message, ctx, enableAgent);
    }

    /**
     * 构建玩家请求上下文（sendResponse/sendError 回调 + RequestContext），
     * 供 {@link #handleAIRequest} 与 {@link #handleForcedSkillResult} 复用。
     */
    private RequestContext buildPlayerContext(Player player, Deque<ConversationManager.Message> history, boolean publicReply, ConversationSourceEnum source, String executionSource) {
        // 使用统一的响应管线
        AIResponsePipeline pipeline = plugin.getResponsePipeline();

        // 触发者输出统一经此回调：流式开启时走 completeStream 终结状态机，否则走 send。
        // 公屏广播不内嵌于此——由 handleNormalAIRequest/handleTaskPlan/outputSingleSkillResult
        // 在 LLM 完成后按 ctx.isBroadcast() 显式补，保证触发者的流式状态机被正确终结。
        Consumer<String> sendResponse = response -> {
            if (plugin.getConfigManager().getOutputConfigManager().isStreamEnabled()) {
                pipeline.completeStream(player, response, OutputScenarioEnum.NORMAL_CHAT);
            } else {
                pipeline.send(player, response, OutputScenarioEnum.NORMAL_CHAT);
            }
        };
        Consumer<String> sendError = error -> {
            // 错误回调统一取消流式占位符（非流式时 cancelStream 是 no-op），避免卡在"正在思考中"
            pipeline.cancelStream(player);
            pipeline.sendError(player, languageManager.getPluginCommandError() + error);
        };
        return new RequestContext(player.getName(), player, history, sendResponse, sendError, OutputScenarioEnum.NORMAL_CHAT, publicReply, source, executionSource);
    }

    /**
     * /kila run 强制技能入口：复用正常流程的"执行 + AI 二次总结 / 失败回退"，仅省略 Phase 1 意图识别。
     * recognized 为 recognizeForcedSkill 的结果（TaskPlan / SkillIntent），由 {@link #dispatchIntentResult} 统一分发。
     */
    public void handleForcedSkillResult(Player player, Object recognized, String message, Deque<ConversationManager.Message> history, ConversationSourceEnum source) {
        RequestContext ctx = buildPlayerContext(player, history, false, source, "manual_run");
        dispatchIntentResult(recognized, message, ctx);
    }

    /**
     * 处理 AI 请求（内部统一逻辑）
     */
    private void handleAIRequestInternal(String message, RequestContext ctx, boolean enableAgent) {
        // 校验 API Key 是否已配置
        if (!plugin.getConfigManager().isApiKeyConfigured()) {
            String hint = I18nService.tr("§c[AI请求] API Key 未配置！请编辑 plugins/Kilacraft-AI/llm.yml 中的 llm.api_key 后重启服务器或执行 /kila reload");
            ctx.sendError.accept(hint);
            PluginLoggerUtil.warn("AI请求", "拒绝请求：API Key 未配置");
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
            PendingResume slot = PendingResumeManager.getInstance().get(ctx.player().getUniqueId());
            if (slot != null) {
                PluginLoggerUtil.debug("AI请求", "检测到待确认续体：{}.{}，进入恢复分类", slot.getSkillName(), slot.getAction());
                intentRecognizer.classifyPendingResponse(message, slot, ctx.player()).orTimeout(60, TimeUnit.SECONDS).thenAccept(pa -> {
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
        intentRecognizer.recognizeIntent(message, ctx.history(), ctx.player()).orTimeout(120, TimeUnit.SECONDS).thenAccept(result -> {
            dispatchIntentResult(result, message, ctx);
        }).exceptionally(throwable -> {
            PluginLoggerUtil.warn("AI请求", "意图识别失败: {}", throwable.getMessage());
            ctx.sendError.accept(I18nService.tr("意图识别失败: {}", formatAsyncError(throwable)));
            return null;
        });
    }

    /**
     * 分发意图识别结果：多步骤任务 → {@link #handleTaskPlan}；单意图 → {@link #handleSkillIntent}；
     * 其它/无效 → 回退普通 AI。正常两阶段识别（recognizeIntent）与强制技能（recognizeForcedSkill）
     * 共用此分发，确保"执行 + AI 二次总结 / 失败回退"行为一致。
     */
    private void dispatchIntentResult(Object result, String message, RequestContext ctx) {
        if (result instanceof TaskPlan taskPlan && taskPlan.isMultiStep()) {
            MetricsCollector.getInstance().recordRequestType("skill_execution");
            handleTaskPlan(taskPlan, message, ctx);
        } else if (result instanceof SkillIntent intent && intent.isValid()) {
            MetricsCollector.getInstance().recordRequestType("skill_execution");
            handleSkillIntent(intent, message, ctx);
        } else {
            PluginLoggerUtil.debug("AI请求", "意图识别结束，回退到普通 AI 处理");
            MetricsCollector.getInstance().recordRequestType("normal_chat");
            // 技能路径尝试过但失败（技能名无效/解析失败，识别器已用 §c 前缀标记 rawInput）时，
            // 注入 [FAILURE] 标记，让普通对话 system prompt 的【技能系统回退】规则引导 LLM 如实告知
            // 而非凭知识编造。非技能请求（闲聊/现实话题/Provider 错误）的 rawInput 无 §c 前缀，裸回退普通对话。
            if (result instanceof SkillIntent intent && LLMResponseUtil.isErrorResponse(intent.getRawInput())) {
                String enrichedMessage = message + "\n[系统提示：" + SkillResultFormatter.toLlmText(SkillStatus.FAILURE.name(), I18nService.tr("技能系统未能处理此请求")) + "]";
                handleNormalAIRequest(enrichedMessage, ctx, message);
            } else if (result instanceof SkillIntent intent && intent.getReasoning() != null && !intent.getReasoning().isEmpty()) {
                // 无效意图（非技能失败）携带 reasoning 时，注入 [识别说明] 区域（与二次分析同构），
                // 让普通 AI 看到意图识别判定与原因（如"无技能覆盖/无法执行"），
                // 避免在确认语境下幻觉声称已执行（如"现在为你传送到该位置"）。
                // 闲聊/现实话题的 invalid reasoning 为对应判定，消费规则按需忽略，不影响正常回答。
                String enrichedMessage = message + "\n" + I18nService.tr("[识别说明]") + "\n" + intent.getReasoning();
                handleNormalAIRequest(enrichedMessage, ctx, message);
            } else {
                handleNormalAIRequest(message, ctx, null);
            }
        }
    }

    /**
     * 处理任务计划（多步骤）
     */
    private void handleTaskPlan(TaskPlan taskPlan, String message, RequestContext ctx) {
        PluginLoggerUtil.debug("AI请求", "识别到多步骤任务：{}", taskPlan.getGoal());

        TaskExecutor taskExecutor = new TaskExecutor(plugin.getSkillManager());
        SkillContext context = new SkillContext(ctx.player(), null, new HashMap<>());
        if (ctx.executionSource() != null) {
            context.withAudit(message, ctx.executionSource());
        }

        // TaskExecutor 返回 AnalysisSummary，通过中间层进行 LLM 二次分析
        taskExecutor.executeTask(taskPlan, context, ctx.history(), message).thenAccept(summary -> {
            PluginLoggerUtil.debug("AI请求", "任务计划执行完成，开始 LLM 二次分析...");

            // 通过中间层输出（验证通过后已显示占位符，这里不需要再显示）
            plugin.getLlmOutputCoordinator().outputAnalysisResult(ctx.player(), summary, context, ctx.history(), OutputScenarioEnum.TASK_RESULT, false, CacheCallTypeEnum.SECONDARY_ANALYSIS).thenAccept(result -> {
                // 保存历史记录
                validator.saveToHistory(ctx.history(), message, result.getMessage(), ctx.player() != null ? ctx.player().getUniqueId() : null, null, ctx.source());
                triggerSuggestion(ctx, OutputScenarioEnum.TASK_RESULT);

                // 公屏广播（outputAnalysisResult只输出给触发者，公屏需要额外广播）
                // 如果场景载体是CHAT，需要排除触发者避免重复；否则传null让所有人都收到
                if (ctx.isBroadcast()) {
                    boolean isChatChannel = (plugin.getResponsePipeline().getChannelForScenario(OutputScenarioEnum.TASK_RESULT) == OutputChannelEnum.CHAT);
                    plugin.getResponsePipeline().broadcast(result.getMessage(), isChatChannel ? ctx.player() : null);
                }
            });
        });
    }

    /**
     * 处理技能意图（单意图）。
     */
    private void handleSkillIntent(SkillIntent intent, String message, RequestContext ctx) {
        PluginLoggerUtil.debug("AI请求", "识别到单意图：{}", intent.getAction());
        // 单意图路径不解析 {step_} 占位符（仅多步骤 TaskExecutor 解析）；残留说明 LLM 产出了残缺计划，
        // 参数无法执行，回退普通 AI 引导玩家给出具体值，避免占位符穿透到 skill 报"格式不正确"
        if (containsStepPlaceholder(intent.getEntities())) {
            PluginLoggerUtil.warn("AI请求", "单意图 {} 含未解析占位符 {}，回退普通 AI", intent.getAction(), intent.getEntities());
            SkillResult hint = SkillResult.failure(I18nService.tr("部分参数未能自动解析，请直接说明具体数值"));
            String enriched = message + "\n[系统提示：" + SkillResultFormatter.toLlmText(hint) + "]";
            handleNormalAIRequest(enriched, ctx, message);
            return;
        }
        SkillContext context = new SkillContext(ctx.player(), intent.getAction(), intent.getEntities());
        if (ctx.executionSource() != null) {
            context.withAudit(message, ctx.executionSource());
        }
        executeAndReport(context, intent, message, ctx, false);
    }

    /**
     * 单意图 entities 是否含未解析的 {step_} 占位符（多步骤构造，单意图无法解析）。
     */
    static boolean containsStepPlaceholder(Map<String, String> entities) {
        if (entities == null) return false;
        for (String v : entities.values()) {
            if (v != null && v.contains("{step_")) return true;
        }
        return false;
    }

    /**
     * 处理待确认续体的恢复动作。CONFIRM/RESPOND 用槽位快照（RESPOND 合并本轮新值）复用执行，
     * CANCEL 清槽位。终局清理由 {@link #executeAndReport} 处理。
     */
    private void handlePendingAction(PendingAction pa, String message, RequestContext ctx) {
        UUID pid = ctx.player().getUniqueId();

        // 原子认领（防并发重复消费）；已被认领/过期/取消则提示重试
        PendingResume slot = PendingResumeManager.getInstance().claim(pid);
        if (slot == null) {
            PluginLoggerUtil.debug("续体", "玩家 {} 的待确认续体已被并发认领/过期/取消", ctx.name());
            ctx.sendResponse.accept(I18nService.tr("该操作正在处理或已失效，请重新描述你的需求。"));
            return;
        }

        if (pa.getType() == PendingAction.Type.CANCEL) {
            // claim 已移除槽位，清理暂存 carry
            PendingResumeManager.getInstance().clear(pid);
            PluginLoggerUtil.debug("续体", "玩家 {} 取消待确认操作", ctx.name());
            ctx.sendResponse.accept(I18nService.tr("已取消该操作。"));
            return;
        }

        Map<String, String> entities = new HashMap<>(slot.getEntities());
        boolean confirmed = (pa.getType() == PendingAction.Type.CONFIRM);
        if (pa.getType() == PendingAction.Type.RESPOND && pa.getEntities() != null) {
            entities.putAll(pa.getEntities());
        }

        PluginLoggerUtil.debug("续体", "恢复执行：{}.{}（confirmed={}）", slot.getSkillName(), slot.getAction(), confirmed);
        SkillIntent intent = new SkillIntent(slot.getSkillName(), slot.getAction(), entities, 1.0, message);
        SkillContext context = new SkillContext(ctx.player(), slot.getAction(), entities).withConfirmed(confirmed).withAudit(message, "pending_resume");
        executeAndReport(context, intent, message, ctx, true);
    }

    /**
     * 执行单意图并输出结果（单意图与续体恢复共用）。
     *
     * @param resume 是否续体恢复：true 时 SUCCESS/FAILURE 终局清槽位；NEED_INFO 不清（由 executeSkillByIntent 自动刷新）
     */
    private void executeAndReport(SkillContext context, SkillIntent intent, String message, RequestContext ctx, boolean resume) {
        plugin.getSkillManager().executeSkillByIntent(intent, context).thenCompose(execResult -> {
            if (execResult.isSuccess()) {
                PluginLoggerUtil.debug("技能执行", "技能执行成功");
                return outputSingleSkillResult(execResult, context, message, ctx, intent.getReasoning());
            }
            return CompletableFuture.completedFuture(execResult);
        }).thenAccept(finalResult -> {
            // 终局（SUCCESS/FAILURE）清槽位；NEED_INFO 不清（由 executeSkillByIntent 自动刷新）
            if (resume && ctx.player() != null && finalResult.getStatus() != SkillStatus.NEED_INFO) {
                PendingResumeManager.getInstance().clear(ctx.player().getUniqueId());
            }
            if (finalResult.isSuccess()) {
                // 保存历史记录
                validator.saveToHistory(ctx.history(), message, finalResult.getMessage(), ctx.player() != null ? ctx.player().getUniqueId() : null, null, ctx.source());
                triggerSuggestion(ctx, OutputScenarioEnum.SKILL_RESULT);
            } else if (nativeSearchTakesOver(intent.getSkillName(), currentLlmProvider())) {
                // 内置搜索技能没能完成，但对话模型自带联网搜索：不注入失败提示，原样交给普通对话。
                // 注入的话，模型会照着提示向玩家复述「联网搜索未配置」，哪怕它自己刚搜到了结果
                PluginLoggerUtil.debug("技能执行", "{} 未完成，改由原生联网搜索处理", intent.getSkillName());
                handleNormalAIRequest(message, ctx, null);
            } else {
                PluginLoggerUtil.debug("技能执行", "技能执行失败：{}", finalResult.getMessage());
                PluginLoggerUtil.debug("技能执行", "已回退到普通 AI 处理");
                // 将技能结果注入消息上下文，回退到普通 AI 兜底（LLM 据消息引导玩家）
                String enrichedMessage = message + "\n[系统提示：" + SkillResultFormatter.toLlmText(finalResult) + "]";
                handleNormalAIRequest(enrichedMessage, ctx, message);
            }
        }).exceptionally(throwable -> {
            if (resume && ctx.player() != null) {
                PendingResumeManager.getInstance().clear(ctx.player().getUniqueId());
            }
            ctx.sendError.accept(formatAsyncError(throwable));
            PluginLoggerUtil.error("技能执行", I18nService.tr("技能执行异常: {}", throwable.getMessage()), throwable);
            return null;
        });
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
     * 输出单技能执行结果（成功路径：构建摘要 → LLM 二次分析输出 → 公屏广播）。
     * 供 {@link #executeAndReport} 的单意图与恢复路径复用。
     *
     * @param reasoning 意图识别理由原文（可说明能力缺口，无则 null）
     */
    private CompletableFuture<SkillResult> outputSingleSkillResult(SkillResult execResult, SkillContext context, String message, RequestContext ctx, String reasoning) {
        AnalysisSummary summary = new AnalysisSummary().userMessage(message).reasoning(reasoning).addResult(execResult.getStatus().name(), execResult.getMessage()).statistics(1, 0, 0, 0);
        return plugin.getLlmOutputCoordinator().outputAnalysisResult(ctx.player(), summary, context, ctx.history(), OutputScenarioEnum.SKILL_RESULT, false, CacheCallTypeEnum.SECONDARY_ANALYSIS).thenApply(result -> {
            if (ctx.isBroadcast()) {
                boolean isChatChannel = (plugin.getResponsePipeline().getChannelForScenario(OutputScenarioEnum.SKILL_RESULT) == OutputChannelEnum.CHAT);
                plugin.getResponsePipeline().broadcast(result.getMessage(), isChatChannel ? ctx.player() : null);
            }
            return result;
        });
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
        PluginLoggerUtil.debug("AI请求", "{} 的历史记录数量：{}", ctx.name(), ctx.history().size());

        String historyMessage = (originalMessage != null) ? originalMessage : message;

        // RequestContext 仅由玩家流程构建，ctx.player() 非空
        AIResponseHandler handler = new PlayerResponseHandler(plugin, ctx.player(), ctx.scenario(), ctx.sendResponse);

        // system 保持纯静态（人格 + langDirective）；动态上下文（画像/元数据/时间）由 Provider 统一注入 user 消息
        String systemPrompt = plugin.getConfigManager().getSystemPrompt();

        plugin.getLlmManager().getCurrentProvider().processRequestWithCustomSystemPrompt(message, ctx.player(), ctx.history(), handler, systemPrompt, true, true, false, CacheCallTypeEnum.NORMAL_CHAT).orTimeout(120, TimeUnit.SECONDS).thenAccept(fullResponse -> {
            // 错误响应已由 handleError 提示玩家；跳过避免错误串污染对话历史
            if (LLMResponseUtil.isErrorResponse(fullResponse)) {
                return;
            }
            validator.saveToHistory(ctx.history(), historyMessage, fullResponse, ctx.player() != null ? ctx.player().getUniqueId() : null, null, ctx.source());
            triggerSuggestion(ctx, OutputScenarioEnum.NORMAL_CHAT);
            // 公屏广播（与 handleTaskPlan / outputSingleSkillResult 对称）：
            // 触发者的流式状态机已由 sendResponse 回调终结，此处仅给其他玩家补 CHAT 广播
            if (ctx.isBroadcast()) {
                boolean isChatChannel = (plugin.getResponsePipeline().getChannelForScenario(OutputScenarioEnum.NORMAL_CHAT) == OutputChannelEnum.CHAT);
                plugin.getResponsePipeline().broadcast(fullResponse, isChatChannel ? ctx.player() : null);
            }
        }).exceptionally(throwable -> {
            PluginLoggerUtil.warn("AI请求", "LLM 请求失败: {}", throwable.getMessage());
            ctx.sendError.accept(I18nService.tr("LLM 请求失败: {}", formatAsyncError(throwable)));
            return null;
        });
    }

    /**
     * 把 {@code .exceptionally} 链路里的异常格式化为玩家友好消息：超时→"AI 响应超时"，
     * message 为 null/空→兜底提示（避免裸露 "LLM 请求失败: null" 或异常类名）。解包 {@link CompletionException}。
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
        ss.generateAsync(ctx.player(), ctx.history(), ctx.name(), scenario, ctx.source());
    }

    /**
     * 请求上下文 - 统一玩家和控制台的差异
     */
    private record RequestContext(String name, Player player, Deque<ConversationManager.Message> history,
                                  Consumer<String> sendResponse, Consumer<String> sendError,
                                  OutputScenarioEnum scenario, boolean isBroadcast, ConversationSourceEnum source,
                                  String executionSource) {
    }
}
