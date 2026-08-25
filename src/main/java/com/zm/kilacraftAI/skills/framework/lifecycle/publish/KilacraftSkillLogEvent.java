package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 技能审计事件——skill_log 审计写入时发布（与持久化数据同源，只含最终结果元信息）。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftSkillLogEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String skillName;
    private final String action;
    private final String entities;
    private final String source;
    private final int round;

    public KilacraftSkillLogEvent(UUID playerId, long sessionId, String skillName, String action, String entities, String source, int round) {
        super(playerId, sessionId);
        this.skillName = skillName;
        this.action = action;
        this.entities = entities;
        this.source = source;
        this.round = round;
    }

    /**
     * 技能名。
     */
    public String getSkillName() {
        return skillName;
    }

    /**
     * 动作名。
     */
    public String getAction() {
        return action;
    }

    /**
     * 输入参数（JSON 字符串）。
     */
    public String getEntities() {
        return entities;
    }

    /**
     * 触发来源（如 intent / run / watch）。
     */
    public String getSource() {
        return source;
    }

    /**
     * 所属执行轮次。
     */
    public int getRound() {
        return round;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
