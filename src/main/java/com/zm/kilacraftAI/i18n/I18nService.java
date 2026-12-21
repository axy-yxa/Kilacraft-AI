package com.zm.kilacraftAI.i18n;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 国际化服务：翻译表运行时与静态翻译门面。
 *
 * <p>当前语言及其资源后缀、回退语言、语言能力统一由 {@link LanguageRegistry#current()} 决定；
 * 本类只负责按当前语言读取并缓存 JAR 内 {@code i18n/messages_<lang>.yml} 翻译表、按 key 查表
 * （未命中时回退英文表，再回退中文原文）、填充占位符，以及提供 {@code tr(...)} 静态调用入口。</p>
 *
 * <p>中文（源语言）不加载翻译表，所有查询直接返回原文。翻译表以不可变快照整体发布，
 * 读取或解析失败时保留上一次成功加载的表。纯翻译表只从 JAR 读取，不读写数据目录。</p>
 *
 * @author Zm_Mmm
 * @since 2026-04-21
 */
public final class I18nService {

    /**
     * 插件实例（用于读取 JAR 内的翻译资源）
     */
    private final KilacraftAI plugin;

    /**
     * 翻译表快照：volatile 引用一次性发布，reader 只读同一快照，避免 reload 期间模块名与消息来自两版。
     */
    private volatile Tables tables = Tables.EMPTY;

    /**
     * 一次性发布的翻译表快照：当前语言表与英文回退表
     */
    private record Tables(Map<String, String> modules, Map<String, String> messages,
                          Map<String, String> fallbackModules, Map<String, String> fallbackMessages) {
        private static final Tables EMPTY = new Tables(Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap());
    }

    /**
     * 单个翻译包解析结果（一份 YAML 的 modules/messages 段）
     */
    private record Translation(Map<String, String> modules, Map<String, String> messages) {
        private static final Translation EMPTY = new Translation(Collections.emptyMap(), Collections.emptyMap());
    }

    /**
     * 构造函数
     *
     * @param plugin 插件实例
     */
    public I18nService(KilacraftAI plugin) {
        this.plugin = plugin;
    }

    /**
     * 按当前语言档案加载翻译表（插件启动与 {@link #reload()} 调用）。
     *
     * <p>源语言直接清空翻译表，查询原样返回中文；其他语言只从 JAR 资源读取
     * {@code i18n/messages_<lang>.yml}，并按语言档案的回退资源加载英文表。
     * 读取或解析异常时保留上一次成功加载的表，不因 reload 失败清空已有翻译。</p>
     */
    public void load() {
        LanguageProfile profile = LanguageRegistry.current();
        if (profile.sourceLanguage()) {
            // 中文模式：清空翻译表，所有 t() 直接返回原文
            this.tables = Tables.EMPTY;
            PluginLoggerUtil.info("国际化", "当前语言：中文");
            return;
        }

        String fileName = "i18n/messages_" + profile.code() + ".yml";
        try {
            Translation main = readTranslation(fileName);
            if (main == null) {
                PluginLoggerUtil.warn("国际化", "翻译包不存在: {}，将回退为中文原文", fileName);
            }

            Translation fallback = Translation.EMPTY;
            String fallbackResource = profile.fallbackTranslationResource();
            if (fallbackResource != null) {
                Translation en = readTranslation(fallbackResource);
                if (en != null) {
                    fallback = en;
                }
            }

            this.tables = new Tables(main != null ? main.modules() : Collections.emptyMap(), main != null ? main.messages() : Collections.emptyMap(), fallback.modules(), fallback.messages());
        } catch (Exception e) {
            // 读取/解析失败时保留上一次成功加载的表，不在 reload 期间清空已有翻译
            PluginLoggerUtil.error("国际化", I18nService.tr("加载翻译包失败: {}", fileName), e);
        }

        PluginLoggerUtil.info("国际化", "当前语言：{}", profile.code());
    }

    /**
     * 按当前语言档案重新加载翻译表（供配置热重载调用）
     */
    public void reload() {
        load();
    }

    /**
     * 翻译日志模块名。
     * <p>源语言直接返回 module；其他语言按“当前语言表 → 英文回退表”查询，仍未命中时返回原文。</p>
     *
     * @param module 模块名（中文原文）
     * @return 翻译后的模块名
     */
    public String tModule(String module) {
        if (LanguageRegistry.current().sourceLanguage() || module == null) return module;
        Tables snapshot = tables;
        String translated = snapshot.modules().get(module);
        if (translated == null) {
            translated = snapshot.fallbackModules().get(module);
        }
        return translated != null ? translated : module;
    }

    /**
     * 翻译消息（无参数）。
     * <p>源语言直接返回 message；其他语言按“当前语言表 → 英文回退表”查询，仍未命中时返回原文。</p>
     *
     * @param message 消息文本（中文原文）
     * @return 翻译后的消息
     */
    public String t(String message) {
        if (LanguageRegistry.current().sourceLanguage() || message == null) return message;
        Tables snapshot = tables;
        String translated = snapshot.messages().get(message);
        if (translated == null) {
            translated = snapshot.fallbackMessages().get(message);
        }
        return translated != null ? translated : message;
    }

    /**
     * 翻译消息并填充占位符（带模板参数）。
     * <p>源语言直接使用原模板填充；其他语言先按“当前语言表 → 英文回退表”翻译模板，
     * 仍未命中时使用原模板，再填充 {@code {}} / {@code {0}} / {@code {1}} 等占位符。</p>
     *
     * @param template 消息模板（中文原文，可含占位符）
     * @param args     模板参数
     * @return 翻译并填充参数后的消息
     */
    public String t(String template, Object... args) {
        if (template == null) return null;
        if (args == null || args.length == 0) return t(template);

        // 查表翻译模板
        String translatedTemplate;
        if (LanguageRegistry.current().sourceLanguage()) {
            translatedTemplate = template;
        } else {
            Tables snapshot = tables;
            translatedTemplate = snapshot.messages().get(template);
            if (translatedTemplate == null) {
                translatedTemplate = snapshot.fallbackMessages().get(template);
            }
            if (translatedTemplate == null) {
                translatedTemplate = template;
            }
        }

        // 填充占位符（顺序 {} 与索引 {n}）
        return fillPlaceholders(translatedTemplate, args);
    }

    /**
     * 获取当前插件持有的翻译服务实例；插件未初始化时返回 {@code null}
     *
     * @return I18nService 实例，可能为 null
     */
    private static I18nService getInstance() {
        KilacraftAI plugin = KilacraftAI.getInstance();
        return plugin != null ? plugin.getI18nService() : null;
    }

    /**
     * 静态便捷方法：翻译消息（无参数）。插件或服务未就绪时原样返回 message。
     *
     * @param message 消息文本（中文原文）
     * @return 翻译后的消息
     */
    public static String tr(String message) {
        I18nService i18n = getInstance();
        return i18n != null ? i18n.t(message) : message;
    }

    /**
     * 静态便捷方法：翻译消息并填充占位符。插件或服务未就绪时直接按原模板填充占位符。
     *
     * @param template 消息模板（中文原文，可含占位符）
     * @param args     模板参数
     * @return 翻译并填充参数后的消息
     */
    public static String tr(String template, Object... args) {
        I18nService i18n = getInstance();
        return i18n != null ? i18n.t(template, args) : fillPlaceholders(template, args);
    }

    /**
     * 静态便捷方法：翻译日志模块名。插件或服务未就绪时原样返回 module。
     *
     * @param module 模块名（中文原文）
     * @return 翻译后的模块名
     */
    public static String trModule(String module) {
        I18nService i18n = getInstance();
        return i18n != null ? i18n.tModule(module) : module;
    }

    /**
     * 填充占位符：{@code {}} 按顺序替换，{@code {0}}/{@code {1}}… 按参数下标替换（可重复、可乱序）。
     * <p>参数不够时保留占位符原文；未识别的大括号原样保留。</p>
     *
     * @param template 模板字符串
     * @param args     参数数组
     * @return 填充后的字符串
     */
    static String fillPlaceholders(String template, Object... args) {
        if (template == null || args == null || args.length == 0) return template;

        StringBuilder sb = new StringBuilder(template.length() + 64);
        int argIndex = 0;
        int i = 0;
        int len = template.length();

        while (i < len) {
            char c = template.charAt(i);
            if (c == '{') {
                if (i + 1 < len && template.charAt(i + 1) == '}') {
                    // 顺序占位符 {}
                    if (argIndex < args.length) {
                        sb.append(args[argIndex] != null ? args[argIndex].toString() : "null");
                        argIndex++;
                    } else {
                        sb.append("{}");
                    }
                    i += 2;
                    continue;
                }
                int close = -1;
                for (int j = i + 1; j < len; j++) {
                    char d = template.charAt(j);
                    if (d == '}') {
                        close = j;
                        break;
                    }
                    if (d < '0' || d > '9') {
                        break;
                    }
                }
                if (close > i + 1) {
                    String digits = template.substring(i + 1, close);
                    try {
                        int index = Integer.parseInt(digits);
                        if (index < args.length) {
                            sb.append(args[index] != null ? args[index].toString() : "null");
                        } else {
                            sb.append(template, i, close + 1);
                        }
                    } catch (NumberFormatException e) {
                        sb.append(template, i, close + 1);
                    }
                    i = close + 1;
                    continue;
                }
            }
            sb.append(c);
            i++;
        }

        return sb.toString();
    }

    /**
     * 从 JAR 资源读取翻译表。
     * <p>使用 SnakeYAML 直接解析，避免 Bukkit MemorySection 将键中的 '.' 视为路径分隔符
     * 导致空路径异常（如键包含 "..." 等连续点号时）。</p>
     *
     * @param resourcePath JAR 内资源路径
     * @return 翻译表；资源不存在时返回 null；内容非映射时返回空表；解析失败抛出异常
     */
    private Translation readTranslation(String resourcePath) throws IOException {
        InputStream resource = plugin.getResource(resourcePath);
        if (resource == null) {
            return null;
        }
        try (InputStream is = resource) {
            Object root = new Yaml().load(is);
            if (!(root instanceof Map<?, ?> rootMap)) {
                return Translation.EMPTY;
            }
            return new Translation(readSection(rootMap.get("modules")), readSection(rootMap.get("messages")));
        }
    }

    /**
     * 读取 modules 或 messages 段为不可变映射；缺失或非映射时返回空表
     */
    private static Map<String, String> readSection(Object section) {
        if (!(section instanceof Map<?, ?> map)) {
            return Collections.emptyMap();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                result.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
            }
        }
        return Collections.unmodifiableMap(result);
    }

    /**
     * 获取当前时间字符串，按当前语言档案格式化（不含前缀标签）。
     * <p>用于注入 LLM 提示词，帮助 LLM 感知实时时间以进行精确搜索和上下文判断。
     * 精确到分钟——省略秒数提升提示词缓存的分钟级命中率。</p>
     * <p>返回纯时间值，标签（如「【当前时间（系统自动注入）】」）由调用方自行追加，避免文案耦合。</p>
     *
     * @return 如 "2026年7月24日 20:53 CST" / "2026-07-24 20:53 CST"
     */
    public static String getCurrentTimeString() {
        ZoneId zone = ZoneId.systemDefault();
        ZonedDateTime now = ZonedDateTime.now(zone);
        DateTimeFormatter fmt;
        if (LanguageRegistry.current().sourceLanguage()) {
            fmt = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm", Locale.CHINESE);
        } else {
            fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ENGLISH);
        }
        return now.format(fmt) + " " + zone.getDisplayName(TextStyle.SHORT, Locale.ENGLISH);
    }
}
