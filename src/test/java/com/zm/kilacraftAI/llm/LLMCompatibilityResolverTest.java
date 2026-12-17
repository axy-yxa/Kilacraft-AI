package com.zm.kilacraftAI.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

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
}
