package com.zm.kilacraftAI.service.conversation;

import java.util.UUID;

/**
 * 会话维度复合键——生命周期互斥、trace 收集、在途取消、token 统计等
 * per-(player, session) 状态组件的统一键。
 *
 * <p>sessionId=0 表示无会话上下文（greeting 等旁路调用），与真实会话键互不干扰。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-23
 */
public record SessionKey(UUID playerId, long sessionId) {

    /**
     * null playerId 的哨兵构造（非玩家调用沿用 RequestLifecycleManager 的 MAX_VALUE 世代语义）。
     */
    public static SessionKey of(UUID playerId, long sessionId) {
        return new SessionKey(playerId, sessionId);
    }
}
