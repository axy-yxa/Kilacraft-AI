package com.zm.kilacraftAI.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.yaml.snakeyaml.Yaml;

import java.io.StringReader;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link YamlOverlayWriter} 的行为契约：覆盖只改被覆盖的值，注释、键序、未涉及的行与行尾逐字节保留；
 * 覆盖结果整体回读一致；只替换基线中已有路径，类型不兼容时跳过并报告。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class YamlOverlayWriterTest {

    private static final String BASE = """
            # 双语注释 English comment
            top: keep
            level1:
              name: old name   # 行内注释 inline
              deep:
                prompt: |
                  第一行
            
                  第三行
              count: 10
              enabled: true
              tags:
                - a
                - b
            other: 'single'
            """;

    static Stream<String> lineBreaks() {
        return Stream.of("\n", "\r\n");
    }

    private static Map<String, Object> load(String text) {
        return new Yaml().load(new StringReader(text));
    }

    @SuppressWarnings("unchecked")
    private static Object at(Map<String, Object> root, String path) {
        Object current = root;
        for (String segment : path.split("\\.")) {
            current = ((Map<String, Object>) current).get(segment);
        }
        return current;
    }

    @ParameterizedTest(name = "line break #{index}")
    @MethodSource("lineBreaks")
    @DisplayName("块标量、特殊字符、数字、布尔、列表与三层嵌套路径：只改值，注释键序缩进行尾全部保留")
    void overlaysChangeOnlyTheCoveredValues(String eol) {
        String baseline = BASE.replace("\n", eol);
        Map<String, Object> overlays = new LinkedHashMap<>();
        overlays.put("level1.deep.prompt", "line1\n\nline3\n");
        overlays.put("level1.name", "x # y: z §a");
        overlays.put("level1.count", 42);
        overlays.put("level1.enabled", false);
        overlays.put("level1.tags", Arrays.asList("x", "y", "z"));

        YamlOverlayWriter.Outcome outcome = YamlOverlayWriter.write(baseline, overlays);

        String expected = """
                # 双语注释 English comment
                top: keep
                level1:
                  name: 'x # y: z §a'   # 行内注释 inline
                  deep:
                    prompt: |
                      line1

                      line3
                  count: 42
                  enabled: false
                  tags:
                    - x
                    - y
                    - z
                other: 'single'
                """.replace("\n", eol);
        assertEquals(expected, outcome.text());
        assertIterableEquals(List.of("level1.deep.prompt", "level1.name", "level1.count", "level1.enabled", "level1.tags"), outcome.applied());
        assertTrue(outcome.skipped().isEmpty());

        Map<String, Object> loaded = load(outcome.text());
        assertEquals("line1\n\nline3\n", at(loaded, "level1.deep.prompt"));
        assertEquals("x # y: z §a", at(loaded, "level1.name"));
        assertEquals(42, at(loaded, "level1.count"));
        assertEquals(Boolean.FALSE, at(loaded, "level1.enabled"));
        assertEquals(List.of("x", "y", "z"), at(loaded, "level1.tags"));
        assertEquals("keep", at(loaded, "top"));
        assertEquals("single", at(loaded, "other"));
    }

    @Test
    @DisplayName("空覆盖与空映射：输出与基线逐字节相同")
    void noOverlayLeavesTextUntouched() {
        assertEquals(BASE, YamlOverlayWriter.write(BASE, Map.of()).text());
        assertEquals(BASE, YamlOverlayWriter.write(BASE, null).text());
        YamlOverlayWriter.Outcome outcome = YamlOverlayWriter.write(BASE, Map.of("level1", Map.of("deep", Map.of())));
        assertEquals(BASE, outcome.text());
        assertTrue(outcome.applied().isEmpty());
    }

    @Test
    @DisplayName("嵌套映射的覆盖值展开成叶子路径")
    void nestedOverlayMapsAreFlattened() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("count", 7);
        nested.put("name", "n");
        Map<String, Object> overlays = new LinkedHashMap<>();
        overlays.put("level1", nested);

        YamlOverlayWriter.Outcome outcome = YamlOverlayWriter.write(BASE, overlays);

        assertIterableEquals(List.of("level1.count", "level1.name"), outcome.applied());
        assertEquals(7, at(load(outcome.text()), "level1.count"));
    }

    @Test
    @DisplayName("新值的尾部换行决定块标量指示符：无换行 |-、单个 |、多个 |+，空串与单行值写回同行")
    void trailingLineBreaksSelectBlockHeader() {
        String baseline = """
                a: ""
                b: |
                  old
                c: |-
                  old
                d: |
                  old
                e: |
                  old
                """;
        Map<String, Object> overlays = new LinkedHashMap<>();
        overlays.put("a", "a1\na2\n");
        overlays.put("b", "line1\nline2");
        overlays.put("c", "one\n");
        overlays.put("d", "two\n\n");
        overlays.put("e", "");

        String text = YamlOverlayWriter.write(baseline, overlays).text();

        assertEquals("""
                a: |
                  a1
                  a2
                b: |-
                  line1
                  line2
                c: |
                  one
                d: |+
                  two

                e: ''
                """, text);
        assertEquals("a1\na2\n", at(load(text), "a"));
        assertEquals("line1\nline2", at(load(text), "b"));
        assertEquals("one\n", at(load(text), "c"));
        assertEquals("two\n\n", at(load(text), "d"));
        assertEquals("", at(load(text), "e"));
    }

    @Test
    @DisplayName("首行带空格的多行值写显式缩进指示符；行尾空格等无法字面表达的值退回引号风格")
    void leadingSpaceAndUnsafeValuesAreStillRepresented() {
        String baseline = """
                p: ""
                q: ""
                r: ""
                s: ""
                """;
        Map<String, Object> overlays = new LinkedHashMap<>();
        overlays.put("p", "  indented\nrest\n");
        overlays.put("q", "a \nb");
        overlays.put("r", "a\r\nb");
        overlays.put("s", "a\n  more\n  indented\n");

        YamlOverlayWriter.Outcome outcome = YamlOverlayWriter.write(baseline, overlays);
        String text = outcome.text();

        assertTrue(text.startsWith("p: |2\n    indented\n  rest\n"), text);
        assertEquals("  indented\nrest\n", at(load(text), "p"));
        assertEquals("a \nb", at(load(text), "q"));
        assertEquals("a\r\nb", at(load(text), "r"));
        assertEquals("a\n  more\n  indented\n", at(load(text), "s"));
        assertFalse(text.contains("\r"));
    }

    @Test
    @DisplayName("多行值写回单行值的位置时缩进到键下一级；列表写到没有值的键上时另起一行")
    void valueLayoutFollowsTheKeyColumn() {
        String baseline = """
                outer:
                  inner:
                    text: ""
                    items:   # trailing
                """;
        Map<String, Object> overlays = Map.of("outer.inner.text", "l1\nl2\n", "outer.inner.items", List.of("p", "q"));

        String text = YamlOverlayWriter.write(baseline, overlays).text();

        assertEquals("""
                outer:
                  inner:
                    text: |
                      l1
                      l2
                    items:
                      - p
                      - q   # trailing
                """, text);
    }

    @Test
    @DisplayName("块标量头部注释与显式缩进原样保留，内容缩进沿用基线")
    void blockHeaderCommentAndIndentationAreKept() {
        String baseline = """
                m: | # keep me
                      text
                n: |4
                      text
                """;

        String text = YamlOverlayWriter.write(baseline, Map.of("m", "new\n", "n", "n1\nn2")).text();

        assertEquals("""
                m: | # keep me
                      new
                n: |-
                      n1
                      n2
                """, text);
    }

    @Test
    @DisplayName("flow 风格的基线节点：集合仍写 flow，多行字符串用引号风格，不破坏流上下文")
    void flowStyleNodesStayInFlowStyle() {
        String baseline = """
                i: [x, y]
                j: {k: v}
                m: [a]
                n: {o: {p: old}}
                """;
        Map<String, Object> overlays = new LinkedHashMap<>();
        overlays.put("i", List.of("p", "q"));
        overlays.put("j.k", "w");
        overlays.put("m", List.of("multi\nline"));
        overlays.put("n.o.p", "x # y");

        YamlOverlayWriter.Outcome outcome = YamlOverlayWriter.write(baseline, overlays);
        String text = outcome.text();

        assertEquals("i: [p, q]\nj: {k: w}\nm: [\"multi\\nline\"]\nn: {o: {p: 'x # y'}}\n", text);
        assertEquals(List.of("multi\nline"), at(load(text), "m"));
        assertEquals("x # y", at(load(text), "n.o.p"));
    }

    @Test
    @DisplayName("路径不存在、类型不兼容、值为 null：跳过并报告，从不新增键")
    void incompatibleOverlaysAreSkipped() {
        Map<String, Object> overlays = new LinkedHashMap<>();
        overlays.put("missing.path", "x");
        overlays.put("level1.count", "not a number");
        overlays.put("level1.tags", "not a list");
        overlays.put("level1.name", 5);
        overlays.put("level1", "scalar over mapping");
        overlays.put("level1.deep", Map.of("prompt", List.of("a", 1)));
        overlays.put("level1.missing", true);
        overlays.put("other", null);
        overlays.put("level1.enabled", "true");

        YamlOverlayWriter.Outcome outcome = YamlOverlayWriter.write(BASE, overlays);

        assertTrue(outcome.applied().isEmpty());
        assertEquals(BASE, outcome.text());
        List<YamlOverlayWriter.Skipped> expected = List.of(new YamlOverlayWriter.Skipped("missing.path", YamlOverlayWriter.SkipReason.PATH_NOT_FOUND), new YamlOverlayWriter.Skipped("level1.count", YamlOverlayWriter.SkipReason.TYPE_MISMATCH), new YamlOverlayWriter.Skipped("level1.tags", YamlOverlayWriter.SkipReason.TYPE_MISMATCH), new YamlOverlayWriter.Skipped("level1.name", YamlOverlayWriter.SkipReason.TYPE_MISMATCH), new YamlOverlayWriter.Skipped("level1", YamlOverlayWriter.SkipReason.TYPE_MISMATCH), new YamlOverlayWriter.Skipped("level1.deep.prompt", YamlOverlayWriter.SkipReason.TYPE_MISMATCH), new YamlOverlayWriter.Skipped("level1.missing", YamlOverlayWriter.SkipReason.PATH_NOT_FOUND), new YamlOverlayWriter.Skipped("other", YamlOverlayWriter.SkipReason.NULL_VALUE), new YamlOverlayWriter.Skipped("level1.enabled", YamlOverlayWriter.SkipReason.TYPE_MISMATCH));
        assertIterableEquals(expected, outcome.skipped());
    }

    @Test
    @DisplayName("数字按数值兼容：整数 ↔ 浮点、null 基线接受任意类型，YAML 1.1 的 yes/no 识别为布尔")
    void numericAndNullTargetsAreCompatible() {
        String baseline = """
                port: 8080
                ratio: 1.5
                empty:
                flag: yes
                names: [a]
                """;
        Map<String, Object> overlays = new LinkedHashMap<>();
        overlays.put("port", 9090L);
        overlays.put("ratio", 2);
        overlays.put("empty", "any type");
        overlays.put("flag", false);
        overlays.put("names", Arrays.asList(1, 2));

        YamlOverlayWriter.Outcome outcome = YamlOverlayWriter.write(baseline, overlays);

        assertIterableEquals(List.of("port", "ratio", "empty", "flag"), outcome.applied());
        assertIterableEquals(List.of(new YamlOverlayWriter.Skipped("names", YamlOverlayWriter.SkipReason.TYPE_MISMATCH)), outcome.skipped());
        String text = outcome.text();
        assertEquals("port: 9090\nratio: 2\nempty: any type\nflag: false\nnames: [a]\n", text);
    }

    @Test
    @DisplayName("列表后面跟着空行与注释时，替换列表不动这些行")
    void commentsAfterASequenceAreKept() {
        String baseline = "words:\n  - 中1\n  - 中2\n\n  # 说明 English\nother: 1\n";

        String text = YamlOverlayWriter.write(baseline, Map.of("words", List.of("en1", "en2"))).text();

        assertEquals("words:\n  - en1\n  - en2\n\n  # 说明 English\nother: 1\n", text);
    }

    @Test
    @DisplayName("列表元素是映射、列表后面跟空行与注释时，替换列表不动这些行")
    void commentsAfterASequenceOfMappingsAreKept() {
        String baseline = """
                items:
                  - name: a
                    value: 1

                  # 说明 English
                other: 1
                """;
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("name", "b");
        item.put("value", 2);

        String text = YamlOverlayWriter.write(baseline, Map.of("items", List.of(item))).text();

        assertEquals("""
                items:
                  - name: b
                    value: 2

                  # 说明 English
                other: 1
                """, text);
        assertEquals(List.of(Map.of("name", "b", "value", 2)), at(load(text), "items"));
    }

    @Test
    @DisplayName("首行带空格的值遇到基线缩进过深、缩进指示符超出一位数字时，改用键下一级的缩进")
    void leadingSpaceValueFallsBackWhenIndicatorDoesNotFit() {
        String baseline = "root:\n" + " ".repeat(46) + "prompt: |\n" + " ".repeat(56) + "text\n";

        String text = YamlOverlayWriter.write(baseline, Map.of("root.prompt", "  indented\nrest\n")).text();

        assertEquals("root:\n" + " ".repeat(46) + "prompt: |2\n" + " ".repeat(50) + "indented\n" + " ".repeat(48) + "rest\n", text);
        assertEquals("  indented\nrest\n", at(load(text), "root.prompt"));
    }

    @Test
    @DisplayName("文档末尾没有换行、值后有多余空格时，不新增也不吞掉任何字符")
    void textWithoutTrailingNewlineIsPreserved() {
        String text = YamlOverlayWriter.write("a: old   \nb: old", Map.of("a", "new", "b", "n1\nn2")).text();

        assertEquals("a: new   \nb: |-\n  n1\n  n2", text);
    }

    @Test
    @DisplayName("多处覆盖互不影响：按偏移倒序应用，长值替短值不串位")
    void multipleEditsDoNotShiftEachOther() {
        String baseline = """
                a: one
                b: two
                c: three
                d: four
                """;
        Map<String, Object> overlays = new LinkedHashMap<>();
        for (String key : List.of("a", "b", "c", "d")) {
            overlays.put(key, "value of " + key + "\n".repeat(20));
        }

        String text = YamlOverlayWriter.write(baseline, overlays).text();

        String[] lines = text.split("\n", -1);
        List<String> keys = new ArrayList<>();
        for (String line : lines) {
            if (line.matches("[a-d]: \\|\\+?")) {
                keys.add(line.substring(0, 1));
            }
        }
        assertIterableEquals(List.of("a", "b", "c", "d"), keys);
        for (String key : List.of("a", "b", "c", "d")) {
            assertEquals("value of " + key + "\n".repeat(20), at(load(text), key));
        }
    }

    @Test
    @DisplayName("基线不是映射或无法解析时抛出参数异常，不产生输出")
    void invalidBaselineIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> YamlOverlayWriter.write("- just\n- a list\n", Map.of()));
        assertThrows(IllegalArgumentException.class, () -> YamlOverlayWriter.write("a: [unclosed\n", Map.of()));
    }

    @Test
    @DisplayName("回读与预期不一致时抛出状态异常：重复键的基线无法保证覆盖落在生效的那个键上，输出不可解析同理")
    void mismatchingReadBackIsRejected() {
        assertThrows(IllegalStateException.class, () -> YamlOverlayWriter.write("a: 1\na: 2\n", Map.of("a", 3)));
    }
}
