package com.zm.kilacraftAI.skills.framework.resume;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link PendingResume} 值对象单元测试。
 */
class PendingResumeTest {

    private PendingResume slot(long capturedAt, long expiresAt) {
        return new PendingResume(UUID.randomUUID(), "market_action", "transfer_money",
                Map.of("amount", "100"), "msg", capturedAt, expiresAt, 0);
    }

    @Test
    @DisplayName("isExpired: 到期时间点之前未过期")
    void isExpired_falseBeforeExpiry() {
        assertFalse(slot(0, 1000).isExpired(999));
    }

    @Test
    @DisplayName("isExpired: 恰好等于到期时间视为过期（>=）")
    void isExpired_trueAtExpiry() {
        assertTrue(slot(0, 1000).isExpired(1000));
    }

    @Test
    @DisplayName("isExpired: 超过到期时间视为过期")
    void isExpired_trueAfterExpiry() {
        assertTrue(slot(0, 1000).isExpired(1001));
    }

    @Test
    @DisplayName("所有字段经 getter 正确返回")
    void getters() {
        UUID id = UUID.randomUUID();
        Map<String, String> e = Map.of("a", "1");
        PendingResume s = new PendingResume(id, "sk", "ac", e, "m", 10, 20, 3);
        assertEquals(id, s.getPlayerId());
        assertEquals("sk", s.getSkillName());
        assertEquals("ac", s.getAction());
        assertEquals(e, s.getEntities());
        assertEquals("m", s.getMessage());
        assertEquals(10, s.getCapturedAt());
        assertEquals(20, s.getExpiresAt());
        assertEquals(3, s.getRound());
    }
}
