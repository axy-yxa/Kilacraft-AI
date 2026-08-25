package com.zm.kilacraftAI.skills.framework.task;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.enums.OutputChannelEnum;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.common.util.MessageUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.service.output.AIResponsePipeline;
import com.zm.kilacraftAI.skills.framework.SkillContext;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import com.zm.kilacraftAI.skills.framework.lifecycle.LifecycleHookRegistry;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.ResponseEvent;
import lombok.Getter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Deque;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * LLM 输出协调器（中间层）
 *
 * <p>职责：统一调度 LLM 二次分析结果的输出</p>
 * <ul>
 *   <li>接收 LLMAnalysisService 的分析结果</li>
 *   <li>根据配置决定使用流式还是非流式输出</li>
 *   <li>统一调用 AIResponsePipeline 输出</li>
 *   <li>避免调用方重复输出</li>
 *   <li>处理占位符显示逻辑（主动请求显示，主动通知不显示）</li>
 * </ul>
 *
 * <h3>架构定位：</h3>
 * <pre>
 * 调用方 → LLMOutputCoordinator → LLMAnalysisService → GenericLLMProvider
 *                                    ↓
 *                              Handler 回调
 *                                    ↓
 *                            AIResponsePipeline（输出）
 * </pre>
 *
 * @author Zm_Mmm
 * @since 2026-04-16
 */
public class LLMOutputCoordinator {

    private final KilacraftAI plugin;
    private final AIResponsePipeline pipeline;
    private final LLMAnalysisService analysisService;
    /**
     * 跨入口预算/全局熔断
     */
    @Getter
    private final LLMBudgetManager budgetManager;

    public LLMOutputCoordinator(KilacraftAI plugin) {
        this.plugin = plugin;
        this.pipeline = plugin.getResponsePipeline();
        this.analysisService = new LLMAnalysisService();
        int budget = plugin.getConfigManager().getLlmBudgetPerHour();
        this.budgetManager = new LLMBudgetManager(budget);
    }

    /**
     * reload 后刷新预算阈值（volatile 快照发布，跨线程立即可见）。
     */
    public void refreshBudget() {
        budgetManager.updateBudget(plugin.getConfigManager().getLlmBudgetPerHour());
    }

    /**
     * 输出 LLM 二次分析结果（统一入口）
     *
     * @param player          目标玩家
     * @param summary         分析摘要（结构化数据，面向 LLM）
     * @param context         执行上下文
     * @param history         对话历史（监听等主动通知场景传空）
     * @param scenario        输出场景
     * @param showPlaceholder 是否显示占位符（主动请求=true，主动通知=false）
     * @return CompletableFuture<SkillResult> 分析结果
     */
    public CompletableFuture<SkillResult> outputAnalysisResult(Player player, AnalysisSummary summary, SkillContext context, Deque<ConversationManager.Message> history, OutputScenarioEnum scenario, boolean showPlaceholder, @Nullable CacheCallTypeEnum cacheCallTypeEnum, long sessionId) {
        if (player == null || !player.isOnline()) {
            // 异步 LLM 链执行期间玩家下线：此 failure 会被调用方 thenAccept 静默丢弃，补一条日志便于排查
            PluginLoggerUtil.warn("LLM输出", "二次分析时玩家已离线，结果未送达：{}", player != null ? player.getName() : "null");
            return CompletableFuture.completedFuture(SkillResult.failure("玩家不在线"));
        }

        // 熔断闸门（仅判定，不记账——记账已下沉到 GenericLLMProvider 全局咽喉，覆盖所有 LLM 入口）。
        // 玩家主动请求永不熔断，被动输出在熔断窗口内被拒。
        LLMBudgetManager.Priority priority = LLMBudgetManager.priorityOf(scenario);
        if (!budgetManager.tryAcquire(player.getUniqueId(), priority)) {
            PluginLoggerUtil.warn("预算熔断", "LLM 预算熔断中，跳过本次输出（玩家 {}，场景 {}）", player.getName(), scenario);
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("LLM 预算熔断")));
        }

        // 流式判定：Mod 玩家的主动对话场景恒流式（独立于全局 stream.enabled）；被动推送/非 Mod 看全局。
        // 场景归类与 Mod 路由判定统一收敛在 streamActiveFor → shouldRouteToMod → isPlayerInitiated。
        boolean streamActive = pipeline.streamActiveFor(player, scenario);
        if (streamActive) {
            OutputChannelEnum channel = pipeline.getChannelForScenario(scenario);
            boolean silent = !showPlaceholder;
            pipeline.startStream(player, channel, silent, sessionId);
        } else if (showPlaceholder) {
            MessageUtil.sendThinkingMessage(player);
        }

        // 创建支持流式的 Handler（streamActive 决定 chunk 是否走流式/Mod 通道）
        AIResponseHandler handler = createStreamHandler(player, scenario, streamActive, sessionId);

        // 生命周期钩子：回复生成开始（二次分析路径）
        LifecycleHookRegistry.getInstance().fireResponseStart(new ResponseEvent(
                player.getUniqueId(), sessionId, scenario, null, null));

        return analysisService.analyzeResultWithHandler(summary, context, history, handler, cacheCallTypeEnum);
    }

    /**
     * 创建支持流式输出的 Handler。
     *
     * @param streamActive 是否走流式路径（Mod 主动对话 true，其余看全局配置）
     */
    private AIResponseHandler createStreamHandler(Player player, OutputScenarioEnum scenario, boolean streamActive, long sessionId) {
        return new AIResponseHandler() {
            @Override
            public UUID getPlayerId() {
                return player.getUniqueId();
            }

            @Override
            public long getSessionId() {
                return sessionId;
            }

            @Override
            public String getPlayerName() {
                return player.getName();
            }

            @Override
            public void showResponse(String response) {
                if (streamActive) {
                    pipeline.completeStream(player, response, scenario, sessionId);
                } else {
                    pipeline.send(player, response, scenario, sessionId);
                }
            }

            @Override
            public void showStreamChunk(String chunk, String currentMessage) {
                if (streamActive) {
                    OutputChannelEnum channel = pipeline.getChannelForScenario(scenario);
                    pipeline.updateStream(player, chunk, currentMessage, channel, sessionId);
                }
            }

            @Override
            public void handleError(String errorMessage) {
                if (streamActive) {
                    pipeline.cancelStream(player, sessionId);
                }
                pipeline.sendError(player, errorMessage);
            }

            @Override
            public boolean isStreamOutputEnabled() {
                return streamActive;
            }
        };
    }

}
