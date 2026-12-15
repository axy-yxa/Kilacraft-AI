package com.zm.kilacraftAI.service.lifecycle;

import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.enums.ConversationSourceEnum;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import com.zm.kilacraftAI.skills.framework.SkillStatus;
import com.zm.kilacraftAI.skills.framework.lifecycle.CancelCause;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.LlmCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ReasoningEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.CancelEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.ExecutionEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.RecognitionEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.ReplanEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.RequestEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.ResponseEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.VerdictEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.SkillLogEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.StepEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftCancelEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftExecutionStartEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftLifecycleEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftLlmCallCompleteEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftLlmCallStartEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftReasoningChunkEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftRecognitionCompleteEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftRecognitionStartEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftReplanEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftRequestBeginEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftRequestEndEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftResponseCompleteEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftResponseStartEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftSkillLogEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftStepCompleteEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftStepStartEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftVerdictCompleteEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftVerdictStartEvent;
import com.zm.kilacraftAI.skills.framework.task.ExecutionVerdict;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 生命周期事件发布器测试：17 个内部钩子 → 公开事件类型与扁平化字段映射。
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
class LifecycleEventPublisherTest {

    private static final UUID PID = UUID.randomUUID();

    @Test
    void allHooksMapToPublicEvents() throws InterruptedException {
        CopyOnWriteArrayList<KilacraftLifecycleEvent> received = new CopyOnWriteArrayList<>();
        CountDownLatch latch = new CountDownLatch(17);
        LifecycleEventDispatcher dispatcher = new LifecycleEventDispatcher(event -> {
            received.add(event);
            latch.countDown();
        });
        LifecycleEventPublisher publisher = new LifecycleEventPublisher(dispatcher);

        publisher.onRequestBegin(new RequestEvent(PID, 0L, "原始消息", ConversationSourceEnum.COMMAND, 1L, 0));
        publisher.onRecognitionStart(new RecognitionEvent(PID, 0L, "输入", null, false));
        publisher.onRecognitionComplete(new RecognitionEvent(PID, 0L, "输入", null, false));
        publisher.onExecutionStart(new ExecutionEvent(PID, 0L, null, 3));
        publisher.onVerdictStart(new VerdictEvent(PID, 0L, 1, 3, null, null));
        publisher.onVerdictComplete(new VerdictEvent(PID, 0L, 1, 3, null,
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.DONE, "已满足", List.of(), List.of())));
        publisher.onReplan(new ReplanEvent(PID, 0L, "前轮尝试", null, 2));
        publisher.onResponseStart(new ResponseEvent(PID, 0L, OutputScenarioEnum.NORMAL_CHAT, null, null));
        publisher.onResponseComplete(new ResponseEvent(PID, 0L, OutputScenarioEnum.NORMAL_CHAT, "最终回复", "思考链"));
        publisher.onRequestEnd(new RequestEvent(PID, 0L, "原始消息", ConversationSourceEnum.COMMAND, 1L, 500));
        publisher.onCancel(new CancelEvent(PID, 0L, CancelCause.STOP, 1L));
        publisher.onLlmCallStart(new LlmCallEvent(PID, 0L, CacheCallTypeEnum.NORMAL_CHAT, false, true, null, null, 0));
        publisher.onReasoningChunk(new ReasoningEvent(PID, 0L, CacheCallTypeEnum.VERDICT, "增量", "累计"));
        publisher.onLlmCallComplete(new LlmCallEvent(PID, 0L, CacheCallTypeEnum.NORMAL_CHAT, false, true, "响应", "思考", 123));
        publisher.onStepStart(new StepEvent(PID, 0L, "step_0", "player_info", "query", null, null, null, 0, 0));
        publisher.onStepComplete(new StepEvent(PID, 0L, "step_0", "player_info", "query", SkillStatus.SUCCESS, "结果", null, 0, 120));
        publisher.onSkillLog(new SkillLogEvent(PID, 0L, "player_info", "query", "{}", SkillResult.success("ok"), "intent", 0));

        assertTrue(latch.await(5, TimeUnit.SECONDS), "17 个公开事件应在 5 秒内分发完成");
        assertEquals(17, received.size());

        KilacraftRequestBeginEvent begin = (KilacraftRequestBeginEvent) received.get(0);
        assertEquals("原始消息", begin.getMessage());
        assertEquals("COMMAND", begin.getSource());
        assertEquals(1L, begin.getGeneration());

