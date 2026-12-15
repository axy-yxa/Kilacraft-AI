package com.zm.kilacraftAI.skills.framework.resume;

import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * {@link PendingResumeManager} 单元测试：生命周期、并发认领、TTL/maxRounds、配置开关、下线清理。
 */
class PendingResumeManagerTest {

    private final PendingResumeManager mgr = PendingResumeManager.getInstance();
    private final UUID pid = UUID.randomUUID();
    private long currentTime = 0L;

    @BeforeEach
    void setup() {
        mgr.clearAll();
        currentTime = 0L;
        PendingResumeManager.setTestClock(() -> currentTime);
        PendingResumeManager.resetTestConfig();
    }

    @AfterEach
    void teardown() {
        PendingResumeManager.resetTestClock();
        PendingResumeManager.resetTestConfig();
        mgr.clearAll();
    }

    private void save(String skill, String action, Map<String, String> ents) {
        mgr.save(pid, 1L, skill, action, ents, "msg");
    }

    // ==================== 基础读写 ====================

    @Test
    @DisplayName("save + get：字段正确回填，round=0")
    void saveAndGet() {
        save("market_action", "transfer_money", Map.of("amount", "100"));
        PendingResume s = mgr.get(pid, 1L);
        assertNotNull(s);
        assertEquals("market_action", s.getSkillName());
        assertEquals("transfer_money", s.getAction());
        assertEquals("100", s.getEntities().get("amount"));
        assertEquals("msg", s.getMessage());
        assertEquals(0, s.getRound());
    }

    @Test
    @DisplayName("get 不存在 → null")
    void get_nonexistent_null() {
        assertNull(mgr.get(pid, 1L));
    }

    @Test
    @DisplayName("get(null) → null，不抛异常")
    void get_nullPlayer_null() {
        assertNull(mgr.get(null, 1L));
    }

    @Test
    @DisplayName("save(null 玩家) → no-op，不抛异常")
    void save_nullPlayer_noop() {
        mgr.save(null, 1L, "s", "a", Map.of(), "m");
    }

    @Test
    @DisplayName("save 对 entities 做防御性拷贝：外部后续修改不影响快照")
    void save_defensiveCopyOfEntities() {
        Map<String, String> ents = new HashMap<>();
        ents.put("amount", "100");
        mgr.save(pid, 1L, "s", "a", ents, "m");
        ents.put("amount", "999"); // 外部篡改
        assertEquals("100", mgr.get(pid, 1L).getEntities().get("amount"));
    }

    @Test
    @DisplayName("save(null entities) → 空快照，不抛异常")
    void save_nullEntities_emptyMap() {
        mgr.save(pid, 1L, "s", "a", null, "m");
        assertTrue(mgr.get(pid, 1L).getEntities().isEmpty());
    }

    // ==================== round 计数 ====================

    @Test
    @DisplayName("同 skill+action 反复 save → round 递增（N 次确认）")
    void round_incrementsOnSameOp() {
        save("s", "a", Map.of());
        assertEquals(0, mgr.get(pid, 1L).getRound());
        save("s", "a", Map.of());
        assertEquals(1, mgr.get(pid, 1L).getRound());
        save("s", "a", Map.of());
        assertEquals(2, mgr.get(pid, 1L).getRound());
    }

    @Test
    @DisplayName("不同 skill/action → 覆盖，round 重置为 0")
    void round_resetsOnDifferentOp() {
        save("s", "a", Map.of());
        save("s", "a", Map.of());
        assertEquals(1, mgr.get(pid, 1L).getRound());
        save("s", "b", Map.of()); // 不同 action → 覆盖
        assertEquals(0, mgr.get(pid, 1L).getRound());
        assertEquals("b", mgr.get(pid, 1L).getAction());
    }

    // ==================== maxRounds 截断 ====================

    @Test
    @DisplayName("maxRounds 默认 5：round 到 5 仍允许，第 6 次刷新(round=6)清空槽位")
    void maxRounds_cutoffClearsSlot() {
        for (int i = 0; i <= 5; i++) {   // round 0..5 均允许
            save("s", "a", Map.of());
        }
        assertNotNull(mgr.get(pid, 1L));     // round=5 仍存在
        save("s", "a", Map.of());        // round=6 > 5 → 清空
        assertNull(mgr.get(pid, 1L));
    }

    @Test
    @DisplayName("claim 后再次 save 继承 round+1（maxRounds 正确计数恢复轮次，claim 不清零 round）")
    void claim_thenSave_inheritsRound() {
        save("s", "a", Map.of());        // round 0
        mgr.claim(pid, 1L);                  // 认领，暂存 carry=0
        save("s", "a", Map.of());        // 消费 carry → round 1
        assertEquals(1, mgr.get(pid, 1L).getRound());
    }

    @Test
    @DisplayName("claim+save 反复触发 maxRounds 截断（carry 路径，防恢复循环死循环）")
    void claimBasedMaxRounds_cutoff() {
        PendingResumeManager.setTestConfig(true, 300, 2);   // maxRounds=2
        save("s", "a", Map.of());                          // round 0
        mgr.claim(pid, 1L); save("s", "a", Map.of());          // round 1
        mgr.claim(pid, 1L); save("s", "a", Map.of());          // round 2（2>2 false，允许）
        assertNotNull(mgr.get(pid, 1L));
        mgr.claim(pid, 1L); save("s", "a", Map.of());          // round 3 > 2 → 清空
        assertNull(mgr.get(pid, 1L));
    }

    @Test
    @DisplayName("clear/cancel 清理 carry，后续 save 不继承旧 round")
    void clear_resetsCarry() {
        save("s", "a", Map.of());        // round 0
        mgr.claim(pid, 1L);                  // carry=0
        mgr.clear(pid, 1L);                  // 清理 carry
        save("s", "a", Map.of());        // 无 carry、无 existing → round 0
        assertEquals(0, mgr.get(pid, 1L).getRound());
    }

