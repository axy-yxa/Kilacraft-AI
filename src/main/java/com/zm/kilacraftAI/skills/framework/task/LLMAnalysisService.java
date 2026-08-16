package com.zm.kilacraftAI.skills.framework.task;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.util.LLMResponseUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.llm.LLMProvider;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.skills.framework.SkillContext;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * LLM 分析服务 - 统一 Skill 执行结果的 LLM 二次分析逻辑
 *
 * <p>提供统一的 LLM 二次分析入口，支持历史对话上下文</p>
 *
 * @author Zm_Mmm
 * @since 2026-03-27
 */
public class LLMAnalysisService {

    private final KilacraftAI plugin;
    private final ConfigManager configManager;

    /**
     * 经验阈值：分析提示词较长时（通常意味着技能结果已含较完整文本），跳过知识库检索以减少噪音与延迟。
     */
    private static final int KNOWLEDGE_DISABLE_THRESHOLD = 2000;
    /**
     * 二次分析总超时（秒）——基于深度思考最坏场景（思考 60-90s + 长回复 60-90s ≈ 180s）；
     * 网络卡死/供应商挂起时兜底，不无限等待。深度思考关闭时正常远快于此值
     */
    private static final int ANALYSIS_TIMEOUT_SECONDS = 180;

    public LLMAnalysisService() {
        this.plugin = KilacraftAI.getInstance();
        this.configManager = plugin.getConfigManager();
    }

    /**
     * 分析执行结果并使用自定义 Handler 输出
     *
     * <p>由 LLMOutputCoordinator 调用，传入外部创建的 Handler</p>
     *
     * @param summary 统一的分析摘要
     * @param context 执行上下文
     * @param history 对话历史（用于上下文关联，可为 null）
     * @param handler 自定义响应处理器（由调用方创建）
     * @return 分析后的最终回复
     */
    public CompletableFuture<SkillResult> analyzeResultWithHandler(AnalysisSummary summary, SkillContext context, Deque<ConversationManager.Message> history, AIResponseHandler handler, @Nullable CacheCallTypeEnum cacheCallTypeEnum) {
        // responseFuture 提前创建：前置阶段（提示词构建/画像注入/Provider 获取）抛异常时也保证 Future 被 complete，避免调用链挂起
        CompletableFuture<String> responseFuture = new CompletableFuture<>();
        try {
            String analysisPrompt = summary.buildPrompt();

            PluginLoggerUtil.debug("LLM分析", "LLM 二次分析 - 结果摘要:\n{}", analysisPrompt);

            // system 保持纯静态（agent 提示词含角色定义与回复约束）；动态上下文（画像/元数据/时间）由 Provider 注入 user 消息
            Player player = context.getPlayer();
            String systemPrompt = configManager.getAgentSystemPrompt();

            // 不缓存 Provider，每次取最新（支持热切换）
            LLMProvider llmProvider = plugin.getLlmManager().getCurrentProvider();
            if (llmProvider == null) {
                return CompletableFuture.completedFuture(SkillResult.failure("LLM Provider 未初始化"));
            }

            // 包装 Handler，在完成 response 时同时完成 responseFuture
            AIResponseHandler wrapperHandler = new AIResponseHandler() {
                @Override
                public UUID getPlayerId() {
                    return handler.getPlayerId();
                }

                @Override
                public String getPlayerName() {
                    return handler.getPlayerName();
                }

                @Override
                public void showResponse(String response) {
                    handler.showResponse(response);
                    responseFuture.complete(response);
                }

                @Override
                public void showStreamChunk(String chunk, String currentMessage) {
                    handler.showStreamChunk(chunk, currentMessage);
                }

                @Override
                public void handleError(String errorMessage) {
                    try {
                        handler.handleError(errorMessage);
                    } catch (Exception e) {
                        // 记录 Handler 错误处理异常，但不影响 Future 完成
                        PluginLoggerUtil.warn("LLM分析", I18nService.tr("Handler 错误处理异常: {}", e.getMessage()), e);
                    } finally {
                        // 确保 Future 一定被完成，防止调用链挂起
                        responseFuture.completeExceptionally(new RuntimeException(errorMessage));
                    }
                }

                @Override
                public boolean isStreamOutputEnabled() {
                    return handler.isStreamOutputEnabled();
                }
            };

            // 当分析提示词已包含完整技能执行结果时（如诊断报告全文），知识库检索是纯噪音
            boolean enableKnowledge = analysisPrompt.length() < KNOWLEDGE_DISABLE_THRESHOLD;
            if (!enableKnowledge) {
                PluginLoggerUtil.debug("LLM分析", I18nService.tr("分析提示词较长（{}字符），跳过知识库检索以减少噪音", analysisPrompt.length()));
            }
            // 二次分析只需精简历史供上下文关联，截断到配置轮数（避免传完整队列、省 token）。
            // 浅拷贝快照后再裁剪，避免影响调用方的 history。
            int analysisMaxMessages = configManager.getAgentAnalysisHistoryCount() * 2;
            Deque<ConversationManager.Message> recentHistory = new ArrayDeque<>();
            if (history != null) {
                recentHistory.addAll(history);
            }
            while (recentHistory.size() > analysisMaxMessages) {
                recentHistory.pollFirst();
            }
            llmProvider.processRequestWithCustomSystemPrompt(analysisPrompt, player, recentHistory, wrapperHandler, systemPrompt, enableKnowledge, true, false, cacheCallTypeEnum)
                    .orTimeout(ANALYSIS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .thenAccept(response -> {
                        // 回退完成：流式正常路径 showResponse 已 complete；但 STOP_GENERATION 等静默路径
                        // 不调 showResponse/handleError，用 LLM future 的完成兜底，防止 responseFuture 挂起。
                        // §c 错误响应（如 STOP 的 "stopped"）走 exceptional 完成——上游 handleTaskPlan
                        // 的 exceptionally 会处理（sendError + 清槽位），不走 isSuccess 的 saveToHistory。
                        if (!responseFuture.isDone()) {
                            if (LLMResponseUtil.isErrorResponse(response)) {
                                responseFuture.completeExceptionally(new RuntimeException(response));
                            } else {
                                responseFuture.complete(response);
                            }
                        }
                    }).exceptionally(throwable -> {
                        if (!responseFuture.isDone()) {
                            responseFuture.completeExceptionally(throwable);
                        }
                        return null;
                    });
        } catch (RuntimeException e) {
            // 前置阶段异常（非 LLM 调用本身）：记完整堆栈 + 通知 handler + 完成 Future，确保调用链不挂起
            PluginLoggerUtil.error("LLM分析", I18nService.tr("二次分析前置阶段异常: {}", e.getMessage()), e);
            try {
                handler.handleError(I18nService.tr("AI 分析时发生错误，请稍后重试"));
            } catch (Exception ignored) {
                // handler 自身错误处理失败不影响 Future 完成
            }
            responseFuture.completeExceptionally(e);
        }

        return responseFuture.thenApply(SkillResult::success);
    }

}
