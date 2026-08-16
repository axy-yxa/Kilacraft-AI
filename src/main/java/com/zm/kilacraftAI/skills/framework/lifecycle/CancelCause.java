package com.zm.kilacraftAI.skills.framework.lifecycle;

/**
 * 请求取消原因。
 *
 * <p>用于 {@link com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.CancelEvent}，消费者据此决定是否需要通知客户端
 * （如 QUIT 时玩家已离线，无需发送协议包）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public enum CancelCause {
    /**
     * 玩家主动停止（Mod 端 STOP 按钮）
     */
    STOP,
    /**
     * 玩家下线
     */
    QUIT,
    /**
     * 插件关闭（预留——onDisable 走 clearAll 直接清状态，不触发 onCancel；
     * 若未来需要关闭时通知客户端，在此处接入）
     */
    PLUGIN_DISABLE
}
