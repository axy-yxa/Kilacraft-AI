package com.zm.kilacraftAI.command;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.command.impl.ShareCommand;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.service.share.ShareBookService;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayDeque;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * ShareCommand（/kila share）单元测试——配置开关/权限/轮数解析/背包满/超限。
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class ShareCommandTest {

    private KilacraftAI plugin;
    private Player player;
    private ConfigManager configManager;
    private LanguageManager lm;
    private ConversationManager convManager;
    private MockedStatic<KilacraftAI> staticMock;
    private MockedStatic<ShareBookService> shareStaticMock;

    @BeforeEach
    void setUp() {
        staticMock = Mockito.mockStatic(KilacraftAI.class);
        when(KilacraftAI.getInstance()).thenReturn(plugin);
        plugin = mock(KilacraftAI.class);
        player = mock(Player.class);
        when(player.getName()).thenReturn("TestPlayer");
        configManager = mock(ConfigManager.class);
        when(plugin.getConfigManager()).thenReturn(configManager);
        when(configManager.isShareEnabled()).thenReturn(true);
        lm = mock(LanguageManager.class);
        when(plugin.getLanguageManager()).thenReturn(lm);
        convManager = mock(ConversationManager.class);
        when(plugin.getConversationManager()).thenReturn(convManager);
        when(player.hasPermission("kilacraft.share")).thenReturn(true);
        when(player.getInventory()).thenReturn(mock(org.bukkit.inventory.PlayerInventory.class));
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getGlobal());
        // mock 成书（createBook 需要 Bukkit 运行时；成书逻辑已由 ShareBookServiceTest 覆盖）
        shareStaticMock = Mockito.mockStatic(ShareBookService.class);
        when(ShareBookService.createBook(anyList())).thenReturn(mock(ItemStack.class));
    }

    @AfterEach
    void tearDown() {
        shareStaticMock.close();
        staticMock.close();
    }

    @Test
    @DisplayName("开关关闭 → 提示 share-disabled")
    void disabled() {
        when(configManager.isShareEnabled()).thenReturn(false);
        ShareCommand.handle(plugin, player, new String[]{"share", "1"});
        verify(lm).getCommandShareDisabled();
    }

    @Test
    @DisplayName("无权限 → 提示 share-no-permission")
    void noPermission() {
        when(player.hasPermission("kilacraft.share")).thenReturn(false);
        ShareCommand.handle(plugin, player, new String[]{"share", "1"});
        verify(lm).getCommandShareNoPermission();
    }

    @Test
    @DisplayName("非法轮数 → 提示用法")
    void invalidRounds() {
        ShareCommand.handle(plugin, player, new String[]{"share", "abc"});
        verify(lm).getCommandShareUsage();
        ShareCommand.handle(plugin, player, new String[]{"share", "0"});
        verify(lm, times(2)).getCommandShareUsage();
        ShareCommand.handle(plugin, player, new String[]{"share", "999"});
        verify(lm, times(3)).getCommandShareUsage();
    }

    @Test
    @DisplayName("无历史 → 提示 share-no-history")
    void noHistory() {
        when(convManager.getHistory(any())).thenReturn(null);
        ShareCommand.handle(plugin, player, new String[]{"share", "1"});
        verify(lm).getCommandShareNoHistory();
    }

    @Test
    @DisplayName("成功分享：addItem 被调用，提示 share-success")
    void success() {
        ArrayDeque<ConversationManager.Message> history = new ArrayDeque<>();
        history.add(new ConversationManager.Message("user", "你好"));
        history.add(new ConversationManager.Message("assistant", "你好呀"));
        when(convManager.getHistory(any())).thenReturn(history);
        when(player.getInventory().addItem(any())).thenReturn(new HashMap<>());

        ShareCommand.handle(plugin, player, new String[]{"share", "1"});

        ArgumentCaptor<ItemStack> captor = ArgumentCaptor.forClass(ItemStack.class);
        verify(player.getInventory()).addItem(captor.capture());
        verify(lm).getCommandShareSuccess();
    }

    @Test
    @DisplayName("背包满：剩余物品丢脚下 + 提示 share-backpack-full")
    void backpackFull() {
        ArrayDeque<ConversationManager.Message> history = new ArrayDeque<>();
        history.add(new ConversationManager.Message("user", "你好"));
        history.add(new ConversationManager.Message("assistant", "你好呀"));
        when(convManager.getHistory(any())).thenReturn(history);
        ItemStack book = mock(ItemStack.class);
        HashMap<Integer, ItemStack> leftover = new HashMap<>();
        leftover.put(5, book); // 失败 slot 是 5（非 0——审查修复回归）
        when(player.getInventory().addItem(any())).thenReturn(leftover);
        org.bukkit.World world = mock(org.bukkit.World.class);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(mock(org.bukkit.Location.class));

        ShareCommand.handle(plugin, player, new String[]{"share", "1"});

        // leftover key=5 时 get(0) 会 NPE——修复后遍历 values 丢弃
        verify(world).dropItem(any(), eq(book));
        verify(lm).getCommandShareBackpackFull();
    }

    @Test
    @DisplayName("超 100 页 → 提示 share-too-long")
    void tooLong() {
        ArrayDeque<ConversationManager.Message> history = new ArrayDeque<>();
        history.add(new ConversationManager.Message("user", "很长很长的内容".repeat(30)));
        history.add(new ConversationManager.Message("assistant", "很长很长的内容".repeat(30)));
        when(convManager.getHistory(any())).thenReturn(history);
        // 成书超限抛 ShareLimitException（覆盖 ShareCommand 的 catch 分支）
        when(ShareBookService.createBook(anyList()))
                .thenThrow(new ShareBookService.ShareLimitException("分享内容超过 100 页上限"));
        ShareCommand.handle(plugin, player, new String[]{"share", "1"});
        verify(lm).getCommandShareTooLong();
    }
}
