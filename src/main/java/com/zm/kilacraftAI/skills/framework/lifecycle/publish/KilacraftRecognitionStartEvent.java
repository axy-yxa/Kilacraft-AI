package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 意图识别开始事件——两阶段识别（Phase 1）发起前发布。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftRecognitionStartEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String userInput;

    public KilacraftRecognitionStartEvent(UUID playerId, long sessionId, String userInput) {
        super(playerId, sessionId);
        this.userInput = userInput;
    }

    /**
     * 进入识别的玩家输入。
     */
    public String getUserInput() {
        return userInput;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
