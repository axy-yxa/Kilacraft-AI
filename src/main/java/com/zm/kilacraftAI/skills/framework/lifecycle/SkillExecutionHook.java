package com.zm.kilacraftAI.skills.framework.lifecycle;

import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.SkillLogEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.StepEvent;

/**
 * 技能执行级生命周期钩子（第三层）—— 多步任务中每个步骤的执行边界。
 *
 * <p>与 {@code TaskExecutor.StepListener} 的区别：StepListener 是内部回调（耦合 TaskExecutor），
 * 本钩子是经 {@link LifecycleHookRegistry} 统一分发的外部扩展点，第三方可注册监听。</p>
 *
 * <p><b>典型消费者</b>：</p>
 * <ul>
 *   <li>{@code ModChannelHandler}（内置）：步骤进度转 STAGE_PUSH 实时段</li>
 *   <li>第三方自定义持久化：步骤级细节写入自己的数据库（skill_log 只存最终结果）</li>
 *   <li>执行审计：失败率统计、耗时分析</li>
 * </ul>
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
