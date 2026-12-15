package com.zm.kilacraftAI.llm.cache;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 大模型缓存指标解析测试。
 * <p>
 * 锁定已支持供应商 usage 字段的优先级与未报告缓存数据时的降级语义。
 *
 * @author Zm_Mmm
 * @since 2026-07-31
 */
class CacheMetricsParserTest {

    @Test
    @DisplayName("DeepSeek 命中和未命中字段优先解析")
    void parsesDeepSeekFieldsFirst() {
        JsonObject usage = usage("""
                {
                  "prompt_cache_hit_tokens": 800,
                  "prompt_cache_miss_tokens": 200,
                  "prompt_tokens_details": {"cached_tokens": 900}
                }
                """);

        CacheMetricsResult result = CacheMetricsParser.parse(usage, 1_000);

        assertTrue(result.isSupported());
        assertEquals(1_000, result.getInputTokens());
        assertEquals(800, result.getCacheReadTokens());
    }

    @Test
    @DisplayName("OpenAI cached_tokens 根据输入 Token 推导未命中数")
    void parsesOpenAiCachedTokens() {
        CacheMetricsResult result = CacheMetricsParser.parse(usage("""
                {"prompt_tokens_details": {"cached_tokens": 750}}
                """), 1_000);

        assertTrue(result.isSupported());
        assertEquals(1_000, result.getInputTokens());
        assertEquals(750, result.getCacheReadTokens());
    }

    @Test
    @DisplayName("OpenAI usage 归一化输入、输出、总量与缓存读取 Token")
    void normalizesOpenAiTokenUsage() {
        CacheMetricsResult result = CacheMetricsParser.parse(usage("""
                {
                  "prompt_tokens": 1000,
                  "completion_tokens": 120,
                  "total_tokens": 1120,
                  "prompt_tokens_details": {"cached_tokens": 750}
                }
                """), 0);

        assertTrue(result.isSupported());
        assertEquals(1_000, result.getInputTokens());
        assertEquals(120, result.getOutputTokens());
        assertEquals(1_120, result.getTotalTokens());
        assertEquals(750, result.getCacheReadTokens());
    }

    @Test
    @DisplayName("Anthropic 缓存读取与创建字段分别计入命中和未命中")
    void parsesAnthropicFields() {
        CacheMetricsResult result = CacheMetricsParser.parse(usage("""
                {
                  "cache_read_input_tokens": 600,
                  "cache_creation_input_tokens": 400
                }
                """), 1_000);

        assertTrue(result.isSupported());
        assertEquals(1_000, result.getInputTokens());
        assertEquals(600, result.getCacheReadTokens());
    }

    @Test
    @DisplayName("仅命中字段时安全推导未命中数")
    void derivesMissTokensFromHitOnlyField() {
        CacheMetricsResult result = CacheMetricsParser.parse(usage("""
                {"prompt_cache_hit_tokens": 1_200}
                """.replace("1_200", "1200")), 1_000);

        assertTrue(result.isSupported());
        assertEquals(1_200, result.getCacheReadTokens());
    }

    @Test
    @DisplayName("未知或缺失 usage 时标记为未报告")
    void marksUnknownUsageUnsupported() {
        CacheMetricsResult nullResult = CacheMetricsParser.parse(null, 100);
        CacheMetricsResult unknownResult = CacheMetricsParser.parse(usage("""
                {"prompt_tokens": 100}
                """), 100);

        assertFalse(nullResult.isSupported());
        assertFalse(unknownResult.isSupported());
        assertEquals(100, unknownResult.getInputTokens());
        assertEquals(0, unknownResult.getCacheReadTokens());
    }

    private JsonObject usage(String value) {
        return JsonParser.parseString(value).getAsJsonObject();
    }
}
