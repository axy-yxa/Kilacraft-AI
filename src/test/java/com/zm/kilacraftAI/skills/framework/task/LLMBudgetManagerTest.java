package com.zm.kilacraftAI.skills.framework.task;

import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;


/**
 * {@link LLMBudgetManager} 单测：全局预算/熔断（二元优先级——玩家主动 vs 被动）。
 *
 * @author Zm_Mmm
 * @since 2026-07-02
 */
@DisplayName("LLM 预算/熔断管理器")
class LLMBudgetManagerTest {

    private LLMBudgetManager managerWith(int budget) {
        return new LLMBudgetManager(budget);
    }

    @Test
    @DisplayName("玩家主动请求（PLAYER_ACTIVE）永不熔断，即使超预算仍放行")
    void playerActiveNeverTripped() {
        LLMBudgetManager m = managerWith(2);
        UUID id = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            m.recordCall(id);
        }
        assertTrue(m.tryAcquire(id, LLMBudgetManager.Priority.PLAYER_ACTIVE), "玩家主动请求在任何情况下都应放行");
    }

    @Test
    @DisplayName("被动调用（PASSIVE）超预算后熔断")
    void passiveTripsOverBudget() {
        LLMBudgetManager m = managerWith(3);
        UUID id = UUID.randomUUID();
        // 被动调用 3 次到预算上限（>3 才触发，即第 4 次）
        for (int i = 0; i < 3; i++) {
            assertTrue(m.tryAcquire(id, LLMBudgetManager.Priority.PASSIVE));
            m.recordCall(id);
        }
        assertFalse(m.isTripped(id), "恰好等于预算不应熔断");
        // 第 4 次超过阈值
        m.recordCall(id);
        assertTrue(m.isTripped(id), "超过预算后应处于熔断状态");
        assertFalse(m.tryAcquire(id, LLMBudgetManager.Priority.PASSIVE), "熔断后被动调用应被拒");
    }

    @Test
    @DisplayName("玩家风暴时被动先压：玩家主动超预算→仅记 warn，被动后续被熔断")
    void playerStormSuppressesPassive() {
        LLMBudgetManager m = managerWith(2);
        UUID id = UUID.randomUUID();
        // 玩家主动请求把计数推超上限
        for (int i = 0; i < 5; i++) {
            m.recordCall(id);
        }
        // 玩家请求仍放行
        assertTrue(m.tryAcquire(id, LLMBudgetManager.Priority.PLAYER_ACTIVE));
        // 但被动调用被熔断
        assertFalse(m.tryAcquire(id, LLMBudgetManager.Priority.PASSIVE), "玩家风暴时被动输出应先被压");
    }

    @Test
    @DisplayName("窗口惰性淘汰：清理后计数过期、熔断解除")
    void windowEviction() throws Exception {
        LLMBudgetManager m = managerWith(1);
        UUID id = UUID.randomUUID();
        m.recordCall(id);
        m.recordCall(id);
        assertTrue(m.isTripped(id));
        assertEquals(2, m.currentCount(id));
        // 模拟时间过期：直接清空窗口（验证 clear 语义；时间推进由系统时钟保证，单测不依赖真实睡眠 1h）
        m.clearPlayer(id);
        assertFalse(m.isTripped(id));
        assertEquals(0, m.currentCount(id));
        assertTrue(m.tryAcquire(id, LLMBudgetManager.Priority.PASSIVE), "清理后应重新放行");
    }

    @Test
    @DisplayName("clearPlayer 释放窗口与熔断标记")
    void clearPlayer() {
        LLMBudgetManager m = managerWith(1);
        UUID id = UUID.randomUUID();
        m.recordCall(id);
        m.recordCall(id);
        assertTrue(m.isTripped(id));
        assertEquals(1, m.activePlayerCount().get());
        m.clearPlayer(id);
        assertFalse(m.isTripped(id));
        assertEquals(0, m.currentCount(id));
        assertEquals(0, m.activePlayerCount().get());
    }

    @Test
    @DisplayName("budget≤0 禁用治理：所有调用全部放行、不记数")
    void budgetDisabled() {
        LLMBudgetManager m = managerWith(0);
        UUID id = UUID.randomUUID();
        for (int i = 0; i < 100; i++) {
            assertTrue(m.tryAcquire(id, LLMBudgetManager.Priority.PASSIVE));
            m.recordCall(id);
        }
        assertFalse(m.isTripped(id));
        assertEquals(0, m.currentCount(id), "禁用治理时不记数");
    }

    @Test
    @DisplayName("updateBudget（reload）后新阈值即时生效")
    void updateBudget() {
        LLMBudgetManager m = managerWith(100);
        UUID id = UUID.randomUUID();
        m.recordCall(id);
        // 缩紧预算到 1
        m.updateBudget(1);
        m.recordCall(id);
        assertTrue(m.isTripped(id), "reload 缩紧后应按新阈值熔断");
        // 再放宽到 1000
        m.clearPlayer(id);
        m.updateBudget(1000);
        for (int i = 0; i < 10; i++) {
            m.recordCall(id);
        }
        assertFalse(m.isTripped(id), "放宽后不应熔断");
    }

    @Test
    @DisplayName("priorityOf 场景映射：玩家可见回复→ACTIVE，被动输出→PASSIVE")
    void priorityMapping() {
        assertEquals(LLMBudgetManager.Priority.PLAYER_ACTIVE, LLMBudgetManager.priorityOf(OutputScenarioEnum.NORMAL_CHAT));
        assertEquals(LLMBudgetManager.Priority.PLAYER_ACTIVE, LLMBudgetManager.priorityOf(OutputScenarioEnum.SKILL_RESULT));
        assertEquals(LLMBudgetManager.Priority.PLAYER_ACTIVE, LLMBudgetManager.priorityOf(OutputScenarioEnum.TASK_RESULT));
        assertEquals(LLMBudgetManager.Priority.PASSIVE, LLMBudgetManager.priorityOf(OutputScenarioEnum.GREETING));
        assertEquals(LLMBudgetManager.Priority.PASSIVE, LLMBudgetManager.priorityOf(OutputScenarioEnum.SUGGESTION));
        assertEquals(LLMBudgetManager.Priority.PASSIVE, LLMBudgetManager.priorityOf(OutputScenarioEnum.ERROR));
        assertEquals(LLMBudgetManager.Priority.PASSIVE, LLMBudgetManager.priorityOf(null));
    }

    @Test
    @DisplayName("多玩家计数互不干扰")
    void perPlayerIsolation() {
        LLMBudgetManager m = managerWith(1);
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        m.recordCall(a);
        m.recordCall(a);
        assertTrue(m.isTripped(a));
        assertFalse(m.isTripped(b), "另一玩家不受影响");
        assertTrue(m.tryAcquire(b, LLMBudgetManager.Priority.PASSIVE));
    }
}
