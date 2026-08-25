package com.zm.kilacraftAI.listener;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.ConversationSourceEnum;
import com.zm.kilacraftAI.common.util.AIRequestValidatorUtil;
import com.zm.kilacraftAI.command.impl.SessionCommand;
import com.zm.kilacraftAI.common.util.MessageUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.handler.AIRequestHandler;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.service.lifecycle.CommittedActionCache;
import com.zm.kilacraftAI.service.lifecycle.RequestLifecycleManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.UUID;

/**
 * 聊天监听器
 *
 * <p>仅负责监听和处理聊天事件，对话状态管理由 ConversationManager 负责</p>
 *
 * @author Zm_Mmm
 * @since 2026-03-24
 */
public class ChatListener implements Listener {

    private final KilacraftAI plugin;
    private final AIRequestValidatorUtil validator;
    private final LanguageManager languageManager;
    private final AIRequestHandler aiRequestHandler;

    public ChatListener(KilacraftAI plugin) {
        this.plugin = plugin;
        this.validator = new AIRequestValidatorUtil(plugin);
        this.languageManager = plugin.getLanguageManager();
        this.aiRequestHandler = new AIRequestHandler(plugin);
    }

    @EventHandler
    public void onPlayerChat(AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        ConversationManager convManager = plugin.getConversationManager();
        UUID playerId = player.getUniqueId();

        if (convManager.isInChatMode(playerId)) {
            event.setCancelled(true);

            if (!plugin.getConfigManager().isEnableChatCommand()) {
                player.sendMessage(languageManager.getFeatureChatModeDisabled());
                convManager.setChatMode(playerId, false);
                return;
            }

            if (!validator.canUseAIInWorld(player)) {
                player.sendMessage(languageManager.replacePlaceholders(languageManager.getWorldBannedHint(), "ai_name", MessageUtil.getAIName()));
                return;
            }

            handleAIRequest(player, playerId, event.getMessage(), false);
            return;
        }

        if (plugin.getConfigManager().isEnableTrigger()) {
            String message = event.getMessage();
            for (String keyword : plugin.getConfigManager().getTriggerKeywords()) {
                if (message.contains(keyword)) {
                    String actualMessage = removeKeyword(message, keyword).trim();
                    if (!actualMessage.isEmpty()) {
                        // 检查世界限制
                        if (!validator.canUseAIInWorld(player)) {
                            player.sendMessage(languageManager.replacePlaceholders(languageManager.getWorldBannedHint(), "ai_name", MessageUtil.getAIName()));
                            return;
                        }
                        handleAIRequest(player, playerId, actualMessage, plugin.getConfigManager().isPublicReply());
                    }
                    break;
                }
            }
        }
    }

    /**
     * 处理 AI 请求
     *
     * @param publicReply 是否将AI回复广播给所有在线玩家
     */
    private void handleAIRequest(Player player, UUID playerId, String message, boolean publicReply) {
        if (!validator.isCooldownReady(playerId)) {
            long remainingSeconds = validator.getRemainingCooldownSeconds(playerId);
            if (remainingSeconds > 0) {
                player.sendMessage(languageManager.replacePlaceholders(languageManager.getCooldownWarning(), "seconds", String.valueOf(remainingSeconds)));
            }
            return;
        }

        boolean enableAgent = plugin.getConfigManager().isAgentEnabled() && plugin.getConfigManager().isAgentEnableChatListener();

        // 会话解析（活跃会话快路径，无则单飞建新会话——标题=首条消息）→ 会话级互斥 → 统一请求处理器。
        // 请求从此绑定会话：写历史/trace/流式全走 ctx.sessionId，与「当前查看哪个会话」解耦。
        plugin.getConversationManager().resolveSession(playerId, null, message, ref -> {
            if (ref == null) {
                player.sendMessage(I18nService.tr("会话暂时不可用，请稍后重试。"));
                return;
            }
            // 会话级串行互斥（统一生命周期）：同会话在途拒绝不排队
            var gen = RequestLifecycleManager.getInstance().tryBegin(playerId, ref.sessionId());
            if (gen.isEmpty()) {
                player.sendMessage(I18nService.tr("你有一个请求正在处理中，请稍候。"));
                return;
            }

            MessageUtil.sendThinkingMessage(player);
            validator.startCooldown(playerId);

            PluginLoggerUtil.debug("聊天监听", "玩家 {} 会话 {} 的历史记录数量：{}", player.getName(), ref.sessionId(), ref.history().size());
            aiRequestHandler.handleAIRequest(player, message, ref.history(), enableAgent, publicReply, ConversationSourceEnum.CHAT, ref.sessionId(), gen.getAsLong());
        });
    }

    /**
     * 从消息中移除关键词
     */
    private String removeKeyword(String message, String keyword) {
        return message.replace(keyword, "").trim();
    }

    /**
     * 玩家加入：会话内存防御性归零（quit 与建会话 future 竞态的幽灵注册兜底），
     * 保证「重登默认新会话」不变量在任何时序下成立。
     */
    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        plugin.getConversationManager().onPlayerJoin(event.getPlayer().getUniqueId());
    }

    /**
     * 玩家退出游戏时自动关闭连续对话模式并清理流式状态
     */
    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        plugin.getConversationManager().onPlayerQuit(player);

        // 统一生命周期清理：取消在途请求（置位取消世代 + 中断 LLM 调用，含玩家级兜底覆盖旁路调用）
        // + 释放互斥 + 清理状态
        RequestLifecycleManager.getInstance().onPlayerQuit(player.getUniqueId());
        // 清理跨请求 committed 签名缓存（内存态，下线即清防泄漏）
        CommittedActionCache.getInstance().onPlayerQuit(player.getUniqueId());

        // 清理会话命令的列表快照（防跨登录累积）
        SessionCommand.clearPlayer(player.getUniqueId());

        // 清理玩家的流式生成状态（全部会话键）
        if (plugin.getStreamOutputManager() != null) {
            plugin.getStreamOutputManager().cancelAllForPlayer(player.getUniqueId());
        }

        // 清理 LLM 预算窗口（内存态，下线即清，避免内存泄漏）
        if (plugin.getLlmOutputCoordinator() != null) {
            plugin.getLlmOutputCoordinator().getBudgetManager().clearPlayer(player.getUniqueId());
        }

        // 清理推荐 opt-out 状态（内存态不持久化，重启自然清空）
        if (plugin.getSuggestionManager() != null) {
            plugin.getSuggestionManager().clearPlayer(player.getUniqueId());
        }

        // 清理玩家的 Scoreboard / BossBar（防止离线后定时器仍在运行导致内存泄漏）
        if (plugin.getResponsePipeline() != null && plugin.getResponsePipeline().getDispatcher() != null) {
            plugin.getResponsePipeline().getDispatcher().getScoreboardManager().removeSidebar(player.getUniqueId());
            plugin.getResponsePipeline().getDispatcher().getBossBarManager().removeBossBar(player.getUniqueId());
        }
    }
}
