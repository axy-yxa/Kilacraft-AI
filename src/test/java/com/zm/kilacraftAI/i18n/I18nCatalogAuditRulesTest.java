package com.zm.kilacraftAI.i18n;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 翻译目录比对规则的正反例：缺译文、多出路径、类型不符、占位符不一致、英文译文残留汉字各自落到对应的报告标签；
 * URL 这类不含汉字的叶子不必翻译，豁免清单里的路径不因含汉字被报告。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class I18nCatalogAuditRulesTest {

    private static Map<String, Object> leaves(Object... pairs) {
        Map<String, Object> leaves = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            leaves.put((String) pairs[i], pairs[i + 1]);
        }
        return leaves;
    }

    private final Map<String, Object> base = leaves("title", "标题 {count}", "items", Arrays.asList("一", "二"), "width", 30, "url", "https://example.com", "legacy_en", "已内嵌的英文", "llm.yml.prompt", "提示词 {name}");

    @Test
    @DisplayName("译文齐全、类型一致、占位符一致时没有任何发现")
    void completeCatalogHasNoFindings() {
        Map<String, Object> catalog = leaves("title", "Title {count}", "items", Arrays.asList("one", "two"), "width", 64, "llm.yml.prompt", "Prompt {name}");

        I18nLanguageCoverageTest.CatalogFindings findings = I18nLanguageCoverageTest.auditCatalog("i18n/en/", "demo.yml", base, catalog, true);

        assertTrue(findings.all().isEmpty(), findings.all().toString());
    }

    @Test
    @DisplayName("译文文件不存在：按必翻叶子数报告缺失；译文里缺某个必翻叶子时逐个列出")
    void missingTranslationsAreReported() {
        I18nLanguageCoverageTest.CatalogFindings absent = I18nLanguageCoverageTest.auditCatalog("i18n/ru/", "demo.yml", base, null, false);

        // 必翻项：title、items、llm.yml.prompt；width 只有在 output.yml 的显式清单里才必翻，url 与内嵌译文不算
        assertEquals(List.of("i18n/ru/demo.yml 不存在（缺少 3 个必翻叶子）"), absent.missing());

        I18nLanguageCoverageTest.CatalogFindings partial = I18nLanguageCoverageTest.auditCatalog("i18n/ru/", "demo.yml", base, leaves("title", "Заголовок {count}"), false);

        assertEquals(List.of("i18n/ru/demo.yml 缺少键 items", "i18n/ru/demo.yml 缺少键 llm.yml.prompt"), partial.missing());
    }

    @Test
    @DisplayName("基线没有的路径是失效键；类型不符、占位符不一致、英文译文残留汉字各落各的标签")
    void staleTypePlaceholderAndHanAreSeparated() {
        Map<String, Object> catalog = leaves("removed", "Stale", "width", "wide", "title", "Title", "items", Arrays.asList("未翻译", "two"), "url", "https://example.net");

        I18nLanguageCoverageTest.CatalogFindings findings = I18nLanguageCoverageTest.auditCatalog("i18n/en/", "demo.yml", base, catalog, true);

        assertEquals(List.of("i18n/en/demo.yml 的 removed 在基线中不存在"), findings.stale());
        assertEquals(List.of("i18n/en/demo.yml 的 width 类型不一致：基线 number，译文 string"), findings.typeMismatch());
        assertEquals(List.of("i18n/en/demo.yml 的 title 占位符不一致：基线 [{count}]，译文 []"), findings.placeholderMismatch());
        assertEquals(List.of("i18n/en/demo.yml 的 items 的英文译文仍含汉字"), findings.translatable());
    }

    @Test
    @DisplayName("豁免清单里的路径允许英文译文含汉字，非英文语言不检查汉字")
    void cjkExemptionsApply() {
        Map<String, Object> base = leaves("agent.prompts.system_prompt", "系统提示词", "other", "其他");
        Map<String, Object> catalog = leaves("agent.prompts.system_prompt", "Prompt（备注：保留）", "other", "Other（备注：保留）");

        I18nLanguageCoverageTest.CatalogFindings findings = I18nLanguageCoverageTest.auditCatalog("i18n/en/", "llm.yml", base, catalog, true);

        assertEquals(List.of("i18n/en/llm.yml 的 other 的英文译文仍含汉字"), findings.translatable());
        assertTrue(I18nLanguageCoverageTest.auditCatalog("i18n/ja/", "llm.yml", base, catalog, false).translatable().isEmpty());
    }
}
