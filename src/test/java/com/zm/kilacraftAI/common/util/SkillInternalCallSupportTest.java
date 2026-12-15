package com.zm.kilacraftAI.common.util;

import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.llm.LLMProvider;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Skill 内部 LLM 调用标准入口的行为契约：治理口径（真实 playerId / countsToBudget=true /
 * 静默非流式）与完成语义（正文正常完成、§c 错误与失败异常完成、null future 不空挂）。
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
class SkillInternalCallSupportTest {

    private static final UUID PID = UUID.randomUUID();

    @Test
    void normalResponseCompletesFutureAndHandlerFollowsGovernance() throws Exception {
        LLMProvider provider = stubProvider(handler -> handler.showResponse("正文结果"));

        CompletableFuture<String> future = SkillInternalCallSupport.call(
                provider, "sys", "user", null, PID, 0L, "tester", "文件内环", CacheCallTypeEnum.FILE_APPLY);

        assertEquals("正文结果", future.get(2, TimeUnit.SECONDS));

        ArgumentCaptor<AIResponseHandler> captor = ArgumentCaptor.forClass(AIResponseHandler.class);
        verify(provider).processRequestWithCustomSystemPrompt(anyString(), any(), any(), captor.capture(),
                anyString(), anyBoolean(), anyBoolean(), anyBoolean(), any());
        AIResponseHandler handler = captor.getValue();
        assertEquals(PID, handler.getPlayerId(), "真实 playerId 透传（inFlight 注册与 STOP 取消依据）");
        assertTrue(handler.countsToBudget(), "内环调用计入熔断窗口（2026-08-18 拍板口径）");
        assertFalse(handler.isStreamOutputEnabled(), "内环静默非流式，不触达玩家");
    }

    @Test
    void errorSectionResponseCompletesExceptionally() {
        LLMProvider provider = stubProvider(handler -> handler.showResponse("§cstopped"));

        CompletableFuture<String> future = SkillInternalCallSupport.call(
                provider, "sys", "user", null, PID, 0L, "tester", "文件内环", null);

        ExecutionException ex = assertThrows(ExecutionException.class, () -> future.get(2, TimeUnit.SECONDS));
        assertTrue(ex.getCause().getMessage().contains("stopped"), "§c 错误串必须异常完成，不得当正文");
    }

    @Test
    void nullProviderFutureCompletesExceptionallyImmediately() {
        LLMProvider provider = mock(LLMProvider.class);
        when(provider.processRequestWithCustomSystemPrompt(anyString(), any(), any(), any(), anyString(),
                anyBoolean(), anyBoolean(), anyBoolean(), any())).thenReturn(null);

        CompletableFuture<String> future = SkillInternalCallSupport.call(
                provider, "sys", "user", null, PID, 0L, "tester", "文件内环", null);

        assertThrows(ExecutionException.class, () -> future.get(2, TimeUnit.SECONDS),
                "Provider 拒绝返回 null future 时不得永久挂起");
    }

    @Test
    void providerFutureFailureFallsBackToExceptionalCompletion() {
        CompletableFuture<String> llmFuture = new CompletableFuture<>();
        LLMProvider provider = mock(LLMProvider.class);
        when(provider.processRequestWithCustomSystemPrompt(anyString(), any(), any(), any(), anyString(),
                anyBoolean(), anyBoolean(), anyBoolean(), any())).thenReturn(llmFuture);

        CompletableFuture<String> future = SkillInternalCallSupport.call(
                provider, "sys", "user", null, PID, 0L, "tester", "文件内环", null);
        // 静默取消路径：handler 回调不触发，仅 llmFuture 异常完成——观察兜底必须接力
        llmFuture.completeExceptionally(new RuntimeException("cancelled"));

        ExecutionException ex = assertThrows(ExecutionException.class, () -> future.get(2, TimeUnit.SECONDS));
        assertEquals("cancelled", ex.getCause().getMessage());
    }

    private LLMProvider stubProvider(Consumer<AIResponseHandler> trigger) {
        LLMProvider provider = mock(LLMProvider.class);
        when(provider.processRequestWithCustomSystemPrompt(anyString(), any(), any(), any(), anyString(),
                anyBoolean(), anyBoolean(), anyBoolean(), any())).thenAnswer(invocation -> {
            AIResponseHandler handler = invocation.getArgument(3);
            trigger.accept(handler);
            return CompletableFuture.completedFuture("done");
        });
        return provider;
    }
}
