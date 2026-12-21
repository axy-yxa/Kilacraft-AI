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
 * 语言资源覆盖审计：受支持语言的玩家文案、意图提示词、人格、技能配置、功能配置与命令文档在
 * {@code i18n/<lang>/} 下是否齐全；同一对基线 / 译文的占位符集合是否一致；
 * {@code i18n/<lang>/} 翻译目录是否覆盖基线的全部必翻叶子且没有多余或类型不符的路径。
 * 新增语言时报告会列出需要补齐的全部位置。受支持的目标语言由 {@code LanguageRegistry} 注册的语言码驱动。
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
class I18nLanguageCoverageTest {

    private static final Path RESOURCES = Paths.get("src/main/resources");
    private static final Path CATALOG_ROOT = RESOURCES.resolve("i18n");

    private static List<String> languages() {
        return LanguageRegistry.codes().stream().filter(code -> !LanguageRegistry.of(code).sourceLanguage()).toList();
    }

    private static final String[] FUNCTIONAL_CONFIGS = {"admin.yml", "behavior.yml", "config.yml", "database.yml", "knowledge.yml", "llm.yml", "output.yml", "web.yml"};

    /**
     * 占位符的窄口径：{@code {}}、{@code {0}}、{@code {name}} 与 {@code %s}/{@code %d}。
     * 宽口径 {@code \{[^}]*\}} 会把提示词里的 JSON 示例和 {@code {step_x.字段}} 当成占位符。
     */
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\}|\\{\\d+\\}|\\{[A-Za-z_][A-Za-z0-9_]*\\}|%[sd]");

    /**
     * 基线不是字符串、但同样按语言取值的叶子
     */
    private static final Map<String, Set<String>> NON_STRING_LOCALIZED = Map.of("behavior.yml", Set.of("suggestion.display.separator"), "knowledge.yml", Set.of("knowledge.custom_dictionary.words"), "output.yml", Set.of("output.sidebar.max_chars_per_line"));

    /**
     * 英文译文有意保留的中文：提示词里引用的原文标记。只豁免列出的路径，新增豁免必须说明理由
     */
    private static final Map<String, Set<String>> CJK_EXEMPT = Map.of("llm.yml", Set.of("agent.prompts.system_prompt"), "skills/admin/AuditLogSkill.yml", Set.of("hints"));

    @Test
    @DisplayName("受支持语言的翻译目录覆盖全部必翻叶子，且没有多余、类型不符或占位符不一致的条目")
    void everySupportedLanguageCoversAllShippedResources() throws IOException {
        List<String> issues = collectIssues();
        I18nAuditReport.put("MISSING_LANGUAGE_RESOURCES", issues);
        assertTrue(issues.isEmpty(), () -> "语言资源不完整：\n" + String.join("\n", issues));
    }

    @Test
    @DisplayName("模拟新增语言时审计报告列出 i18n/ru/ 下的全部缺口")
    void simulatedNewLanguageReportsMissingResources() {
        LanguageRegistry.registerForTest(new LanguageProfile("ru", false, EnglishTextProcessor::new, LanguageRegistry.LANGUAGE_DIRECTIVE_EN, "internal/vocabulary/en/", true, false, LanguageProfile.UpdateSource.GITHUB));
        try {
            List<String> issues = collectIssues();
            assertTrue(issues.stream().anyMatch(s -> s.contains("i18n/ru/intent_prompts.yml")), issues.toString());
            assertTrue(issues.stream().anyMatch(s -> s.contains("i18n/ru/personalities.yml")), issues.toString());
            assertTrue(issues.stream().anyMatch(s -> s.contains("internal/vocabulary/ru/items.txt")), issues.toString());
            assertTrue(issues.stream().anyMatch(s -> s.contains("i18n/ru/admin.yml")), issues.toString());
            assertTrue(issues.stream().anyMatch(s -> s.contains("i18n/ru/language.yml")), issues.toString());
            assertTrue(issues.stream().anyMatch(s -> s.contains("i18n/ru/skills/admin/AuditLogSkill.yml")), issues.toString());
            assertTrue(issues.stream().anyMatch(s -> s.contains("i18n/ru/commands.md")), issues.toString());
        } finally {
            LanguageRegistry.resetForTest();
        }
    }

    private List<String> collectIssues() {
        List<String> issues = new ArrayList<>();
        try {
            checkVocabulary(issues);
            checkConfigEnFields(issues);
            checkCatalogs(issues);
        } catch (IOException e) {
            issues.add("读取语言资源失败: " + e.getMessage());
        }
        return issues;
    }

    @Test
    @DisplayName("业务代码只通过 LanguageRegistry 读取语言，configure 只有数据目录配置与启动语言引导两个写入点")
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
        assertTrue(configureSites.size() == 2 && configureSites.stream().anyMatch(site -> site.contains("ConfigManager.java")) && configureSites.stream().anyMatch(site -> site.contains("KilacraftAI.java")), "LanguageRegistry.configure 只应出现在 ConfigManager.loadConfig 与 KilacraftAI 的启动语言引导两处: " + configureSites);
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
        for (String file : FUNCTIONAL_CONFIGS) {
            for (String path : leaves(loadYaml(file)).keySet()) {
                if (path.substring(path.lastIndexOf('.') + 1).endsWith("_en")) {
                    issues.add(file + " 的 " + path + " 是内嵌的语言后缀字段，译文只放在 i18n/<lang>/ 里");
                }
            }
        }
    }

    /**
     * 基线 ↔ {@code i18n/<lang>/} 翻译目录逐对比较。基线里值含汉字的叶子是必翻项，另有少量非字符串叶子
     * 走显式清单；译文多出基线没有的路径、类型不符、占位符不一致都是错误。人格与技能配置同样按路径比较。
     */
    private void checkCatalogs(List<String> issues) throws IOException {
        List<String> stale = new ArrayList<>();
        List<String> typeMismatch = new ArrayList<>();
        List<String> placeholderMismatch = new ArrayList<>();
        List<String> translatable = new ArrayList<>();
        List<Path> baselines = new ArrayList<>();
        baselines.add(RESOURCES.resolve("language.yml"));
        baselines.add(RESOURCES.resolve("intent_prompts.yml"));
        baselines.add(RESOURCES.resolve("personalities.yml"));
        for (String config : FUNCTIONAL_CONFIGS) {
            baselines.add(RESOURCES.resolve(config));
        }
        try (Stream<Path> files = Files.walk(RESOURCES.resolve("skills"))) {
            baselines.addAll(files.filter(Files::isRegularFile).filter(p -> p.getFileName().toString().endsWith(".yml")).sorted().toList());
        }

        for (String lang : languages()) {
            boolean fallback = LanguageProfile.FALLBACK_CODE.equals(lang);
            String root = "i18n/" + lang + "/";
            for (Path baseline : baselines) {
                String relative = RESOURCES.relativize(baseline).toString().replace('\\', '/');
                Map<String, Object> baseLeaves = leaves(loadYaml(baseline));
                Path catalogFile = CATALOG_ROOT.resolve(lang).resolve(relative);
                CatalogFindings findings = auditCatalog(root, relative, baseLeaves, Files.exists(catalogFile) ? leaves(loadYaml(catalogFile)) : null, fallback);
                issues.addAll(findings.missing());
                stale.addAll(findings.stale());
                typeMismatch.addAll(findings.typeMismatch());
                placeholderMismatch.addAll(findings.placeholderMismatch());
                translatable.addAll(findings.translatable());
            }
            Path commands = CATALOG_ROOT.resolve(lang).resolve("commands.md");
            if (!Files.exists(commands) || Files.readString(commands, StandardCharsets.UTF_8).isBlank()) {
                issues.add(root + "commands.md 不存在或为空");
            }
        }
        I18nAuditReport.put("CATALOG_STALE_KEY", stale);
        I18nAuditReport.put("CATALOG_TYPE_MISMATCH", typeMismatch);
        I18nAuditReport.put("CATALOG_PLACEHOLDER_MISMATCH", placeholderMismatch);
        I18nAuditReport.put("CATALOG_VALUE_TRANSLATABLE", translatable);
        issues.addAll(stale);
        issues.addAll(typeMismatch);
        issues.addAll(placeholderMismatch);
        issues.addAll(translatable);
    }

    /**
     * 一份基线与它某门语言译文的比对结果，按审计报告的标签分组
     */
    record CatalogFindings(List<String> missing, List<String> stale, List<String> typeMismatch,
                           List<String> placeholderMismatch, List<String> translatable) {
        List<String> all() {
            List<String> all = new ArrayList<>(missing);
            all.addAll(stale);
            all.addAll(typeMismatch);
            all.addAll(placeholderMismatch);
            all.addAll(translatable);
            return all;
        }
    }

    /**
     * 比较一份基线与它的译文叶子。{@code catalogLeaves} 为 {@code null} 表示译文文件不存在。
     * 类型不符的叶子不再继续比较占位符；{@code fallback} 为真（英文回退语言）时额外检查译文是否残留汉字。
     */
    static CatalogFindings auditCatalog(String root, String relative, Map<String, Object> baseLeaves, Map<String, Object> catalogLeaves, boolean fallback) {
        List<String> missing = new ArrayList<>();
        List<String> stale = new ArrayList<>();
        List<String> typeMismatch = new ArrayList<>();
        List<String> placeholderMismatch = new ArrayList<>();
        List<String> translatable = new ArrayList<>();
        Set<String> required = requiredTranslations(relative, baseLeaves);
        if (catalogLeaves == null) {
            if (!required.isEmpty()) {
                missing.add(root + relative + " 不存在（缺少 " + required.size() + " 个必翻叶子）");
            }
            return new CatalogFindings(missing, stale, typeMismatch, placeholderMismatch, translatable);
        }
        for (String path : required) {
            if (!catalogLeaves.containsKey(path)) {
                missing.add(root + relative + " 缺少键 " + path);
            }
        }
        for (Map.Entry<String, Object> entry : catalogLeaves.entrySet()) {
            String location = root + relative + " 的 " + entry.getKey();
            if (!baseLeaves.containsKey(entry.getKey())) {
                stale.add(location + " 在基线中不存在");
                continue;
            }
            String expectedType = category(baseLeaves.get(entry.getKey()));
            String actualType = category(entry.getValue());
            if (!expectedType.equals(actualType)) {
                typeMismatch.add(location + " 类型不一致：基线 " + expectedType + "，译文 " + actualType);
                continue;
            }
            if (!placeholders(baseLeaves.get(entry.getKey())).equals(placeholders(entry.getValue()))) {
                placeholderMismatch.add(location + " 占位符不一致：基线 " + placeholders(baseLeaves.get(entry.getKey())) + "，译文 " + placeholders(entry.getValue()));
            }
            if (fallback && !CJK_EXEMPT.getOrDefault(relative, Set.of()).contains(entry.getKey()) && containsHan(entry.getValue())) {
                translatable.add(location + " 的英文译文仍含汉字");
            }
        }
        return new CatalogFindings(missing, stale, typeMismatch, placeholderMismatch, translatable);
    }

    /**
     * 必翻叶子：值含汉字的字符串叶子（含字符串列表）加上显式清单里的非字符串叶子
     */
    private static Set<String> requiredTranslations(String relative, Map<String, Object> baseLeaves) {
        Set<String> required = new TreeSet<>();
        for (Map.Entry<String, Object> entry : baseLeaves.entrySet()) {
            if (containsHan(entry.getValue())) {
                required.add(entry.getKey());
            }
        }
        required.addAll(NON_STRING_LOCALIZED.getOrDefault(relative, Set.of()));
        required.removeIf(path -> !baseLeaves.containsKey(path));
        return required;
    }

    private static boolean containsHan(Object value) {
        for (String text : strings(value)) {
            if (I18nSourceScanner.CJK.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    private static List<String> placeholders(Object value) {
        List<String> found = new ArrayList<>();
        for (String text : strings(value)) {
            Matcher matcher = PLACEHOLDER.matcher(text);
            while (matcher.find()) {
                found.add(matcher.group());
            }
        }
        Collections.sort(found);
        return found;
    }

    @SuppressWarnings("unchecked")
    private static List<String> strings(Object value) {
        if (value instanceof String text) {
            return List.of(text);
        }
        if (value instanceof List<?> list) {
            return list.stream().filter(String.class::isInstance).map(String.class::cast).toList();
        }
        if (value instanceof Map<?, ?>) {
            return ((Map<String, Object>) value).values().stream().flatMap(leaf -> strings(leaf).stream()).toList();
        }
        return List.of();
    }

    private static String category(Object value) {
        if (value instanceof String) {
            return "string";
        }
        if (value instanceof Number) {
            return "number";
        }
        if (value instanceof Boolean) {
            return "boolean";
        }
        if (value instanceof List<?> list) {
            return "list:" + list.stream().map(I18nLanguageCoverageTest::category).sorted().toList();
        }
        return "null";
    }

    private static Map<String, Object> leaves(Map<String, Object> root) {
        Map<String, Object> values = new TreeMap<>();
        collectLeaves(root, "", values);
        return values;
    }

    private static void collectLeaves(Object node, String prefix, Map<String, Object> out) {
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                collectLeaves(entry.getValue(), prefix.isEmpty() ? String.valueOf(entry.getKey()) : prefix + "." + entry.getKey(), out);
            }
        } else {
            out.put(prefix, node);
        }
    }

    private static Map<String, Object> loadYaml(String name) throws IOException {
        return loadYaml(RESOURCES.resolve(name));
    }

    private static Map<String, Object> loadYaml(Path path) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            Object root = new Yaml().load(in);
            assertTrue(root instanceof Map, path + " 顶层不是映射");
            @SuppressWarnings("unchecked") Map<String, Object> map = (Map<String, Object>) root;
            return map;
        }
    }
}
