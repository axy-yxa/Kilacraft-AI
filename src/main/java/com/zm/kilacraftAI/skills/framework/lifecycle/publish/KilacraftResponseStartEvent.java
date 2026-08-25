package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 最终回复开始事件——回复生成 LLM 调用（二次分析 / 普通对话）前发布。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftResponseStartEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String scenario;

    public KilacraftResponseStartEvent(UUID playerId, long sessionId, String scenario) {
        super(playerId, sessionId);
        this.scenario = scenario;
    }

    /**
     * 输出场景（OutputScenarioEnum 枚举名，如 NORMAL_CHAT）。
     */
    public String getScenario() {
        return scenario;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
