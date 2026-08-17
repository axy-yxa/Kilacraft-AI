package com.zm.kilacraftAI.service.lifecycle;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.llm.GenericLLMProvider;
import com.zm.kilacraftAI.skills.framework.lifecycle.CancelCause;
import com.zm.kilacraftAI.skills.framework.lifecycle.LifecycleHookRegistry;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.CancelEvent;

import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 统一请求生命周期管理——所有 AI 调用入口（Mod/聊天/命令）共用的 per-player 串行互斥与取消信号。
 *
 * <p>串行互斥：玩家同一时刻只能有一个在途请求（拒绝不排队），防多链并发写历史乱序。
 * 取消（Mod STOP / 玩家下线）后，该世代请求的所有链上阶段（技能执行/后续 LLM 调用/输出/写历史）
 * 经 {@link #isCancelled} 短路——世代号随每次 tryBegin 递增，新请求开新世代，旧世代产物全部失效。</p>
 *
 * <p>内存态、不持久化。玩家下线经 {@link #onPlayerQuit} 清理状态。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public final class RequestLifecycleManager {

    private static final RequestLifecycleManager INSTANCE = new RequestLifecycleManager();

    private final Map<UUID, PlayerState> states = new ConcurrentHashMap<>();

    private RequestLifecycleManager() {
    }

    public static RequestLifecycleManager getInstance() {
        return INSTANCE;
    }

    /**
     * 尝试开始新请求（串行互斥）。在途则拒绝（不排队）；成功返回本世代号。
     */
    public OptionalLong tryBegin(UUID playerId) {
        // null player（非玩家调用，如 reload 触发的诊断请求）不参与互斥与取消——返回 MAX_VALUE 哨兵世代。
        // isCancelled(null,...) 恒 false（playerId null 短路）、end(null,...) 直接 return，
        // 这些请求无玩家上下文，不会并发写同一玩家历史，无需互斥。
        if (playerId == null) return OptionalLong.of(Long.MAX_VALUE);
        PlayerState s = states.computeIfAbsent(playerId, k -> new PlayerState());
        if (!s.inFlight.compareAndSet(false, true)) {
            PluginLoggerUtil.debug("生命周期", "互斥拒绝：玩家 {} 已有在途请求", playerId);
            return OptionalLong.empty();
        }
        return OptionalLong.of(s.generation.incrementAndGet());
    }

    /**
     * 请求结束（终态清理在途标记）。generation 用于防止旧世代请求误清新世代的在途标记。
     */
    public void end(UUID playerId, long generation) {
        if (playerId == null) return;
        PlayerState s = states.get(playerId);
        if (s != null && generation == s.generation.get()) {
            s.inFlight.set(false);
        }
    }

    /**
     * 取消当前在途请求（默认 STOP 原因）：置位取消世代 + 释放互斥 + 中断在途 LLM HTTP 调用（静默）
     * + 通知生命周期钩子（onCancel）。
     */
    public void cancel(UUID playerId) {
        cancel(playerId, CancelCause.STOP);
    }

    /**
     * 取消当前在途请求：置位取消世代 + 释放互斥 + 中断所有在途 LLM HTTP 调用（静默）
     * + 通知生命周期钩子（onCancel）。消费者按 cause 决定后续动作（如 QUIT 时不发 Mod 协议包）。
     */
    public void cancel(UUID playerId, CancelCause cause) {
        if (playerId == null) return;
        long gen = -1;
        PlayerState s = states.get(playerId);
        if (s != null) {
            gen = s.generation.get();
            s.cancelledGen.set(gen);
            s.inFlight.set(false);
        }
        PluginLoggerUtil.debug("生命周期", "取消在途请求：原因 {}，世代 {}", cause.name(), gen);
        // 中断在途 LLM HTTP 调用（静默：取消后不向玩家报错）。plugin 为 null（未装配）时跳过。
        var plugin = KilacraftAI.getInstance();
        if (plugin != null && plugin.getLlmManager() != null) {
            var provider = plugin.getLlmManager().getCurrentProvider();
            if (provider instanceof GenericLLMProvider generic) {
                generic.cancelInFlightSilent(playerId);
            } else if (provider != null) {
                provider.cancelInFlight(playerId);
            }
        }
        // 通知生命周期钩子（onCancel）——消费者按 cause 过滤
        LifecycleHookRegistry.getInstance().fireCancel(new CancelEvent(playerId, cause, gen));
    }

    /**
     * 某世代的请求是否已失效（被取消，或已被新世代取代）。
     * 链上所有阶段（技能执行/LLM 调用/输出/写历史）在此检查短路。
     */
    public boolean isCancelled(UUID playerId, long generation) {
        if (playerId == null) return false;
        PlayerState s = states.get(playerId);
        if (s == null) return false;
        return generation != s.generation.get() || (s.cancelledGen.get() >= 0 && generation <= s.cancelledGen.get());
    }

    /**
     * 玩家下线：取消在途（QUIT 原因）+ 清理状态。
     */
    public void onPlayerQuit(UUID playerId) {
        cancel(playerId, CancelCause.QUIT);
        states.remove(playerId);
    }

    /**
     * 清理全部状态（onDisable）。
     */
    public void clearAll() {
        states.values().forEach(s -> s.inFlight.set(false));
        states.clear();
    }

    /**
     * per-player 生命周期状态。
     */
    private static final class PlayerState {
        /**
         * 单调递增世代号（每次 tryBegin 递增，新请求 = 新世代）
         */
        final AtomicLong generation = new AtomicLong(0);
        /**
         * 已取消的世代（-1=从未取消）
         */
        final AtomicLong cancelledGen = new AtomicLong(-1);
        /**
         * 在途标记（串行互斥）
         */
        final AtomicBoolean inFlight = new AtomicBoolean(false);
    }
}
