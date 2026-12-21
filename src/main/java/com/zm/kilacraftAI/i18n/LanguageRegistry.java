package com.zm.kilacraftAI.i18n;

import com.zm.kilacraftAI.common.util.PluginLoggerUtil;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 语言注册表：当前语言的唯一读取入口，也是结构性语言能力的注册处。
 *
 * <p>{@link #current()} 返回不可变 {@link LanguageProfile}，默认源语言中文；唯一写入点是
 * {@code ConfigManager.loadConfig()} 读取 {@code settings.language} 后调用
 * {@link #configure(String)}；启动时 {@code KilacraftAI} 先按安装包默认语言引导一次。新增语言时在此注册一份 profile 并补齐语言资源，审计测试会列出缺口。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-20
 */
public final class LanguageRegistry {

    /**
     * 语言与思考要求指令（中文模式）——所有 LLM 调用的 system 尾部追加（纯静态，不破坏缓存前缀）
     */
    public static final String LANGUAGE_DIRECTIVE_ZH = "[语言与思考要求] 你的思考过程与最终输出必须始终使用中文。思考过程用自己的话简述判断依据，禁止大段逐字复述系统提示、技能描述或 JSON 结构原文（必要时可简短引用关键规则、参数名等精确词汇）；最终回复（含 JSON 输出）只出现在最终输出中，思考过程中不得出现最终输出内容。";

    /**
     * 语言与思考要求指令（英文模式，同 {@link #LANGUAGE_DIRECTIVE_ZH} 语义）
     */
    public static final String LANGUAGE_DIRECTIVE_EN = "[Language & Thinking Requirements] Your reasoning and final output must always be in English. State the basis of your judgments in your own words when thinking; do not reproduce long verbatim excerpts of system prompts, skill descriptions, or JSON structures (brief quotes of key rules, parameter names, or other precise terms are allowed when necessary). The final reply (including any JSON output) must appear only in the final output, never inside your reasoning.";

    private static final String SOURCE_CODE = "zh";
    private static final String DEFAULT_CODE = SOURCE_CODE;
    private static final List<String> BASE_CODES = List.of(SOURCE_CODE, LanguageProfile.FALLBACK_CODE);
    private static final Map<String, LanguageProfile> PROFILES = new LinkedHashMap<>();
    private static volatile LanguageProfile current;

    static {
        PROFILES.put(SOURCE_CODE, new LanguageProfile(SOURCE_CODE, true, ChineseTextProcessor::new, LANGUAGE_DIRECTIVE_ZH, LanguageProfile.SOURCE_VOCABULARY_PREFIX, false, true, LanguageProfile.UpdateSource.GITEE));
        PROFILES.put(LanguageProfile.FALLBACK_CODE, new LanguageProfile(LanguageProfile.FALLBACK_CODE, false, EnglishTextProcessor::new, LANGUAGE_DIRECTIVE_EN, LanguageProfile.FALLBACK_VOCABULARY_PREFIX, true, false, LanguageProfile.UpdateSource.GITHUB));
        current = PROFILES.get(SOURCE_CODE);
    }

    private LanguageRegistry() {
    }

    /**
     * 当前生效的语言档案（代码读取当前语言的唯一入口）
     */
    public static LanguageProfile current() {
        return current;
    }

    /**
     * 默认语言档案（未配置时的源语言）
     */
    public static LanguageProfile defaultProfile() {
        return PROFILES.get(SOURCE_CODE);
    }

    /**
     * 默认语言代码（供配置默认值引用，避免业务类出现语言字面量）
     */
    public static String defaultCode() {
        return DEFAULT_CODE;
    }

    /**
     * 英文回退档案
     */
    public static LanguageProfile fallbackProfile() {
        return PROFILES.get(LanguageProfile.FALLBACK_CODE);
    }

    /**
     * 按语言代码查找档案；未知代码记录 warn 并回退英文档案。
     */
    public static LanguageProfile of(String code) {
        String normalized = code == null ? null : code.trim().toLowerCase(Locale.ROOT);
        LanguageProfile profile = normalized != null ? PROFILES.get(normalized) : null;
        if (profile != null) {
            return profile;
        }
        PluginLoggerUtil.warn("国际化", "未知语言代码: {}，回退为英文", code);
        return fallbackProfile();
    }

    /**
     * 切换当前语言（唯一写入点：{@code ConfigManager.loadConfig()}）
     */
    public static LanguageProfile configure(String code) {
        LanguageProfile profile = of(code);
        current = profile;
        return profile;
    }

    /**
     * 已注册语言代码，供资源覆盖审计遍历
     */
    public static List<String> codes() {
        synchronized (PROFILES) {
            return List.copyOf(PROFILES.keySet());
        }
    }

    /**
     * 测试注册临时语言档案（不进入发布配置；测试结束由 {@link #resetForTest()} 清理）
     */
    static void registerForTest(LanguageProfile profile) {
        synchronized (PROFILES) {
            PROFILES.put(profile.code(), profile);
        }
    }

    /**
     * 测试间恢复默认源语言并移除临时注册的语言
     */
    static void resetForTest() {
        synchronized (PROFILES) {
            PROFILES.keySet().removeIf(code -> !BASE_CODES.contains(code));
        }
        current = defaultProfile();
    }
}
