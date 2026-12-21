package com.zm.kilacraftAI.common.util;

import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link LocalizedConfigUtil} 的回退顺序：{@code key_<lang>} → {@code key_en} → 基础 key → 代码默认值；
 * 语言后缀字段为空（空串或空列表）视同未配置，回退到基础值；源语言不读后缀字段。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class LocalizedConfigUtilTest {

    private static final String YAML = """
            messages:
              thinking_message: "正在思考中..."
              thinking_message_en: ""
              searching_message: "正在联网搜索..."
              searching_message_en: "Searching the web..."
              welcome: ""
              welcome_en: "Welcome"
              english_only_en: "Only English"
            lists:
              words:
                - 中文词
              words_en: []
            """;

    @AfterEach
    void resetLanguage() {
        LanguageRegistry.configure("zh");
    }

    @Test
    @DisplayName("英文模式：_en 为空回退基础值，基础值也为空才用代码默认；_en 非空时不读基础值")
    void emptySuffixFallsBackToBaseValue() {
        LanguageRegistry.configure("en");
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new StringReader(YAML));

        assertEquals("正在思考中...", LocalizedConfigUtil.getString(config, "messages.thinking_message", "default"));
        assertEquals("Searching the web...", LocalizedConfigUtil.getString(config, "messages.searching_message", "default"));
        assertEquals("Welcome", LocalizedConfigUtil.getString(config, "messages.welcome", "default"));
        assertEquals("Only English", LocalizedConfigUtil.getString(config, "messages.english_only", "default"));
        assertEquals("default", LocalizedConfigUtil.getString(config, "messages.absent", "default"));
        assertEquals(List.of("中文词"), LocalizedConfigUtil.getStringList(config, "lists.words"));
        assertEquals("基础", LocalizedConfigUtil.getFromSuffixMap(Map.of("", "基础", "_en", ""), "default"));
        assertEquals("default", LocalizedConfigUtil.getFromSuffixMap(Map.of("", "", "_en", ""), "default"));
    }

    @Test
    @DisplayName("源语言只读基础 key；配置为 null 时返回代码默认值")
    void sourceLanguageReadsBaseKeyOnly() {
        LanguageRegistry.configure("zh");
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new StringReader(YAML));

        assertEquals("正在联网搜索...", LocalizedConfigUtil.getString(config, "messages.searching_message", "default"));
        assertEquals("default", LocalizedConfigUtil.getString(config, "messages.english_only", "default"));
        assertEquals("default", LocalizedConfigUtil.getString(null, "messages.thinking_message", "default"));
        assertEquals(List.of(), LocalizedConfigUtil.getStringList(null, "lists.words"));
    }
}
