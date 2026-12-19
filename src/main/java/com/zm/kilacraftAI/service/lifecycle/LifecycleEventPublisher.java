package com.zm.kilacraftAI.service.lifecycle;

import com.zm.kilacraftAI.skills.framework.lifecycle.LlmCallHook;
import com.zm.kilacraftAI.skills.framework.lifecycle.RequestLifecycleHook;
import com.zm.kilacraftAI.skills.framework.lifecycle.SkillExecutionHook;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.LlmCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ReasoningEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.*;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.SkillLogEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.StepEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.*;
import com.zm.kilacraftAI.skills.framework.task.TaskPlan;

/**
 * 生命周期事件发布器——内部三层钩子到公开 Bukkit 事件的唯一桥接。
 *
 * <p>订阅三层的内部钩子，把内部事件扁平化映射为公开 DTO 事件（内部重对象如
 * TaskPlan / ExecutionVerdict / SkillResult 不进公开契约），投递到 {@link LifecycleEventDispatcher}
 * 异步分发。回调内零阻塞、零副作用——只做映射与入队，第三方代码不进入 AI 链路。
 * 模型原生工具活动的 {@code onToolCall} 不转公开事件。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class LifecycleEventPublisher implements RequestLifecycleHook, LlmCallHook, SkillExecutionHook {

    private final LifecycleEventDispatcher dispatcher;

    public LifecycleEventPublisher(LifecycleEventDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    private void publish(KilacraftLifecycleEvent event) {
        dispatcher.enqueue(event);
    }

    private static String goalOf(TaskPlan plan) {
        return plan == null ? null : plan.getGoal();
    }

    private static int stepCountOf(TaskPlan plan) {
        return plan == null || plan.getSteps() == null ? 0 : plan.getSteps().size();
    }

    @Override
    public void onRequestBegin(RequestEvent event) {
        publish(new KilacraftRequestBeginEvent(event.playerId(), event.sessionId(), event.message(), event.source() == null ? null : event.source().name(), event.generation(), event.elapsedMs()));
    }

    @Override
    public void onRecognitionStart(RecognitionEvent event) {
        publish(new KilacraftRecognitionStartEvent(event.playerId(), event.sessionId(), event.userInput()));
    }

    @Override
    public void onRecognitionComplete(RecognitionEvent event) {
        publish(new KilacraftRecognitionCompleteEvent(event.playerId(), event.sessionId(), event.userInput(), event.isValid(), goalOf(event.taskPlan()), stepCountOf(event.taskPlan())));
    }

    @Override
    public void onExecutionStart(ExecutionEvent event) {
        publish(new KilacraftExecutionStartEvent(event.playerId(), event.sessionId(), goalOf(event.plan()), stepCountOf(event.plan()), event.maxRounds()));
    }

    @Override
    public void onVerdictStart(VerdictEvent event) {
        publish(new KilacraftVerdictStartEvent(event.playerId(), event.sessionId(), event.round(), event.maxRounds()));
    }

    @Override
    public void onVerdictComplete(VerdictEvent event) {
        publish(new KilacraftVerdictCompleteEvent(event.playerId(), event.sessionId(), event.round(), event.maxRounds(), event.verdict() == null ? null : event.verdict().mode().name(), event.verdict() == null ? null : event.verdict().reasoning()));
    }

    @Override
    public void onReplan(ReplanEvent event) {
        publish(new KilacraftReplanEvent(event.playerId(), event.sessionId(), event.round(), event.attemptRecord()));
    }

    @Override
    public void onResponseStart(ResponseEvent event) {
        publish(new KilacraftResponseStartEvent(event.playerId(), event.sessionId(), event.scenario() == null ? null : event.scenario().name()));
    }

    @Override
    public void onResponseComplete(ResponseEvent event) {
        publish(new KilacraftResponseCompleteEvent(event.playerId(), event.sessionId(), event.scenario() == null ? null : event.scenario().name(), event.response(), event.reasoning()));
    }

    @Override
    public void onRequestEnd(RequestEvent event) {
        publish(new KilacraftRequestEndEvent(event.playerId(), event.sessionId(), event.message(), event.source() == null ? null : event.source().name(), event.generation(), event.elapsedMs()));
    }

    @Override
    public void onCancel(CancelEvent event) {
        publish(new KilacraftCancelEvent(event.playerId(), event.sessionId(), event.cause(), event.generation()));
    }

    @Override
    public void onLlmCallStart(LlmCallEvent event) {
        publish(new KilacraftLlmCallStartEvent(event.playerId(), event.sessionId(), event.cacheCallType() == null ? null : event.cacheCallType().name(), event.enableJson(), event.enableReasoning()));
    }

    @Override
    public void onReasoningChunk(ReasoningEvent event) {
        publish(new KilacraftReasoningChunkEvent(event.playerId(), event.sessionId(), event.cacheCallType() == null ? null : event.cacheCallType().name(), event.delta(), event.accumulated()));
    }

    @Override
    public void onLlmCallComplete(LlmCallEvent event) {
        publish(new KilacraftLlmCallCompleteEvent(event.playerId(), event.sessionId(), event.cacheCallType() == null ? null : event.cacheCallType().name(), event.enableJson(), event.enableReasoning(), event.response(), event.reasoning(), event.totalTokens()));
    }

    @Override
    public void onStepStart(StepEvent event) {
        publish(new KilacraftStepStartEvent(event.playerId(), event.sessionId(), event.stepId(), event.skillName(), event.action(), event.round()));
    }

    @Override
    public void onStepComplete(StepEvent event) {
        publish(new KilacraftStepCompleteEvent(event.playerId(), event.sessionId(), event.stepId(), event.skillName(), event.action(), event.status(), event.message(), event.evidence(), event.round(), event.elapsedMs()));
    }

    @Override
    public void onSkillLog(SkillLogEvent event) {
        publish(new KilacraftSkillLogEvent(event.playerId(), event.sessionId(), event.skillName(), event.action(), event.entities(), event.source(), event.round()));
    }
}
