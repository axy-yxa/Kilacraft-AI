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
 * 语言资源覆盖审计：受支持语言的玩家文案、意图提示词、人格、技能配置、命令文档、
 * 内置词汇表与配置内双语字段是否齐全。新增语言时报告会列出需要补齐的全部位置。
 *
 * <p>当前受支持的目标语言为 {@code en}；Phase 3 接入 {@code LanguageRegistry} 后改为
 * 由注册语言码驱动。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
class I18nLanguageCoverageTest {

    private static final Path RESOURCES = Paths.get("src/main/resources");

    private static List<String> languages() {
        return LanguageRegistry.codes().stream().filter(code -> !LanguageRegistry.of(code).sourceLanguage()).toList();
    }

    private static final String[] CONFIG_FILES = {"admin.yml", "behavior.yml", "config.yml", "database.yml", "knowledge.yml", "llm.yml", "output.yml"};

    @Test
    @DisplayName("受支持语言覆盖全部语言资源与配置双语字段")
    void everySupportedLanguageCoversAllShippedResources() throws IOException {
        List<String> issues = collectIssues();
        I18nAuditReport.put("MISSING_LANGUAGE_RESOURCES", issues);
        assertTrue(issues.isEmpty(), () -> "语言资源不完整：\n" + String.join("\n", issues));
    }

    @Test
    @DisplayName("模拟新增语言时审计报告列出缺失的语言资源与配置字段")
    void simulatedNewLanguageReportsMissingResources() {
        LanguageRegistry.registerForTest(new LanguageProfile("ru", false, "_ru", EnglishTextProcessor::new, LanguageRegistry.LANGUAGE_DIRECTIVE_EN, "internal/vocabulary/en/", true, false, LanguageProfile.UpdateSource.GITHUB));
        try {
            List<String> issues = collectIssues();
            assertTrue(issues.stream().anyMatch(s -> s.contains("language_ru.yml")), issues.toString());
            assertTrue(issues.stream().anyMatch(s -> s.contains("intent_prompts_ru.yml")), issues.toString());
            assertTrue(issues.stream().anyMatch(s -> s.contains("personalities_ru.yml")), issues.toString());
            assertTrue(issues.stream().anyMatch(s -> s.contains("commands_ru.md")), issues.toString());
            assertTrue(issues.stream().anyMatch(s -> s.contains("internal/vocabulary/ru/items.txt")), issues.toString());
            assertTrue(issues.stream().anyMatch(s -> s.contains("AuditLogSkill_ru.yml")), issues.toString());
            assertTrue(issues.stream().anyMatch(s -> s.contains("prompts.system_prompt_ru")), issues.toString());
        } finally {
            LanguageRegistry.resetForTest();
        }
    }

    private List<String> collectIssues() {
        List<String> issues = new ArrayList<>();
        try {
            checkLanguageYaml(issues);
            checkIntentPrompts(issues);
            checkPersonalities(issues);
            checkSkillConfigs(issues);
            checkCommandDocs(issues);
            checkVocabulary(issues);
            checkConfigEnFields(issues);
        } catch (IOException e) {
            issues.add("读取语言资源失败: " + e.getMessage());
        }
        return issues;
    }

    @Test
    @DisplayName("业务代码只通过 LanguageRegistry 读取语言，configure 只有唯一写入点")
    void languageAccessGoesThroughRegistry() throws IOException {
        I18nSourceScanner.ScanResult scan = I18nSourceScanner.scan();
        List<Pattern> forbidden = List.of(Pattern.compile("I18nService\\.isZh\\s*\\("), Pattern.compile("I18nService\\.isChinese\\s*\\("), Pattern.compile("\\.isChinese\\s*\\("), Pattern.compile("\\.isZh\\s*\\("), Pattern.compile("\\.getLanguage\\s*\\("), Pattern.compile("\"(?:zh|en)\"\\s*\\.\\s*equals(?:IgnoreCase)?\\s*\\("), Pattern.compile("\\.\\s*equals(?:IgnoreCase)?\\s*\\(\\s*\"(?:zh|en)\""), Pattern.compile("\"(?:zh|en)\""), Pattern.compile("\"_en\""));
        Set<String> allowed = Set.of("com/zm/kilacraftAI/i18n/LanguageRegistry.java", "com/zm/kilacraftAI/i18n/LanguageProfile.java");
        List<String> violations = new ArrayList<>();
        List<String> configureSites = new ArrayList<>();
        Pattern configurePattern = Pattern.compile("LanguageRegistry\\.configure\\s*\\(");
        for (I18nSourceScanner.SourceFile file : scan.files()) {
            Matcher configure = configurePattern.matcher(file.code());
            while (configure.find()) {
                configureSites.add(file.relativePath() + ":" + file.lineOf(configure.start()));
            }
            if (allowed.contains(file.relativePath())) {
                continue;
            }
            for (Pattern pattern : forbidden) {
                Matcher matcher = pattern.matcher(file.code());
                while (matcher.find()) {
                    int line = file.lineOf(matcher.start());
                    violations.add(file.relativePath() + ":" + line + " :: " + matcher.group() + " | " + file.lineText(line));
                }
            }
        }
        I18nAuditReport.put("LANGUAGE_POLICY_VIOLATION", violations);
        assertTrue(violations.isEmpty(), () -> "业务代码绕过 LanguageRegistry 读取语言：\n" + String.join("\n", violations));
        assertTrue(configureSites.size() == 1 && configureSites.get(0).contains("ConfigManager.java"), "LanguageRegistry.configure 唯一写入点应在 ConfigManager.loadConfig: " + configureSites);
    }

