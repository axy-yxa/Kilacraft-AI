package com.zm.kilacraftAI.command.impl;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.ConversationSourceEnum;
import com.zm.kilacraftAI.common.util.AIRequestValidatorUtil;
import com.zm.kilacraftAI.common.util.MessageUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.handler.AIRequestHandler;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.service.lifecycle.RequestLifecycleManager;
import com.zm.kilacraftAI.service.mod.ModCommandSender;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.UUID;

/**
 * /kila <消息>：AI 对话入口（无子命令时的默认行为）。
 *
 * @author Zm_Mmm
 * @since 2026-06-25
 */
public final class NormalChatCommand {

    private NormalChatCommand() {
    }

    public static void handle(KilacraftAI plugin, CommandSender sender, String[] args) {
        // Mod 面板命令通道包装 ModCommandSender（不实现 Player 接口），统一经 playerOf 解包真实玩家
        Player player = ModCommandSender.playerOf(sender);
        if (player == null) {
            sender.sendMessage(plugin.getLanguageManager().getCommandRunPlayerOnly());
            return;
        }
        handlePlayer(plugin, player, args);
    }

    private static void handlePlayer(KilacraftAI plugin, Player player, String[] args) {
        LanguageManager lm = plugin.getLanguageManager();
        AIRequestValidatorUtil validator = new AIRequestValidatorUtil(plugin);

        if (!validator.canUseAIInWorld(player)) {
            player.sendMessage(lm.replacePlaceholders(lm.getWorldBannedHint(), "ai_name", MessageUtil.getAIName()));
            return;
        }

        UUID playerId = player.getUniqueId();
        if (!validator.isCooldownReady(playerId)) {
            long remainingSeconds = validator.getRemainingCooldownSeconds(playerId);
            if (remainingSeconds > 0) {
                player.sendMessage(lm.replacePlaceholders(lm.getCooldownWarning(), "seconds", String.valueOf(remainingSeconds)));
            }
            return;
        }

        String message = String.join(" ", args);
        boolean enableAgent = plugin.getConfigManager().isAgentEnabled() && plugin.getConfigManager().isAgentEnableCommand();
        AIRequestHandler aiHandler = new AIRequestHandler(plugin);

        // 会话解析（活跃会话快路径，无则单飞建新会话）→ 会话级互斥 → 统一请求处理器
        plugin.getConversationManager().resolveSession(playerId, null, message, ref -> {
            if (ref == null) {
                player.sendMessage(I18nService.tr("会话暂时不可用，请稍后重试。"));
                return;
            }
            var gen = RequestLifecycleManager.getInstance().tryBegin(playerId, ref.sessionId());
            if (gen.isEmpty()) {
                player.sendMessage(I18nService.tr("你有一个请求正在处理中，请稍候。"));
                return;
            }
            MessageUtil.sendThinkingMessage(player);
            validator.startCooldown(playerId);
            PluginLoggerUtil.debug("命令", "玩家 {} 会话 {} 的历史记录数量：{}", player.getName(), ref.sessionId(), ref.history().size());
            aiHandler.handleAIRequest(player, message, ref.history(), enableAgent, false, ConversationSourceEnum.COMMAND, ref.sessionId(), gen.getAsLong());
        });
    }
}