    // ==================== TTL 过期 ====================

    @Test
    @DisplayName("get 命中过期槽位 → 返回 null 并移除（防脏读）")
    void get_expiredReturnsNullAndRemoves() {
        save("s", "a", Map.of());        // expiresAt = 0 + 300000
        assertNotNull(mgr.get(pid, 1L));
        currentTime = 300_000;           // 到期
        assertNull(mgr.get(pid, 1L));
        assertNull(mgr.get(pid, 1L));        // 已移除
    }

    @Test
    @DisplayName("get 未过期（到期前 1ms）→ 仍可读")
    void get_notExpiredJustBefore() {
        save("s", "a", Map.of());
        currentTime = 299_999;
        assertNotNull(mgr.get(pid, 1L));
    }

    @Test
    @DisplayName("cleanupExpired 只清过期项，保留未过期项")
    void cleanupExpired_removesOnlyExpired() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        mgr.save(a, 1L, "s", "a", Map.of(), "m");   // expires 300000
        currentTime = 100_000;
        mgr.save(b, 1L, "s", "a", Map.of(), "m");   // expires 400000
        currentTime = 350_000;                   // a 过期、b 未过期
        assertEquals(1, mgr.cleanupExpired());
        assertNull(mgr.get(a, 1L));
        assertNotNull(mgr.get(b, 1L));
    }

    @Test
    @DisplayName("cleanupExpired 无过期项 → 返回 0")
    void cleanupExpired_noneExpired_returnsZero() {
        save("s", "a", Map.of());
        assertEquals(0, mgr.cleanupExpired());
    }

    // ==================== claim（并发安全核心） ====================

    @Test
    @DisplayName("claim 原子返回并移除槽位")
    void claim_returnsAndRemoves() {
        save("s", "a", Map.of());
        assertNotNull(mgr.claim(pid, 1L));
        assertNull(mgr.get(pid, 1L));
    }

    @Test
    @DisplayName("claim 并发第二次 → null（杜绝双恢复）")
    void claim_secondClaimReturnsNull() {
        save("s", "a", Map.of());
        assertNotNull(mgr.claim(pid, 1L));
        assertNull(mgr.claim(pid, 1L));
    }

    @Test
    @DisplayName("claim 命中过期槽位 → 返回 null")
    void claim_expiredReturnsNull() {
        save("s", "a", Map.of());
        currentTime = 300_000;
        assertNull(mgr.claim(pid, 1L));
    }

    @Test
    @DisplayName("claim 不存在 → null")
    void claim_nonexistent_null() {
        assertNull(mgr.claim(pid, 1L));
    }

    @Test
    @DisplayName("claim(null) → null，不抛异常")
    void claim_nullPlayer_null() {
        assertNull(mgr.claim(null, 1L));
    }

    // ==================== clear / cancel / clearAll ====================

    @Test
    @DisplayName("clear 移除槽位")
    void clear_removesSlot() {
        save("s", "a", Map.of());
        mgr.clear(pid, 1L);
        assertNull(mgr.get(pid, 1L));
    }

    @Test
    @DisplayName("cancel 语义等同 clear")
    void cancel_sameAsClear() {
        save("s", "a", Map.of());
        mgr.cancel(pid, 1L);
        assertNull(mgr.get(pid, 1L));
    }

    @Test
    @DisplayName("clearAll 清空全部（cleanupExpired 后返回 0 间接验证无残留）")
    void clearAll_removesAll() {
        mgr.save(UUID.randomUUID(), 1L, "s", "a", Map.of(), "m");
        mgr.save(UUID.randomUUID(), 1L, "s", "a", Map.of(), "m");
        mgr.clearAll();
        assertEquals(0, mgr.cleanupExpired());
    }

    // ==================== 玩家下线 ====================

    @Test
    @DisplayName("onPlayerQuit 移除该玩家槽位")
    void onPlayerQuit_removesSlot() {
        save("s", "a", Map.of());
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(pid);
        PlayerQuitEvent event = mock(PlayerQuitEvent.class);
        when(event.getPlayer()).thenReturn(p);
        mgr.onPlayerQuit(event);
        assertNull(mgr.get(pid, 1L));
    }

    // ==================== 配置驱动（注入配置覆盖，不依赖插件实例） ====================

    @Nested
    @DisplayName("配置驱动行为")
    class ConfigDriven {

        @Test
        @DisplayName("功能关闭：save 为 no-op，get 返回 null")
        void featureDisabled_saveNoop_getNull() {
            PendingResumeManager.setTestConfig(false, 300, 5);
            save("s", "a", Map.of());
            assertNull(mgr.get(pid, 1L));
        }

        @Test
        @DisplayName("自定义 TTL 生效")
        void customTtl_applied() {
            PendingResumeManager.setTestConfig(true, 10, 5);
            save("s", "a", Map.of());        // expiresAt = 0 + 10000
            currentTime = 9_999;
            assertNotNull(mgr.get(pid, 1L));
            currentTime = 10_000;
            assertNull(mgr.get(pid, 1L));
        }

        @Test
        @DisplayName("自定义 maxRounds 生效")
        void customMaxRounds_applied() {
            PendingResumeManager.setTestConfig(true, 300, 1);
            save("s", "a", Map.of());        // round 0
            save("s", "a", Map.of());        // round 1, 1>1 false → 允许
            assertNotNull(mgr.get(pid, 1L));
            save("s", "a", Map.of());        // round 2 > 1 → 清空
            assertNull(mgr.get(pid, 1L));
        }
    }
}
