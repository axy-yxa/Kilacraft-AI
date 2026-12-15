package com.zm.kilacraftAI.service.trigger;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.SilentCallHandlerFactory;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.service.suggestion.SuggestionDisplayer;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 触发指令展示器单元测试。
 *
 * @author Zm_Mmm
 * @since 2026-08-08
 */
class TriggerActionPresenterTest {

    @Test
    @DisplayName("cleanInstruction: 取首行并去首尾空白")
    void cleanInstructionTakesFirstLine() {
        assertEquals("传送到 NovaPlayer 身边", TriggerActionPresenter.cleanInstruction("  传送到 NovaPlayer 身边  "));
        assertEquals("传送到 NovaPlayer 身边", TriggerActionPresenter.cleanInstruction("传送到 NovaPlayer 身边\n（需要对方同意）"));
        assertEquals("传送到 NovaPlayer 身边", TriggerActionPresenter.cleanInstruction("\n传送到 NovaPlayer 身边\n"));
    }

    @Test
    @DisplayName("cleanInstruction: null 或空白返回 null")
    void cleanInstructionBlankReturnsNull() {
        assertNull(TriggerActionPresenter.cleanInstruction(null));
        assertNull(TriggerActionPresenter.cleanInstruction("   "));
        assertNull(TriggerActionPresenter.cleanInstruction("\n"));
    }

    @Test
    @DisplayName("present: 玩家离线直接跳过")
    void presentSkipsOfflinePlayer() {
        KilacraftAI plugin = mock(KilacraftAI.class);
        SuggestionDisplayer displayer = mock(SuggestionDisplayer.class);
        TriggerActionPresenter presenter = new TriggerActionPresenter(plugin, displayer);
        Player player = mock(Player.class);
        when(player.isOnline()).thenReturn(false);

        presenter.present(player, "NovaPlayer 已上线", "传送我过去");

        verify(plugin, never()).getWatchConfigManager();
        verify(displayer, never()).display(any(), anyList(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("present: 意图为空跳过")
    void presentSkipsBlankIntent() {
        KilacraftAI plugin = mock(KilacraftAI.class);
        SuggestionDisplayer displayer = mock(SuggestionDisplayer.class);
        TriggerActionPresenter presenter = new TriggerActionPresenter(plugin, displayer);
        Player player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);

        presenter.present(player, "NovaPlayer 已上线", "   ");

        verify(plugin, never()).getWatchConfigManager();
        verify(displayer, never()).display(any(), anyList(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("present: watch 配置未初始化跳过")
    void presentSkipsWhenWatchConfigNull() {
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getWatchConfigManager()).thenReturn(null);
        SuggestionDisplayer displayer = mock(SuggestionDisplayer.class);
        TriggerActionPresenter presenter = new TriggerActionPresenter(plugin, displayer);
        Player player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);

        presenter.present(player, "NovaPlayer 已上线", "传送我过去");

        verify(plugin, never()).getLlmOutputCoordinator();
        verify(displayer, never()).display(any(), anyList(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("SilentCallHandlerFactory: 静默 handler 行为")
    void silentHandlerBehavior() {
        UUID pid = UUID.randomUUID();
        AIResponseHandler handler = SilentCallHandlerFactory.silent(pid, 0L, "玩家A", "测试模块");

        assertEquals(pid, handler.getPlayerId());
        assertEquals("玩家A", handler.getPlayerName());
        assertFalse(handler.isStreamOutputEnabled());
        // no-op 不应抛异常
        assertDoesNotThrow(() -> handler.showResponse("不应输出"));
        assertDoesNotThrow(() -> handler.showStreamChunk("chunk", "msg"));
        assertDoesNotThrow(() -> handler.handleError("错误"));
    }
}
