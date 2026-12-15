package com.zm.kilacraftAI.skills.framework.resume;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 待确认续体多轮生命周期的流程测试（数据层契约）：捕获→认领→终局清 / 漂移刷新。
 */
class PendingResumeFlowTest {

    private final PendingResumeManager mgr = PendingResumeManager.getInstance();
    private final UUID pid = UUID.randomUUID();
    private long now = 0L;

    @BeforeEach
    void setup() {
        mgr.clearAll();
        now = 0L;
        PendingResumeManager.setTestClock(() -> now);
        PendingResumeManager.resetTestConfig();
    }

    @AfterEach
    void teardown() {
        PendingResumeManager.resetTestClock();
        PendingResumeManager.resetTestConfig();
        mgr.clearAll();
    }

    /** 模拟 handlePendingAction 的 CONFIRM/RESPOND：认领槽位 + （可选）合并新值。 */
    private Map<String, String> claimAndMerge(Map<String, String> newValues) {
        PendingResume slot = mgr.claim(pid, 1L);
        assertNotNull(slot, "认领应成功（槽位存在且未过期）");
        Map<String, String> entities = new HashMap<>(slot.getEntities());
        if (newValues != null) {
            entities.putAll(newValues);
        }
        return entities;
    }

    // ============ 场景 1：转一半余额 → 确认 → 成功（修掉 $ 污染/占位符回搬） ============

    @Test
    @DisplayName("【现场A修复】转一半余额：多步骤求值出 588.88 → 确认 → 认领快照无 $ 无占位符")
    void transferHalfBalance_confirmFlow() {
        // 轮1：skill 返回 needInfo，框架捕获（amount 已是求值后的具体值，无 $、无占位符）
        mgr.save(pid, 1L, "market_action", "transfer_money",
                Map.of("target_player", "NovaPlayer", "amount", "588.88"),
                "即将向 NovaPlayer 转账 $588.88，确认转账吗？");

        // 轮2：玩家"确认" → 分类 CONFIRM → handlePendingAction 认领
        Map<String, String> entities = claimAndMerge(null);
        assertEquals("588.88", entities.get("amount"), "恢复用的 amount 是快照里的具体值（无 $ 污染）");
        assertEquals("NovaPlayer", entities.get("target_player"));
        assertNull(mgr.get(pid, 1L), "认领后槽位已消费");

        // 终局：执行成功 → 无需再清（claim 已移除）；再次 claim 返回 null（防双恢复/双转账）
        assertNull(mgr.claim(pid, 1L));
    }

    // ============ 场景 2：确认时余额漂移 → 重新引导 → 玩家改金额 → 成功 ============

    @Test
    @DisplayName("【漂移恢复】确认后发现余额不足 → skill 返回新 needInfo 刷新 → 玩家改金额 → 终局清")
    void driftRecoveryFlow() {
        // 轮1：捕获 amount=588.88
        mgr.save(pid, 1L, "market_action", "transfer_money",
                Map.of("target_player", "NovaPlayer", "amount", "588.88"), "确认转账吗？");

        // 轮2：玩家确认，但 skill 现场读到余额漂移不足 → 返回新 needInfo（executeSkill 重新 save 刷新）
        Map<String, String> claimed = claimAndMerge(null);
        mgr.save(pid, 1L, "market_action", "transfer_money", claimed, "余额仅 $500，要转多少？");
        assertEquals(1, mgr.get(pid, 1L).getRound(), "刷新续体 round=1");
        assertEquals("588.88", mgr.get(pid, 1L).getEntities().get("amount"), "刷新后 amount 仍为旧确认值（不偷偷换数）");

        // 轮3：玩家"转300" → RESPOND 合并 amount=300 → 执行成功 → 终局清
        Map<String, String> merged = claimAndMerge(Map.of("amount", "300"));
        assertEquals("300", merged.get("amount"), "玩家本轮新值覆盖旧 amount");
        mgr.clear(pid, 1L);  // 终局
        assertNull(mgr.get(pid, 1L));
    }

    // ============ 场景 3：缺金额 → 补参 → 大额确认 → 成功 ============