        KilacraftRecognitionStartEvent recStart = (KilacraftRecognitionStartEvent) received.get(1);
        assertEquals("输入", recStart.getUserInput());

        KilacraftRecognitionCompleteEvent recComplete = (KilacraftRecognitionCompleteEvent) received.get(2);
        assertFalse(recComplete.isValid(), "无效意图应映射 valid=false");
        assertNull(recComplete.getGoal(), "null TaskPlan 应映射 goal=null");
        assertEquals(0, recComplete.getStepCount());

        KilacraftExecutionStartEvent exec = (KilacraftExecutionStartEvent) received.get(3);
        assertEquals(3, exec.getMaxRounds());
        assertEquals(0, exec.getStepCount());

        KilacraftVerdictStartEvent verdictStart = (KilacraftVerdictStartEvent) received.get(4);
        assertEquals(1, verdictStart.getRound());
        assertEquals(3, verdictStart.getMaxRounds());

        KilacraftVerdictCompleteEvent verdict = (KilacraftVerdictCompleteEvent) received.get(5);
        assertEquals("DONE", verdict.getMode());
        assertEquals("已满足", verdict.getReasoning());

        KilacraftReplanEvent replan = (KilacraftReplanEvent) received.get(6);
        assertEquals("前轮尝试", replan.getAttemptRecord());
        assertEquals(2, replan.getRound());

        KilacraftResponseStartEvent respStart = (KilacraftResponseStartEvent) received.get(7);
        assertEquals("NORMAL_CHAT", respStart.getScenario());

        KilacraftResponseCompleteEvent resp = (KilacraftResponseCompleteEvent) received.get(8);
        assertEquals("最终回复", resp.getResponse());
        assertEquals("思考链", resp.getReasoning());

        KilacraftRequestEndEvent end = (KilacraftRequestEndEvent) received.get(9);
        assertEquals(500, end.getElapsedMs());

        KilacraftCancelEvent cancel = (KilacraftCancelEvent) received.get(10);
        assertEquals(CancelCause.STOP, cancel.getCause());

        KilacraftLlmCallStartEvent llmStart = (KilacraftLlmCallStartEvent) received.get(11);
        assertEquals("NORMAL_CHAT", llmStart.getCacheCallType());
        assertTrue(llmStart.isEnableReasoning());

        KilacraftReasoningChunkEvent chunk = (KilacraftReasoningChunkEvent) received.get(12);
        assertEquals("VERDICT", chunk.getCacheCallType());
        assertEquals("增量", chunk.getDelta());
        assertEquals("累计", chunk.getAccumulated());

        KilacraftLlmCallCompleteEvent llmDone = (KilacraftLlmCallCompleteEvent) received.get(13);
        assertEquals("响应", llmDone.getResponse());
        assertEquals("思考", llmDone.getReasoning());
        assertEquals(123, llmDone.getTotalTokens());

        KilacraftStepStartEvent stepStart = (KilacraftStepStartEvent) received.get(14);
        assertEquals("step_0", stepStart.getStepId());
        assertEquals("player_info", stepStart.getSkillName());

        KilacraftStepCompleteEvent stepDone = (KilacraftStepCompleteEvent) received.get(15);
        assertEquals(SkillStatus.SUCCESS, stepDone.getStatus());
        assertEquals("结果", stepDone.getMessage());
        assertEquals(120, stepDone.getElapsedMs());

        KilacraftSkillLogEvent skillLog = (KilacraftSkillLogEvent) received.get(16);
        assertEquals("intent", skillLog.getSource());
        assertEquals("{}", skillLog.getEntities());

        dispatcher.shutdown();
    }

    @Test
    void nullEnumFieldsAreSafe() {
        CopyOnWriteArrayList<KilacraftLifecycleEvent> received = new CopyOnWriteArrayList<>();
        LifecycleEventDispatcher dispatcher = new LifecycleEventDispatcher(received::add);
        LifecycleEventPublisher publisher = new LifecycleEventPublisher(dispatcher);

        // 内部触发点允许 null 枚举/对象（如 player=null 的触发指令构造路径）
        assertDoesNotThrow(() -> {
            publisher.onRequestBegin(new RequestEvent(null, 0L, null, null, 0, 0));
            publisher.onVerdictComplete(new VerdictEvent(null, 0L, 1, 1, null, null));
            publisher.onLlmCallComplete(new LlmCallEvent(null, 0L, null, false, false, null, null, 0));
        });

        dispatcher.shutdown();
        assertEquals(3, received.size(), "null 字段事件应正常发布");
        assertNull(received.get(0).getPlayerId());
    }
}
