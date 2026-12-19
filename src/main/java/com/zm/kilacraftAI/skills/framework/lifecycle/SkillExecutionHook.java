package com.zm.kilacraftAI.skills.framework.lifecycle;

import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.SkillLogEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.StepEvent;

/**
 * 技能执行级生命周期钩子（第三层）—— 多步任务中每个步骤的执行边界。
 *
 * <p>与 {@code TaskExecutor.StepListener} 的区别：StepListener 只在执行器内按次传入；本钩子经
 * {@link LifecycleHookRegistry} 分发给插件内部的消费者——{@code ModLifecycleListener}（步骤进度转
 * STAGE_PUSH 实时段）、{@code RequestTraceCollector}（写进执行轨迹）、{@code LifecycleEventPublisher}
 * （转成公开 Bukkit 事件，第三方的接入面）。钩子接口不进 SPI jar。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public interface SkillExecutionHook {

    /**
     * 步骤开始（notifyStepStart）。status 在 start 时为 null。
     */
    default void onStepStart(StepEvent event) {
    }

    /**
     * 步骤完成（notifyStepComplete）。含 status / message / elapsedMs。
     */
    default void onStepComplete(StepEvent event) {
    }

    /**
     * skill_log 审计写入（submitSkillLog）。与持久化数据同源。
     */
    default void onSkillLog(SkillLogEvent event) {
    }
}
