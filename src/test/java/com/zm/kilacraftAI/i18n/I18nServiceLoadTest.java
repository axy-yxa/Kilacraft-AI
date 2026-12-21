package com.zm.kilacraftAI.i18n;

import com.zm.kilacraftAI.KilacraftAI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * {@link I18nService} 翻译表加载与回退：只从 JAR 读取 {@code i18n/messages_<lang>.yml}，
 * 不访问数据目录；目标语言缺条目时回退英文表；读取失败保留上一份表。
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
class I18nServiceLoadTest {

    private static InputStream stream(String yaml) {
        return new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8));
    }

    private static void registerRussianProfile() {
        LanguageRegistry.registerForTest(new LanguageProfile("ru", false, "_ru", EnglishTextProcessor::new, LanguageRegistry.LANGUAGE_DIRECTIVE_EN, "internal/vocabulary/en/", true, false, LanguageProfile.UpdateSource.GITHUB));
    }

    @AfterEach
    void resetLanguage() {
        LanguageRegistry.resetForTest();
    }

    private static KilacraftAI plugin(String language) {
        LanguageRegistry.configure(language);
        return mock(KilacraftAI.class);
    }

    private static void stubResource(KilacraftAI plugin, String path, Supplier<InputStream> supplier) {
        when(plugin.getResource(path)).thenAnswer(inv -> supplier.get());
    }

    @Test
    @DisplayName("中文模式不读取任何资源，tr 原样返回")
    void chineseModeDoesNotReadResources() {
        KilacraftAI plugin = plugin("zh");
        I18nService i18n = new I18nService(plugin);
        i18n.load();

        assertTrue(LanguageRegistry.current().sourceLanguage());
        assertEquals("配置已重载！", i18n.t("配置已重载！"));
        assertEquals("已加载 3 个配置", i18n.t("已加载 {} 个配置", 3));
        assertNull(i18n.t(null));
        verify(plugin, never()).getResource(anyString());
        verify(plugin, never()).getDataFolder();
        verify(plugin, never()).saveResource(anyString(), anyBoolean());
    }

    @Test
    @DisplayName("非中文模式只读 JAR 资源并支持占位符")
    void englishLoadsFromJarResource() {
        KilacraftAI plugin = plugin("en");
        stubResource(plugin, "i18n/messages_en.yml", () -> stream("""
                modules:
                  "配置管理": "Config"
                messages:
                  "配置已重载！": "Configuration reloaded!"
                  "已加载 {} 个配置": "Loaded {} configs"
                """));
        I18nService i18n = new I18nService(plugin);
        i18n.load();

        assertFalse(LanguageRegistry.current().sourceLanguage());
        assertEquals("Config", i18n.tModule("配置管理"));
        assertEquals("Configuration reloaded!", i18n.t("配置已重载！"));
        assertEquals("Loaded 3 configs", i18n.t("已加载 {} 个配置", 3));
        assertEquals("未登记的中文", i18n.t("未登记的中文"));
        verify(plugin, never()).getDataFolder();
        verify(plugin, never()).saveResource(anyString(), anyBoolean());
    }

    @Test
    @DisplayName("JAR 资源缺失时回退中文且不抛异常")
    void missingJarResourceFallsBackToChinese() {
        KilacraftAI plugin = plugin("en");
        when(plugin.getResource(anyString())).thenReturn(null);
        I18nService i18n = new I18nService(plugin);
        i18n.load();

        assertEquals("配置已重载！", i18n.t("配置已重载！"));
        assertEquals("配置管理", i18n.tModule("配置管理"));
        verify(plugin, never()).getDataFolder();
    }

    @Test
    @DisplayName("reload 解析失败时保留上一次成功加载的表")
    void reloadFailureKeepsPreviousTable() {
        KilacraftAI plugin = plugin("en");
        AtomicInteger calls = new AtomicInteger();
        stubResource(plugin, "i18n/messages_en.yml", () -> {
            if (calls.getAndIncrement() == 0) {
                return stream("""
                        messages:
                          "配置已重载！": "Configuration reloaded!"
                        """);
            }
            return stream("messages:\n  [broken");
        });
        I18nService i18n = new I18nService(plugin);
        i18n.load();
        assertEquals("Configuration reloaded!", i18n.t("配置已重载！"));

        i18n.reload();

        assertEquals("Configuration reloaded!", i18n.t("配置已重载！"));
    }

    @Test
    @DisplayName("非英文目标语言缺失条目时回退 messages_en.yml")
    void otherLanguageFallsBackToEnglishTable() {
        registerRussianProfile();
        KilacraftAI plugin = plugin("ru");
        stubResource(plugin, "i18n/messages_ru.yml", () -> stream("""
                modules:
                  "配置管理": "Конфиг"
                messages:
                  "配置已重载！": "Конфигурация перезагружена!"
                """));
        stubResource(plugin, "i18n/messages_en.yml", () -> stream("""
                modules:
                  "配置管理": "Config"
                  "技能配置": "Skill config"
                messages:
                  "配置已重载！": "Configuration reloaded!"
                  "已加载 {} 个配置": "Loaded {} configs"
                """));
        I18nService i18n = new I18nService(plugin);
        i18n.load();

        assertEquals("Конфиг", i18n.tModule("配置管理"));
        assertEquals("Skill config", i18n.tModule("技能配置"));
        assertEquals("Конфигурация перезагружена!", i18n.t("配置已重载！"));
        assertEquals("Loaded 2 configs", i18n.t("已加载 {} 个配置", 2));
        assertEquals("未知键", i18n.t("未知键"));
    }

    @Test
    @DisplayName("目标语言文件缺失时仍可使用英文表")
    void missingTargetLanguageFileUsesEnglishFallback() {
        registerRussianProfile();
        KilacraftAI plugin = plugin("ru");
        when(plugin.getResource("i18n/messages_ru.yml")).thenReturn(null);
        stubResource(plugin, "i18n/messages_en.yml", () -> stream("""
                modules:
                  "配置管理": "Config"
                messages:
                  "已加载 {} 个配置": "Loaded {} configs"
                """));
        I18nService i18n = new I18nService(plugin);
        i18n.load();

        assertEquals("Config", i18n.tModule("配置管理"));
        assertEquals("Loaded 4 configs", i18n.t("已加载 {} 个配置", 4));
    }
}
