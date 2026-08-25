package com.zm.kilacraftAI.command.impl;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.PluginPermissionEnum;
import com.zm.kilacraftAI.common.util.AdminSkillUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.db.dao.ConversationDao;
import com.zm.kilacraftAI.db.dao.ConversationSessionDao;
import com.zm.kilacraftAI.i18n.I18nService;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * /kila session 会话管理命令族（list / new / switch / show）——非 Mod 玩家的会话管理面。
 *
 * <p>list 序号 = 最近一次 list 展示页内的行号（快照存内存，翻页后以最新一页为准），
 * switch/show 按序号引用。切换无在途门禁——会话级并发下视图切换与请求写路径解耦。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-23
 */
public final class SessionCommand {

    /**
     * 会话列表与会话内容分页每页条数
     */
    public static final int PAGE_SIZE = 8;

    /**
     * 每玩家最近一次 list 展示页快照（序号 → 会话条目的解析依据；翻页覆盖）
     */
    private static final Map<UUID, ListSnapshot> LAST_LIST = new ConcurrentHashMap<>();

    private record ListSnapshot(int pageBase, List<ConversationSessionDao.SessionEntry> entries) {
    }

    private SessionCommand() {
    }

    /**
     * 玩家下线清理（ChatListener.onPlayerQuit 调用）——快照含会话条目，防跨登录累积。
     */
    public static void clearPlayer(UUID playerId) {
        LAST_LIST.remove(playerId);
    }

