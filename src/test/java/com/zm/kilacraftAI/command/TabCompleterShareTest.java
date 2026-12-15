package com.zm.kilacraftAI.command;

import com.zm.kilacraftAI.common.enums.PluginPermissionEnum;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * TabCompleter 单元测试——share 命令补全与权限过滤。
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class TabCompleterShareTest {

    @Test
    @DisplayName("有 share 权限时一级补全包含 share")
    void shareInCompletionsWhenPermitted() {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission("kilacraft.share")).thenReturn(true);
        TabCompleter completer = new TabCompleter();
        List<String> completions = completer.onTabComplete(sender, null, "kila", new String[]{"sh"});
        assertTrue(completions.contains("share"), "有权限时应补全 share，实际: " + completions);
    }

    @Test
    @DisplayName("无 share 权限时一级补全不含 share")
    void shareNotInCompletionsWithoutPermission() {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission("kilacraft.share")).thenReturn(false);
        // 其他权限也全 false，避免干扰
        for (PluginPermissionEnum p : PluginPermissionEnum.values()) {
            when(sender.hasPermission(p.getNode())).thenReturn(false);
        }
        TabCompleter completer = new TabCompleter();
        List<String> completions = completer.onTabComplete(sender, null, "kila", new String[]{"sh"});
        assertFalse(completions.contains("share"), "无权限时不应补全 share，实际: " + completions);
    }

    @Test
    @DisplayName("一级补全前缀匹配（s 匹配 share/skills/suggestion）")
    void prefixMatching() {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission("kilacraft.share")).thenReturn(true);
        TabCompleter completer = new TabCompleter();
        List<String> completions = completer.onTabComplete(sender, null, "kila", new String[]{"s"});
        assertTrue(completions.contains("share"));
        assertTrue(completions.contains("skills"), "全体可用的 skills 应出现在 s 前缀补全");
    }

    @Test
    @DisplayName("空输入返回全部可用命令")
    void emptyInputReturnsAll() {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission("kilacraft.share")).thenReturn(true);
        TabCompleter completer = new TabCompleter();
        List<String> completions = completer.onTabComplete(sender, null, "kila", new String[]{""});
        assertTrue(completions.contains("share"));
        assertTrue(completions.contains("skills"));
    }
}
