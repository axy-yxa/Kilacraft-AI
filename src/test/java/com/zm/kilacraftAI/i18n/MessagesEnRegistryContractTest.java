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
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 翻译表登记契约：主源码里以字面量（或字符串常量）交给翻译通道的中文，必须在
 * {@code messages_en.yml} 里登记，否则非中文服会静默回退成中文。
 *
 * <p>覆盖的通道：{@code PluginLoggerUtil} 的模块名与消息模板、{@code I18nService.tr} 的键、
 * 自动翻译参数的 {@code SkillResult} 工厂、{@code String.format} 模板。全角标点单独算键——
 * 「：」「（）」不经翻译会留在英文输出里。经变量、枚举取值、方法返回值间接进入翻译的键不在
 * 静态解析范围内，会以 {@code DYNAMIC_*} 记入审计报告供人工检查。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
class MessagesEnRegistryContractTest {

    private static final Path MESSAGES_EN = Paths.get("src/main/resources/i18n/messages_en.yml");
    private static final Path RESOURCES = Paths.get("src/main/resources");
    private static final Pattern FORMAT_SPEC = Pattern.compile("%[sd]");
    private static final Pattern INDEX_PLACEHOLDER = Pattern.compile("\\{(\\d+)\\}");

    private static I18nSourceScanner.ScanResult scan() throws IOException {
        return I18nSourceScanner.scan();
    }