    /**
     * 命令入口：/kila session [list|new|switch|show] ...
     */
    public static void handle(KilacraftAI plugin, CommandSender sender, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(I18nService.tr("§c该命令仅玩家可用。"));
            return;
        }
        if (!PluginPermissionEnum.SESSION_USE.hasPermission(sender)) {
            sender.sendMessage(plugin.getLanguageManager().getPermissionSessionUse());
            return;
        }
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "list";
        switch (sub) {
            case "list" -> handleList(plugin, player, args);
            case "new" -> handleNew(plugin, player);
            case "switch" -> handleSwitch(plugin, player, args);
            case "show" -> handleShow(plugin, player, args);
            default -> sender.sendMessage(plugin.getLanguageManager().getHelpSession());
        }
    }

    /**
     * /kila session list [页]——列出本人会话（有消息的，按最近消息倒序）。
     */
    private static void handleList(KilacraftAI plugin, Player player, String[] args) {
        UUID pid = player.getUniqueId();
        int page = parsePage(args.length > 2 ? args[2] : null);
        FoliaCompat.getIOPool().execute(() -> {
            var persistence = plugin.getPersistenceService();
            if (persistence == null) {
                FoliaCompat.runTask(plugin, () -> player.sendMessage(plugin.getLanguageManager().getCommandHistoryNotInit()));
                return;
            }
            int total = persistence.countSessions(pid);
            if (total == 0) {
                LAST_LIST.remove(pid);
                FoliaCompat.runTask(plugin, () -> player.sendMessage(plugin.getLanguageManager().getCommandSessionListEmpty()));
                return;
            }
            int totalPages = (total + PAGE_SIZE - 1) / PAGE_SIZE;
            final int effPage = Math.min(Math.max(1, page), totalPages);
            int offset = (effPage - 1) * PAGE_SIZE;
            List<ConversationSessionDao.SessionEntry> entries = persistence.listSessions(pid, offset, PAGE_SIZE);
            LAST_LIST.put(pid, new ListSnapshot(offset, entries));
            LanguageManager lm = plugin.getLanguageManager();
            List<String> lines = new ArrayList<>();
            lines.add(lm.replacePlaceholders(lm.getCommandSessionListTitle(), "page", String.valueOf(effPage), "total", String.valueOf(totalPages)));
            for (int i = 0; i < entries.size(); i++) {
                ConversationSessionDao.SessionEntry e = entries.get(i);
                lines.add(lm.replacePlaceholders(lm.getCommandSessionListItem(), "index", String.valueOf(offset + i + 1), "title", truncate(e.title(), 32), "time", AdminSkillUtil.formatTimestamp(e.lastMessageAt())));
            }
            if (totalPages > 1) {
                lines.add(lm.replacePlaceholders(lm.getCommandHistoryPagination(), "total", String.valueOf(totalPages)));
            }
            FoliaCompat.runTask(plugin, () -> lines.forEach(player::sendMessage));
        });
    }

    /**
     * /kila session new——开启新会话（视图重置；下一条消息懒建会话行）。
     */
    private static void handleNew(KilacraftAI plugin, Player player) {
        // 成功提示经视图链回调发出：确认指针已归零后再提示，防「提示已重置但下一条消息仍入旧会话」的窗口
        plugin.getConversationManager().resetToNewSession(player.getUniqueId(), () -> player.sendMessage(plugin.getLanguageManager().getCommandSessionNewSuccess()));
        PluginLoggerUtil.info("会话", "玩家 {} 开启新会话（命令）", player.getName());
    }

    /**
     * /kila session switch <序号>——切换活跃会话（序号 = 最近一次 list 页内行号）。
     */
    private static void handleSwitch(KilacraftAI plugin, Player player, String[] args) {
        UUID pid = player.getUniqueId();
        ConversationSessionDao.SessionEntry entry = resolveByIndex(plugin, player, args.length > 2 ? args[2] : null);
        if (entry == null) {
            return;
        }
        plugin.getConversationManager().switchSession(pid, entry.id(), ref -> FoliaCompat.runTask(plugin, () -> {
            if (ref == null) {
                player.sendMessage(plugin.getLanguageManager().getCommandSessionSwitchNotFound());
            } else {
                PluginLoggerUtil.info("会话", "玩家 {} 切换到会话 {}（{}）", player.getName(), entry.id(), truncate(entry.title(), 32));
                player.sendMessage(plugin.getLanguageManager().replacePlaceholders(plugin.getLanguageManager().getCommandSessionSwitchSuccess(), "title", truncate(entry.title(), 32)));
            }
        }));
    }

    /**
     * /kila session show <序号> [页] [-f]——只读查看指定会话（不动当前上下文）。
     */
    private static void handleShow(KilacraftAI plugin, Player player, String[] args) {
        UUID pid = player.getUniqueId();
        ConversationSessionDao.SessionEntry entry = resolveByIndex(plugin, player, args.length > 2 ? args[2] : null);
        if (entry == null) {
            return;
        }
        boolean full = false;
        int page = 1;
        for (int i = 3; i < args.length; i++) {
            if ("-f".equals(args[i])) {
                full = true;
            } else if (isNumeric(args[i])) {
                page = parsePage(args[i]);
            }
        }
        final int reqPage = page;
        final boolean reqFull = full;
        FoliaCompat.getIOPool().execute(() -> {
            var persistence = plugin.getPersistenceService();
            if (persistence == null) {
                FoliaCompat.runTask(plugin, () -> player.sendMessage(plugin.getLanguageManager().getCommandHistoryNotInit()));
                return;
            }
            int total = persistence.countSessionMessages(entry.id());
            if (total == 0) {
                FoliaCompat.runTask(plugin, () -> player.sendMessage(plugin.getLanguageManager().getCommandHistoryEmpty()));
                return;
            }
            int totalPages = (total + PAGE_SIZE - 1) / PAGE_SIZE;
            int effPage = Math.min(Math.max(1, reqPage), totalPages);
            List<ConversationDao.HistoryEntry> messages = persistence.querySessionPage(entry.id(), (effPage - 1) * PAGE_SIZE, PAGE_SIZE);
            List<String> lines = buildLines(truncate(entry.title(), 32), effPage, totalPages, messages, plugin.getLanguageManager(), reqFull);
            FoliaCompat.runTask(plugin, () -> lines.forEach(player::sendMessage));
        });
    }

    /**
     * 按序号解析最近一次 list 页快照中的会话条目；无效时提示并返回 null。
     */
    private static ConversationSessionDao.SessionEntry resolveByIndex(KilacraftAI plugin, Player player, String indexArg) {
        if (indexArg == null || !isNumeric(indexArg)) {
            player.sendMessage(plugin.getLanguageManager().getCommandSessionIndexInvalid());
            return null;
        }
        int index = Integer.parseInt(indexArg);
        ListSnapshot snapshot = LAST_LIST.get(player.getUniqueId());
        if (snapshot == null || index < snapshot.pageBase() + 1 || index > snapshot.pageBase() + snapshot.entries().size()) {
            player.sendMessage(plugin.getLanguageManager().getCommandSessionIndexInvalid());
            return null;
        }
        return snapshot.entries().get(index - snapshot.pageBase() - 1);
    }

    /**
     * 分页渲染历史条目行（会话内容查看用）。
     */
    public static List<String> buildLines(String displayName, int page, int totalPages, List<ConversationDao.HistoryEntry> entries, LanguageManager lm, boolean full) {
        List<String> lines = new ArrayList<>();
        if (entries.isEmpty()) {
            lines.add(lm.replacePlaceholders(lm.getCommandHistoryEmpty(), "player", displayName));
            return lines;
        }
        lines.add(lm.replacePlaceholders(lm.getCommandHistoryTitle(), "player", displayName, "page", String.valueOf(page), "total", String.valueOf(totalPages)));
        for (ConversationDao.HistoryEntry e : entries) {
            String role = "user".equals(e.role()) ? lm.getCommandHistoryRoleUser() : "§bAI";
            String content = full ? e.content() : truncate(e.content(), 50);
            String time = AdminSkillUtil.formatTimestamp(e.createdAt());
            lines.add(lm.replacePlaceholders(lm.getCommandHistoryEntryLine(), "time", time, "role", role, "content", content));
        }
        if (totalPages > 1) {
            lines.add(lm.replacePlaceholders(lm.getCommandHistoryPagination(), "total", String.valueOf(totalPages)));
        }
        return lines;
    }

    public static boolean isNumeric(String s) {
        if (s == null || s.isEmpty()) return false;
        try {
            Integer.parseInt(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    public static int parsePage(String arg) {
        return SkillsCommand.parsePage(arg);
    }

    public static String truncate(String value, int max) {
        if (value == null) return "";
        return value.length() > max ? value.substring(0, max) + "…" : value;
    }
}
