package com.zm.kilacraftAI.service.lifecycle;

import com.google.gson.JsonObject;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.LlmCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ReasoningEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ToolCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.RequestEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.VerdictEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.StepEvent;
import com.zm.kilacraftAI.skills.framework.SkillStatus;
import com.zm.kilacraftAI.skills.framework.task.ExecutionVerdict;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 执行轨迹收集器的段顺序契约测试——真实回调时序下 reasoning 段必须排在同调用产物
 * （裁决段）之前（showResponse 先于 fireLlmCallComplete 同步执行的竞态回归）。
 *
 * @author Zm_Mmm
 * @since 2026-08-15
 */
class RequestTraceCollectorOrderTest {

    private final UUID player = UUID.randomUUID();
    private RequestTraceCollector collector;

    @BeforeEach
    void setUp() {
        collector = RequestTraceCollector.getInstance();
        collector.onRequestBegin(new RequestEvent(player, 0L, "测试", null, 1, 0));
    }

    private String serialize() {
        String json = collector.getAndSerialize(player, 0L);
        JsonObject trace = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        StringBuilder order = new StringBuilder();
        for (var e : trace.getAsJsonArray("stages")) {
            order.append(e.getAsJsonObject().get("type").getAsString()).append(",");
        }
        return order.toString();
    }

    @Test
    @DisplayName("裁决竞态：verdict 段先入列（showResponse 先于 fireLlmCallComplete）时 reasoning 插回其前")
    void verdictReasoningInsertedBeforeVerdictStage() {
        // 裁决思考流（真实顺序：chunk 在调用进行中持续到达）
        collector.onReasoningChunk(new ReasoningEvent(player, 0L, CacheCallTypeEnum.VERDICT, "正在裁决", "正在裁决"));
        // 竞态时序：调用完成 → showResponse 同步触发 onVerdictComplete（verdict 段先入列）
        collector.onVerdictComplete(new VerdictEvent(player, 0L, 1, 3, null,
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.DONE, "已满足", null, null)));
        // 之后 finally 才 fireLlmCallComplete（reasoning 段后到）
        collector.onLlmCallComplete(new LlmCallEvent(player, 0L, CacheCallTypeEnum.VERDICT, false, true, "ok", "正在裁决", 100));

