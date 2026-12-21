package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.i18n.LanguageProfile;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link FunctionalConfigFiles} 的生成契约：源语言逐字节输出基线，目标语言叠 catalog 译文且不动注释；
 * {@code onlyMissing} 不碰已存在的文件，重建模式覆盖；JAR 缺少基线的文件记为失败且不落盘。
 * 最后一条用出厂资源做端到端校验。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class FunctionalConfigFilesTest {

    private static final LanguageProfile ZH = LanguageRegistry.defaultProfile();
    private static final LanguageProfile EN = LanguageRegistry.fallbackProfile();

    @TempDir
    Path temp;

    @AfterEach
    void clearCatalogCache() {
        ConfigResourceUtil.invalidateCatalogs();
    }

    private static void write(Path root, String relative, byte[] content) throws IOException {
        Path target = root.resolve(relative);
        Files.createDirectories(target.getParent());
        Files.write(target, content);
    }

    private static void write(Path root, String relative, String content) throws IOException {
        write(root, relative, content.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private static URLClassLoader loader(Path root) throws IOException {
        return new URLClassLoader(new URL[]{root.toUri().toURL()}, null);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> load(String text) {
        return (Map<String, Object>) new Yaml().load(new StringReader(text));
    }

    private static void flatten(Map<String, Object> source, String prefix, Map<String, Object> out) {
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
            if (entry.getValue() instanceof Map<?, ?> nested) {
                flatten((Map<String, Object>) nested, path, out);
            } else {
                out.put(path, entry.getValue());
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Object at(Map<String, Object> root, String path) {
        Object current = root;
        for (String segment : path.split("\\.")) {
            current = ((Map<String, Object>) current).get(segment);
        }
        return current;
    }

    /**
     * 结构层的注释行：块标量正文里以 # 开头的行是提示词内容，不算注释
     */
    private static List<String> structuralComments(String text) {
        List<int[]> blockSpans = new ArrayList<>();
        collectBlockSpans(new Yaml().compose(new StringReader(text)), blockSpans);
        List<String> comments = new ArrayList<>();
        int offset = 0;
        for (String line : text.split("\n", -1)) {
            String content = line.strip();
            int lineOffset = offset;
            boolean inBlock = blockSpans.stream().anyMatch(span -> lineOffset > span[0] && lineOffset < span[1]);
            if (!inBlock && content.startsWith("#")) {
                comments.add(content);
            }
            offset += line.length() + 1;
        }
        return comments;
    }

    private static void collectBlockSpans(Node node, List<int[]> spans) {
        if (node instanceof ScalarNode scalar) {
            if (scalar.getScalarStyle() == DumperOptions.ScalarStyle.LITERAL || scalar.getScalarStyle() == DumperOptions.ScalarStyle.FOLDED) {
                spans.add(new int[]{scalar.getStartMark().getIndex(), scalar.getEndMark().getIndex()});
            }
        } else if (node instanceof MappingNode mapping) {
            for (NodeTuple tuple : mapping.getValue()) {
                collectBlockSpans(tuple.getKeyNode(), spans);
                collectBlockSpans(tuple.getValueNode(), spans);
            }
        } else if (node instanceof SequenceNode sequence) {
            sequence.getValue().forEach(item -> collectBlockSpans(item, spans));
        }
    }

    @Test
    @DisplayName("源语言：生成文件与 JAR 基线逐字节相同；JAR 没有的文件记为失败且不落盘")
    void sourceLanguageCopiesBaselineVerbatim() throws IOException {
        byte[] baseline = "# 标题 Title\r\nmessages:\r\n  thinking_message: \"正在思考中...\"\r\n".getBytes(StandardCharsets.UTF_8);
        write(temp.resolve("jar"), "config.yml", baseline);

        try (URLClassLoader loader = loader(temp.resolve("jar"))) {
            FunctionalConfigFiles.Result result = new FunctionalConfigFiles(loader).generate(temp.resolve("out"), ZH, false);

            assertEquals(List.of("config.yml"), result.generated());
            assertTrue(result.kept().isEmpty());
            assertEquals(FunctionalConfigFiles.FILES.stream().filter(file -> !"config.yml".equals(file)).toList(), result.failed());
            assertArrayEquals(baseline, Files.readAllBytes(temp.resolve("out/config.yml")));
            assertTrue(Files.notExists(temp.resolve("out/llm.yml")));
        }
    }

    @Test
    @DisplayName("目标语言：基线叠 catalog 译文，注释、未涉及的值与行尾不变")
    void targetLanguageOverlaysCatalogOntoBaseline() throws IOException {
        Path jar = temp.resolve("jar");
        write(jar, "config.yml", """
                # 标题 Title
                messages:
                  thinking_message: "正在思考中..."   # 行内注释 inline
                  untouched: 原样
                nested:
                  prompt: |
                    第一行
                """);
        write(jar, "i18n/en/config.yml", """
                messages:
                  thinking_message: "Thinking..."
                nested:
                  prompt: |
                    line one
                    line two
                """);

        try (URLClassLoader loader = loader(jar)) {
            new FunctionalConfigFiles(loader).generate(temp.resolve("out"), EN, false);
        }

        assertEquals("""
                # 标题 Title
                messages:
                  thinking_message: Thinking...   # 行内注释 inline
                  untouched: 原样
                nested:
                  prompt: |
                    line one
                    line two
                """.replace("\n", "\r\n"), Files.readString(temp.resolve("out/config.yml"), StandardCharsets.UTF_8));
        Map<String, Object> generated = load(Files.readString(temp.resolve("out/config.yml"), StandardCharsets.UTF_8));
        assertEquals("Thinking...", at(generated, "messages.thinking_message"));
        assertEquals("原样", at(generated, "messages.untouched"));
        assertEquals("line one\nline two\n", at(generated, "nested.prompt"));
    }

    @Test
    @DisplayName("onlyMissing：已存在的文件不动，缺的才补；重建模式覆盖已有文件")
    void onlyMissingKeepsExistingFiles() throws IOException {
        Path jar = temp.resolve("jar");
        write(jar, "config.yml", "a: 1\n");
        write(jar, "llm.yml", "b: 2\n");
        Path out = temp.resolve("out");
        write(out, "llm.yml", "custom: yes\n");

        try (URLClassLoader loader = loader(jar)) {
            FunctionalConfigFiles files = new FunctionalConfigFiles(loader);

            FunctionalConfigFiles.Result fillIn = files.generate(out, ZH, true);
            assertEquals(List.of("config.yml"), fillIn.generated());
            assertEquals(List.of("llm.yml"), fillIn.kept());
            assertEquals("custom: yes\r\n", Files.readString(out.resolve("llm.yml"), StandardCharsets.UTF_8));

            FunctionalConfigFiles.Result rebuild = files.generate(out, ZH, false);
            assertEquals(FunctionalConfigFiles.FILES.subList(0, 2), rebuild.generated().subList(0, 2));
            assertEquals("b: 2\r\n", Files.readString(out.resolve("llm.yml"), StandardCharsets.UTF_8));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("出厂资源：英文包叠上全部 catalog 叶子，其余值、结构层注释与行尾和基线一致；中文包逐字节相同")
    void shippedResourcesGenerateForBothLanguages() throws IOException {
        ClassLoader loader = getClass().getClassLoader();
        FunctionalConfigFiles files = new FunctionalConfigFiles(loader);
        Path en = temp.resolve("en");
        Path zh = temp.resolve("zh");

        FunctionalConfigFiles.Result enResult = files.generate(en, EN, false);
        FunctionalConfigFiles.Result zhResult = files.generate(zh, ZH, false);

        assertEquals(FunctionalConfigFiles.FILES, enResult.generated());
        assertTrue(enResult.failed().isEmpty() && enResult.kept().isEmpty());
        assertEquals(FunctionalConfigFiles.FILES, zhResult.generated());
        Map<String, Map<String, Object>> catalog = ConfigResourceUtil.catalog(loader, EN.code());
        for (String file : FunctionalConfigFiles.FILES) {
            byte[] baselineBytes;
            try (InputStream in = loader.getResourceAsStream(file)) {
                baselineBytes = in.readAllBytes();
            }
            String baseline = new String(baselineBytes, StandardCharsets.UTF_8);
            String generated = Files.readString(en.resolve(file), StandardCharsets.UTF_8);

            assertArrayEquals(baselineBytes, Files.readAllBytes(zh.resolve(file)), file + " 中文包应与基线逐字节相同");
            assertEquals(baseline.contains("\r\n"), generated.contains("\r\n"), file + " 行尾应与基线一致");
            assertEquals(structuralComments(baseline), structuralComments(generated), file + " 结构层注释应逐行一致");

            Map<String, Object> expected = load(baseline);
            Map<String, Object> leaves = new LinkedHashMap<>();
            Map<String, Object> overlays = catalog.getOrDefault(file, Map.of());
            flatten(overlays, "", leaves);
            if (overlays.isEmpty()) {
                assertArrayEquals(baselineBytes, Files.readAllBytes(en.resolve(file)), file + " 没有 catalog 时应与基线逐字节相同");
                continue;
            }
            leaves.forEach((path, value) -> {
                Map<String, Object> parent = expected;
                String[] segments = path.split("\\.");
                for (int i = 0; i < segments.length - 1; i++) {
                    parent = (Map<String, Object>) parent.get(segments[i]);
                }
                parent.put(segments[segments.length - 1], value);
            });
            Map<String, Object> generatedLeaves = new LinkedHashMap<>();
            flatten(load(generated), "", generatedLeaves);
            assertTrue(generatedLeaves.keySet().stream().noneMatch(path -> path.endsWith("_en")), file + " 不应含语言后缀字段");
            assertEquals(expected, load(generated), file + " 应等于基线叠 catalog");
        }
    }
}
