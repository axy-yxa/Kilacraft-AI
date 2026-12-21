package com.zm.kilacraftAI.i18n;

import java.util.List;
import java.util.function.Supplier;

/**
 * 语言能力档案：把一门语言的代码、资源后缀、分词器、语言指令、词表目录与行为偏好集中在一处。
 *
 * @param code                    语言代码（zh、en、ru …）
 * @param sourceLanguage          是否源语言（中文）：源语言不加载翻译表，直接返回中文 key
 * @param resourceSuffix          资源文件与配置字段后缀（zh 为空串，en 为 _en，ru 为 _ru）
 * @param textProcessorFactory    文本处理器工厂
 * @param languageDirective       LLM 语言与思考要求指令
 * @param vocabularyPrefix        内置词汇表资源目录
 * @param appendEnumTokens        是否给音效/粒子枚举补充英文 token 关键词
 * @param preferDomesticProviders 联网搜索 auto 模式是否优先国内供应商
 * @param preferredUpdateSource   更新检查与官方公告的首选源
 * @author Zm_Mmm
 * @since 2026-12-20
 */
public record LanguageProfile(String code, boolean sourceLanguage, String resourceSuffix,
                              Supplier<TextProcessor> textProcessorFactory, String languageDirective,
                              String vocabularyPrefix, boolean appendEnumTokens, boolean preferDomesticProviders,
                              UpdateSource preferredUpdateSource) {

    /**
     * 英文回退语言代码、资源后缀、翻译表与词汇表目录（统一在此维护，业务代码不得自行拼接）
     */
    public static final String FALLBACK_CODE = "en";
    public static final String FALLBACK_SUFFIX = "_en";
    public static final String FALLBACK_TRANSLATION_RESOURCE = "i18n/messages_en.yml";
    public static final String FALLBACK_VOCABULARY_PREFIX = "internal/vocabulary/en/";
    public static final String SOURCE_VOCABULARY_PREFIX = "internal/vocabulary/";

    /**
     * 更新检查与官方公告的发布源
     */
    public enum UpdateSource {
        GITEE, GITHUB
    }

    /**
     * 配置字段回退后缀顺序：源语言只读基础键；其他语言先读自身后缀，再回退英文。
     */
    public List<String> keySuffixes() {
        if (sourceLanguage) {
            return List.of("");
        }
        if (FALLBACK_SUFFIX.equals(resourceSuffix)) {
            return List.of(FALLBACK_SUFFIX);
        }
        return List.of(resourceSuffix, FALLBACK_SUFFIX);
    }

    /**
     * 非英文目标语言的翻译表回退资源；英文与源语言返回 null。
     */
    public String fallbackTranslationResource() {
        if (sourceLanguage || FALLBACK_SUFFIX.equals(resourceSuffix)) {
            return null;
        }
        return FALLBACK_TRANSLATION_RESOURCE;
    }

    /**
     * 内置词汇表缺目录时的回退目录
     */
    public String fallbackVocabularyPrefix() {
        return sourceLanguage ? SOURCE_VOCABULARY_PREFIX : FALLBACK_VOCABULARY_PREFIX;
    }
}
