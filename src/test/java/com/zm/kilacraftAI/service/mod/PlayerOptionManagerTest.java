package com.zm.kilacraftAI.service.mod;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PlayerOptionManager 单元测试——per-player 开关默认值/设置/清理。
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class PlayerOptionManagerTest {

    private final UUID playerId = UUID.randomUUID();

    @Test
    @DisplayName("默认值：两个开关都是 false")
    void defaults() {
        PlayerOptionManager mgr = new PlayerOptionManager();
        assertFalse(mgr.isWebSearchEnabled(playerId));
        assertFalse(mgr.isDeepThinkingEnabled(playerId));
    }

    @Test
    @DisplayName("设置后读取")
    void setAndRead() {
        PlayerOptionManager mgr = new PlayerOptionManager();
        mgr.setWebSearch(playerId, true);
        mgr.setDeepThinking(playerId, true);
        assertTrue(mgr.isWebSearchEnabled(playerId));
        assertTrue(mgr.isDeepThinkingEnabled(playerId));
    }

    @Test
    @DisplayName("不同玩家互不影响")
    void isolatedPerPlayer() {
        PlayerOptionManager mgr = new PlayerOptionManager();
        UUID other = UUID.randomUUID();
        mgr.setWebSearch(playerId, true);
        assertTrue(mgr.isWebSearchEnabled(playerId));
        assertFalse(mgr.isWebSearchEnabled(other));
    }

    @Test
    @DisplayName("退服清理两个开关")
    void clearBoth() {
        PlayerOptionManager mgr = new PlayerOptionManager();
        mgr.setWebSearch(playerId, true);
        mgr.setDeepThinking(playerId, true);
        mgr.clear(playerId);
        assertFalse(mgr.isWebSearchEnabled(playerId));
        assertFalse(mgr.isDeepThinkingEnabled(playerId));
    }

    @Test
    @DisplayName("cleanup 清空全部")
    void cleanupAll() {
        PlayerOptionManager mgr = new PlayerOptionManager();
        mgr.setWebSearch(playerId, true);
        mgr.setDeepThinking(playerId, true);
        mgr.cleanup();
        assertFalse(mgr.isWebSearchEnabled(playerId));
        assertFalse(mgr.isDeepThinkingEnabled(playerId));
    }
}
