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
 * 内置词汇表与配置内双语字段是否齐全；同一对基线 / 译文的占位符集合是否一致；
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

    private static final String[] CONFIG_FILES = {"admin.yml", "behavior.yml", "config.yml", "database.yml", "knowledge.yml", "llm.yml", "output.yml"};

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
            checkLanguageYaml(issues);
            checkIntentPrompts(issues);
            checkPersonalities(issues);
            checkSkillConfigs(issues);
            checkCommandDocs(issues);
            checkVocabulary(issues);
            checkConfigEnFields(issues);
            checkCatalogs(issues);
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
        for (String lang : languages()) {
            String file = "language_" + lang + ".yml";
            Map<String, Object> target = loadOptionalYaml(file, issues);
            if (target == null) {
                continue;
            }
            compareStructure(file, base, target, issues);
        }
    }

    private void checkIntentPrompts(List<String> issues) throws IOException {
        Map<String, Object> base = loadYaml("intent_prompts.yml");
        for (String lang : languages()) {
            String file = "intent_prompts_" + lang + ".yml";
            Map<String, Object> target = loadOptionalYaml(file, issues);
            if (target == null) {
                continue;
            }
            compareStructure(file, base, target, issues);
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
                    continue;
                }
                compareStructure("skills/" + skillsRoot.relativize(localized).toString().replace('\\', '/'), loadYaml(path), loadYaml(localized), issues);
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

    @Test
    @DisplayName("翻译目录与旧位置的语言文件内容一致：整份文件逐字节相同，配置的 _en 字段值等于翻译目录的对应叶子")
    void catalogMirrorsLegacyLanguageFiles() throws IOException {
        List<String> mismatches = new ArrayList<>();
        List<Path> legacy = new ArrayList<>();
        legacy.add(RESOURCES.resolve("language_en.yml"));
        legacy.add(RESOURCES.resolve("intent_prompts_en.yml"));
        legacy.add(RESOURCES.resolve("personalities_en.yml"));
        legacy.add(RESOURCES.resolve("commands/commands_en.md"));
        try (Stream<Path> files = Files.walk(RESOURCES.resolve("skills"))) {
            legacy.addAll(files.filter(p -> p.getFileName().toString().endsWith("_en.yml")).sorted().toList());
        }
        for (Path path : legacy) {
            String relative = RESOURCES.relativize(path).toString().replace('\\', '/');
            // commands_en.md 在翻译目录里是 commands.md；其余文件去掉扩展名前的 _en
            String mirrored = relative.startsWith("commands/") ? relative.substring(relative.lastIndexOf('/') + 1).replace("_en", "") : relative.replaceAll("_en(?=\\.yml$)", "");
            if (!Files.exists(CATALOG_ROOT.resolve("en").resolve(mirrored))) {
                mismatches.add("i18n/en/" + mirrored + " 不存在");
            } else if (!Arrays.equals(Files.readAllBytes(path), Files.readAllBytes(CATALOG_ROOT.resolve("en").resolve(mirrored)))) {
                mismatches.add("i18n/en/" + mirrored + " 与 " + relative + " 内容不同");
            }
        }
        for (String config : CONFIG_FILES) {
            Map<String, Object> shipped = leaves(loadYaml(config));
            for (Map.Entry<String, Object> entry : leaves(loadYaml(CATALOG_ROOT.resolve("en").resolve(config))).entrySet()) {
                if (!Objects.equals(shipped.get(entry.getKey() + "_en"), entry.getValue())) {
                    mismatches.add("i18n/en/" + config + " 的 " + entry.getKey() + " 与 " + config + " 的 " + entry.getKey() + "_en 不同");
                }
            }
        }
        I18nAuditReport.put("CATALOG_DRIFT", mismatches);
        assertTrue(mismatches.isEmpty(), () -> "翻译目录与旧位置不一致：\n" + String.join("\n", mismatches));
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

    /**
     * 同一对基线 / 译文的类型形状与占位符集合都必须一致：结构保证 action 名等标识不被翻译，
     * 占位符保证译文不会丢掉 {@code {count}} 这类运行期要替换的标记。
     */
    private static void compareStructure(String file, Map<String, Object> base, Map<String, Object> target, List<String> issues) {
        Map<String, String> basePaths = flatten(base);
        Map<String, String> targetPaths = flatten(target);
        for (Map.Entry<String, String> entry : basePaths.entrySet()) {
            String value = targetPaths.get(entry.getKey());
            if (value == null) {
                issues.add(file + " 缺少键 " + entry.getKey());
            } else if (!value.equals(entry.getValue())) {
                issues.add(file + " 的键 " + entry.getKey() + " 结构不一致：期望 " + entry.getValue() + "，实际 " + value);
            }
        }
        for (String path : targetPaths.keySet()) {
            if (!basePaths.containsKey(path)) {
                issues.add(file + " 多出键 " + path);
            }
        }

        Map<String, Object> targetLeaves = leaves(target);
        for (Map.Entry<String, Object> entry : leaves(base).entrySet()) {
            if (!targetLeaves.containsKey(entry.getKey())) {
                continue;
            }
            List<String> expected = placeholders(entry.getValue());
            List<String> actual = placeholders(targetLeaves.get(entry.getKey()));
            if (!expected.equals(actual)) {
                issues.add(file + " 的键 " + entry.getKey() + " 占位符不一致：期望 " + expected + "，实际 " + actual);
            }
        }
    }

    /**
     * 基线 ↔ {@code i18n/<lang>/} 翻译目录逐对比较。基线里值含汉字的叶子是必翻项，另有少量非字符串叶子
     * 走显式清单；译文多出基线没有的路径、类型不符、占位符不一致都是错误。人格的条目键是本地化名，
     * 顶层结构随语言不同，由 {@link #checkPersonalities} 按条目形状比较。
     */
    private void checkCatalogs(List<String> issues) throws IOException {
        List<String> stale = new ArrayList<>();
        List<String> typeMismatch = new ArrayList<>();
        List<String> placeholderMismatch = new ArrayList<>();
        List<String> translatable = new ArrayList<>();
        List<Path> baselines = new ArrayList<>();
        baselines.add(RESOURCES.resolve("language.yml"));
        baselines.add(RESOURCES.resolve("intent_prompts.yml"));
        for (String config : FUNCTIONAL_CONFIGS) {
            baselines.add(RESOURCES.resolve(config));
        }
        try (Stream<Path> files = Files.walk(RESOURCES.resolve("skills"))) {
            baselines.addAll(files.filter(Files::isRegularFile).filter(p -> p.getFileName().toString().endsWith(".yml")).filter(p -> !isLocalizedSkillFile(p.getFileName().toString().substring(0, p.getFileName().toString().length() - 4), new LinkedHashSet<>(languages()))).sorted().toList());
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
        // 带 _en 后缀的键是基线里内嵌的译文本身，不是待翻译的内容
        required.removeIf(path -> path.substring(path.lastIndexOf('.') + 1).endsWith("_en"));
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
