package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 生命周期公开事件基类——第三方插件经标准 Bukkit 事件订阅的 AI 请求流消息。
 *
 * <p>公开事件由内部生命周期钩子经 {@code LifecycleEventPublisher} 扁平化映射、异步分发，
 * 事件对象不可变、仅供观察；第三方 handler 不在插件链路内执行，无法影响 AI 请求本身。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public abstract class KilacraftLifecycleEvent extends Event {

    private final UUID playerId;
    private final long sessionId;

    protected KilacraftLifecycleEvent(UUID playerId, long sessionId) {
        this.playerId = playerId;
        this.sessionId = sessionId;
    }

    /**
     * 事件归属的玩家（部分内部触发点可能为 null，如无玩家上下文时）。
     */
    public UUID getPlayerId() {
        return playerId;
    }

    /**
     * 事件归属的会话 ID（0 = 无会话上下文，如问候等旁路调用）。
     */
    public long getSessionId() {
        return sessionId;
    }

    @Override
    public abstract HandlerList getHandlers();
}
