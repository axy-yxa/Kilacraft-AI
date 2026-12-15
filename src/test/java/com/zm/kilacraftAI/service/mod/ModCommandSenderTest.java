package com.zm.kilacraftAI.service.mod;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * ModCommandSender 单元测试——输出转发/权限委托/playerOf 解包。
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class ModCommandSenderTest {

    private ModCommandSender newSender(Player player, List<String> captured) {
        return new ModCommandSender(player, captured::add);
    }

    @Test
    @DisplayName("sendMessage 实时转发为输出（逐条不收集）")
    void sendMessageForwards() {
        Player player = mock(Player.class);
        List<String> captured = new ArrayList<>();
        ModCommandSender sender = newSender(player, captured);
        sender.sendMessage("第一行");
        sender.sendMessage("第二行");
        assertEquals(List.of("第一行", "第二行"), captured, "每条 sendMessage 应实时转发");
    }

    @Test
    @DisplayName("sendMessage(String[]) 逐条转发")
    void sendMessageArrayForwards() {
        Player player = mock(Player.class);
        List<String> captured = new ArrayList<>();
        ModCommandSender sender = newSender(player, captured);
        sender.sendMessage(new String[]{"a", "b", "c"});
        assertEquals(List.of("a", "b", "c"), captured);
    }

    @Test
    @DisplayName("hasPermission 委托真实玩家")
    void hasPermissionDelegates() {
        Player player = mock(Player.class);
        when(player.hasPermission("kilacraft.reload")).thenReturn(true);
        when(player.hasPermission("kilacraft.share")).thenReturn(false);
        ModCommandSender sender = newSender(player, new ArrayList<>());
        assertTrue(sender.hasPermission("kilacraft.reload"));
        assertFalse(sender.hasPermission("kilacraft.share"));
    }

    @Test
    @DisplayName("hasPermission(Permission 对象) 委托真实玩家")
    void hasPermissionObjectDelegates() {
        Player player = mock(Player.class);
        Permission perm = mock(Permission.class);
        when(player.hasPermission(perm)).thenReturn(true);
        ModCommandSender sender = newSender(player, new ArrayList<>());
        assertTrue(sender.hasPermission(perm));
    }

    @Test
    @DisplayName("isOp/getName 委托真实玩家")
    void identityDelegates() {
        Player player = mock(Player.class);
        when(player.isOp()).thenReturn(true);
        when(player.getName()).thenReturn("TestPlayer");
        ModCommandSender sender = newSender(player, new ArrayList<>());
        assertTrue(sender.isOp());
        assertEquals("TestPlayer", sender.getName());
    }

    @Test
    @DisplayName("playerOf：原生 Player 直接返回")
    void playerOfNativePlayer() {
        Player player = mock(Player.class);
        assertSame(player, ModCommandSender.playerOf(player));
    }

    @Test
    @DisplayName("playerOf：ModCommandSender 解包真实玩家")
    void playerOfUnwraps() {
        Player player = mock(Player.class);
        ModCommandSender sender = newSender(player, new ArrayList<>());
        assertSame(player, ModCommandSender.playerOf(sender));
    }

    @Test
    @DisplayName("playerOf：控制台等非玩家返回 null")
    void playerOfConsole() {
        CommandSender console = mock(CommandSender.class);
        assertNull(ModCommandSender.playerOf(console));
    }

    @Test
    @DisplayName("setOp 写透真实玩家")
    void setOpWritesThrough() {
        Player player = mock(Player.class);
        ModCommandSender sender = newSender(player, new ArrayList<>());
        sender.setOp(true);
        verify(player).setOp(true);
    }
}
