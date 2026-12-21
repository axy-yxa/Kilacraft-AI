package com.zm.kilacraftAI.i18n;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link LanguageRegistry} 单测：默认源语言、唯一读取入口、未知代码回退英文、临时语言注册与测试隔离。
 *
 * @author Zm_Mmm
 * @since 2026-12-20
 */
class LanguageRegistryTest {

    @BeforeEach
    void setUp() {
        LanguageRegistry.resetForTest();
    }

    @AfterEach
    void tearDown() {
        LanguageRegistry.resetForTest();
    }

    private static LanguageProfile fakeLanguage(String code, String suffix) {
        return new LanguageProfile(code, false, suffix, EnglishTextProcessor::new, LanguageRegistry.LANGUAGE_DIRECTIVE_EN, "internal/vocabulary/en/", true, false, LanguageProfile.UpdateSource.GITHUB);
    }

    @Test
    @DisplayName("默认语言为中文源语言")
    void defaultsToChineseSourceProfile() {
        LanguageProfile zh = LanguageRegistry.current();
        assertEquals("zh", zh.code());
        assertTrue(zh.sourceLanguage());
        assertEquals("", zh.resourceSuffix());
        assertEquals(List.of(""), zh.keySuffixes());
        assertNull(zh.fallbackTranslationResource());
        assertFalse(zh.appendEnumTokens());
        assertTrue(zh.preferDomesticProviders());
        assertEquals(LanguageProfile.UpdateSource.GITEE, zh.preferredUpdateSource());
        assertTrue(zh.textProcessorFactory().get() instanceof ChineseTextProcessor);
        assertEquals("zh", LanguageRegistry.defaultCode());
        assertEquals(zh, LanguageRegistry.defaultProfile());
        assertEquals("en", LanguageRegistry.fallbackProfile().code());
    }

    @Test
    @DisplayName("英文档案：资源后缀与配置回退顺序")
    void englishProfile() {
        LanguageProfile en = LanguageRegistry.configure("en");
        assertEquals("en", en.code());
        assertFalse(en.sourceLanguage());
        assertEquals("_en", en.resourceSuffix());
        assertEquals(List.of("_en"), en.keySuffixes());
        assertNull(en.fallbackTranslationResource());
        assertTrue(en.appendEnumTokens());
        assertFalse(en.preferDomesticProviders());
        assertEquals(LanguageProfile.UpdateSource.GITHUB, en.preferredUpdateSource());
        assertTrue(en.textProcessorFactory().get() instanceof EnglishTextProcessor);
    }

    @Test
    @DisplayName("未知语言代码回退英文档案，大小写与空白归一化")
    void unknownCodeFallsBackToEnglish() {
        LanguageProfile fallback = LanguageRegistry.configure("xx");
        assertEquals("en", fallback.code());
        assertEquals("en", LanguageRegistry.current().code());
        assertEquals("en", LanguageRegistry.configure(" EN ").code());
    }

    @Test
    @DisplayName("注册新语言后可查询与配置，回退顺序为自身后缀再到英文")
    void registeredLanguageHasOwnSuffixAndEnglishFallback() {
        LanguageProfile ru = fakeLanguage("ru", "_ru");
        LanguageRegistry.registerForTest(ru);

        assertTrue(LanguageRegistry.codes().contains("ru"));
        LanguageProfile configured = LanguageRegistry.configure("ru");
        assertEquals("ru", configured.code());
        assertEquals(List.of("_ru", "_en"), configured.keySuffixes());
        assertEquals("i18n/messages_en.yml", configured.fallbackTranslationResource());
    }

    @Test
    @DisplayName("resetForTest 移除临时语言并恢复中文")
    void resetRestoresChineseAndRemovesTemporaryLanguages() {
        LanguageRegistry.registerForTest(fakeLanguage("ru", "_ru"));
        LanguageRegistry.configure("ru");

        LanguageRegistry.resetForTest();

        assertEquals("zh", LanguageRegistry.current().code());
        assertEquals(List.of("zh", "en"), LanguageRegistry.codes());
    }
}
