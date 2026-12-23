package com.zm.kilacraftAI.i18n;

import java.util.function.Supplier;

/**
 * 语言能力档案：把一门语言的代码、分词器、语言指令、词表目录与行为偏好集中在一处。
 *
 * <p>语言只决定读哪一份 JAR 内资源：翻译表 {@code i18n/messages_<lang>.yml}、配置翻译目录 {@code i18n/<lang>/}
 * 与词表目录都按语言代码定位，没有语言后缀文件，也没有语言后缀配置字段。</p>
 *
 * @param code                    语言代码（zh、en、ru …）
 * @param sourceLanguage          是否源语言（中文）：源语言不加载翻译表，直接返回中文 key
 * @param textProcessorFactory    文本处理器工厂
 * @param languageDirective       LLM 语言与思考要求指令
 * @param vocabularyPrefix        内置词汇表资源目录
 * @param appendEnumTokens        是否给音效/粒子枚举补充英文 token 关键词
 * @param preferDomesticProviders 联网搜索 auto 模式是否优先国内供应商
 * @param preferredUpdateSource   更新检查与官方公告的首选源
 * @author Zm_Mmm
 * @since 2026-12-20
 */
public record LanguageProfile(String code, boolean sourceLanguage, Supplier<TextProcessor> textProcessorFactory,
                              String languageDirective, String vocabularyPrefix, boolean appendEnumTokens,
                              boolean preferDomesticProviders, UpdateSource preferredUpdateSource) {

    /**
     * 英文回退语言的代码、翻译表与词汇表目录（统一在此维护，业务代码不得自行拼接）
     */
    public static final String FALLBACK_CODE = "en";
    public static final String FALLBACK_TRANSLATION_RESOURCE = "i18n/messages_en.yml";
    public static final String FALLBACK_VOCABULARY_PREFIX = "internal/vocabulary/en/";
    public static final String SOURCE_VOCABULARY_PREFIX = "internal/vocabulary/";

    /**
     * 配置结构版本 3 之前，功能配置把英文译文写在带这个后缀的字段里。现在不再有这种字段，
     * 它只用来认出旧版生成的功能配置（配置升级据此区分新旧布局），不得用来读取任何配置
     */
    public static final String LEGACY_INLINE_TRANSLATION_SUFFIX = "_en";

    /**
     * 更新检查与官方公告的发布源
     */
    public enum UpdateSource {
        GITEE, GITHUB
    }

    /**
     * 是否英文回退语言
     */
    public boolean isFallback() {
        return FALLBACK_CODE.equals(code);
    }

    /**
     * 内置词汇表缺目录时的回退目录
     */
    public String fallbackVocabularyPrefix() {
        return sourceLanguage ? SOURCE_VOCABULARY_PREFIX : FALLBACK_VOCABULARY_PREFIX;
    }
}
