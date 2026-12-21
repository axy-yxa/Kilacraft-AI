package com.zm.kilacraftAI.common.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

import java.io.StringReader;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 钉死 {@link YamlOverlayWriter} 依赖的 SnakeYAML 节点区间语义：{@code Mark.getIndex()} 是原始文本的
 * 字符偏移（{@code \r\n} 计 2 个），值节点区间覆盖值 token 与尾部换行，块标量从指示符起、头部注释落在区间内。
 * 编译期 SnakeYAML 1.x 与新版服务端的 2.x 在这些语义上一致，改动依赖前必须先在这里显形。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class SnakeYamlNodeSpanTest {

    private static final String DOC = """
            a: plain value   # trailing comment
            b: "quoted \\"x\\""
            c: |
              line1

              line3
            d: |-
              no trailing newline
            e: ''
            f: ""
            g:
              h: 1
              i: [x, y]
            j: {k: v}
            l:
              - item1
              - item2
            m: | # header comment
              text
            last: z
            """;

    static Stream<String> lineBreaks() {
        return Stream.of("\n", "\r\n");
    }

    private static String text(String eol) {
        return DOC.replace("\n", eol);
    }

    private static Node value(MappingNode parent, String key) {
        for (var tuple : parent.getValue()) {
            if (((ScalarNode) tuple.getKeyNode()).getValue().equals(key)) {
                return tuple.getValueNode();
            }
        }
        throw new AssertionError("缺少键 " + key);
    }

    private static MappingNode root(String eol) {
        return (MappingNode) new Yaml().compose(new StringReader(text(eol)));
    }

    private static String span(Node node, String source) {
        return source.substring(node.getStartMark().getIndex(), node.getEndMark().getIndex());
    }

    @ParameterizedTest(name = "line break #{index}")
    @MethodSource("lineBreaks")
    @DisplayName("getIndex 是原始字符偏移：\\r\\n 计 2 个字符")
    void indexCountsCarriageReturnAsOneCharacter(String eol) {
        String source = text(eol);
        MappingNode root = root(eol);

        // LF 下 b 的值起始于 39；每经过一个前面的行，CRLF 比 LF 多计 1
        assertEquals("\n".equals(eol) ? 39 : 40, value(root, "b").getStartMark().getIndex());
        assertEquals(source.length(), root.getEndMark().getIndex());
        assertEquals("\n".equals(eol) ? 207 : 226, value(root, "last").getEndMark().getIndex());
    }

    @ParameterizedTest(name = "line break #{index}")
    @MethodSource("lineBreaks")
    @DisplayName("纯量区间正好是 token：不含尾随空格与行内注释，引号与空串标量含引号")
    void scalarSpanIsExactlyTheToken(String eol) {
        MappingNode root = root(eol);
        String source = text(eol);

        assertEquals("plain value", span(value(root, "a"), source));
        assertEquals("\"quoted \\\"x\\\"\"", span(value(root, "b"), source));
        assertEquals("''", span(value(root, "e"), source));
        assertEquals("\"\"", span(value(root, "f"), source));
        assertEquals("1", span(value((MappingNode) value(root, "g"), "h"), source));
        assertEquals("z", span(value(root, "last"), source));
    }

    @ParameterizedTest(name = "line break #{index}")
    @MethodSource("lineBreaks")
    @DisplayName("块标量从指示符起、终点在尾部换行之后，头部注释落在区间内，值内换行归一为 \\n")
    void blockScalarSpanIncludesTrailingLineBreak(String eol) {
        MappingNode root = root(eol);
        String source = text(eol);

        assertEquals("|" + eol + "  line1" + eol + eol + "  line3" + eol, span(value(root, "c"), source));
        assertEquals("|-" + eol + "  no trailing newline" + eol, span(value(root, "d"), source));
        assertEquals("| # header comment" + eol + "  text" + eol, span(value(root, "m"), source));
        assertEquals("line1\n\nline3\n", ((ScalarNode) value(root, "c")).getValue());
        assertEquals("no trailing newline", ((ScalarNode) value(root, "d")).getValue());
        // 终点正好是下一个键的行首
        assertEquals("\n".equals(eol) ? 76 : 82, value(root, "c").getEndMark().getIndex());
        assertEquals(key(root, "d").getStartMark().getIndex(), value(root, "c").getEndMark().getIndex());
    }

    private static Node key(MappingNode parent, String name) {
        for (var tuple : parent.getValue()) {
            if (((ScalarNode) tuple.getKeyNode()).getValue().equals(name)) {
                return tuple.getKeyNode();
            }
        }
        throw new AssertionError("缺少键 " + name);
    }

    @ParameterizedTest(name = "line break #{index}")
    @MethodSource("lineBreaks")
    @DisplayName("集合节点从首个子节点起、终点含尾部换行；流式写法的区间是整个流集合")
    void collectionSpanStartsAtFirstChild(String eol) {
        MappingNode root = root(eol);
        String source = text(eol);

        Node sequence = value(root, "l");
        assertTrue(sequence instanceof SequenceNode);
        assertEquals(2, sequence.getStartMark().getColumn());
        assertEquals("- item1" + eol + "  - item2" + eol, span(sequence, source));
        assertEquals("[x, y]", span(value((MappingNode) value(root, "g"), "i"), source));
        assertEquals("{k: v}", span(value(root, "j"), source));
        assertEquals("v", span(value((MappingNode) value(root, "j"), "k"), source));
    }

    @ParameterizedTest(name = "line break #{index}")
    @MethodSource("lineBreaks")
    @DisplayName("块集合的终点落在下一个 token 处：其间的注释、空行与下一个键的缩进都在区间内；块标量与流式集合只到自身末尾")
    void blockCollectionEndsAtNextToken() {
        String source = """
                a: |
                  x
                # comment after block
                b:
                  - i1
                  - i2

                  # trailing comment
                c: [x]
                # c
                d: plain
                """;
        MappingNode root = (MappingNode) new Yaml().compose(new StringReader(source));

        // 块标量：尾部换行之后、注释之前
        assertEquals("|\n  x\n", span(value(root, "a"), source));
        // 块序列：越过空行与注释，到下一个键行首
        Node sequence = value(root, "b");
        assertEquals("- i1\n  - i2\n\n  # trailing comment\n", span(sequence, source));
        assertEquals(key(root, "c").getStartMark().getIndex(), sequence.getEndMark().getIndex());
        // 流式集合与纯量：到自身末尾
        assertEquals("[x]", span(value(root, "c"), source));
        assertEquals("plain", span(value(root, "d"), source));
    }

    @ParameterizedTest(name = "line break #{index}")
    @MethodSource("lineBreaks")
    @DisplayName("文档末尾没有换行的块标量，终点是文本末尾")
    void blockScalarAtEndOfFileEndsAtTextEnd(String eol) {
        String source = "p: |" + eol + "  x" + eol + "  y";
        MappingNode root = (MappingNode) new Yaml().compose(new StringReader(source));

        assertEquals(source.length(), value(root, "p").getEndMark().getIndex());
        assertEquals("x\ny", ((ScalarNode) value(root, "p")).getValue());
    }
}
