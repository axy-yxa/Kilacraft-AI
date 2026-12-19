package com.zm.kilacraftAI.llm;

import com.google.gson.JsonObject;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.config.ConfigManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 思考模式治理对 DeepSeek 各模型名的判定。
 *
 * <p>DeepSeek Flash 默认开启思考，推理与正文共享 {@code max_tokens}；玩家没有开启深度思考时
 * 必须显式关闭，否则推理会挤占输出长度，玩家只能等到一个被截断的回答。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class GenericLLMProviderThinkingTest {

    private MockedStatic<KilacraftAI> pluginStatic;
    private ConfigManager configManager;

    @BeforeEach
    void setUp() {
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("test"));
        configManager = mock(ConfigManager.class);
        when(plugin.getConfigManager()).thenReturn(configManager);
        pluginStatic = mockStatic(KilacraftAI.class);
        pluginStatic.when(KilacraftAI::getInstance).thenReturn(plugin);
    }

    @AfterEach
    void tearDown() {
        pluginStatic.close();
    }

    @Test
    @DisplayName("deepseek-flash 与 V4 系列需要显式关闭思考，模型名大小写不敏感")
    void flashAndV4ModelsAreGoverned() {
        assertTrue(GenericLLMProvider.isThinkingObjectModel("deepseek-flash"));
        assertTrue(GenericLLMProvider.isThinkingObjectModel("deepseek-v4-flash"));
        assertTrue(GenericLLMProvider.isThinkingObjectModel("deepseek-v4-pro"));
        assertTrue(GenericLLMProvider.isThinkingObjectModel("DeepSeek-FLASH"));
    }

    @Test
    @DisplayName("deepseek-chat 与 deepseek-reasoner 不在此列")
    void chatAndReasonerAreLeftAlone() {
        assertFalse(GenericLLMProvider.isThinkingObjectModel("deepseek-chat"));
        assertFalse(GenericLLMProvider.isThinkingObjectModel("deepseek-reasoner"));
    }

    @Test
    @DisplayName("其他厂商带 flash 字样的模型不受影响，原有判定不变")
    void otherFamiliesUnchanged() {
        assertFalse(GenericLLMProvider.isThinkingObjectModel("gemini-2.5-flash"));
        assertFalse(GenericLLMProvider.isThinkingObjectModel("glm-4-flash"));
        assertFalse(GenericLLMProvider.isThinkingObjectModel("gpt-4o"));
        assertFalse(GenericLLMProvider.isThinkingObjectModel(null));
        assertTrue(GenericLLMProvider.isThinkingObjectModel("mimo-v2"));
        assertTrue(GenericLLMProvider.isThinkingObjectModel("kimi-k2.5"));
        assertTrue(GenericLLMProvider.isThinkingObjectModel("glm-4.7"));
    }

    @Test
    @DisplayName("未开启深度思考时，deepseek-flash 的请求体带 thinking: {type: disabled}，deepseek-chat 的不带")
    void requestBodyDisablesThinkingForFlashOnly() {
        JsonObject flashBody = new JsonObject();
        providerWithModel("deepseek-flash").disableThinkingIfNeeded(flashBody, false);
        assertEquals("disabled", flashBody.getAsJsonObject("thinking").get("type").getAsString());

        JsonObject chatBody = new JsonObject();
        providerWithModel("deepseek-chat").disableThinkingIfNeeded(chatBody, false);
        assertFalse(chatBody.has("thinking"));
    }

    @Test
    @DisplayName("玩家开启深度思考时不注入关闭参数")
    void thinkingEnabledLeavesRequestAlone() {
        JsonObject body = new JsonObject();
        providerWithModel("deepseek-flash").disableThinkingIfNeeded(body, true);
        assertFalse(body.has("thinking"));
    }

    private GenericLLMProvider providerWithModel(String model) {
        when(configManager.getLlmModel()).thenReturn(model);
        return new GenericLLMProvider();
    }
}
