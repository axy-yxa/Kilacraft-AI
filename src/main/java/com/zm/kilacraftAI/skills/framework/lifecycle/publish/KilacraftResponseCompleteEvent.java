package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 最终回复完成事件——回复生成完毕、写入对话历史前发布。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftResponseCompleteEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String scenario;
    private final String response;
    private final String reasoning;

    public KilacraftResponseCompleteEvent(UUID playerId, long sessionId, String scenario, String response, String reasoning) {
        super(playerId, sessionId);
        this.scenario = scenario;
        this.response = response;
        this.reasoning = reasoning;
    }

    /**
     * 输出场景（OutputScenarioEnum 枚举名）。
     */
    public String getScenario() {
        return scenario;
    }

    /**
     * 最终回复内容。
     */
    public String getResponse() {
        return response;
    }

    /**
     * 回复阶段的完整思考链（未开启思考时为 null）。
     */
    public String getReasoning() {
        return reasoning;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
