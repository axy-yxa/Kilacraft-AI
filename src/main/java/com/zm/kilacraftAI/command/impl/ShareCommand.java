package com.zm.kilacraftAI.command.impl;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.PluginPermissionEnum;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.service.mod.ModCommandSender;
import com.zm.kilacraftAI.service.share.ShareBookService;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * /kila share 子命令——非 Mod 玩家的对话分享入口。
 *
 * <p>{@code /kila share <N>} 分享最近 N 条对话为成书（N 为轮数，1 轮 = 玩家消息 + AI 回复 2 条），
 * 配合 {@code /kila history} 查看内容后按需分享。受 {@code settings.share_enabled} 配置开关
 * + {@code kilacraft.share} 权限双重约束（Mod 面板分享走 SHARE_REQUEST 协议，同源校验）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
public final class ShareCommand {

    private ShareCommand() {
    }

    public static void handle(KilacraftAI plugin, CommandSender sender, String[] args) {
        LanguageManager lm = plugin.getLanguageManager();
        // 配置开关：刷书防护入口
        if (!plugin.getConfigManager().isShareEnabled()) {
            sender.sendMessage(lm.getCommandShareDisabled());
            return;
        }
        if (!PluginPermissionEnum.SHARE.hasPermission(sender)) {
            sender.sendMessage(lm.getCommandShareNoPermission());
            return;
        }
        Player player = ModCommandSender.playerOf(sender);
        if (player == null) {
            sender.sendMessage(lm.getCommandRunPlayerOnly());
            return;
        }
        // 解析轮数（默认最近 1 轮 = 2 条）
        int rounds = 1;
        if (args.length >= 2) {
            try {
                rounds = Integer.parseInt(args[1]);
            } catch (NumberFormatException e) {
                sender.sendMessage(lm.getCommandShareUsage());
                return;
            }
        }
        if (rounds < 1 || rounds > 50) {
            sender.sendMessage(lm.getCommandShareUsage());
            return;
        }

        Deque<ConversationManager.Message> history = plugin.getConversationManager().getHistory(player.getUniqueId());
        if (history == null || history.isEmpty()) {
            sender.sendMessage(lm.getCommandShareNoHistory());
            return;
        }
        List<ConversationManager.Message> snapshot = new ArrayDeque<>(history).stream()
                .skip(Math.max(0, history.size() - rounds * 2))
                .toList();

        try {
            ItemStack book = ShareBookService.createBook(snapshot);
            var leftover = player.getInventory().addItem(book);
            if (!leftover.isEmpty()) {
                // 背包满：剩余部分丢脚下（分享内容不丢失）。
                // leftover 的 key 是失败 slot 索引（不保证是 0），遍历 values 全部丢弃
                for (org.bukkit.inventory.ItemStack dropped : leftover.values()) {
                    player.getWorld().dropItem(player.getLocation(), dropped);
                }
                sender.sendMessage(lm.getCommandShareBackpackFull());
            } else {
                sender.sendMessage(lm.getCommandShareSuccess());
            }
        } catch (ShareBookService.ShareLimitException e) {
            sender.sendMessage(lm.getCommandShareTooLong());
        } catch (Exception e) {
            sender.sendMessage(lm.getCommandShareFailed());
            PluginLoggerUtil.error("命令", I18nService.tr("分享生成失败: {}", e.getMessage()), e);
        }
    }
}
