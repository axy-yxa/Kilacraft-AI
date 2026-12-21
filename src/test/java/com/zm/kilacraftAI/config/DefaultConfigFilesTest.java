package com.zm.kilacraftAI.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 出厂配置文件必须能被 Bukkit 的 YAML 解析器加载，且带占位符的提示词段占位符齐全。
 *
 * <p>这些文件只在服主首次安装时生成，解析失败会在服务器启动时抛异常，而其余单测都不会加载它们——
 * 一处缩进错误就能让整个文件读不出来，却没有任何测试会红。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-17
 */
class DefaultConfigFilesTest {

    private static YamlConfiguration load(String resource) {
        try (InputStream in = DefaultConfigFilesTest.class.getResourceAsStream(resource)) {
            assertNotNull(in, "缺少出厂配置文件: " + resource);
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new AssertionError("出厂配置文件无法解析: " + resource, e);
        }
    }

    @Test
    @DisplayName("behavior.yml 能被解析，且四个配置段都在")
    void behaviorYmlLoads() {
        YamlConfiguration y = load("/behavior.yml");
        for (String section : new String[]{"greeting", "suggestion", "watch", "utility"}) {
            assertTrue(y.isConfigurationSection(section), "缺少配置段: " + section);
        }
    }

    @Test
    @DisplayName("对话推荐四段提示词都可读取，占位符齐全：中文在 behavior.yml，英文在 i18n/en/behavior.yml")
    void suggestionPromptsAreComplete() {
        YamlConfiguration zh = load("/behavior.yml");
        YamlConfiguration en = load("/i18n/en/behavior.yml");
        for (String k : new String[]{"suggestion.prompts.system_prompt", "suggestion.prompts.user_prompt_template"}) {
            for (YamlConfiguration config : new YamlConfiguration[]{zh, en}) {
                String v = config.getString(k);
                assertNotNull(v, "缺少: " + k);
                assertFalse(v.isBlank(), "为空: " + k);
            }
        }
        for (YamlConfiguration config : new YamlConfiguration[]{zh, en}) {
            assertTrue(config.getString("suggestion.prompts.system_prompt").contains("{count}"), "system 提示词缺少 {count}");
            assertTrue(config.getString("suggestion.prompts.system_prompt").contains("{available_skills}"), "system 提示词缺少 {available_skills}");
        }
        // 两步判断的约定：system 里要求先判断有无话题，user 里要求先答「有/没有」
        assertTrue(zh.getString("suggestion.prompts.system_prompt").contains("先判断"), "中文 system 提示词应包含「先判断」");
        assertTrue(en.getString("suggestion.prompts.system_prompt").contains("Judge first"), "英文 system 提示词应包含 Judge first");
    }

    @Test
    @DisplayName("代码内置的对话推荐兜底提示词与出厂文本一致：中文对 behavior.yml，英文对 i18n/en/behavior.yml")
    void embeddedSuggestionPromptsMatchShippedConfig() {
        YamlConfiguration zh = load("/behavior.yml");
        YamlConfiguration en = load("/i18n/en/behavior.yml");
        assertEquals(zh.getString("suggestion.prompts.system_prompt"), SuggestionConfigManager.DEFAULT_SYSTEM_PROMPT,
                "DEFAULT_SYSTEM_PROMPT 与 behavior.yml 不一致");
        assertEquals(en.getString("suggestion.prompts.system_prompt"), SuggestionConfigManager.DEFAULT_SYSTEM_PROMPT_EN,
                "DEFAULT_SYSTEM_PROMPT_EN 与 i18n/en/behavior.yml 不一致");
        assertEquals(zh.getString("suggestion.prompts.user_prompt_template"), SuggestionConfigManager.DEFAULT_USER_PROMPT_TEMPLATE,
                "DEFAULT_USER_PROMPT_TEMPLATE 与 behavior.yml 不一致");
        assertEquals(en.getString("suggestion.prompts.user_prompt_template"), SuggestionConfigManager.DEFAULT_USER_PROMPT_TEMPLATE_EN,
                "DEFAULT_USER_PROMPT_TEMPLATE_EN 与 i18n/en/behavior.yml 不一致");
    }

    @Test
    @DisplayName("所有出厂 yml 都能被 Bukkit 的解析器加载")
    void everyDefaultConfigLoads() {
        for (String r : new String[]{"/config.yml", "/llm.yml", "/web.yml", "/admin.yml", "/behavior.yml", "/database.yml",
                "/intent_prompts.yml", "/intent_prompts_en.yml", "/knowledge.yml", "/language.yml", "/language_en.yml",
                "/output.yml", "/personalities.yml", "/personalities_en.yml", "/plugin.yml"}) {
            assertFalse(load(r).getKeys(false).isEmpty(), "解析后没有任何键: " + r);
        }
    }
}
