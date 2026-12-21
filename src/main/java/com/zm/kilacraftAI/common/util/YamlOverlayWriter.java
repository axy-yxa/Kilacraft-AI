package com.zm.kilacraftAI.common.util;

import com.zm.kilacraftAI.i18n.I18nService;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.Constructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.*;
import org.yaml.snakeyaml.representer.Representer;

import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

/**
 * 注释保留的 YAML 覆盖写入器：基线文本 + 「路径 → 值」覆盖 → 只改被覆盖的值、其余字符逐字节不变的输出文本。
 *
 * <p>原理：SnakeYAML {@code compose} 得到带 {@link org.yaml.snakeyaml.error.Mark} 的节点树，按下标取值 token
 * 的字符区间，倒序替换为重新渲染的值。注释、键序、缩进与行尾不在任何节点区间内，因此原样保留——
 * Bukkit 的序列化做不到这一点，而功能配置首次生成、归档重建与逃生配置回填都要求只改值、不动双语注释。
 * 依赖的区间语义由 {@code SnakeYamlNodeSpanTest} 钉死。</p>
 *
 * <p>约束：只替换基线中已存在的路径，从不新增键；路径不存在、类型不兼容、值为 null 时跳过并如实报告，
 * 由调用方决定是否告警。多行字符串按块标量渲染，首行带空格时加缩进指示符；含无法字面表达的字符
 * （行尾空格、控制字符等）时交给 SnakeYAML 选择引号风格。流式集合按同一行内的上下文识别，
 * 跨行书写的流式集合会被当作块上下文。写完整体回读比对，不一致即抛出异常，调用方不得使用该输出。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
public final class YamlOverlayWriter {

    /**
     * 覆盖未生效的原因；文案与日志级别由调用方决定
     */
    public enum SkipReason {
        PATH_NOT_FOUND, TYPE_MISMATCH, NULL_VALUE
    }

    public record Skipped(String path, SkipReason reason) {
    }

    public record Outcome(String text, List<String> applied, List<Skipped> skipped) {
    }

    private record Located(Node key, Node value) {
    }

    private record Edit(int start, int end, String replacement) {
    }

    private enum Category {
        STRING, NUMBER, BOOLEAN, NULL, COLLECTION, MAPPING, OTHER
    }

    private static final Pattern BLOCK_HEADER = Pattern.compile("[|>][-+]?[0-9]*(\\s+#.*)?");

    private YamlOverlayWriter() {
    }

    /**
     * 把覆盖值写进基线文本。
     *
     * @param baseline 基线全文（JAR 内的出厂配置）
     * @param overlays 以点号分隔的路径为键；值可以是标量、列表或嵌套映射（嵌套映射会展开成叶子路径）
     * @return 输出文本与生效、被跳过的路径
     * @throws IllegalArgumentException 基线不是可解析的映射
     * @throws IllegalStateException    输出回读与预期不一致
     */
    public static Outcome write(String baseline, Map<String, Object> overlays) {
        MappingNode root = composeRoot(baseline);
        String eol = baseline.contains("\r\n") ? "\r\n" : "\n";

        Map<String, Object> leaves = new LinkedHashMap<>();
        flatten(overlays, "", leaves);

        List<String> applied = new ArrayList<>();
        List<Skipped> skipped = new ArrayList<>();
        List<Edit> edits = new ArrayList<>();
        for (Map.Entry<String, Object> entry : leaves.entrySet()) {
            String path = entry.getKey();
            Object overlay = entry.getValue();
            Located located = locate(root, path.split("\\.", -1));
            if (located == null) {
                skipped.add(new Skipped(path, SkipReason.PATH_NOT_FOUND));
                continue;
            }
            if (overlay == null) {
                skipped.add(new Skipped(path, SkipReason.NULL_VALUE));
                continue;
            }
            if (!compatible(located.value(), overlay)) {
                skipped.add(new Skipped(path, SkipReason.TYPE_MISMATCH));
                continue;
            }
            Node value = located.value();
            int start = value.getStartMark().getIndex();
            String replacement = render(baseline, located, overlay);
            // 新值另起一行时吞掉键后的空白；同行接在 key: 后面时保证至少一个空格
            if (replacement.startsWith("\n")) {
                while (start > 0 && isBlank(baseline.charAt(start - 1))) {
                    start--;
                }
            } else if (start > 0 && !isBlank(baseline.charAt(start - 1)) && !isLineBreak(baseline.charAt(start - 1))) {
                replacement = " " + replacement;
            }
            edits.add(new Edit(start, contentEnd(value, baseline), replacement));
            applied.add(path);
        }

        String text = apply(baseline, edits, eol);
        verify(baseline, text, leaves, applied);
        return new Outcome(text, List.copyOf(applied), List.copyOf(skipped));
    }

    private static MappingNode composeRoot(String baseline) {
        Node root;
        try {
            root = new Yaml().compose(new StringReader(baseline));
        } catch (YAMLException e) {
            throw new IllegalArgumentException(I18nService.tr("基线 YAML 无法解析"), e);
        }
        if (!(root instanceof MappingNode mapping)) {
            throw new IllegalArgumentException(I18nService.tr("基线 YAML 顶层不是映射"));
        }
        return mapping;
    }

    @SuppressWarnings("unchecked")
    private static void flatten(Map<String, Object> source, String prefix, Map<String, Object> out) {
        if (source == null) {
            return;
        }
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
            if (entry.getValue() instanceof Map<?, ?> nested) {
                flatten((Map<String, Object>) nested, path, out);
            } else {
                out.put(path, entry.getValue());
            }
        }
    }

    private static Located locate(MappingNode root, String[] segments) {
        Node current = root;
        Node key = null;
        for (String segment : segments) {
            if (!(current instanceof MappingNode mapping)) {
                return null;
            }
            Node found = null;
            for (NodeTuple tuple : mapping.getValue()) {
                if (tuple.getKeyNode() instanceof ScalarNode scalar && scalar.getValue().equals(segment)) {
                    found = tuple.getValueNode();
                    key = tuple.getKeyNode();
                    break;
                }
            }
            if (found == null) {
                return null;
            }
            current = found;
        }
        return new Located(key, current);
    }

    /**
     * 节点最后一个实义字符之后的位置。块集合的终点标记落在下一个 token 处——中间的注释、空行与下一个键的
     * 缩进都不属于节点，所以集合取末个子节点的内容终点；标量只需去掉尾部换行。
     */
    private static int contentEnd(Node node, String baseline) {
        Node last = null;
        if (node instanceof CollectionNode<?> collection && collection.getFlowStyle() == DumperOptions.FlowStyle.BLOCK) {
            if (node instanceof SequenceNode sequence && !sequence.getValue().isEmpty()) {
                List<Node> items = sequence.getValue();
                last = items.get(items.size() - 1);
            } else if (node instanceof MappingNode mapping && !mapping.getValue().isEmpty()) {
                List<NodeTuple> tuples = mapping.getValue();
                last = tuples.get(tuples.size() - 1).getValueNode();
            }
        }
        if (last != null) {
            return contentEnd(last, baseline);
        }
        int start = node.getStartMark().getIndex();
        int end = Math.min(node.getEndMark().getIndex(), baseline.length());
        while (end > start && isLineBreak(baseline.charAt(end - 1))) {
            end--;
        }
        return end;
    }

    private static boolean isLineBreak(char c) {
        return c == '\n' || c == '\r';
    }

    private static boolean isBlank(char c) {
        return c == ' ' || c == '\t';
    }

    private static boolean compatible(Node node, Object overlay) {
        if (node instanceof SequenceNode sequence) {
            if (!(overlay instanceof List<?> items)) {
                return false;
            }
            Set<Category> target = new HashSet<>();
            for (Node item : sequence.getValue()) {
                target.add(categoryOf(item));
            }
            Set<Category> incoming = new HashSet<>();
            for (Object item : items) {
                incoming.add(categoryOf(item));
            }
            // 空列表不限元素类型；两侧都有元素时至少要有一类相同
            return target.isEmpty() || incoming.isEmpty() || !Collections.disjoint(target, incoming);
        }
        if (!(node instanceof ScalarNode scalar)) {
            return false;
        }
        Category target = categoryOf(scalar);
        return target == Category.NULL || target == categoryOf(overlay);
    }

    private static Category categoryOf(Node node) {
        if (node instanceof MappingNode) {
            return Category.MAPPING;
        }
        if (node instanceof SequenceNode) {
            return Category.COLLECTION;
        }
        Tag tag = ((ScalarNode) node).getTag();
        if (Tag.STR.equals(tag)) {
            return Category.STRING;
        }
        if (Tag.INT.equals(tag) || Tag.FLOAT.equals(tag)) {
            return Category.NUMBER;
        }
        if (Tag.BOOL.equals(tag)) {
            return Category.BOOLEAN;
        }
        if (Tag.NULL.equals(tag)) {
            return Category.NULL;
        }
        return Category.OTHER;
    }

    private static Category categoryOf(Object value) {
        if (value instanceof String || value instanceof Character) {
            return Category.STRING;
        }
        if (value instanceof Number) {
            return Category.NUMBER;
        }
        if (value instanceof Boolean) {
            return Category.BOOLEAN;
        }
        if (value instanceof Collection) {
            return Category.COLLECTION;
        }
        return value instanceof Map ? Category.MAPPING : Category.OTHER;
    }

    private static String render(String baseline, Located located, Object overlay) {
        Node value = located.value();
        int start = value.getStartMark().getIndex();
        int keyColumn = located.key().getStartMark().getColumn();
        // 流式上下文：值之前有未闭合的 { [，或集合节点自身以流式写法开头
        boolean flow = inFlowContext(baseline, start) || (!(value instanceof ScalarNode) && (baseline.charAt(start) == '[' || baseline.charAt(start) == '{'));
        String[] lines = dumpValue(overlay, flow).split("\n", -1);
        if (lines.length == 1) {
            return lines[0];
        }
        int continuationIndent = keyColumn + 2;
        if (overlay instanceof String text) {
            if (!flow && lines[0].startsWith("|")) {
                return literal(baseline, value, start, keyColumn, text);
            }
            // 引号风格的多行标量：续行相对 dump 的根键缩进至少 2 格，整体右移到键所在列
            return joinIndented(lines, 0, continuationIndent);
        }
        if (flow) {
            return joinIndented(lines, 0, continuationIndent);
        }
        // 块序列：与键同行的值另起一行并缩进一级，否则沿用基线首项所在列
        int before = start - 1;
        while (before >= 0 && isBlank(baseline.charAt(before))) {
            before--;
        }
        boolean inline = before >= 0 && !isLineBreak(baseline.charAt(before));
        int itemIndent = value instanceof SequenceNode && !inline ? value.getStartMark().getColumn() : continuationIndent;
        return (inline ? "\n" : "") + joinIndented(lines, inline ? itemIndent : 0, itemIndent);
    }

    private static String joinIndented(String[] lines, int firstIndent, int restIndent) {
        StringBuilder sb = new StringBuilder(" ".repeat(firstIndent)).append(lines[0]);
        for (int i = 1; i < lines.length; i++) {
            sb.append('\n');
            if (!lines[i].isEmpty()) {
                sb.append(" ".repeat(restIndent)).append(lines[i]);
            }
        }
        return sb.toString();
    }

    /**
     * 块标量：指示符的换行控制跟随值自身的尾部换行；基线是块标量时沿用原内容缩进并保留头部注释
     */
    private static String literal(String baseline, Node value, int start, int keyColumn, String text) {
        int headerEnd = lineEnd(baseline, start);
        String header = baseline.substring(start, headerEnd).stripTrailing();
        boolean baselineIsBlock = BLOCK_HEADER.matcher(header).matches();

        int contentIndent = keyColumn + 2;
        String headerTail = "";
        if (baselineIsBlock) {
            int hash = header.indexOf('#');
            if (hash >= 0) {
                headerTail = " " + header.substring(hash).strip();
            }
            int line = headerEnd;
            while (line < contentEnd(value, baseline)) {
                int next = lineEnd(baseline, line);
                String content = baseline.substring(line, next).stripTrailing();
                if (!content.isEmpty()) {
                    contentIndent = content.length() - content.stripLeading().length();
                    break;
                }
                line = next < baseline.length() && baseline.charAt(next) == '\r' ? next + 2 : next + 1;
            }
        }

        StringBuilder sb = new StringBuilder("|");
        int trailing = trailingLineBreaks(text);
        if (trailing == 0) {
            sb.append('-');
        } else if (trailing > 1) {
            sb.append('+');
        }
        // 首行带空格时无法自动识别缩进，必须写显式指示符（相对父级缩进的一位数字）；基线缩进放不下时改用键下一级
        if (text.charAt(0) == ' ') {
            int indicator = contentIndent - keyColumn;
            if (indicator < 1 || indicator > 9) {
                indicator = 2;
                contentIndent = keyColumn + 2;
            }
            sb.append((char) ('0' + indicator));
        }
        sb.append(headerTail);

        String[] lines = text.split("\n", -1);
        int count = text.endsWith("\n") ? lines.length - 1 : lines.length;
        for (int i = 0; i < count; i++) {
            sb.append('\n');
            if (!lines[i].isEmpty()) {
                sb.append(" ".repeat(contentIndent)).append(lines[i]);
            }
        }
        return sb.toString();
    }

    private static int trailingLineBreaks(String text) {
        int count = 0;
        for (int i = text.length() - 1; i >= 0 && text.charAt(i) == '\n'; i--) {
            count++;
        }
        return count;
    }

    private static int lineEnd(String text, int from) {
        int index = text.indexOf('\n', from);
        if (index < 0) {
            return text.length();
        }
        return index > from && text.charAt(index - 1) == '\r' ? index - 1 : index;
    }

    /**
     * 值所在行之前是否有未闭合的 {@code {} / []}
     */
    private static boolean inFlowContext(String baseline, int start) {
        int lineStart = baseline.lastIndexOf('\n', start - 1) + 1;
        int depth = 0;
        for (int i = lineStart; i < start; i++) {
            char c = baseline.charAt(i);
            if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                depth--;
            }
        }
        return depth > 0;
    }

    /**
     * 以单键映射 {@code k: value} 渲染，取值部分；行尾统一为 {@code \n}、无结尾换行，续行相对根键缩进
     */
    private static String dumpValue(Object value, boolean flow) {
        DumperOptions options = dumpOptions(flow);
        StringWriter out = new StringWriter();
        newYaml(options).dump(Collections.singletonMap("k", value), out);
        String dumped = out.toString();
        String snippet;
        if (dumped.startsWith("{")) {
            // 流式风格下根映射整体渲染为 {k: value}
            snippet = dumped.substring(3, dumped.length() - 2);
            if (snippet.startsWith(" ")) {
                snippet = snippet.substring(1);
            }
        } else {
            snippet = dumped.substring(dumped.indexOf(':') + 1);
            if (snippet.startsWith(" ")) {
                snippet = snippet.substring(1);
            }
            if (snippet.startsWith("\n")) {
                snippet = snippet.substring(1);
            }
            if (snippet.endsWith("\n")) {
                snippet = snippet.substring(0, snippet.length() - 1);
            }
        }
        return snippet;
    }

    /**
     * 把映射渲染成可读的 YAML 全文：块风格、两格缩进，多行字符串用块标量
     */
    public static String dump(Map<String, Object> data) {
        StringWriter out = new StringWriter();
        newYaml(dumpOptions(false)).dump(data, out);
        return out.toString();
    }

    private static DumperOptions dumpOptions(boolean flow) {
        DumperOptions options = new DumperOptions();
        options.setIndent(2);
        options.setDefaultFlowStyle(flow ? DumperOptions.FlowStyle.FLOW : DumperOptions.FlowStyle.BLOCK);
        options.setLineBreak(DumperOptions.LineBreak.UNIX);
        options.setWidth(800);
        return options;
    }

    /**
     * 多行字符串按块标量渲染，SnakeYAML 判定无法用块标量表达时由它选择引号风格；流式上下文里直接用双引号
     */
    private static Yaml newYaml(DumperOptions options) {
        boolean flow = options.getDefaultFlowStyle() == DumperOptions.FlowStyle.FLOW;
        Representer representer = new Representer(options) {
            @Override
            protected Node representScalar(Tag tag, String text, DumperOptions.ScalarStyle style) {
                if (style == null && Tag.STR.equals(tag) && text.indexOf('\n') >= 0) {
                    style = flow ? DumperOptions.ScalarStyle.DOUBLE_QUOTED : DumperOptions.ScalarStyle.LITERAL;
                }
                return super.representScalar(tag, text, style);
            }
        };
        return new Yaml(new Constructor(new LoaderOptions()), representer, options);
    }

    private static String apply(String baseline, List<Edit> edits, String eol) {
        edits.sort((a, b) -> Integer.compare(b.start(), a.start()));
        StringBuilder sb = new StringBuilder(baseline.length() + 256);
        int cursor = baseline.length();
        for (Edit edit : edits) {
            sb.insert(0, baseline, edit.end(), cursor);
            sb.insert(0, toEol(edit.replacement(), eol));
            cursor = edit.start();
        }
        sb.insert(0, baseline, 0, cursor);
        return sb.toString();
    }

    private static String toEol(String text, String eol) {
        return "\n".equals(eol) ? text : text.replace("\n", eol);
    }

    /**
     * 整体回读：输出解析结果必须等于「基线解析结果 + 全部生效的覆盖」，任何一处不符都视为写入失败
     */
    @SuppressWarnings("unchecked")
    private static void verify(String baseline, String text, Map<String, Object> leaves, List<String> applied) {
        Map<String, Object> expected = toMap(read(baseline));
        Map<String, Object> actual;
        try {
            actual = toMap(read(text));
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new IllegalStateException(I18nService.tr("配置覆盖写入后回读不一致: {}", String.join(", ", applied)), e);
        }
        for (String path : applied) {
            String[] segments = path.split("\\.", -1);
            Map<String, Object> parent = descend(expected, segments);
            if (parent == null) {
                throw new IllegalStateException(I18nService.tr("配置覆盖写入后回读不一致: {}", path));
            }
            parent.put(segments[segments.length - 1], leaves.get(path));
        }
        if (!same(expected, actual)) {
            throw new IllegalStateException(I18nService.tr("配置覆盖写入后回读不一致: {}", String.join(", ", applied)));
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> descend(Map<String, Object> root, String[] segments) {
        Map<String, Object> current = root;
        for (int i = 0; i < segments.length - 1; i++) {
            if (!(current.get(segments[i]) instanceof Map<?, ?> next)) {
                return null;
            }
            current = (Map<String, Object>) next;
        }
        return current;
    }

    private static Object read(String text) {
        try {
            return new Yaml().load(new StringReader(text));
        } catch (YAMLException e) {
            throw new IllegalArgumentException(I18nService.tr("基线 YAML 无法解析"), e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toMap(Object node) {
        if (!(node instanceof Map<?, ?> map)) {
            throw new IllegalStateException(I18nService.tr("基线 YAML 顶层不是映射"));
        }
        return (Map<String, Object>) map;
    }

    /**
     * 结构化比较；数字按数值比较（Integer / Long / Double 的具体类型不参与）
     */
    private static boolean same(Object a, Object b) {
        if (a instanceof Map<?, ?> mapA && b instanceof Map<?, ?> mapB) {
            if (mapA.size() != mapB.size()) {
                return false;
            }
            for (Map.Entry<?, ?> entry : mapA.entrySet()) {
                if (!mapB.containsKey(entry.getKey()) || !same(entry.getValue(), mapB.get(entry.getKey()))) {
                    return false;
                }
            }
            return true;
        }
        if (a instanceof List<?> listA && b instanceof List<?> listB) {
            if (listA.size() != listB.size()) {
                return false;
            }
            for (int i = 0; i < listA.size(); i++) {
                if (!same(listA.get(i), listB.get(i))) {
                    return false;
                }
            }
            return true;
        }
        if (a instanceof Number numberA && b instanceof Number numberB) {
            try {
                return new BigDecimal(numberA.toString()).compareTo(new BigDecimal(numberB.toString())) == 0;
            } catch (NumberFormatException e) {
                return numberA.toString().equals(numberB.toString());
            }
        }
        return Objects.equals(a, b);
    }
}