    private void checkLanguageYaml(List<String> issues) throws IOException {
        Map<String, Object> base = loadYaml("language.yml");
        Map<String, String> basePaths = flatten(base);
        for (String lang : languages()) {
            String file = "language_" + lang + ".yml";
            Map<String, Object> target = loadOptionalYaml(file, issues);
            if (target == null) {
                continue;
            }
            compareStructure(file, basePaths, flatten(target), issues);
        }
    }

    private void checkIntentPrompts(List<String> issues) throws IOException {
        Map<String, Object> base = loadYaml("intent_prompts.yml");
        Map<String, String> basePaths = flatten(base);
        for (String lang : languages()) {
            String file = "intent_prompts_" + lang + ".yml";
            Map<String, Object> target = loadOptionalYaml(file, issues);
            if (target == null) {
                continue;
            }
            compareStructure(file, basePaths, flatten(target), issues);
        }
    }

    private void checkPersonalities(List<String> issues) throws IOException {
        Map<String, Object> base = loadYaml("personalities.yml");
        for (String lang : languages()) {
            String file = "personalities_" + lang + ".yml";
            Map<String, Object> target = loadOptionalYaml(file, issues);
            if (target == null) {
                continue;
            }
            List<String> baseShapes = new ArrayList<>();
            List<String> targetShapes = new ArrayList<>();
            for (Map.Entry<String, Object> entry : base.entrySet()) {
                if (!"common_prompt".equals(entry.getKey())) {
                    baseShapes.add(shape(entry.getValue()));
                }
            }
            for (Map.Entry<String, Object> entry : target.entrySet()) {
                if (!"common_prompt".equals(entry.getKey())) {
                    targetShapes.add(shape(entry.getValue()));
                }
            }
            baseShapes.sort(String::compareTo);
            targetShapes.sort(String::compareTo);
            if (!baseShapes.equals(targetShapes)) {
                issues.add(file + " 的人格条目结构与 personalities.yml 不一致：期望 " + baseShapes.size() + " 项 " + baseShapes + "，实际 " + targetShapes.size() + " 项 " + targetShapes);
            }
            if (base.containsKey("common_prompt") && !target.containsKey("common_prompt")) {
                issues.add(file + " 缺少 common_prompt");
            }
        }
    }

    private void checkSkillConfigs(List<String> issues) throws IOException {
        Path skillsRoot = RESOURCES.resolve("skills");
        List<Path> ymlFiles;
        try (Stream<Path> files = Files.walk(skillsRoot)) {
            ymlFiles = files.filter(Files::isRegularFile).filter(p -> p.getFileName().toString().endsWith(".yml")).sorted().toList();
        }
        Set<String> languages = new LinkedHashSet<>(languages());
        for (Path path : ymlFiles) {
            String name = path.getFileName().toString();
            String stem = name.substring(0, name.length() - 4);
            if (isLocalizedSkillFile(stem, languages)) {
                continue;
            }
            for (String lang : languages()) {
                Path localized = path.resolveSibling(stem + "_" + lang + ".yml");
                if (!Files.exists(localized)) {
                    issues.add("skills/" + skillsRoot.relativize(path).toString().replace('\\', '/') + " 缺少对应语言文件 " + stem + "_" + lang + ".yml");
                }
            }
        }
    }

    private static boolean isLocalizedSkillFile(String stem, Set<String> languages) {
        for (String lang : languages) {
            if (stem.endsWith("_" + lang)) {
                return true;
            }
        }
        return false;
    }

    private void checkCommandDocs(List<String> issues) throws IOException {
        for (String lang : languages()) {
            Path path = RESOURCES.resolve("commands").resolve("commands_" + lang + ".md");
            if (!Files.exists(path) || Files.readString(path, StandardCharsets.UTF_8).isBlank()) {
                issues.add("commands/commands_" + lang + ".md 不存在或为空");
            }
        }
    }

    private void checkVocabulary(List<String> issues) {
        for (String lang : languages()) {
            Path path = RESOURCES.resolve("internal").resolve("vocabulary").resolve(lang).resolve("items.txt");
            if (!Files.exists(path)) {
                issues.add("internal/vocabulary/" + lang + "/items.txt 不存在");
            }
        }
    }