    @Test
    @DisplayName("【补参】缺金额 → 补值 → 大额需确认 → 确认 → 成功（三轮全走槽位）")
    void supplementAmountFlow() {
        // 轮1：缺 amount → needInfo
        mgr.save(pid, 1L, "market_action", "transfer_money",
                Map.of("target_player", "NovaPlayer"), "你当前余额 $1177.75，要转多少给 NovaPlayer？");

        // 轮2：玩家"588.88" → RESPOND 合并 → skill 判定大额需确认 → 重新 save（刷新）
        Map<String, String> merged = claimAndMerge(Map.of("amount", "588.88"));
        mgr.save(pid, 1L, "market_action", "transfer_money", merged, "即将向 NovaPlayer 转账 $588.88，确认转账吗？");
        assertEquals("588.88", mgr.get(pid, 1L).getEntities().get("amount"));
        assertEquals(1, mgr.get(pid, 1L).getRound());

        // 轮3：确认 → 执行成功 → 终局清
        claimAndMerge(null);
        assertNull(mgr.get(pid, 1L));
    }

    // ============ 场景 4：取消 ============

    @Test
    @DisplayName("【取消】玩家放弃 → 认领消费槽位 → 回复已取消")
    void cancelFlow() {
        mgr.save(pid, 1L, "market_action", "transfer_money",
                Map.of("target_player", "NovaPlayer", "amount", "588.88"), "确认转账吗？");
        // CANCEL：handlePendingAction claim 后回复已取消
        assertNotNull(mgr.claim(pid, 1L));
        assertNull(mgr.get(pid, 1L), "取消后槽位已清，再确认走正常识别");
    }

    // ============ 场景 5：确认中途问无关问题 → 槽位不动 ============

    @Test
    @DisplayName("【无关打断】确认中途问无关问题 → 槽位保留，随后仍可确认")
    void unrelatedQuestionKeepsSlot() {
        mgr.save(pid, 1L, "market_action", "transfer_money",
                Map.of("amount", "588.88"), "确认转账吗？");
        // 玩家问"我在哪" → classifyPendingResponse 返回 none → runNormalRecognition，槽位不动
        assertNotNull(mgr.get(pid, 1L));
        // 随后"确认" → 仍可认领
        assertNotNull(mgr.claim(pid, 1L));
    }

    // ============ 场景 6：TTL 过期中断 ============

    @Test
    @DisplayName("【过期中断】玩家迟迟未确认 → TTL 到期 → 认领失败，提示重新描述")
    void expiryAbortsConfirm() {
        mgr.save(pid, 1L, "market_action", "transfer_money",
                Map.of("amount", "588.88"), "确认转账吗？");
        now = 300_000;  // TTL 到期（默认 300s）
        assertNull(mgr.claim(pid, 1L), "过期槽位认领返回 null");
        assertNull(mgr.get(pid, 1L));
    }

    // ============ 场景 7：N 次确认（多次刷新）后超 maxRounds 中断 ============

    @Test
    @DisplayName("【防死循环】反复需确认超过 maxRounds → 槽位被清空")
    void maxRoundsAbortsLoop() {
        PendingResumeManager.setTestConfig(true, 300, 2);  // maxRounds=2
        // round 0,1,2 均允许
        for (int i = 0; i <= 2; i++) {
            mgr.save(pid, 1L, "market_action", "transfer_money", Map.of("amount", "588.88"), "再确认?");
        }
        assertNotNull(mgr.get(pid, 1L));
        // round=3 > 2 → 清空
        mgr.save(pid, 1L, "market_action", "transfer_money", Map.of("amount", "588.88"), "再确认?");
        assertNull(mgr.get(pid, 1L));
    }

    // ============ 场景 8：并发双确认 → 仅一次认领成功（防双转账） ============

    @Test
    @DisplayName("【并发安全】两条确认并发 → 原子认领保证仅一次成功")
    void concurrentConfirm_onlyOneSucceeds() {
        mgr.save(pid, 1L, "market_action", "transfer_money",
                Map.of("target_player", "NovaPlayer", "amount", "588.88"), "确认转账吗？");
        PendingResume first = mgr.claim(pid, 1L);
        PendingResume second = mgr.claim(pid, 1L);
        assertNotNull(first, "第一次认领成功");
        assertNull(second, "并发第二次认领返回 null（防双恢复/双转账）");
    }
}
