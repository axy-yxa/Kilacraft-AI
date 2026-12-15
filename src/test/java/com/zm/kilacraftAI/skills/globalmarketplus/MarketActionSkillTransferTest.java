package com.zm.kilacraftAI.skills.globalmarketplus;

import com.zm.kilacraftAI.compat.globalmarketplus.GlobalMarketPlusAPI;
import com.zm.kilacraftAI.skills.framework.SkillContext;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import com.zm.kilacraftAI.skills.framework.SkillStatus;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * {@link MarketActionSkill#transferMoney(SkillContext)} 测试：$ 容错、isConfirmed 确认分支、漂移恢复、参数校验。
 */
class MarketActionSkillTransferTest {

    private final MarketActionSkill skill = new MarketActionSkill();

    private SkillContext ctx(Player player, Map<String, String> entities, boolean confirmed) {
        return new SkillContext(player, "transfer_money", entities).withConfirmed(confirmed);
    }

    private Player player() {
        Player p = mock(Player.class);
        when(p.getName()).thenReturn("me");
        return p;
    }

    private static Map<String, String> mapOf(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    // ============ $ 容错（纵深防御，现场A根因） ============

    @Test
    @DisplayName("amount 带前导 $ → 剥离后正常转账（不再报'金额格式不正确'）")
    void amountWithDollarSign_strippedAndTransfers() {
        Player p = player();
        try (var mk = mockStatic(GlobalMarketPlusAPI.class)) {
            mk.when(() -> GlobalMarketPlusAPI.getBalance(p)).thenReturn(10000.0);
            mk.when(() -> GlobalMarketPlusAPI.transferMoney(eq(p), eq("NovaPlayer"), eq(100.0)))
                    .thenReturn(CompletableFuture.completedFuture(true));
            SkillResult r = skill.transferMoney(ctx(p, mapOf("target_player", "NovaPlayer", "amount", "$100"), false)).join();
            assertTrue(r.isSuccess());
            assertEquals(SkillStatus.SUCCESS, r.getStatus());
        }
    }

    // ============ isConfirmed 大额确认分支 ============

    @Test
    @DisplayName("大额转账(>50%)、未确认 → NEED_INFO")
    void largeTransfer_unconfirmed_needsConfirm() {
        Player p = player();
        try (var mk = mockStatic(GlobalMarketPlusAPI.class)) {
            mk.when(() -> GlobalMarketPlusAPI.getBalance(p)).thenReturn(1000.0);
            SkillResult r = skill.transferMoney(ctx(p, mapOf("target_player", "NovaPlayer", "amount", "600"), false)).join();
            assertEquals(SkillStatus.NEED_INFO, r.getStatus());
        }
    }

    @Test
    @DisplayName("大额转账(>50%)、已确认(isConfirmed=true) → 直接执行成功")
    void largeTransfer_confirmed_executes() {
        Player p = player();
        try (var mk = mockStatic(GlobalMarketPlusAPI.class)) {
            mk.when(() -> GlobalMarketPlusAPI.getBalance(p)).thenReturn(1000.0);
            mk.when(() -> GlobalMarketPlusAPI.transferMoney(eq(p), eq("NovaPlayer"), anyDouble()))
                    .thenReturn(CompletableFuture.completedFuture(true));
            SkillResult r = skill.transferMoney(ctx(p, mapOf("target_player", "NovaPlayer", "amount", "600"), true)).join();
            assertTrue(r.isSuccess());
        }
    }

    // ============ 余额漂移恢复（业务策略） ============

    @Test
    @DisplayName("【漂移】确认后余额不足 → NEED_INFO 重新引导（非 failure）")
    void drift_confirmedInsufficient_needsInfoRecovery() {
        Player p = player();
        try (var mk = mockStatic(GlobalMarketPlusAPI.class)) {
            mk.when(() -> GlobalMarketPlusAPI.getBalance(p)).thenReturn(500.0); // 漂移：余额 < 已确认金额 600
            SkillResult r = skill.transferMoney(ctx(p, mapOf("target_player", "NovaPlayer", "amount", "600"), true)).join();
            assertEquals(SkillStatus.NEED_INFO, r.getStatus());
        }
    }

    @Test
    @DisplayName("余额不足、未确认 → FAILURE（沿用旧行为）")
    void insufficient_notConfirmed_failure() {
        Player p = player();
        try (var mk = mockStatic(GlobalMarketPlusAPI.class)) {
            mk.when(() -> GlobalMarketPlusAPI.getBalance(p)).thenReturn(500.0);
            SkillResult r = skill.transferMoney(ctx(p, mapOf("target_player", "NovaPlayer", "amount", "600"), false)).join();
            assertEquals(SkillStatus.FAILURE, r.getStatus());
        }
    }

    // ============ 参数校验（各失败路径） ============

    @Test
    @DisplayName("缺 target_player → NEED_INFO")
    void missingTarget_needsInfo() {
        SkillResult r = skill.transferMoney(ctx(player(), mapOf("amount", "100"), false)).join();
        assertEquals(SkillStatus.NEED_INFO, r.getStatus());
    }

    @Test
    @DisplayName("缺 amount → NEED_INFO")
    void missingAmount_needsInfo() {
        Player p = player();
        try (var mk = mockStatic(GlobalMarketPlusAPI.class)) {
            mk.when(() -> GlobalMarketPlusAPI.getBalance(p)).thenReturn(1000.0);
            SkillResult r = skill.transferMoney(ctx(p, mapOf("target_player", "NovaPlayer"), false)).join();
            assertEquals(SkillStatus.NEED_INFO, r.getStatus());
        }
    }

    @Test
    @DisplayName("向自己转账 → FAILURE")
    void selfTransfer_failure() {
        Player p = player();
        SkillResult r = skill.transferMoney(ctx(p, mapOf("target_player", "me", "amount", "100"), false)).join();
        assertEquals(SkillStatus.FAILURE, r.getStatus());
    }

    @Test
    @DisplayName("金额 <= 0 → FAILURE")
    void nonPositiveAmount_failure() {
        Player p = player();
        try (var mk = mockStatic(GlobalMarketPlusAPI.class)) {
            mk.when(() -> GlobalMarketPlusAPI.getBalance(p)).thenReturn(1000.0);
            SkillResult r = skill.transferMoney(ctx(p, mapOf("target_player", "NovaPlayer", "amount", "0"), false)).join();
            assertEquals(SkillStatus.FAILURE, r.getStatus());
        }
    }

    @Test
    @DisplayName("金额非数字 → FAILURE")
    void nonNumericAmount_failure() {
        Player p = player();
        try (var mk = mockStatic(GlobalMarketPlusAPI.class)) {
            mk.when(() -> GlobalMarketPlusAPI.getBalance(p)).thenReturn(1000.0);
            SkillResult r = skill.transferMoney(ctx(p, mapOf("target_player", "NovaPlayer", "amount", "abc"), false)).join();
            assertEquals(SkillStatus.FAILURE, r.getStatus());
        }
    }

    @Test
    @DisplayName("玩家不在线 → FAILURE")
    void offlinePlayer_failure() {
        SkillResult r = skill.transferMoney(ctx(null, mapOf("target_player", "NovaPlayer", "amount", "100"), false)).join();
        assertEquals(SkillStatus.FAILURE, r.getStatus());
    }
}
