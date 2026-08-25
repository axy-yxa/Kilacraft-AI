package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 意图识别完成事件——TaskPlan 就绪、进入分发前发布。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftRecognitionCompleteEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String userInput;
    private final boolean valid;
    private final String goal;
    private final int stepCount;

    public KilacraftRecognitionCompleteEvent(UUID playerId, long sessionId, String userInput, boolean valid, String goal, int stepCount) {
        super(playerId, sessionId);
        this.userInput = userInput;
        this.valid = valid;
        this.goal = goal;
        this.stepCount = stepCount;
    }

    /**
     * 进入识别的玩家输入。
     */
    public String getUserInput() {
        return userInput;
    }

    /**
     * 是否识别出有效任务（false = 回退普通 AI）。
     */
    public boolean isValid() {
        return valid;
    }

    /**
     * 任务总体目标（无效意图时为 null）。
     */
    public String getGoal() {
        return goal;
    }

    /**
     * 编排步骤数（无效意图时为 0）。
     */
    public int getStepCount() {
        return stepCount;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
