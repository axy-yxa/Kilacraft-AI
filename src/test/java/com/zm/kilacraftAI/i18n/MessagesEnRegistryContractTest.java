package com.zm.kilacraftAI.i18n;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 翻译表登记契约：主源码里以字面量（或同文件的字符串常量）交给翻译通道的中文，必须在
 * {@code messages_en.yml} 里登记，否则非中文服会静默回退成中文。
 *
 * <p>覆盖的通道：{@code PluginLoggerUtil} 的模块名与消息模板、{@code I18nService.tr} 的键、
 * 自动翻译参数的 {@code SkillResult} 工厂。全角标点单独算键——「：」「（）」不经翻译会留在英文输出里。
 * 经变量、枚举取值、方法返回值间接进入翻译的键不在扫描范围内。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
class MessagesEnRegistryContractTest {

    private static final Path MESSAGES_EN = Paths.get("src/main/resources/i18n/messages_en.yml");
    private static final Path MAIN_SOURCES = Paths.get("src/main/java");
    /**
     * 汉字与全角标点：两者都是要翻译的内容
     */
    private static final Pattern TRANSLATABLE = Pattern.compile("[\\u4e00-\\u9fff\\u3000-\\u303f\\uff00-\\uffef]");
    private static final Pattern CJK = Pattern.compile("[\\u4e00-\\u9fff]");
    private static final String LITERAL = "\"((?:[^\"\\\\]|\\\\.)*)\"";
    private static final Pattern CALL_START = Pattern.compile(
            "(PluginLoggerUtil\\.(?:info|warn|debug|error)|(?<![\\w.])I18nService\\.tr"
                    + "|SkillResult\\.(?:success|failure|needInfo)|SkillResultFormatter\\.skipped"
                    + "|String\\.format|\\.formatted)\\(");
    private static final Pattern CONSTANT = Pattern.compile("\\bString\\s+(\\w+)\\s*=\\s*" + LITERAL);
    /**
     * 只由一个全角标点组成的字面量
     */
    private static final Pattern BARE_PUNCTUATION = Pattern.compile("\"([\\u3000-\\u303f\\uff00-\\uffef])\"");

    private static Set<String> keysOf(String section) throws IOException {
        try (InputStream in = Files.newInputStream(MESSAGES_EN)) {
            Object node = new Yaml().load(in);
            assertTrue(node instanceof Map, "messages_en.yml 顶层不是映射");
            Object child = ((Map<?, ?>) node).get(section);
            assertTrue(child instanceof Map, "messages_en.yml 缺少 " + section + " 段");
            Set<String> keys = new TreeSet<>();
            for (Object key : ((Map<?, ?>) child).keySet()) {
                keys.add(String.valueOf(key));
            }
            return keys;
        }
    }

    private List<Path> mainSources() throws IOException {
        try (Stream<Path> files = Files.walk(MAIN_SOURCES)) {
            return files.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        }
    }

    @Test
    @DisplayName("日志模块名都登记在 modules 段")
    void everyLogModuleNameIsRegistered() throws IOException {
        Set<String> registered = keysOf("modules");
        Map<String, String> missing = new TreeMap<>();
        for (Source file : sources()) {
            for (Call call : file.calls()) {
                if (call.logger() && call.arguments().size() >= 2) {
                    String module = file.value(call.arguments().get(0));
                    if (module != null && TRANSLATABLE.matcher(module).find() && !registered.contains(module)) {
                        missing.put(module, file.path());
                    }
                }
            }
        }
        assertTrue(missing.isEmpty(), () -> "messages_en.yml 的 modules 段缺少日志模块名：\n" + describe(missing));
    }

    @Test
    @DisplayName("tr 的键、日志的消息模板、交给 SkillResult 工厂的中文都登记在 messages 段")
    void everyLiteralTranslationKeyIsRegistered() throws IOException {
        Set<String> registered = keysOf("messages");
        Map<String, String> missing = new TreeMap<>();
        for (Source file : sources()) {
            for (Call call : file.calls()) {
                if (call.format()) {
                    // String.format 的模板另有一条用例
                    continue;
                }
                String key;
                if (call.logger()) {
                    // 单实参整条是消息；两个及以上实参时首参是模块名、第二个是消息模板
                    key = call.arguments().size() == 1 ? file.value(call.arguments().get(0)) : file.value(call.arguments().get(1));
                } else {
                    key = file.value(call.arguments().get(0));
                }
                if (key != null && TRANSLATABLE.matcher(key).find() && !registered.contains(key)) {
                    missing.put(key, file.path());
                }
            }
        }
        assertTrue(missing.isEmpty(), () -> "messages_en.yml 的 messages 段缺少这些键：\n" + describe(missing));
    }

    @Test
    @DisplayName("单个全角标点要么经 I18nService.tr，要么只是被处理的数据")
    void barePunctuationAlwaysGoesThroughTranslation() throws IOException {
        Map<String, String> offenders = new TreeMap<>();
        for (Path file : mainSources()) {
            String code = stripComments(Files.readString(file, StandardCharsets.UTF_8));
            Matcher m = BARE_PUNCTUATION.matcher(code);
            while (m.find()) {
                String before = code.substring(Math.max(0, m.start() - 40), m.start()).stripTrailing();
                // 紧邻的调用形式：xxx( —— 看括号前面是谁
                String callee = before.endsWith("(") ? before.substring(0, before.length() - 1).stripTrailing() : "";
                boolean translated = callee.endsWith("I18nService.tr");
                boolean inspected = STREAM.matcher(callee).matches();
                if (!translated && !inspected) {
                    offenders.putIfAbsent("\"" + m.group(1) + "\"", file.toString());
                }
            }
        }
        assertTrue(offenders.isEmpty(), () -> "这些全角标点没有经 I18nService.tr，英文输出里会原样留下：\n" + describe(offenders));
    }

