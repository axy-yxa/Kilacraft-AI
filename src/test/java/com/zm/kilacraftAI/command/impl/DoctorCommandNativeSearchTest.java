package com.zm.kilacraftAI.command.impl;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.command.impl.DoctorCommand.CheckResult;
import com.zm.kilacraftAI.command.impl.DoctorCommand.Group;
import com.zm.kilacraftAI.command.impl.DoctorCommand.Status;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.llm.DeepSeekServerTools.Outcome;
import com.zm.kilacraftAI.llm.DeepSeekServerTools.State;
import com.zm.kilacraftAI.llm.GenericLLMProvider;
import com.zm.kilacraftAI.llm.GenericLLMProvider.NativeSearchStatus;
import com.zm.kilacraftAI.llm.LLMManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * /kila doctor 的原生联网搜索一项：状态到结果的映射，以及什么时候不显示这一项。
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class DoctorCommandNativeSearchTest {

    private static final String MODEL = "deepseek-flash";

    private KilacraftAI plugin;
    private GenericLLMProvider provider;
    private LanguageManager lm;

    @BeforeEach
    void setUp() {
        plugin = mock(KilacraftAI.class);
        LLMManager llmManager = mock(LLMManager.class);
        provider = mock(GenericLLMProvider.class);
        when(plugin.getLlmManager()).thenReturn(llmManager);
        when(llmManager.getCurrentProvider()).thenReturn(provider);

        lm = mock(LanguageManager.class);
        when(lm.getCommandDoctorCheckNativeSearch()).thenReturn("原生联网搜索");
        when(lm.getCommandDoctorNativeOn()).thenReturn("已启用（{model}）");
        when(lm.getCommandDoctorNativeProbing()).thenReturn("正在探测…");
        when(lm.getCommandDoctorNativeUnsupported()).thenReturn("当前模型或端点不支持，普通对话不联网");
        when(lm.getCommandDoctorNativeUnknown()).thenReturn("未能确认（探测失败），普通对话暂不联网");
        when(lm.replacePlaceholders("已启用（{model}）", "model", MODEL)).thenReturn("已启用（deepseek-flash）");
    }

    @Test
    @DisplayName("已支持：PASS，详情带模型名")
    void supportedIsPass() {
        when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(State.SUPPORTED, MODEL));

        CheckResult result = DoctorCommand.checkNativeSearch(plugin, lm);

        assertEquals(Status.PASS, result.status());
        assertEquals(Group.OBS, result.group());
        assertEquals("原生联网搜索", result.name());
        assertEquals("已启用（deepseek-flash）", result.detail());
        verify(provider, never()).reprobeNativeSearch();
    }

    @Test
    @DisplayName("已确认不支持：WARN，不再探测")
    void unsupportedIsWarn() {
        when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(State.UNSUPPORTED, MODEL));

        CheckResult result = DoctorCommand.checkNativeSearch(plugin, lm);

        assertEquals(Status.WARN, result.status());
        assertEquals("当前模型或端点不支持，普通对话不联网", result.detail());
        verify(provider, never()).reprobeNativeSearch();
    }

    @Test
    @DisplayName("状态未知时重探一次，按探测结果展示")
    void unknownTriggersAReprobe() {
        when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(State.UNKNOWN, MODEL));
        when(provider.reprobeNativeSearch()).thenReturn(CompletableFuture.completedFuture(new Outcome(State.SUPPORTED, 200, null)));

        CheckResult result = DoctorCommand.checkNativeSearch(plugin, lm);

        assertEquals(Status.PASS, result.status());
        assertEquals("已启用（deepseek-flash）", result.detail());
    }

    @Test
    @DisplayName("重探没在限时内出结果或失败时，按当时的状态展示")
    void failedReprobeFallsBackToCurrentState() {
        when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(State.UNKNOWN, MODEL));
        CompletableFuture<Outcome> never = new CompletableFuture<>();
        never.completeExceptionally(new IllegalStateException("boom"));
        when(provider.reprobeNativeSearch()).thenReturn(never);

        CheckResult result = DoctorCommand.checkNativeSearch(plugin, lm);

        assertEquals(Status.WARN, result.status());
        assertEquals("未能确认（探测失败），普通对话暂不联网", result.detail());
    }

    @Test
    @DisplayName("探测在途时等它出结果，仍未见分晓则提示正在探测")
    void probingWaitsForTheVerdict() {
        when(provider.nativeSearchStatus()).thenReturn(
                new NativeSearchStatus(State.PROBING, MODEL),
                new NativeSearchStatus(State.PROBING, MODEL),
                new NativeSearchStatus(State.UNSUPPORTED, MODEL));
        when(provider.reprobeNativeSearch()).thenReturn(CompletableFuture.completedFuture(new Outcome(State.UNSUPPORTED, 400, null)));

        assertEquals("当前模型或端点不支持，普通对话不联网", DoctorCommand.checkNativeSearch(plugin, lm).detail());

        CompletableFuture<Outcome> failed = new CompletableFuture<>();
        failed.completeExceptionally(new IllegalStateException("boom"));
        when(provider.reprobeNativeSearch()).thenReturn(failed);
        when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(State.PROBING, MODEL));

        CheckResult stillProbing = DoctorCommand.checkNativeSearch(plugin, lm);
        assertEquals(Status.WARN, stillProbing.status());
        assertEquals("正在探测…", stillProbing.detail());
    }

    @Test
    @DisplayName("对话模型不是 DeepSeek，或当前 Provider 不是通用 Provider 时，不显示这一项")
    void notApplicableIsHidden() {
        when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(State.NOT_APPLICABLE, "gpt-4o"));
        assertNull(DoctorCommand.checkNativeSearch(plugin, lm));

        when(plugin.getLlmManager()).thenReturn(null);
        assertNull(DoctorCommand.checkNativeSearch(plugin, lm));
    }
}
