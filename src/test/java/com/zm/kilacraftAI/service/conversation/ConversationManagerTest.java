package com.zm.kilacraftAI.service.conversation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ConversationManager 单元测试（多会话模型）。
 *
 * <p>Tier 1，零 Mock。持久化服务未注入（null）覆盖降级路径：会话解析退化为
 * 0 号内存会话（DB 关闭时单临时会话语义）。DB 交互路径由
 * ConversationPersistenceService 会话查询测试与入口集成覆盖。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class ConversationManagerTest {

    private ConversationManager mgr;
    private UUID pid;

    @BeforeEach
    void setUp() {
        mgr = new ConversationManager();
        pid = UUID.randomUUID();
    }

    // ========== 会话模式 ==========

    @Test
    @DisplayName("setChatMode / isInChatMode 往返")
    void chatModeRoundtrip() {
        assertFalse(mgr.isInChatMode(pid));
        mgr.setChatMode(pid, true);
        assertTrue(mgr.isInChatMode(pid));
    }

    // ========== 会话解析（无持久化降级路径） ==========

    @Test
    @DisplayName("resolveSession 无持久化：降级为 0 号内存会话，重复解析同一 Deque")
    void resolveDegradedStableDeque() throws Exception {
        AtomicReference<ConversationManager.SessionRef> r1 = new AtomicReference<>();
        AtomicReference<ConversationManager.SessionRef> r2 = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(2);
        mgr.resolveSession(pid, null, "第一条消息", ref -> {
            r1.set(ref);
            latch.countDown();
        });
        mgr.resolveSession(pid, null, "第二条消息", ref -> {
            r2.set(ref);
            latch.countDown();
        });
        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertEquals(0L, r1.get().sessionId(), "无持久化降级为 0 号会话");
        assertSame(r1.get().history(), r2.get().history(), "重复解析返回同一内存队列");
    }

    @Test
    @DisplayName("resolveSession 并发单飞：并发解析拿到同一 session（防双建）")
    void resolveSingleFlight() throws Exception {
        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch done = new CountDownLatch(threads);
        ConversationManager.SessionRef[] refs = new ConversationManager.SessionRef[threads];
        for (int i = 0; i < threads; i++) {
            final int idx = i;
            Thread t = new Thread(() -> {
                ready.countDown();
                try {
                    ready.await();
                } catch (InterruptedException ignored) {
                }
                mgr.resolveSession(pid, null, "并发消息" + idx, ref -> {
                    refs[idx] = ref;
                    done.countDown();
                });
            });
            t.start();
        }
        assertTrue(done.await(5, TimeUnit.SECONDS));
        for (int i = 1; i < threads; i++) {
            assertSame(refs[0].history(), refs[i].history(),
                    "并发解析应命中同一内存队列（单飞去重）");
        }
    }

    @Test
    @DisplayName("resolveSession 显式会话：无持久化时回调 null（不存在/不可验证）")
    void resolvePreferredWithoutPersistence() throws Exception {
        AtomicReference<ConversationManager.SessionRef> result = new AtomicReference<>(new ConversationManager.SessionRef(-1, null));
        CountDownLatch latch = new CountDownLatch(1);
        mgr.resolveSession(pid, 42L, "消息", ref -> {
            result.set(ref);
            latch.countDown();
        });
        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(result.get(), "无持久化服务时显式会话解析应回调 null");
    }

    @Test
    @DisplayName("switchSession：无持久化时回调 null")
    void switchWithoutPersistence() throws Exception {
        AtomicReference<ConversationManager.SessionRef> result = new AtomicReference<>(new ConversationManager.SessionRef(-1, null));
        CountDownLatch latch = new CountDownLatch(1);
        mgr.switchSession(pid, 42L, ref -> {
            result.set(ref);
            latch.countDown();
        });
        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertNull(result.get());
    }

    @Test
    @DisplayName("resetToNewSession：活跃指针归零，下一条消息重新解析")
    void resetToNewSession() throws Exception {
        AtomicReference<ConversationManager.SessionRef> ref = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        mgr.resolveSession(pid, null, "hello", r -> {
            ref.set(r);
            latch.countDown();
        });
        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertEquals(0L, mgr.getActiveSessionId(pid));
        // reset 经视图链异步执行，等完成回调后再断言指针状态
        CountDownLatch resetDone = new CountDownLatch(1);
        mgr.resetToNewSession(pid, resetDone::countDown);
        assertTrue(resetDone.await(5, TimeUnit.SECONDS));
        assertEquals(0L, mgr.getActiveSessionId(pid), "降级路径 active 恒 0，reset 幂等");
    }

    @Test
    @DisplayName("视图链：切换声明按到达顺序执行，完成序倒置被消除")
    void viewChainPreservesDeclarationOrder() throws Exception {
        CountDownLatch barrier = new CountDownLatch(1);
        List<Long> order = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(2);
        // 链头阻塞任务模拟慢 IO 加载：若实现退化为并发提交，后续切换会越过它先完成
        mgr.enqueueViewTask(pid, () -> {
            try {
                barrier.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        });
        mgr.switchSession(pid, 42L, r -> {
            order.add(42L);
            done.countDown();
        });
        mgr.switchSession(pid, 43L, r -> {
            order.add(43L);
            done.countDown();
        });
        barrier.countDown();
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals(List.of(42L, 43L), order, "切换回调必须按声明顺序触发");
    }

    @Test
    @DisplayName("视图链：reset 完成回调晚于此前排队的切换声明")
    void resetOnCompleteRunsAfterQueuedSwitches() throws Exception {
        CountDownLatch barrier = new CountDownLatch(1);
        List<String> order = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(2);
        mgr.enqueueViewTask(pid, () -> {
            try {
                barrier.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
        });
        mgr.switchSession(pid, 42L, r -> {
            order.add("switch");
            done.countDown();
        });
        mgr.resetToNewSession(pid, () -> {
            order.add("reset");
            done.countDown();
        });
        barrier.countDown();
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals(List.of("switch", "reset"), order, "reset 回调必须在切换落地后触发");
    }

    // ========== 历史截断（降级会话路径） ==========

    @Test
    @DisplayName("历史截断：超过 maxHistoryRounds*2 截断，最旧被移除")
    void trimOverBoundary() throws Exception {
        mgr.setMaxHistoryRounds(5); // 5 轮 = 10 条
        AtomicReference<ConversationManager.SessionRef> ref = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        mgr.resolveSession(pid, null, "首条", r -> {
            ref.set(r);
            latch.countDown();
        });
        assertTrue(latch.await(5, TimeUnit.SECONDS));
        Deque<ConversationManager.Message> d = ref.get().history();
        d.addLast(newMsg("user", "oldest"));
        for (int i = 1; i <= 11; i++) d.addLast(newMsg("user", "msg" + i));
        // 再次解析触发 trim
        CountDownLatch latch2 = new CountDownLatch(1);
        mgr.resolveSession(pid, null, "再触发", r -> latch2.countDown());
        assertTrue(latch2.await(5, TimeUnit.SECONDS));
        assertEquals(10, d.size());
        assertEquals("msg2", d.peekFirst().getContent(), "最旧的 'oldest' 和 msg1 应被移除");
    }

    @Test
    @DisplayName("setMaxHistoryRounds：钳制到 0-100 范围")
    void maxHistoryRoundsClamped() {
        mgr.setMaxHistoryRounds(0);
        assertEquals(0, mgr.getMaxHistoryRoundsForTest(), "0 保留禁用历史语义");
        mgr.setMaxHistoryRounds(200);
        assertEquals(100, mgr.getMaxHistoryRoundsForTest(), "上限钳制到 100");
    }

    // ========== 插件命令历史 ==========

    @Test
    @DisplayName("clearPluginHistory：仅清除指定玩家，不影响其他")
    void clearPluginHistorySelective() {
        UUID other = UUID.randomUUID();
        String k1 = pid + "_x";
        String k2 = other + "_x";
        mgr.getOrCreatePluginHistory(k1).addLast(newMsg("user", "a"));
        mgr.getOrCreatePluginHistory(k2).addLast(newMsg("user", "b"));
        mgr.clearPluginHistory(pid);
        assertNull(mgr.getPluginHistory(k1));
        assertNotNull(mgr.getPluginHistory(k2));
    }

    // ========== AI 最新回复缓存 ==========

    @Test
    @DisplayName("saveLatestAIResponse + pollLatestAIResponse 往返")
    void latestAIResponseRoundtrip() {
        mgr.saveLatestAIResponse(pid, "buddy", "hello");
        assertEquals("hello", mgr.pollLatestAIResponse(pid, "buddy"));
        assertNull(mgr.pollLatestAIResponse(pid, "buddy"), "poll 后应清除");
    }

    @Test
    @DisplayName("不同人格缓存互不干扰")
    void latestAIResponseIsolation() {
        mgr.saveLatestAIResponse(pid, "buddy", "hello");
        mgr.saveLatestAIResponse(pid, "teacher", "hi");
        assertEquals("hello", mgr.pollLatestAIResponse(pid, "buddy"));
        assertEquals("hi", mgr.pollLatestAIResponse(pid, "teacher"));
    }

    @Test
    @DisplayName("getHistory 未解析时返回 null")
    void getHistoryNull() {
        assertNull(mgr.getHistory(pid));
    }

    // ========== helper ==========

    private static ConversationManager.Message newMsg(String role, String content) {
        return new ConversationManager.Message(role, content);
    }
}
