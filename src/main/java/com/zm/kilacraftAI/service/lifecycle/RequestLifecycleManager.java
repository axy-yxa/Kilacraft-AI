package com.zm.kilacraftAI.service.lifecycle;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.llm.GenericLLMProvider;
import com.zm.kilacraftAI.service.conversation.SessionKey;
import com.zm.kilacraftAI.skills.framework.lifecycle.CancelCause;
import com.zm.kilacraftAI.skills.framework.lifecycle.LifecycleHookRegistry;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.CancelEvent;
import org.bukkit.Bukkit;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 统一请求生命周期管理——所有 AI 调用入口（Mod/聊天/命令）共用的 per-(player, session)
 * 串行互斥与取消信号。
 *
 * <p>串行互斥（会话粒度）：同一会话同一时刻只能有一个在途请求（拒绝不排队），
 * 跨会话自由并发——请求写路径绑定 ctx 携带的会话，与「当前查看哪个会话」解耦，
 * 故会话间无需互斥。取消（Mod STOP 定向会话 / 玩家下线全部）后，该世代请求的所有
 * 链上阶段（技能执行/后续 LLM 调用/输出/写历史）经 {@link #isCancelled} 短路——
 * 世代号随每次 tryBegin 递增，新请求开新世代，旧世代产物全部失效。</p>
 *
 * <p>内存态、不持久化。玩家下线经 {@link #onPlayerQuit} 清理该玩家全部会话状态。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public final class RequestLifecycleManager {

    private static final RequestLifecycleManager INSTANCE = new RequestLifecycleManager();

    /**
     * 下线状态保留时长（tick）：5 分钟，覆盖玩家链路最长 240s + 关停余量。
     */
    private static final long QUIT_STATE_RETENTION_TICKS = 20L * 300;

    private final Map<SessionKey, PlayerState> states = new ConcurrentHashMap<>();

    private RequestLifecycleManager() {
    }

    public static RequestLifecycleManager getInstance() {
        return INSTANCE;
    }

    /**
     * 尝试开始新请求（会话级串行互斥）。该会话在途则拒绝（不排队）；成功返回本世代号。
     */
    public OptionalLong tryBegin(UUID playerId, long sessionId) {
        // null player（非玩家调用，如 reload 触发的诊断请求）不参与互斥与取消——返回 MAX_VALUE 哨兵世代。
        // isCancelled(null,...) 恒 false（playerId null 短路）、end(null,...) 直接 return，
        // 这些请求无玩家上下文，不会并发写同一玩家历史，无需互斥。
        if (playerId == null) return OptionalLong.of(Long.MAX_VALUE);
        PlayerState s = states.computeIfAbsent(new SessionKey(playerId, sessionId), k -> new PlayerState());
        if (!s.inFlight.compareAndSet(false, true)) {
            PluginLoggerUtil.debug("生命周期", "互斥拒绝：玩家 {} 会话 {} 已有在途请求", playerId, sessionId);
            return OptionalLong.empty();
        }
        return OptionalLong.of(s.generation.incrementAndGet());
    }

    /**
     * 请求结束（终态清理在途标记）。generation 用于防止旧世代请求误清新世代的在途标记。
     */
    public void end(UUID playerId, long sessionId, long generation) {
        if (playerId == null) return;
        PlayerState s = states.get(new SessionKey(playerId, sessionId));
        if (s != null && generation == s.generation.get()) {
            s.inFlight.set(false);
        }
    }

    /**
     * 指定会话当前是否有在途请求。
     */
    public boolean isInFlight(UUID playerId, long sessionId) {
        if (playerId == null) return false;
        PlayerState s = states.get(new SessionKey(playerId, sessionId));
        return s != null && s.inFlight.get();
    }

    /**
     * 取消指定会话的在途请求（Mod STOP 定向）：置位取消世代 + 释放互斥 +
     * 中断该会话在途 LLM HTTP 调用（静默）+ 通知生命周期钩子（onCancel）。
     * <p>
     * 同世代重复取消被去重（quit 清理存在多条监听路径，双触发下通知只发一次）；
     * 跨世代取消（STOP 旧世代后新请求再被 QUIT）不视为重复，正常生效。
     */
    public void cancel(UUID playerId, long sessionId, CancelCause cause) {
        if (playerId == null) return;
        long gen = -1;
        boolean duplicate = false;
        PlayerState s = states.get(new SessionKey(playerId, sessionId));
        if (s != null) {
            gen = s.generation.get();
            duplicate = s.cancelledGen.getAndSet(gen) == gen;
            s.inFlight.set(false);
        }
        if (duplicate) {
            return;
        }
        PluginLoggerUtil.debug("生命周期", "取消在途请求：会话 {}，原因 {}，世代 {}", sessionId, cause.name(), gen);
        // 中断该会话在途 LLM HTTP 调用（静默：取消后不向玩家报错）。plugin 为 null（未装配）时跳过。
        var plugin = KilacraftAI.getInstance();
        if (plugin != null && plugin.getLlmManager() != null) {
            var provider = plugin.getLlmManager().getCurrentProvider();
            if (provider instanceof GenericLLMProvider generic) {
                generic.cancelInFlightSilent(playerId, sessionId);
            } else if (provider != null) {
                provider.cancelInFlight(playerId);
            }
        }
        // 通知生命周期钩子（onCancel）——消费者按 cause 过滤
        LifecycleHookRegistry.getInstance().fireCancel(new CancelEvent(playerId, sessionId, cause, gen));
    }

    /**
     * 取消该玩家全部会话的在途请求（玩家下线 / 插件关闭）：逐会话置位取消 + 释放互斥 +
     * 中断该玩家全部在途 LLM HTTP 调用（玩家级）+ 逐会话通知生命周期钩子。
     */
    public void cancelAllForPlayer(UUID playerId, CancelCause cause) {
        if (playerId == null) return;
        for (Map.Entry<SessionKey, PlayerState> e : states.entrySet()) {
            if (e.getKey().playerId().equals(playerId)) {
                cancel(playerId, e.getKey().sessionId(), cause);
            }
        }
        // 玩家级兜底中断（覆盖会话 0 的旁路调用等未被 states 覆盖的注册）
        var plugin = KilacraftAI.getInstance();
        if (plugin != null && plugin.getLlmManager() != null) {
            var provider = plugin.getLlmManager().getCurrentProvider();
            if (provider != null) {
                provider.cancelInFlight(playerId);
            }
        }
    }

    /**
     * 取消全部玩家的在途请求（插件关闭）：逐玩家走 {@link #cancelAllForPlayer}——
     * 在途链路在检查点短路，不再与关闭流程（刷盘/IO 池关闭/连接池关闭）竞态提交迟到写入。
     */
    public void cancelAll(CancelCause cause) {
        Set<UUID> playerIds = new HashSet<>();
        for (SessionKey key : states.keySet()) {
            playerIds.add(key.playerId());
        }
        for (UUID playerId : playerIds) {
            cancelAllForPlayer(playerId, cause);
        }
    }

    /**
     * 某世代请求是否已失效（被取消，或已被同会话新世代取代）。
     * 链上所有阶段（技能执行/LLM 调用/输出/写历史）在此检查短路。
     */
    public boolean isCancelled(UUID playerId, long sessionId, long generation) {
        if (playerId == null) return false;
        PlayerState s = states.get(new SessionKey(playerId, sessionId));
        if (s == null) return false;
        return generation != s.generation.get() || (s.cancelledGen.get() >= 0 && generation <= s.cancelledGen.get());
    }

    /**
     * 玩家下线：取消全部会话在途（QUIT 原因）+ 延迟清理该玩家全部状态。
     * <p>
     * 清理必须延迟：isCancelled 对「状态不存在」返回 false（视为未取消）——立即移除会让
     * 下线时在途链路的后续检查点全部失效，剩余 LLM 调用（裁决/重规划等链中环节无
     * isOnline 门控）在玩家离线后继续执行。保留状态（cancelledGen 已置位）使短路持续
     * 生效，延迟须覆盖单请求最长链路时长（240s 级）。onDisable 由 {@link #clearAll} 兜底。
     */
    public void onPlayerQuit(UUID playerId) {
        cancelAllForPlayer(playerId, CancelCause.QUIT);
        KilacraftAI plugin = KilacraftAI.getInstance();
        if (plugin != null && Bukkit.getServer() != null) {
            FoliaCompat.runTaskLater(plugin, () -> removePlayerStates(playerId), QUIT_STATE_RETENTION_TICKS);
        } else {
            // 无服务端环境（单测）：直接清理，保持旧行为可测
            removePlayerStates(playerId);
        }
    }

    /**
     * 移除该玩家全部生命周期状态（延迟清理到期执行；测试直接调用模拟到期）。
     */
    void removePlayerStates(UUID playerId) {
        states.keySet().removeIf(k -> k.playerId().equals(playerId));
    }

    /**
     * 清理全部状态（onDisable）。
     */
    public void clearAll() {
        states.values().forEach(s -> s.inFlight.set(false));
        states.clear();
    }

    /**
     * per-(player, session) 生命周期状态。
     */
    private static final class PlayerState {
        /**
         * 单调递增世代号（每次 tryBegin 递增，新请求 = 新世代；按会话独立计数）
         */
        final AtomicLong generation = new AtomicLong(0);
        /**
         * 已取消的世代（-1=从未取消）
         */
        final AtomicLong cancelledGen = new AtomicLong(-1);
        /**
         * 在途标记（会话级串行互斥）
         */
        final AtomicBoolean inFlight = new AtomicBoolean(false);
    }
}
