package com.zm.kilacraftAI.command;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.service.mod.ModCommandSender;
import com.zm.kilacraftAI.common.enums.PluginPermissionEnum;
import com.zm.kilacraftAI.skills.framework.Skill;
import com.zm.kilacraftAI.skills.framework.SkillManager;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Tab 补全
 *
 * @author Zm_Mmm
 * @since 2026-03-24
 */
public class TabCompleter implements org.bukkit.command.TabCompleter {

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, String[] args) {
        if (args.length == 1) {
            List<String> completions = new ArrayList<>();

            if (PluginPermissionEnum.RELOAD.hasPermission(sender)) {
                completions.add("reload");
            }

            completions.add("chat");
        if (PluginPermissionEnum.SESSION_USE.hasPermission(sender)) {
            completions.add("session");
        }

            if (PluginPermissionEnum.KNOWLEDGE.hasPermission(sender)) {
                completions.add("knowledge");
            }

            if (PluginPermissionEnum.PERSONALITIES.hasPermission(sender)) {
                completions.add("personalities");
            }

            if (PluginPermissionEnum.ADMIN_LANGUAGE.hasPermission(sender)) {
                completions.add("language");
            }

            completions.add("suggestion");

            // 官方公告（list 全体可用，refresh 仅管理员）
            completions.add("announcement");

            if (PluginPermissionEnum.TASKS.hasPermission(sender)) {
                completions.add("tasks");
            }

            if (PluginPermissionEnum.ADMIN_HEALTH.hasPermission(sender)) {
                completions.add("profile");
                completions.add("notify");
            }

            if (PluginPermissionEnum.QUERY_SELF.hasPermission(sender) || PluginPermissionEnum.USAGE_OTHER.hasPermission(sender)) {
                completions.add("usage");
            }
            if (PluginPermissionEnum.QUERY_SELF.hasPermission(sender) || PluginPermissionEnum.MEMORY_OTHER.hasPermission(sender)) {
                completions.add("memory");
            }
            if (PluginPermissionEnum.SHARE.hasPermission(sender)) {
                completions.add("share");
            }
            completions.add("skills");
            completions.add("run");
            if (PluginPermissionEnum.ADMIN_INFO.hasPermission(sender)) {
                completions.add("doctor");
                completions.add("about");
            }
            if (PluginPermissionEnum.ADMIN_CACHE.hasPermission(sender)) {
                completions.add("cache");
            }

            return getCompletions(args[0], completions);
        }

        if (args.length == 2 && "session".equals(args[0])) {
            List<String> completions = new ArrayList<>();
            if (PluginPermissionEnum.SESSION_USE.hasPermission(sender)) {
                completions.add("list");
                completions.add("new");
                completions.add("switch");
                completions.add("show");
            }
            return getCompletions(args[1], completions);
        }
        if (args.length == 2 && "knowledge".equals(args[0])) {
            List<String> completions = new ArrayList<>();

            if (PluginPermissionEnum.KNOWLEDGE.hasPermission(sender)) {
                completions.add("reload");
            }

            return getCompletions(args[1], completions);
        }

        if (args.length == 2 && "personalities".equals(args[0])) {
            List<String> completions = new ArrayList<>();

            if (PluginPermissionEnum.PERSONALITIES.hasPermission(sender)) {
                completions.add("reload");
            }

            return getCompletions(args[1], completions);
        }

        if (args.length == 2 && "language".equals(args[0]) && PluginPermissionEnum.ADMIN_LANGUAGE.hasPermission(sender)) {
            return getCompletions(args[1], List.of("export"));
        }

        if (args.length == 3 && "language".equals(args[0]) && "export".equals(args[1]) && PluginPermissionEnum.ADMIN_LANGUAGE.hasPermission(sender)) {
            return getCompletions(args[2], List.of("language", "intent", "personalities", "skills", "all"));
        }

        if (args.length == 2 && "suggestion".equals(args[0])) {
            List<String> completions = new ArrayList<>();
            completions.add("on");
            completions.add("off");
            completions.add("status");
            return getCompletions(args[1], completions);
        }

        if (args.length == 2 && "profile".equals(args[0])) {
            List<String> completions = new ArrayList<>();

            if (PluginPermissionEnum.ADMIN_HEALTH.hasPermission(sender)) {
                completions.add("start");
                completions.add("stop");
                completions.add("status");
            }

            return getCompletions(args[1], completions);
        }

        if (args.length == 2 && "notify".equals(args[0])) {
            List<String> completions = new ArrayList<>();

            if (PluginPermissionEnum.ADMIN_HEALTH.hasPermission(sender)) {
                completions.add("test");
            }

            return getCompletions(args[1], completions);
        }

        if (args.length == 2 && "announcement".equals(args[0])) {
            List<String> completions = new ArrayList<>();
            completions.add("list");
            if (PluginPermissionEnum.ADMIN_ANNOUNCEMENT.hasPermission(sender)) {
                completions.add("refresh");
            }
            return getCompletions(args[1], completions);
        }

        if (args.length == 3 && "profile".equals(args[0]) && "start".equals(args[1])) {
            List<String> completions = new ArrayList<>();
            completions.add("30");
            completions.add("60");
            completions.add("90");
            completions.add("120");
            return getCompletions(args[2], completions);
        }

        if (args.length == 2 && "usage".equals(args[0])) {
            List<String> completions = new ArrayList<>();
            completions.add("all");
            completions.add("7d");
            completions.add("1d");
            completions.add("30d");
            if (PluginPermissionEnum.USAGE_OTHER.hasPermission(sender)) {
                for (Player p : Bukkit.getOnlinePlayers()) completions.add(p.getName());
            }
            return getCompletions(args[1], completions);
        }

        if (args.length == 2 && "cache".equals(args[0])) {
            List<String> completions = new ArrayList<>();
            if (PluginPermissionEnum.ADMIN_CACHE.hasPermission(sender)) {
                completions.add("reset");
            }
            return getCompletions(args[1], completions);
        }

        if (args.length == 2 && "memory".equals(args[0])) {
            List<String> completions = new ArrayList<>();
            PluginPermissionEnum otherPerm = PluginPermissionEnum.MEMORY_OTHER;
            if (otherPerm.hasPermission(sender)) {
                for (Player p : Bukkit.getOnlinePlayers()) completions.add(p.getName());
            }
            return getCompletions(args[1], completions);
        }

        if (args.length == 2 && "run".equals(args[0])) {
            // Mod 面板命令通道包装 ModCommandSender（不实现 Player 接口），统一经 playerOf 解包真实玩家
            Player player = ModCommandSender.playerOf(sender);
            List<String> completions = new ArrayList<>();
            if (player != null) {
                SkillManager skillManager = KilacraftAI.getInstance().getSkillManager();
                if (skillManager != null) {
                    for (Skill skill : skillManager.getAvailableSkills(player)) completions.add(skill.getName());
                }
            }
            return getCompletions(args[1], completions);
        }

        // 其他情况不补全
        return new ArrayList<>();
    }

    /**
     * 获取匹配的补全建议
     *
     * @param currentInput   当前输入的部分字符串
     * @param allCompletions 所有可能的补全选项
     * @return 匹配的补全列表
     */
    private List<String> getCompletions(String currentInput, List<String> allCompletions) {
        if (currentInput == null || currentInput.isEmpty()) {
            return allCompletions;
        }

        List<String> result = new ArrayList<>();
        String lowerInput = currentInput.toLowerCase();

        for (String completion : allCompletions) {
            if (completion.toLowerCase().startsWith(lowerInput)) {
                result.add(completion);
            }
        }

        return result;
    }
}