    private static Map<String, String> section(String name) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        try (InputStream in = Files.newInputStream(MESSAGES_EN)) {
            Object node = new Yaml().load(in);
            assertTrue(node instanceof Map, "messages_en.yml 顶层不是映射");
            Object child = ((Map<?, ?>) node).get(name);
            assertTrue(child instanceof Map, "messages_en.yml 缺少 " + name + " 段");
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) child).entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    values.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
                }
            }
        }
        return values;
    }

    private static String entry(I18nSourceScanner.CallSite call, String key) {
        return call.location() + " :: \"" + display(key) + "\" | " + call.context();
    }

    private static String display(String value) {
        return value.replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String describe(List<String> entries) {
        return String.join("\n", entries);
    }

    @Test
    @DisplayName("日志模块名都登记在 modules 段")
    void everyLogModuleNameIsRegistered() throws IOException {
        Map<String, String> modules = section("modules");
        List<String> missing = new ArrayList<>();
        List<String> dynamic = new ArrayList<>();
        for (I18nSourceScanner.CallSite call : scan().callsOf(I18nSourceScanner.CallKind.LOG)) {
            if (call.rawModule() == null) {
                continue;
            }
            if (call.dynamicModule()) {
                dynamic.add(call.location() + " :: " + call.rawModule() + " | " + call.context());
                continue;
            }
            if (I18nSourceScanner.TRANSLATABLE.matcher(call.module()).find() && !modules.containsKey(call.module())) {
                missing.add(entry(call, call.module()));
            }
        }
        I18nAuditReport.put("MISSING_MODULE", missing);
        I18nAuditReport.put("DYNAMIC_LOG_MODULE", dynamic);
        assertTrue(missing.isEmpty(), () -> "messages_en.yml 的 modules 段缺少日志模块名：\n" + describe(missing));
    }

    @Test
    @DisplayName("tr 的键、日志的消息模板、交给 SkillResult 工厂的中文都登记在 messages 段")
    void everyLiteralTranslationKeyIsRegistered() throws IOException {
        Set<String> registered = section("messages").keySet();
        List<String> missingTr = new ArrayList<>();
        List<String> missingLog = new ArrayList<>();
        List<String> missingFactory = new ArrayList<>();
        List<String> dynamicTr = new ArrayList<>();
        List<String> dynamicLog = new ArrayList<>();
        for (I18nSourceScanner.CallSite call : scan().calls()) {
            switch (call.kind()) {
                case TR -> {
                    if (call.dynamicKey()) {
                        dynamicTr.add(call.location() + " :: " + call.rawKey() + " | " + call.context());
                    } else if (I18nSourceScanner.TRANSLATABLE.matcher(call.key()).find() && !registered.contains(call.key())) {
                        missingTr.add(entry(call, call.key()));
                    }
                }
                case LOG -> {
                    if (call.dynamicKey()) {
                        // 已经是 I18nService.tr(...) 的实参由内层 tr 调用单独检查，不重复记为动态
                        if (!call.rawKey().contains("I18nService.tr(")) {
                            dynamicLog.add(call.location() + " :: " + call.rawKey() + " | " + call.context());
                        }
                    } else if (I18nSourceScanner.TRANSLATABLE.matcher(call.key()).find() && !registered.contains(call.key())) {
                        missingLog.add(entry(call, call.key()));
                    }
                }
                case SKILL_RESULT -> {
                    if (!call.dynamicKey() && I18nSourceScanner.TRANSLATABLE.matcher(call.key()).find() && !registered.contains(call.key())) {
                        missingFactory.add(entry(call, call.key()));
                    }
                }
                default -> {
                }
            }
        }
        I18nAuditReport.put("MISSING_TR_KEY", missingTr);
        I18nAuditReport.put("MISSING_LOG_KEY", missingLog);
        I18nAuditReport.put("MISSING_FACTORY_KEY", missingFactory);
        I18nAuditReport.put("DYNAMIC_TR_KEY", dynamicTr);
        I18nAuditReport.put("DYNAMIC_LOG_KEY", dynamicLog);
        List<String> all = new ArrayList<>();
        all.addAll(missingTr);
        all.addAll(missingLog);
        all.addAll(missingFactory);
        assertTrue(all.isEmpty(), () -> "messages_en.yml 的 messages 段缺少这些键：\n" + describe(all));
    }

    @Test
    @DisplayName("单个全角标点要么经 I18nService.tr，要么只是被处理的数据")
    void barePunctuationAlwaysGoThroughTranslation() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (I18nSourceScanner.CallSite call : scan().callsOf(I18nSourceScanner.CallKind.BARE_PUNCTUATION)) {
            offenders.add(entry(call, call.key()));
        }
        I18nAuditReport.put("BARE_PUNCTUATION", offenders);
        assertTrue(offenders.isEmpty(), () -> "这些全角标点没有经 I18nService.tr，英文输出里会原样留下：\n" + describe(offenders));
    }

    @Test
    @DisplayName("String.format 的中文模板都已登记（先翻译模板再填值）")
    void everyStringFormatTemplateIsRegistered() throws IOException {
        Set<String> registered = section("messages").keySet();
        List<String> missing = new ArrayList<>();
        for (I18nSourceScanner.CallSite call : scan().callsOf(I18nSourceScanner.CallKind.FORMAT)) {
            if (!call.dynamicKey() && I18nSourceScanner.CJK.matcher(call.key()).find() && !registered.contains(call.key())) {
                missing.add(entry(call, call.key()));
            }
        }
        I18nAuditReport.put("MISSING_FORMAT_KEY", missing);
        assertTrue(missing.isEmpty(), () -> "String.format 直接用了未登记的中文模板：\n" + describe(missing));
    }

    @Test
    @DisplayName("英文译文占位符与中文 key 一致，且不含中文或全角标点")
    void everyEnglishValueMatchesPlaceholders() throws IOException {
        Map<String, String> messages = section("messages");
        Map<String, String> modules = section("modules");
        List<String> mismatches = new ArrayList<>();
        List<String> translatable = new ArrayList<>();
        for (Map.Entry<String, String> entry : messages.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            int keyBraces = count(key, "{}");
            int valueBraces = count(value, "{}");
            List<String> keyFormats = formatSpecs(key);
            List<String> valueFormats = formatSpecs(value);
            Map<Integer, Integer> keyIndexes = indexPlaceholders(key);
            Map<Integer, Integer> valueIndexes = indexPlaceholders(value);
            if (keyBraces != valueBraces || !keyFormats.equals(valueFormats) || !keyIndexes.equals(valueIndexes)) {
                mismatches.add("\"" + display(key) + "\" => \"" + display(value) + "\" (braces " + keyBraces + " -> " + valueBraces + ", formats " + keyFormats + " -> " + valueFormats + ", indexes " + keyIndexes + " -> " + valueIndexes + ")");
            }
            if (I18nSourceScanner.TRANSLATABLE.matcher(value).find()) {
                translatable.add("\"" + display(key) + "\" => \"" + display(value) + "\"");
            }
        }
        for (Map.Entry<String, String> entry : modules.entrySet()) {
            if (I18nSourceScanner.TRANSLATABLE.matcher(entry.getValue()).find()) {
                translatable.add("modules: \"" + display(entry.getKey()) + "\" => \"" + display(entry.getValue()) + "\"");
            }
        }
        I18nAuditReport.put("PLACEHOLDER_MISMATCH", mismatches);
        I18nAuditReport.put("ENGLISH_VALUE_TRANSLATABLE", translatable);
        List<String> all = new ArrayList<>();
        all.addAll(mismatches);
        all.addAll(translatable);
        assertTrue(all.isEmpty(), () -> "messages_en.yml 的英文译文占位符不一致或含有中文/全角标点：\n" + describe(all));
    }

    @Test
    @DisplayName("翻译表里没有被源码或其他资源引用的失效键（仅写入报告）")
    void staleTranslationKeysAreReported() throws IOException {
        I18nSourceScanner.ScanResult result = scan();
        Set<String> literals = result.literals();
        List<String> resourceTexts = new ArrayList<>();
        try (Stream<Path> files = Files.walk(RESOURCES)) {
            List<Path> paths = files.filter(Files::isRegularFile).filter(p -> !p.toAbsolutePath().normalize().equals(MESSAGES_EN.toAbsolutePath().normalize())).sorted().toList();
            for (Path path : paths) {
                try {
                    resourceTexts.add(Files.readString(path, StandardCharsets.UTF_8));
                } catch (IOException ignored) {
                    // 二进制或不可读资源不参与文本匹配
                }
            }
        }
        List<String> stale = new ArrayList<>();
        Set<String> keys = new TreeSet<>(section("messages").keySet());
        for (String key : keys) {
            if (literals.contains(key)) {
                continue;
            }
            boolean foundInResource = false;
            for (String text : resourceTexts) {
                if (text.contains(key) || text.contains(escapeYaml(key))) {
                    foundInResource = true;
                    break;
                }
            }
            if (!foundInResource) {
                stale.add("\"" + display(key) + "\"");
            }
        }
        I18nAuditReport.put("STALE_KEY", stale);
        assertTrue(Files.exists(I18nAuditReport.path()), "审计报告未生成: " + I18nAuditReport.path());
    }

    private static String escapeYaml(String value) {
        return value.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("\"", "\\\"");
    }

    private static int count(String text, String token) {
        int count = 0;
        int from = 0;
        while (true) {
            int idx = text.indexOf(token, from);
            if (idx < 0) {
                return count;
            }
            count++;
            from = idx + token.length();
        }
    }

    private static List<String> formatSpecs(String text) {
        List<String> specs = new ArrayList<>();
        Matcher m = FORMAT_SPEC.matcher(text);
        while (m.find()) {
            specs.add(m.group());
        }
        return specs;
    }

    private static Map<Integer, Integer> indexPlaceholders(String text) {
        Map<Integer, Integer> counts = new TreeMap<>();
        Matcher m = INDEX_PLACEHOLDER.matcher(text);
        while (m.find()) {
            int index = Integer.parseInt(m.group(1));
            counts.merge(index, 1, Integer::sum);
        }
        return counts;
    }
}
