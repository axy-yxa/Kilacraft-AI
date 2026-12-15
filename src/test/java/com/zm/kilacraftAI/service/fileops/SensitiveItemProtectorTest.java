package com.zm.kilacraftAI.service.fileops;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 敏感项防护契约：归一化匹配覆盖命名变体（api_key/api-key/apiKey/APIKEY）、
 * max_tokens 不误伤（默认词表无裸 token）、掩码保留 key 结构、写侧判定与读侧同源。
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
class SensitiveItemProtectorTest {

    private final SensitiveItemProtector protector = new SensitiveItemProtector();

    @Test
    void maskCoversKeyVariantsAndKeepsKeyStructure() {
        String content = String.join("\n",
                "model: deepseek-chat",
                "api_key: sk-1234567890",
                "api-key: sk-abcdefghij",
                "apiKey: sk-camelCase",
                "  password: \"my-secret\"",
                "client-key: ck-xyz");
        String masked = protector.mask(content);
        String[] lines = masked.split("\n");
        assertEquals("model: deepseek-chat", lines[0], "非敏感行原样保留");
        assertEquals("api_key: ***", lines[1]);
        assertEquals("api-key: ***", lines[2]);
        assertEquals("apiKey: ***", lines[3]);
        assertEquals("  password: ***", lines[4], "缩进 key 保留（YAML 嵌套结构可见）");
        assertEquals("client-key: ***", lines[5]);
    }

    @Test
    void maxTokensIsNotFalsePositive() {
        assertFalse(protector.containsSensitiveLine("max_tokens: 600"));
        assertFalse(protector.containsSensitiveLine("  max-tokens: 4096"));
        assertEquals("max_tokens: 600", protector.mask("max_tokens: 600"), "token 配置是合法编辑目标，不得掩码");
    }

    @Test
    void containsSensitiveLineDetectsBothSides() {
        assertTrue(protector.containsSensitiveLine("api_key: sk-real"));
        assertTrue(protector.containsSensitiveLine("SECRET: abc"));
        assertTrue(protector.containsSensitiveLine("database.password=hunter2"));
        assertFalse(protector.containsSensitiveLine("language: zh"));
        assertFalse(protector.containsSensitiveLine("- 一些不含键值结构的普通文本行"));
    }

    @Test
    void customKeysExtendProtection() {
        SensitiveItemProtector custom = new SensitiveItemProtector(
                java.util.List.of("mytoken"));
        assertTrue(custom.containsSensitiveLine("my_token: t-123"));
        assertFalse(protector.containsSensitiveLine("my_token: t-123"), "默认词表不含自定义词");
    }
}