    /**
     * 把标点当数据检查的方法：判断、切分、替换，不产生输出
     */
    private static final Pattern STREAM = Pattern.compile(
            ".*\\.(?:endsWith|startsWith|contains|equals|equalsIgnoreCase|split|replace|replaceAll|indexOf|lastIndexOf|charAt|trim)$");

    @Test
    @DisplayName("String.format 的中文模板都已登记（先翻译模板再填值）")
    void everyStringFormatTemplateIsRegistered() throws IOException {
        Set<String> registered = keysOf("messages");
        Map<String, String> missing = new TreeMap<>();
        for (Source file : sources()) {
            for (Call call : file.calls()) {
                if (call.format()) {
                    String key = file.value(call.arguments().get(0));
                    if (key != null && CJK.matcher(key).find() && !registered.contains(key)) {
                        missing.put(key, file.path());
                    }
                }
            }
        }
        assertTrue(missing.isEmpty(), () -> "String.format 直接用了未登记的中文模板：\n" + describe(missing));
    }

    private static String describe(Map<String, String> missing) {
        StringBuilder sb = new StringBuilder();
        missing.forEach((key, file) -> sb.append("  \"").append(key).append("\" ← ").append(file).append('\n'));
        return sb.toString();
    }

    private List<Source> sources() throws IOException {
        List<Source> result = new ArrayList<>();
        for (Path file : mainSources()) {
            result.add(new Source(file.toString(), stripComments(Files.readString(file, StandardCharsets.UTF_8))));
        }
        return result;
    }

    /**
     * 一个源码文件：去掉注释后的代码与其中的翻译通道调用
     */
    private record Source(String path, String code) {

        List<Call> calls() {
            List<Call> result = new ArrayList<>();
            Matcher m = CALL_START.matcher(code);
            while (m.find()) {
                String marker = m.group(1);
                List<String> arguments = arguments(code, m.end() - 1);
                if (!arguments.isEmpty()) {
                    boolean format = marker.equals("String.format") || marker.endsWith(".formatted");
                    result.add(new Call(marker.startsWith("PluginLoggerUtil"), format, arguments));
                }
            }
            return result;
        }

        /** 实参是字符串字面量或同文件的字符串常量时取其值，其余返回 null */
        String value(String argument) {
            Matcher literal = Pattern.compile("^\\s*" + LITERAL + "\\s*$").matcher(argument);
            if (literal.matches()) {
                return unescape(literal.group(1));
            }
            Matcher identifier = Pattern.compile("^\\s*([A-Za-z_]\\w*)\\s*$").matcher(argument);
            if (identifier.matches()) {
                Matcher constants = CONSTANT.matcher(code);
                while (constants.find()) {
                    if (constants.group(1).equals(identifier.group(1))) {
                        return unescape(constants.group(2));
                    }
                }
            }
            return null;
        }
    }

    private record Call(boolean logger, boolean format, List<String> arguments) {
    }

    /**
     * 取左括号后的全部顶层实参文本（跳过字符串与嵌套括号）
     */
    private static List<String> arguments(String code, int openIndex) {
        List<String> args = new ArrayList<>();
        int depth = 0;
        int i = openIndex + 1;
        int start = i;
        int n = code.length();
        while (i < n) {
            char c = code.charAt(i);
            if (c == '"') {
                if (code.startsWith("\"\"\"", i)) {
                    int end = code.indexOf("\"\"\"", i + 3);
                    i = end < 0 ? n : end + 3;
                    continue;
                }
                i++;
                while (i < n && code.charAt(i) != '"') {
                    i += code.charAt(i) == '\\' ? 2 : 1;
                }
                i++;
                continue;
            }
            if (c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == ')' || c == ']' || c == '}') {
                if (depth == 0) {
                    args.add(code.substring(start, i));
                    return args;
                }
                depth--;
            } else if (c == ',' && depth == 0) {
                args.add(code.substring(start, i));
                start = i + 1;
            }
            i++;
        }
        args.add(code.substring(start));
        return args;
    }

    private static String unescape(String literal) {
        StringBuilder sb = new StringBuilder(literal.length());
        for (int i = 0; i < literal.length(); i++) {
            char c = literal.charAt(i);
            if (c == '\\' && i + 1 < literal.length()) {
                i++;
                sb.append(switch (literal.charAt(i)) {
                    case 'n' -> '\n';
                    case 't' -> '\t';
                    case 'r' -> '\r';
                    default -> literal.charAt(i);
                });
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 把注释换成空格（字符串、字符与文本块原样保留），Javadoc 里的示例不会被当成调用
     */
    private static String stripComments(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int i = 0;
        int n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                int end = src.indexOf('\n', i);
                end = end < 0 ? n : end;
                out.append(" ".repeat(end - i));
                i = end;
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                int end = src.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                for (int j = i; j < end; j++) {
                    out.append(src.charAt(j) == '\n' ? '\n' : ' ');
                }
                i = end;
            } else if (c == '"' && src.startsWith("\"\"\"", i)) {
                int end = src.indexOf("\"\"\"", i + 3);
                end = end < 0 ? n : end + 3;
                out.append(src, i, end);
                i = end;
            } else if (c == '"' || c == '\'') {
                int end = i + 1;
                while (end < n && src.charAt(end) != c) {
                    end += src.charAt(end) == '\\' ? 2 : 1;
                }
                // 字符字面量换成不含引号的占位：'"' 会让字符串正则错配
                out.append(c == '"' ? src.substring(i, Math.min(end + 1, n)) : "' '");
                i = end + 1;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }
}