    private void checkConfigEnFields(List<String> issues) throws IOException {
        Map<String, Map<String, String>> configs = new LinkedHashMap<>();
        for (String file : CONFIG_FILES) {
            configs.put(file, flatten(loadYaml(file)));
        }
        for (Map.Entry<String, Map<String, String>> entry : configs.entrySet()) {
            String file = entry.getKey();
            Map<String, String> paths = entry.getValue();
            List<String> localizedBases = new ArrayList<>();
            for (String path : paths.keySet()) {
                if (isLocalizedBaseKey(path)) {
                    localizedBases.add(path);
                }
                if (path.endsWith("_en")) {
                    String base = path.substring(0, path.length() - 3);
                    if (!paths.containsKey(base)) {
                        issues.add(file + " 的 " + path + " 没有对应的基础键 " + base);
                    }
                }
            }
            for (String lang : languages()) {
                String suffix = LanguageRegistry.of(lang).resourceSuffix();
                for (String base : localizedBases) {
                    String localized = base + suffix;
                    if (!paths.containsKey(localized)) {
                        issues.add(file + " 缺少 " + lang + " 字段: " + localized);
                    }
                }
            }
        }
    }

    private static boolean isLocalizedBaseKey(String path) {
        String leaf = path.substring(path.lastIndexOf('.') + 1);
        if (leaf.endsWith("_prompt") || leaf.endsWith("_instruction") || leaf.endsWith("_template") || leaf.endsWith("_message")) {
            return true;
        }
        return path.endsWith("suggestion.display.title") || path.endsWith("suggestion.display.separator") || path.endsWith("suggestion.display.click_hint") || path.endsWith("knowledge.custom_dictionary.words") || path.endsWith("output.sidebar.max_chars_per_line");
    }

    private static void compareStructure(String file, Map<String, String> base, Map<String, String> target, List<String> issues) {
        for (Map.Entry<String, String> entry : base.entrySet()) {
            String value = target.get(entry.getKey());
            if (value == null) {
                issues.add(file + " 缺少键 " + entry.getKey());
            } else if (!value.equals(entry.getValue())) {
                issues.add(file + " 的键 " + entry.getKey() + " 结构不一致：期望 " + entry.getValue() + "，实际 " + value);
            }
        }
        for (String path : target.keySet()) {
            if (!base.containsKey(path)) {
                issues.add(file + " 多出键 " + path);
            }
        }
    }

    private static Map<String, Object> loadYaml(String name) throws IOException {
        try (InputStream in = Files.newInputStream(RESOURCES.resolve(name))) {
            Object root = new Yaml().load(in);
            assertTrue(root instanceof Map, name + " 顶层不是映射");
            @SuppressWarnings("unchecked") Map<String, Object> map = (Map<String, Object>) root;
            return map;
        }
    }

    private static Map<String, Object> loadOptionalYaml(String name, List<String> issues) {
        Path path = RESOURCES.resolve(name);
        if (!Files.exists(path)) {
            issues.add(name + " 不存在");
            return null;
        }
        try (InputStream in = Files.newInputStream(path)) {
            Object root = new Yaml().load(in);
            if (!(root instanceof Map)) {
                issues.add(name + " 顶层不是映射");
                return null;
            }
            @SuppressWarnings("unchecked") Map<String, Object> map = (Map<String, Object>) root;
            return map;
        } catch (Exception e) {
            issues.add(name + " YAML 解析失败: " + e.getMessage());
            return null;
        }
    }

    private static Map<String, String> flatten(Map<String, Object> root) {
        Map<String, String> leaves = new TreeMap<>();
        flattenNode(root, "", leaves);
        return leaves;
    }

    private static void flattenNode(Object node, String prefix, Map<String, String> out) {
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String path = prefix.isEmpty() ? String.valueOf(entry.getKey()) : prefix + "." + entry.getKey();
                flattenNode(entry.getValue(), path, out);
            }
        } else if (node instanceof List<?> list) {
            StringBuilder sb = new StringBuilder("list:").append(list.size()).append(':');
            List<String> elementShapes = new ArrayList<>();
            for (Object item : list) {
                elementShapes.add(shape(item));
            }
            out.put(prefix, sb.append(elementShapes).toString());
        } else {
            out.put(prefix, shape(node));
        }
    }

    private static String shape(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Map<?, ?> map) {
            List<String> entries = new ArrayList<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                entries.add(entry.getKey() + "=" + shape(entry.getValue()));
            }
            entries.sort(String::compareTo);
            return "map:" + entries;
        }
        if (value instanceof List<?> list) {
            List<String> items = new ArrayList<>();
            for (Object item : list) {
                items.add(shape(item));
            }
            return "list:" + items.size() + ":" + items;
        }
        if (value instanceof Number) {
            return "number";
        }
        if (value instanceof Boolean) {
            return "boolean";
        }
        return "scalar";
    }
}