        assertEquals("reasoning,verdict,", serialize(), "裁决思考段必须排在裁决段之前（按开始位置插入）");
    }

    @Test
    @DisplayName("完整链路序：意图思考→技能→裁决思考→裁决段→总结思考（各思考段插回各自开始位置）")
    void fullChainOrderPreserved() {
        collector.onReasoningChunk(new ReasoningEvent(player, 0L, CacheCallTypeEnum.INTENT_PHASE1, "意图", "意图"));
        collector.onLlmCallComplete(new LlmCallEvent(player, 0L, CacheCallTypeEnum.INTENT_PHASE1, false, true, "ok", "意图", 10));
        collector.onStepComplete(stepEvent("step_0", "web_search", "query"));
        // 裁决思考开始（此时队列长度 = 2，插入位捕获为 2）
        collector.onReasoningChunk(new ReasoningEvent(player, 0L, CacheCallTypeEnum.VERDICT, "裁决", "裁决"));
        // 竞态：verdict 段先入列（位 2），总结思考开始（位 3）并先完成
        collector.onVerdictComplete(new VerdictEvent(player, 0L, 1, 3, null,
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.DONE, "已满足", null, null)));
        collector.onReasoningChunk(new ReasoningEvent(player, 0L, CacheCallTypeEnum.SECONDARY_ANALYSIS, "总结", "总结"));
        collector.onLlmCallComplete(new LlmCallEvent(player, 0L, CacheCallTypeEnum.SECONDARY_ANALYSIS, false, true, "ok", "总结", 10));
        // 裁决的 fireLlmCallComplete 最后到达
        collector.onLlmCallComplete(new LlmCallEvent(player, 0L, CacheCallTypeEnum.VERDICT, false, true, "ok", "裁决", 50));

        assertEquals("reasoning,skill,reasoning,verdict,reasoning,", serialize());
    }

    @Test
    @DisplayName("skill 段证据：evidence 以并列字段进 trace 段")
    void skillStageCarriesEvidence() {
        collector.onStepComplete(new StepEvent(player, 0L, "step_0", "log_analyze", "search",
                SkillStatus.SUCCESS, "命中 3 处", "[logs/latest.log:7] [ERROR] timeout", 1, 50));
        String json = collector.getAndSerialize(player, 0L);
        JsonObject stage = com.google.gson.JsonParser.parseString(json).getAsJsonObject()
                .getAsJsonArray("stages").get(0).getAsJsonObject();
        assertEquals("[logs/latest.log:7] [ERROR] timeout", stage.get("evidence").getAsString());
        assertEquals("命中 3 处", stage.get("message").getAsString());
    }

    private StepEvent stepEvent(String stepId, String skill, String action) {
        return new StepEvent(player, 0L, stepId, skill, action, SkillStatus.SUCCESS, "结果", null, 1, 100);
    }

    /**
     * 取出整条轨迹（getAndSerialize 是一次性的，取一次后把顺序与各段都从同一份里读）
     */
    private com.google.gson.JsonArray stages() {
        String json = collector.getAndSerialize(player, 0L);
        return com.google.gson.JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("stages");
    }

    private static String orderOf(com.google.gson.JsonArray stages) {
        StringBuilder order = new StringBuilder();
        for (var e : stages) {
            order.append(e.getAsJsonObject().get("type").getAsString()).append(",");
        }
        return order.toString();
    }

    @Test
    @DisplayName("原生联网搜索：轨迹里每次调用只留一张终态卡，排在同调用的思考段之后")
    void nativeSearchLeavesOneFinalStageAfterReasoning() {
        collector.onReasoningChunk(new ReasoningEvent(player, 0L, CacheCallTypeEnum.NORMAL_CHAT, "想想", "想想"));
        collector.onToolCall(new ToolCallEvent(player, 0L, CacheCallTypeEnum.NORMAL_CHAT, "s1", 0, "search", "search", "Minecraft 26.4", true));
        collector.onToolCall(new ToolCallEvent(player, 0L, CacheCallTypeEnum.NORMAL_CHAT, "s1", 0, "", "", "", false));
        collector.onLlmCallComplete(new LlmCallEvent(player, 0L, CacheCallTypeEnum.NORMAL_CHAT, false, true, "ok", "想想", 10));

        com.google.gson.JsonArray stages = stages();
        assertEquals("reasoning,skill,", orderOf(stages), "进行中的卡不进轨迹，终态卡排在思考段之后");
        JsonObject stage = stages.get(1).getAsJsonObject();
        assertEquals("native_s1", stage.get("stepId").getAsString());
        assertEquals("SUCCESS", stage.get("status").getAsString());
        assertEquals("Minecraft 26.4", stage.get("message").getAsString());
        assertTrue(stage.get("native").getAsBoolean());
    }

    @Test
    @DisplayName("原生联网搜索没等到结束事件：模型调用完成时按失败补一张")
    void unfinishedNativeSearchEndsAsFailure() {
        collector.onToolCall(new ToolCallEvent(player, 0L, CacheCallTypeEnum.NORMAL_CHAT, "s2", 0, "search", "search", "词", true));
        collector.onLlmCallComplete(new LlmCallEvent(player, 0L, CacheCallTypeEnum.NORMAL_CHAT, false, false, "ok", null, 0));

        com.google.gson.JsonArray stages = stages();
        assertEquals("skill,", orderOf(stages));
        assertEquals("FAILURE", stages.get(0).getAsJsonObject().get("status").getAsString());
    }
}
