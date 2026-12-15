package com.zm.kilacraftAI.handler.impl;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * PlayerResponseHandler 单元测试——思考内容累积/持久化 getter。
 *
 * <p>Mod 协议转发已移至 ModLifecycleListener 钩子消费者（统一带 stage 字段），
 * 此处只验证 reasoningBuffer 累积逻辑。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class PlayerResponseHandlerTest {

    private KilacraftAI plugin;
    private Player player;
    private PlayerResponseHandler handler;
    private final UUID playerId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        plugin = mock(KilacraftAI.class);
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.getName()).thenReturn("TestPlayer");
        handler = new PlayerResponseHandler(plugin, player, OutputScenarioEnum.NORMAL_CHAT, null, 0);
    }

    @Test
    @DisplayName("showReasoningChunk 累积思考内容（供持久化）")
    void reasoningAccumulates() {
        handler.showReasoningChunk("第一段", "第一段");
        handler.showReasoningChunk("第二段", "第一段第二段");
        assertEquals("第一段第二段", handler.getReasoning());
    }

    @Test
    @DisplayName("无思考内容时 getReasoning 返回 null")
    void reasoningNullWhenEmpty() {
        assertNull(handler.getReasoning());
    }

    @Test
    @DisplayName("showReasoningEnd 不影响累积（Mod 转发已移至钩子消费者）")
    void reasoningEndNoOp() {
        handler.showReasoningChunk("a", "a");
        handler.showReasoningEnd();
        assertEquals("a", handler.getReasoning());
    }
}
