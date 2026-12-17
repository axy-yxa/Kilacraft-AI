package com.zm.kilacraftAI.handler;

import com.zm.kilacraftAI.llm.DeepSeekServerTools.State;
import com.zm.kilacraftAI.llm.GenericLLMProvider;
import com.zm.kilacraftAI.llm.GenericLLMProvider.NativeSearchStatus;
import com.zm.kilacraftAI.llm.LLMProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 内置搜索技能没能完成时，是否改由对话模型自带的原生联网搜索处理。
 *
 * @author Zm_Mmm
 * @since 2026-12-17
 */
class AIRequestHandlerNativeSearchTakeoverTest {

    private static final String MODEL = "deepseek-flash";

    @Test
    @DisplayName("只有 web_search 技能、且能力探测确认或正在确认支持时才接管")
    void takesOverOnlyForWebSearchWithSupportedVerdict() {
        GenericLLMProvider provider = mock(GenericLLMProvider.class);

        when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(State.SUPPORTED, MODEL));
        assertTrue(AIRequestHandler.nativeSearchTakesOver("web_search", provider));
        assertFalse(AIRequestHandler.nativeSearchTakesOver("web_fetch", provider));

        when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(State.PROBING, MODEL));
        assertTrue(AIRequestHandler.nativeSearchTakesOver("web_search", provider));
    }

    @Test
    @DisplayName("不支持、未能确认、模型无关时不接管，照旧把技能失败告知玩家")
    void doesNotTakeOverWithoutAVerdict() {
        GenericLLMProvider provider = mock(GenericLLMProvider.class);

        for (State state : new State[]{State.UNSUPPORTED, State.UNKNOWN, State.NOT_APPLICABLE}) {
            when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(state, MODEL));
            assertFalse(AIRequestHandler.nativeSearchTakesOver("web_search", provider), state.name());
        }
    }

    @Test
    @DisplayName("没有提供商或提供商不是通用提供商时不接管")
    void doesNotTakeOverWithoutGenericProvider() {
        assertFalse(AIRequestHandler.nativeSearchTakesOver("web_search", null));
        assertFalse(AIRequestHandler.nativeSearchTakesOver("web_search", mock(LLMProvider.class)));
    }
}
