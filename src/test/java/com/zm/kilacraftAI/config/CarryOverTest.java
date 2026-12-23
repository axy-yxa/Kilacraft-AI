package com.zm.kilacraftAI.config;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link CarryOver} 的回填语义：非空旧值覆盖、空串与 null 不覆盖、数字 0 与布尔 false 照常保留、列表整体替换；
 * 目标路径不存在或类型不兼容时跳过且其余字段照常；改名条目把旧路径的值写进新路径；写回保留注释；
 * 启动提示只列字段路径、不出现密钥的值。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class CarryOverTest {

    /**
     * 行为测试用的规格：覆盖每条回填规则
     */
    private static final String SPEC = """
            from: 2
            to: 3
            carry:
              - file: llm.yml
                from: llm.api_key
                to: llm.api_key
              - file: llm.yml
                from: llm.renamed_old
                to: llm.model
              - file: llm.yml
                from: llm.missing_in_old
                to: llm.api_url
              - file: database.yml
                paths: [mysql.host, mysql.port]
              - file: database.yml
                from: h2.tcp.allow_others
                to: h2.tcp.enabled
              - file: database.yml
                from: mysql.host
                to: h2.tcp.allow_others
              - file: output.yml
                paths: [output.sidebar.max_chars_per_line]
              - file: web.yml
                from: web.search.deepseek.api_key
                to: web.search.does_not_exist.api_key
              - file: knowledge.yml
                paths: [knowledge.custom_dictionary.words]
            """;

    @TempDir
    Path temp;

    private Path archive;

    private Path staging;

    @BeforeEach
    void setUp() throws IOException {
        archive = Files.createDirectories(temp.resolve("archive"));
        staging = Files.createDirectories(temp.resolve("staging"));
        for (String file : FunctionalConfigFiles.FILES) {
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(file)) {
                Files.copy(in, staging.resolve(file));
            }
            Files.copy(staging.resolve(file), archive.resolve(file));
        }
    }

    /**
     * 用行为测试的规格替换出厂的 2→3 规格，其余资源沿用测试类路径
     */
    private ClassLoader loaderWithTestSpec() {
        return new ClassLoader(getClass().getClassLoader()) {
            @Override
            public InputStream getResourceAsStream(String name) {
                return CarryOverSpec.resource(2, 3).equals(name) ? new ByteArrayInputStream(SPEC.getBytes(StandardCharsets.UTF_8)) : super.getResourceAsStream(name);
            }
        };
    }

    private static List<String> lines(Path file) throws IOException {
        return Files.readAllLines(file, StandardCharsets.UTF_8);
    }

    /**
     * 把 {@code folder} 里 {@code file} 的 {@code section}（点号路径）段下 {@code leaf} 这一行换成 {@code replacement}，保留原缩进
     */
    private void change(Path folder, String file, String section, String leaf, String replacement) throws IOException {
        Path target = folder.resolve(file);
        List<String> content = lines(target);
        int[] key = locate(content, file, section, leaf);
        content.set(key[0], " ".repeat(key[1]) + replacement);
        Files.write(target, content, StandardCharsets.UTF_8);
    }

    /**
     * 把 {@code leaf} 的列表整体换成 {@code items}（块风格），原列表项一并删除
     */
    private void changeList(Path folder, String file, String section, String leaf, List<String> items) throws IOException {
        Path target = folder.resolve(file);
        List<String> content = lines(target);
        int[] key = locate(content, file, section, leaf);
        int end = key[0] + 1;
        while (end < content.size() && content.get(end).stripLeading().startsWith("- ")) {
            end++;
        }
        List<String> replacement = new ArrayList<>();
        replacement.add(" ".repeat(key[1]) + leaf + ":");
        for (String item : items) {
            replacement.add(" ".repeat(key[1] + 2) + "- \"" + item + "\"");
        }
        content.subList(key[0], end).clear();
        content.addAll(key[0], replacement);
        Files.write(target, content, StandardCharsets.UTF_8);
    }

    /**
     * 在 {@code leaf} 这一行之后插入 {@code line}
     */
    private void insertAfter(Path folder, String file, String section, String leaf, String line) throws IOException {
        Path target = folder.resolve(file);
        List<String> content = lines(target);
        int[] key = locate(content, file, section, leaf);
        content.add(key[0] + 1, line);
        Files.write(target, content, StandardCharsets.UTF_8);
    }

    /**
     * 定位 {@code section} 段下的键 {@code leaf}，返回 {行号, 缩进}（出厂文件每行一个键）
     */
    private static int[] locate(List<String> content, String file, String section, String leaf) {
        int line = -1;
        int indent = -2;
        for (String segment : section.split("\\.")) {
            indent += 2;
            line = findKey(content, line + 1, indent, segment);
            assertTrue(line >= 0, file + " 里没有段 " + section);
        }
        int key = findKey(content, line + 1, indent + 2, leaf);
        assertTrue(key >= 0, file + " 的 " + section + " 段里没有键 " + leaf);
        return new int[]{key, indent + 2};
    }

    /**
     * 从 {@code from} 行起找缩进为 {@code indent} 的 {@code key}: 行（可带值）；遇到缩进更浅的正文行说明已出段，返回 -1
     */
    private static int findKey(List<String> content, int from, int indent, String key) {
        for (int i = from; i < content.size(); i++) {
            String line = content.get(i);
            if (line.isBlank() || line.strip().startsWith("#")) {
                continue;
            }
            int actual = line.length() - line.stripLeading().length();
            if (actual < indent) {
                return -1;
            }
            if (actual == indent && line.strip().startsWith(key + ":")) {
                return i;
            }
        }
        return -1;
    }

    private static YamlConfiguration config(Path folder, String file) {
        return YamlConfiguration.loadConfiguration(folder.resolve(file).toFile());
    }

    @Test
    @DisplayName("默认 2.3.0 配置升级：逃生字段的值与旧值一致；改过的 api_key 与数据库密码原样带回；提示里不出现密钥的值")
    void carriedValuesEqualTheOldOnes() throws IOException {
        Path fixtures = Path.of("src/test/resources/fixtures/v2.3.0");
        for (CarryOverSpec.Entry entry : CarryOverSpec.step(getClass().getClassLoader(), 2, 3)) {
            Files.copy(fixtures.resolve(entry.file()), archive.resolve(entry.file()), StandardCopyOption.REPLACE_EXISTING);
        }
        change(archive, "llm.yml", "llm", "api_key", "api_key: \"sk-test-secret-42\"");
        change(archive, "database.yml", "mysql", "password", "password: \"s3cr3t-pw\"");

        List<String> notes = new CarryOver(getClass().getClassLoader()).apply(2, archive, staging);

        for (CarryOverSpec.Entry entry : CarryOverSpec.step(getClass().getClassLoader(), 2, 3)) {
            String expected = String.valueOf(config(fixtures, entry.file()).get(entry.originalPath()));
            if (entry.currentPath().equals("llm.api_key")) {
                expected = "sk-test-secret-42";
            }
            if (entry.currentPath().equals("mysql.password")) {
                expected = "s3cr3t-pw";
            }
            assertEquals(expected, String.valueOf(config(staging, entry.file()).get(entry.currentPath())), entry.file() + ":" + entry.currentPath());
        }
        String report = String.join("\n", notes);
        assertTrue(report.contains("llm.yml: llm.api_url, llm.api_key, llm.model"), report);
        assertFalse(report.contains("sk-test-secret-42") || report.contains("s3cr3t-pw"), "启动提示不得出现密钥或密码的值: " + report);
    }

    @Test
    @DisplayName("同一结构内重新生成（旧文件已是当前布局）：逃生路径新旧同名，连接设置照常从归档带回，其余值等于出厂值时原样写回")
    void sameLayoutRegenerationCarriesConnectionSettings() throws IOException {
        change(archive, "llm.yml", "llm", "api_key", "api_key: \"sk-regenerated\"");
        change(archive, "database.yml", "mysql", "password", "password: \"pw-regenerated\"");

        List<String> notes = new CarryOver(getClass().getClassLoader()).apply(ConfigSchemaMarker.CURRENT_SCHEMA, archive, staging);

        assertEquals("sk-regenerated", config(staging, "llm.yml").getString("llm.api_key"));
        assertEquals("pw-regenerated", config(staging, "database.yml").getString("mysql.password"));
        assertEquals("deepseek-flash", config(staging, "llm.yml").getString("llm.model"), "未改动的连接字段原样写回，不被别的默认值替换");
        assertTrue(String.join("\n", notes).contains("已自动保留"), String.join("\n", notes));
    }

    @Test
    @DisplayName("空串不覆盖新默认；数字 0 与布尔 false 照常带回；列表整体替换；改名条目把旧路径的值写进新路径；目标路径不存在或类型不兼容时跳过")
    void emptyValuesAreSkippedAndZeroAndFalseAreKept() throws IOException {
        change(archive, "llm.yml", "llm", "api_key", "api_key: \"\"");
        insertAfter(archive, "llm.yml", "llm", "model", "  renamed_old: \"old-model-name\"");
        change(archive, "database.yml", "mysql", "port", "port: 0");
        change(archive, "database.yml", "h2.tcp", "allow_others", "allow_others: false");
        change(archive, "output.yml", "output.sidebar", "max_chars_per_line", "max_chars_per_line: 0");
        changeList(archive, "knowledge.yml", "knowledge.custom_dictionary", "words", List.of("alpha", "beta"));
        List<String> commentsBefore = lines(staging.resolve("llm.yml")).stream().filter(line -> line.strip().startsWith("#")).toList();

        List<String> notes = new CarryOver(loaderWithTestSpec()).apply(2, archive, staging);

        assertEquals("your-api-key", config(staging, "llm.yml").getString("llm.api_key"), "空串不覆盖新默认");
        assertEquals("old-model-name", config(staging, "llm.yml").getString("llm.model"), "改名条目：旧 llm.renamed_old → 新 llm.model");
        assertEquals(config(archive, "llm.yml").getString("llm.api_url"), config(staging, "llm.yml").getString("llm.api_url"), "旧路径缺失时保持新默认");
        assertEquals(0, config(staging, "database.yml").getInt("mysql.port"), "数字 0 是有效值");
        assertEquals(false, config(staging, "database.yml").get("h2.tcp.enabled"), "改名条目：布尔 false 是有效值");
        assertEquals(false, config(staging, "database.yml").get("h2.tcp.allow_others"), "类型不兼容（字符串写不进布尔）保持新默认");
        assertEquals(0, config(staging, "output.yml").getInt("output.sidebar.max_chars_per_line"));
        assertEquals(List.of("alpha", "beta"), config(staging, "knowledge.yml").getStringList("knowledge.custom_dictionary.words"), "列表整体替换");
        String report = String.join("\n", notes);
        assertFalse(report.contains("does_not_exist") || report.contains("h2.tcp.allow_others"), "目标路径不存在或类型不兼容的条目被跳过，不出现在保留清单里: " + report);
        assertTrue(report.contains("h2.tcp.enabled") && report.contains("mysql.port") && report.contains("max_chars_per_line") && report.contains("words"), report);
        assertEquals(commentsBefore, lines(staging.resolve("llm.yml")).stream().filter(line -> line.strip().startsWith("#")).toList(), "回填不丢注释");
    }

    @Test
    @DisplayName("旧文件缺失时跳过该文件，其余文件照常回填")
    void missingOldFileIsSkipped() throws IOException {
        Files.delete(archive.resolve("database.yml"));
        change(archive, "llm.yml", "llm", "api_key", "api_key: \"k\"");

        List<String> notes = new CarryOver(loaderWithTestSpec()).apply(2, archive, staging);

        assertEquals("k", config(staging, "llm.yml").getString("llm.api_key"));
        assertFalse(String.join("\n", notes).contains("database.yml"));
    }

    @Test
    @DisplayName("没有规格步骤时不做回填，也不抛异常")
    void noSpecMeansNothingIsCarried() throws IOException {
        List<String> notes = new CarryOver(new ClassLoader(getClass().getClassLoader()) {
            @Override
            public InputStream getResourceAsStream(String name) {
                return name.startsWith("config-schema/") ? null : super.getResourceAsStream(name);
            }
        }).apply(2, archive, staging);

        assertTrue(notes.isEmpty());
    }
}
