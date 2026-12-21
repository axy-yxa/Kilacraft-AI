package com.zm.kilacraftAI.command.impl;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * {@link LanguageCommand} 的分发契约：权限不足、缺少参数、未知子命令、非法范围、玩家执行各给出对应文案且不导出；
 * 控制台执行导出后回显目录与文件数。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class LanguageCommandTest {

    @TempDir
    Path dataDir;

    private KilacraftAI plugin;
    private LanguageManager lm;
    private List<String> sent;

    @BeforeEach
    void setUp() {
        LanguageRegistry.configure("zh");
        plugin = mock(KilacraftAI.class);
        when(plugin.getDataFolder()).thenReturn(dataDir.toFile());
        lm = new LanguageManager(plugin);
        when(plugin.getLanguageManager()).thenReturn(lm);
    }

    @AfterEach
    void reset() {
        LanguageRegistry.configure("zh");
        ConfigResourceUtil.invalidateCatalogs();
    }

    private CommandSender console(boolean permitted) {
        CommandSender sender = mock(CommandSender.class, withSettings().name(permitted ? "op-console" : "no-perm-console"));
        when(sender.hasPermission("kilacraft.admin.language")).thenReturn(permitted);
        sent = new ArrayList<>();
        doAnswer(inv -> sent.add(inv.getArgument(0))).when(sender).sendMessage(anyString());
        return sender;
    }

    private void assertNothingExported() {
        assertFalse(Files.exists(dataDir.resolve("exports")), "被拒绝或用法错误的调用不应导出任何文件");
    }

    @Test
    @DisplayName("没有 kilacraft.admin.language 权限：提示无权限")
    void withoutPermission() {
        LanguageCommand.handle(plugin, console(false), new String[]{"language", "export", "all"});

        assertEquals(List.of(lm.getPermissionLanguage()), sent);
        assertNothingExported();
    }

    @Test
    @DisplayName("缺少子命令、未知子命令、非法范围：给出对应用法提示")
    void usageErrors() {
        CommandSender sender = console(true);

        LanguageCommand.handle(plugin, sender, new String[]{"language"});
        LanguageCommand.handle(plugin, sender, new String[]{"language", "dump"});
        LanguageCommand.handle(plugin, sender, new String[]{"language", "export", "everything"});

        assertEquals(List.of(lm.getHelpLanguage(), lm.getCommandUnknownSubcommand() + "dump", lm.getHelpLanguage(), lm.getCommandLanguageUsage()), sent);
        assertNothingExported();
    }

    @Test
    @DisplayName("玩家执行：提示仅限控制台，不导出")
    void playerIsBlocked() {
        Player player = mock(Player.class);
        when(player.hasPermission("kilacraft.admin.language")).thenReturn(true);
        List<String> messages = new ArrayList<>();
        doAnswer(inv -> messages.add(inv.getArgument(0))).when(player).sendMessage(anyString());

        LanguageCommand.handle(plugin, player, new String[]{"language", "export", "all"});

        assertEquals(List.of(lm.getCommandLanguageConsoleOnly()), messages);
        assertNothingExported();
    }

    @Test
    @DisplayName("控制台执行：导出到 exports/<语言代码>/ 并回显文件数与目录")
    void consoleExports() {
        CommandSender sender = console(true);

        LanguageCommand.handle(plugin, sender, new String[]{"language", "export", "LANGUAGE"});

        assertTrue(Files.exists(dataDir.resolve("exports/zh/language.yml")));
        assertFalse(Files.exists(dataDir.resolve("exports/zh/intent_prompts.yml")), "只导出指定范围");
        assertEquals(1, sent.size());
        assertTrue(sent.get(0).contains("exports/zh/"), sent.get(0));
        assertTrue(sent.get(0).contains("1"), sent.get(0));
    }

    @Test
    @DisplayName("缺少范围参数时默认导出全部")
    void defaultsToAll() {
        LanguageCommand.handle(plugin, console(true), new String[]{"language", "export"});

        assertTrue(Files.exists(dataDir.resolve("exports/zh/personalities.yml")));
        assertTrue(Files.exists(dataDir.resolve("exports/zh/skills")));
    }
}
