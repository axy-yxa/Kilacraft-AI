package com.zm.kilacraftAI.common.util;

import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.llm.LLMProvider;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Skill 内部 LLM 调用标准入口（治理件）——复合 skill 在 execute 内部发起的 LLM 调用统一经此发起。
 *
 * <p>治理口径：</p>
 * <ul>
 *   <li><b>inFlight 注册</b>：getPlayerId 返回真实 UUID，玩家下线 / STOP 可被 cancelInFlight 取消；
 *   静默取消返回的 §c 错误串经 whenComplete 兜底转为异常完成，future 不空挂</li>
 *   <li><b>预算口径</b>：countsToBudget=true——计入 per-player 熔断窗口（runaway 内环可触发熔断压下
 *   被动输出）；该窗口无玩家可见配额展示，"不计玩家配额"自动成立（无独立计数器需解耦）</li>
 *   <li><b>静默输出</b>：showResponse no-op，响应只从返回的 future 拿，绝不直接触达玩家</li>
 *   <li><b>§c 错误协议</b>：错误响应以异常完成 future，调用方 exceptionally 处理，不把错误串当正文</li>
 * </ul>
 *
 * <p>调用形态固定：静态 system 模板 + user 内容（意图/定位结果/文件窗口）；知识库检索关闭
 * （文件内容上下文里知识库是纯噪音）；JSON 输出开启（内环创作调用产出参数 JSON）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public final class SkillInternalCallSupport {

    private SkillInternalCallSupport() {
    }

    /**
     * 发起一次 skill 内部 LLM 调用（静默、可取消、计熔断）。
     *
     * <p>超时由调用方按内环预算自行 {@code orTimeout}——不同内环的轮次/时长预算不同，不在入口层固化。</p>
     *
     * @param provider      当前 LLM Provider（每次取最新，支持热切换）
     * @param systemPrompt  纯静态 system 模板（缓存前缀保障由调用方维护其纯静态性）
     * @param userMessage   user 内容（意图、定位结果、文件窗口等动态内容）
     * @param player        发起玩家（用于动态上下文等 Provider 内部逻辑；无玩家上下文传 null）
     * @param playerId      玩家 UUID（inFlight 注册与取消依据；null 则不注册）
     * @param playerName    日志标识名
     * @param logModule     错误日志模块名（如 "文件内环"）
     * @param cacheCallType 缓存统计类型（null 表示不参与统计）
     * @return 响应 future：正文正常完成；§c 错误响应 / 请求失败 / 静默取消均以异常完成
     */
    public static CompletableFuture<String> call(LLMProvider provider, String systemPrompt, String userMessage, @Nullable Player player, @Nullable UUID playerId, long sessionId, String playerName, String logModule, @Nullable CacheCallTypeEnum cacheCallType) {
        CompletableFuture<String> responseFuture = new CompletableFuture<>();
        AIResponseHandler handler = new AIResponseHandler() {
            @Override
            public UUID getPlayerId() {
                return playerId;
            }

            @Override
            public long getSessionId() {
                return sessionId;
            }

            @Override
            public String getPlayerName() {
                return playerName;
            }

            @Override
            public void showResponse(String response) {
                if (LLMResponseUtil.isErrorResponse(response)) {
                    responseFuture.completeExceptionally(new RuntimeException(response));
                } else {
                    responseFuture.complete(response);
                }
            }

            @Override
            public void showStreamChunk(String chunk, String currentMessage) {
            }

            @Override
            public void handleError(String errorMessage) {
                PluginLoggerUtil.debug(logModule, I18nService.tr("LLM 调用错误: {}", errorMessage));
                responseFuture.completeExceptionally(new RuntimeException(errorMessage));
            }

            @Override
            public boolean isStreamOutputEnabled() {
                return false;
            }
        };

        CompletableFuture<String> llmFuture;
        try {
            llmFuture = provider.processRequestWithCustomSystemPrompt(userMessage, player, null, handler, systemPrompt, false, true, true, cacheCallType);
        } catch (Throwable e) {
            responseFuture.completeExceptionally(e);
            return responseFuture;
        }
        if (llmFuture != null) {
            // Provider future 兜底：静默取消（STOP）不触发 showResponse/handleError 时，
            // 观察 llmFuture 使取消立即以异常完成 responseFuture，不空挂等超时
            llmFuture.whenComplete((result, throwable) -> {
                if (responseFuture.isDone()) {
                    return;
                }
                if (throwable != null) {
                    responseFuture.completeExceptionally(throwable);
                } else if (result != null && LLMResponseUtil.isErrorResponse(result)) {
                    responseFuture.completeExceptionally(new RuntimeException(result));
                }
            });
        } else {
            // Provider 拒绝（不可用/熔断 PASSIVE）返回 null future——以异常完成，调用方走降级路径
            responseFuture.completeExceptionally(new RuntimeException(I18nService.tr("LLM Provider 暂不可用，内环调用未发起")));
        }
        responseFuture.whenComplete((ignored, throwable) -> {
            if (responseFuture.isCancelled() && llmFuture != null) {
                llmFuture.cancel(true);
            }
        });
        return responseFuture;
    }
}
