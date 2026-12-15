package com.zm.kilacraftAI.service.lifecycle;

import com.zm.kilacraftAI.skills.framework.lifecycle.CancelCause;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.OptionalLong;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link RequestLifecycleManager} 单元测试——串行互斥 + 世代号取消语义。
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
class RequestLifecycleManagerTest {

    private final RequestLifecycleManager lifecycle = RequestLifecycleManager.getInstance();
    private final UUID player = UUID.randomUUID();

    @AfterEach
    void tearDown() {
        lifecycle.clearAll();
    }

    @Test
    void tryBegin_grants_generation_and_mutex() {
        OptionalLong gen = lifecycle.tryBegin(player, 1L);
        assertTrue(gen.isPresent());
        assertTrue(gen.getAsLong() > 0);
        assertFalse(lifecycle.isCancelled(player, 1L, gen.getAsLong()));
    }

    @Test
    void tryBegin_rejects_second_inflight_request() {
        OptionalLong gen1 = lifecycle.tryBegin(player, 1L);
        assertTrue(gen1.isPresent());
        assertTrue(lifecycle.tryBegin(player, 1L).isEmpty(), "在途时第二个请求应被拒绝（不排队）");
    }

    @Test
    void end_releases_mutex_allows_new_request() {
        long gen1 = lifecycle.tryBegin(player, 1L).getAsLong();
        lifecycle.end(player, 1L, gen1);
        assertTrue(lifecycle.tryBegin(player, 1L).isPresent(), "end 后应允许新请求");
    }

    @Test
    void end_from_old_generation_does_not_release_new_mutex() {
        long gen1 = lifecycle.tryBegin(player, 1L).getAsLong();
        lifecycle.end(player, 1L, gen1);
        long gen2 = lifecycle.tryBegin(player, 1L).getAsLong();
        // 旧世代 end 不应误清新世代在途标记
        lifecycle.end(player, 1L, gen1);
        assertTrue(lifecycle.tryBegin(player, 1L).isEmpty(), "旧世代 end 不应释放新世代互斥");
    }

    @Test
    void cancel_invalidates_current_generation() {
        long gen = lifecycle.tryBegin(player, 1L).getAsLong();
        lifecycle.cancel(player, 1L, CancelCause.STOP);
        assertTrue(lifecycle.isCancelled(player, 1L, gen), "cancel 后当前世代应失效");
    }

    @Test
    void new_generation_after_cancel_is_not_cancelled() {
        long gen1 = lifecycle.tryBegin(player, 1L).getAsLong();
        lifecycle.cancel(player, 1L, CancelCause.STOP);
        // 新请求开新世代——取消只废旧世代
        long gen2 = lifecycle.tryBegin(player, 1L).getAsLong();
        assertTrue(gen2 > gen1);
        assertFalse(lifecycle.isCancelled(player, 1L, gen2), "新世代不应被旧取消影响");
    }

    @Test
    void isCancelled_for_old_generation_after_new_begin() {
        long gen1 = lifecycle.tryBegin(player, 1L).getAsLong();
        lifecycle.end(player, 1L, gen1);
        long gen2 = lifecycle.tryBegin(player, 1L).getAsLong();
        // 旧世代的链上阶段（gen1）应被判定失效（已被新世代取代）
        assertTrue(lifecycle.isCancelled(player, 1L, gen1));
        assertFalse(lifecycle.isCancelled(player, 1L, gen2));
    }

    @Test
    void onPlayerQuit_cancels_and_clears_state() {
        long gen = lifecycle.tryBegin(player, 1L).getAsLong();
        lifecycle.onPlayerQuit(player);
        // 单测无调度器环境：走即时清理分支，isCancelled 对已清理玩家返回 false（无在途请求语义）
        assertFalse(lifecycle.isCancelled(player, 1L, gen));
        // 清理后 tryBegin 应正常（状态重建）
        assertTrue(lifecycle.tryBegin(player, 1L).isPresent());
    }

    @Test
    void cancellation_persists_until_state_removed() {
        // 生产语义两步契约：取消置位（quit/STOP）后短路持续生效，状态延迟清理（5 分钟）
        // 才回到「无状态=未取消」。在途链路的检查点在窗口内全部短路，剩余 LLM 调用不再发起。
        long gen = lifecycle.tryBegin(player, 2L).getAsLong();
        lifecycle.cancel(player, 2L, CancelCause.QUIT);
        assertTrue(lifecycle.isCancelled(player, 2L, gen), "取消置位后短路生效");
        lifecycle.removePlayerStates(player); // 模拟延迟清理到期
        assertFalse(lifecycle.isCancelled(player, 2L, gen), "清理后回到无状态语义");
    }

    @Test
    void duplicate_cancel_same_generation_fires_hook_once_but_cross_generation_fires() {
        // quit 清理存在多条监听路径（ChatListener + ModListener.cleanupPlayer），
        // 同一次退出会重复调 cancel——同世代重复取消须去重（onCancel 只通知一次），
        // 跨世代取消（STOP 旧世代 → 新请求 → 再 QUIT）不视为重复。
        long gen1 = lifecycle.tryBegin(player, 3L).getAsLong();
        int[] fired = {0};
        com.zm.kilacraftAI.skills.framework.lifecycle.RequestLifecycleHook hook =
                new com.zm.kilacraftAI.skills.framework.lifecycle.RequestLifecycleHook() {
                    @Override
                    public void onCancel(com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.CancelEvent event) {
                        if (event.playerId().equals(player)) fired[0]++;
                    }
                };
        var registry = com.zm.kilacraftAI.skills.framework.lifecycle.LifecycleHookRegistry.getInstance();
        registry.registerRequestHook(hook);
        try {
            lifecycle.cancel(player, 3L, CancelCause.QUIT);
            lifecycle.cancel(player, 3L, CancelCause.QUIT); // 重复路径
            assertEquals(1, fired[0], "同世代重复取消只通知一次");
            assertTrue(lifecycle.isCancelled(player, 3L, gen1), "去重不影响取消置位");

            lifecycle.end(player, 3L, gen1);
            lifecycle.tryBegin(player, 3L); // 新世代
            lifecycle.cancel(player, 3L, CancelCause.QUIT);
            assertEquals(2, fired[0], "跨世代取消正常通知");
        } finally {
            registry.unregisterRequestHook(hook);
        }
    }

    @Test
    void null_player_always_grants() {
        assertTrue(lifecycle.tryBegin(null, 0L).isPresent());
        assertFalse(lifecycle.isCancelled(null, 0L, 1L));
    }

    @Test
    void generation_starts_from_one_and_increments() {
        long gen1 = lifecycle.tryBegin(player, 1L).getAsLong();
        lifecycle.end(player, 1L, gen1);
        long gen2 = lifecycle.tryBegin(player, 1L).getAsLong();
        assertEquals(gen1 + 1, gen2);
    }

    @Test
    void cancelAll_cancels_every_player_and_session_and_releases_mutex() {
        UUID other = UUID.randomUUID();
        long genA = lifecycle.tryBegin(player, 1L).getAsLong();
        long genB = lifecycle.tryBegin(other, 2L).getAsLong();
        lifecycle.cancelAll(CancelCause.PLUGIN_DISABLE);
        assertTrue(lifecycle.isCancelled(player, 1L, genA), "全部玩家全部会话的在途请求被取消");
        assertTrue(lifecycle.isCancelled(other, 2L, genB));
        assertTrue(lifecycle.tryBegin(player, 1L).isPresent(), "互斥随取消释放");
        assertTrue(lifecycle.tryBegin(other, 2L).isPresent());
    }
}
