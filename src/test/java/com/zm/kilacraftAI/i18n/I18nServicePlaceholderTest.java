package com.zm.kilacraftAI.i18n;

import com.zm.kilacraftAI.KilacraftAI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link I18nService#fillPlaceholders} 占位符契约：顺序 {@code {}} 与索引 {@code {0}/{1}} 兼容，
 * 索引可重复/乱序，缺参数与未识别大括号原样保留。
 *
 * @author Zm_Mmm
 * @since 2026-12-20
 */
class I18nServicePlaceholderTest {

    @AfterEach
    void resetLanguage() {
        LanguageRegistry.resetForTest();
    }

    @Test
    @DisplayName("顺序占位符 {} 保持原有行为")
    void sequentialPlaceholders() {
        assertEquals("a and b", I18nService.fillPlaceholders("{} and {}", "a", "b"));
        assertEquals("a null", I18nService.fillPlaceholders("{} {}", "a", null));
        assertEquals("a {}", I18nService.fillPlaceholders("{} {}", "a"));
        assertEquals("no args {}", I18nService.fillPlaceholders("no args {}"));
    }

    @Test
    @DisplayName("索引占位符可乱序与重复引用")
    void indexedPlaceholdersReorderAndRepeat() {
        assertEquals("B A", I18nService.fillPlaceholders("{1} {0}", "A", "B"));
        assertEquals("A-A-A", I18nService.fillPlaceholders("{0}-{0}-{0}", "A"));
        assertEquals("2 1 3 2", I18nService.fillPlaceholders("{1} {0} {2} {1}", "1", "2", "3"));
    }

    @Test
    @DisplayName("索引越界与未识别大括号原样保留")
    void missingAndMalformedPlaceholdersStayLiteral() {
        assertEquals("A {1}", I18nService.fillPlaceholders("{0} {1}", "A"));
        assertEquals("{abc} A", I18nService.fillPlaceholders("{abc} {}", "A"));
        assertEquals("{", I18nService.fillPlaceholders("{", "A"));
        assertEquals("{10} A", I18nService.fillPlaceholders("{10} {}", "A"));
    }

    @Test
    @DisplayName("翻译模板中的索引占位符按译文语序填充")
    void translatedTemplateUsesIndexedPlaceholders() {
        LanguageRegistry.configure("en");
        KilacraftAI plugin = mock(KilacraftAI.class);
        String yaml = """
                messages:
                  "{} 与 {}": "{1} and {0}"
                """;
        when(plugin.getResource("i18n/messages_en.yml")).thenReturn(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)));
        I18nService i18n = new I18nService(plugin);
        i18n.load();

        assertEquals("B and A", i18n.t("{} 与 {}", "A", "B"));
    }
}
