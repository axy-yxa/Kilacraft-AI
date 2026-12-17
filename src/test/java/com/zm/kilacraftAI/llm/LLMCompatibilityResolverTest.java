package com.zm.kilacraftAI.llm;

import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;

/**
 * DeepSeek 旧版模型名到官方现行规范名的映射，以及 API 地址补全。
 *
 * @author Zm_Mmm
 * @since 2026-12-17
 */
class LLMCompatibilityResolverTest {

    @Test
    @DisplayName("flash 簇旧名全部归一化为官方规范名 deepseek-flash")
    void flashClusterMapsToCanonicalFlash() {
        assertEquals("deepseek-flash", LLMCompatibilityResolver.resolveModel("deepseek-chat"));
        assertEquals("deepseek-flash", LLMCompatibilityResolver.resolveModel("deepseek-v4-flash"));
        assertEquals("deepseek-flash", LLMCompatibilityResolver.resolveModel("deepseek-v4-flash-vision-exp"));
    }

    @Test
    @DisplayName("reasoner 映射到 V4 Pro，现行名原样透传")
    void reasonerMapsToV4ProAndCurrentNamesPassThrough() {
        assertEquals("deepseek-v4-pro", LLMCompatibilityResolver.resolveModel("deepseek-reasoner"));
        assertEquals("deepseek-v4-pro", LLMCompatibilityResolver.resolveModel("deepseek-v4-pro"));
        assertEquals("deepseek-flash", LLMCompatibilityResolver.resolveModel("deepseek-flash"));
        assertEquals("deepseek-r1", LLMCompatibilityResolver.resolveModel("deepseek-r1"));
    }

    @Test
    @DisplayName("大小写与首尾空白不影响映射")
    void caseAndWhitespaceTolerant() {
        assertEquals("deepseek-flash", LLMCompatibilityResolver.resolveModel(" DeepSeek-CHAT "));
        assertEquals("deepseek-flash", LLMCompatibilityResolver.resolveModel("DEEPSEEK-V4-FLASH"));
        // 官方接口区分大小写，规范名写成了大写也要能归一
        assertEquals("deepseek-flash", LLMCompatibilityResolver.resolveModel("DeepSeek-Flash"));
        assertEquals("deepseek-v4-pro", LLMCompatibilityResolver.resolveModel("DEEPSEEK-V4-PRO"));
    }

    @Test
    @DisplayName("null 与空串原样返回")
    void nullAndEmptyPassThrough() {
        assertNull(LLMCompatibilityResolver.resolveModel(null));
        assertEquals("", LLMCompatibilityResolver.resolveModel(""));
    }

    @Test
    @DisplayName("不完整的 API 地址自动补全为 Chat Completions 端点")
    void incompleteApiUrlIsCompleted() {
        assertEquals("https://api.deepseek.com/v1/chat/completions",
                LLMCompatibilityResolver.resolveApiUrl("https://api.deepseek.com/v1"));
        assertEquals("https://api.example.com/v1/chat/completions",
                LLMCompatibilityResolver.resolveApiUrl("https://api.example.com/v1/"));
        assertEquals("https://api.example.com/v1/chat/completions",
                LLMCompatibilityResolver.resolveApiUrl("https://api.example.com/v1/chat"));
    }

    @Test
    @DisplayName("完整端点与携带查询参数的地址不受影响")
    void completeUrlAndQueryPreserved() {
        assertEquals("https://api.deepseek.com/v1/chat/completions",
                LLMCompatibilityResolver.resolveApiUrl("https://api.deepseek.com/v1/chat/completions"));
        assertEquals("https://api.example.com/v1/chat/completions?key=1",
                LLMCompatibilityResolver.resolveApiUrl("https://api.example.com/v1?key=1"));
    }

    @Test
    @DisplayName("指向其他协议的地址原样保留，不再被补成坏地址")
    void otherProtocolUrlsAreLeftAlone() {
        // 此前会被补成 /v1/messages/chat/completions
        var anthropic = LLMCompatibilityResolver.resolveApiUrlDetailed("https://api.anthropic.com/v1/messages");
        assertEquals("https://api.anthropic.com/v1/messages", anthropic.url());
        assertEquals(LLMCompatibilityResolver.ApiProtocol.ANTHROPIC_MESSAGES, anthropic.protocol());
        assertFalse(anthropic.isSupported());

        var responses = LLMCompatibilityResolver.resolveApiUrlDetailed("https://api.openai.com/v1/responses");
        assertEquals(LLMCompatibilityResolver.ApiProtocol.OPENAI_RESPONSES, responses.protocol());

        var gemini = LLMCompatibilityResolver.resolveApiUrlDetailed("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:streamGenerateContent");
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:streamGenerateContent", gemini.url());
        assertEquals(LLMCompatibilityResolver.ApiProtocol.GEMINI_GENERATE_CONTENT, gemini.protocol());

        // 带尾斜杠、带查询串的其他协议地址同样只剥尾斜杠、不改路径
        var anthropicSlash = LLMCompatibilityResolver.resolveApiUrlDetailed("https://api.anthropic.com/v1/messages/?beta=true");
        assertEquals("https://api.anthropic.com/v1/messages?beta=true", anthropicSlash.url());
    }

    @Test
    @DisplayName("各厂商的 Chat Completions 兼容端点被识别为受支持")
    void compatibilityEndpointsAreSupported() {
        for (String url : List.of(
                "https://api.anthropic.com/v1/",
                "https://generativelanguage.googleapis.com/v1beta/openai/",
                "https://api.openai.com/v1")) {
            var resolved = LLMCompatibilityResolver.resolveApiUrlDetailed(url);
            assertTrue(resolved.isSupported(), url);
            assertTrue(resolved.url().endsWith("/chat/completions"), url);
        }
    }

    @Test
    @DisplayName("不支持的协议触发提示，受支持的协议不提示")
    void warningOnlyForUnsupportedProtocols() {
        try (MockedStatic<PluginLoggerUtil> logger = mockStatic(PluginLoggerUtil.class);
             MockedStatic<I18nService> i18n = mockStatic(I18nService.class)) {
            i18n.when(() -> I18nService.tr(anyString(), any(), any())).thenAnswer(inv -> inv.getArgument(0));

            LLMCompatibilityResolver.warnIfUnsupportedProtocol("llm",
                    LLMCompatibilityResolver.resolveApiUrlDetailed("https://api.deepseek.com/v1/chat/completions"));
            logger.verifyNoInteractions();

            LLMCompatibilityResolver.warnIfUnsupportedProtocol("llm",
                    LLMCompatibilityResolver.resolveApiUrlDetailed("https://api.anthropic.com/v1/messages"));
            logger.verify(() -> PluginLoggerUtil.warn(eq("LLM 配置"), anyString()));
        }
    }
}
