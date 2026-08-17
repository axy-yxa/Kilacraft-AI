package com.zm.kilacraftAI.command.impl;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.PluginPermissionEnum;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.service.announcement.AnnouncementMessage;
import com.zm.kilacraftAI.service.announcement.AnnouncementService;
import org.bukkit.command.CommandSender;

import java.util.List;
import java.util.Locale;

/**
 * /kila announcement list|refresh：官方公告查询与手动刷新。
 *
 * <p>list 所有玩家可用（按受众过滤，普通玩家看不到 ADMIN 公告）；refresh 需
 * admin.announcement 权限（操作权限）。ADMIN 受众公告的可见性与 admin.info 同源
 * （见 {@link AnnouncementService#getVisible}），与 refresh 的操作权限分离。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class AnnouncementCommand {

    private AnnouncementCommand() {
    }

    public static void handle(KilacraftAI plugin, CommandSender sender, String[] args) {
        LanguageManager lm = plugin.getLanguageManager();
        AnnouncementService service = plugin.getAnnouncementService();
        if (service == null) {
            sender.sendMessage(lm.getCommandAnnouncementDisabled());
            return;
        }

        String subAction = args.length >= 2 ? args[1].toLowerCase(Locale.ROOT) : "";
        boolean adminVisible = PluginPermissionEnum.ADMIN_INFO.hasPermission(sender);

        switch (subAction) {
            case "", "list" -> sendList(lm, service, sender, adminVisible);
            case "refresh" -> {
                if (!PluginPermissionEnum.ADMIN_ANNOUNCEMENT.hasPermission(sender)) {
                    sender.sendMessage(lm.getCommandAnnouncementNoPermission());
                    return;
                }
                service.forceRefreshAsync().thenAccept(ok -> FoliaCompat.runTask(plugin, () -> {
                    if (Boolean.TRUE.equals(ok)) {
                        sender.sendMessage(lm.replacePlaceholders(lm.getCommandAnnouncementRefreshDone(), "count", String.valueOf(service.getVisible(adminVisible).size())));
                    } else {
                        sender.sendMessage(lm.getCommandAnnouncementRefreshFailed());
                    }
                }));
            }
            default -> sender.sendMessage(lm.getCommandAnnouncementUsage());
        }
    }

    private static void sendList(LanguageManager lm, AnnouncementService service, CommandSender sender, boolean adminVisible) {
        List<AnnouncementMessage> visible = service.getVisible(adminVisible);
        if (visible.isEmpty()) {
            sender.sendMessage(lm.getCommandAnnouncementListEmpty());
            return;
        }
        sender.sendMessage(lm.getCommandAnnouncementListHeader());
        for (AnnouncementMessage message : visible) {
            sender.sendMessage(lm.replacePlaceholders(lm.getCommandAnnouncementListItem(), "text", message.text()));
            if (message.url() != null && !message.url().isEmpty()) {
                // 链接单独一行（带色前缀），与问候转达的链接占行约束一致
                sender.sendMessage("§b" + message.url());
            }
        }
    }
}
