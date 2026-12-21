package com.zm.kilacraftAI.i18n;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 主源码静态扫描器（测试作用域）。
 *
 * <p>剥离注释与字符字面量、保留偏移与行号，识别交给翻译通道的调用点与字符串字面量，
 * 供 i18n 契约测试与审计报告使用。无法静态解析的实参（变量、三元表达式、枚举取值等）
 * 标记为动态调用，由报告列出供人工复核，不直接判失败。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
final class I18nSourceScanner {

    /**
     * 汉字与全角标点：两者都是要翻译的内容
     */
    static final Pattern TRANSLATABLE = Pattern.compile("[\\u4e00-\\u9fff\\u3000-\\u303f\\uff00-\\uffef]");
    static final Pattern CJK = Pattern.compile("[\\u4e00-\\u9fff]");
    private static final Pattern CALL_START = Pattern.compile("(PluginLoggerUtil\\.(?:info|warn|debug|error)|(?<![\\w.])I18nService\\.tr" + "|SkillResult\\.(?:success|failure|needInfo)|SkillResultFormatter\\.skipped" + "|String\\.format|\\.formatted)\\(");
    private static final Pattern CONSTANT = Pattern.compile("\\bString\\s+(\\w+)\\s*=\\s*(\"\"\"[\\s\\S]*?\"\"\"|\"(?:[^\"\\\\]|\\\\.)*\")\\s*;");
    private static final Pattern QUALIFIED_CONSTANT = Pattern.compile("^([A-Za-z_$][\\w$]*)\\.([A-Za-z_$][\\w$]*)$");
    private static final Pattern IDENTIFIER = Pattern.compile("^[A-Za-z_$][\\w$]*$");
    /**
     * 把标点当数据检查的方法：判断、切分、替换，不产生输出
     */
    private static final String INSPECTION_METHODS = "(?:endsWith|startsWith|contains|equals|equalsIgnoreCase|split|replace|replaceAll|indexOf|lastIndexOf|charAt|trim)";
    /**
     * 字面量作为实参时的被调方法；回看窗口可能跨行，通配要能越过换行
     */
    private static final Pattern INSPECTION_CALLEE = Pattern.compile(".*\\." + INSPECTION_METHODS + "$", Pattern.DOTALL);
    /**
     * 字面量作为接收者：{@code "…".equals(x)}
     */
    private static final Pattern INSPECTION_RECEIVER = Pattern.compile("\\s*\\." + INSPECTION_METHODS + "\\s*\\(");

    private I18nSourceScanner() {
    }

    enum CallKind {
        TR, LOG, SKILL_RESULT, FORMAT, BARE_PUNCTUATION
    }

    record CallSite(String file, int line, CallKind kind, String key, String module, String rawKey, String rawModule,
                    boolean dynamicKey, boolean dynamicModule, String context) {

        String location() {
            return file + ":" + line;
        }
    }

    record StringLiteral(String value, int start, int end) {
    }

    /**
     * 一个主源码文件：保留原始文本、去注释后的等长文本与行索引。
     */
    static final class SourceFile {
        private final Path path;
        private final String relativePath;
        private final String raw;
        private final String code;
        private final int[] lineStarts;

        private SourceFile(Path path, String relativePath, String raw, String code) {
            this.path = path;
            this.relativePath = relativePath;
            this.raw = raw;
            this.code = code;
            List<Integer> starts = new ArrayList<>();
            starts.add(0);
            for (int i = 0; i < raw.length(); i++) {
                if (raw.charAt(i) == '\n') {
                    starts.add(i + 1);
                }
            }
            this.lineStarts = starts.stream().mapToInt(Integer::intValue).toArray();
        }

        Path path() {
            return path;
        }

        String relativePath() {
            return relativePath;
        }

        String raw() {
            return raw;
        }

        String code() {
            return code;
        }

        int lineOf(int offset) {
            int lo = 0;
            int hi = lineStarts.length - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (lineStarts[mid] <= offset) {
                    lo = mid + 1;
                } else {
                    hi = mid - 1;
                }
            }
            return hi + 1;
        }

        String lineText(int line) {
            int start = lineStarts[Math.max(0, line - 1)];
            int end = line < lineStarts.length ? lineStarts[line] : raw.length();
            return raw.substring(start, Math.min(end, raw.length())).strip();
        }
    }

    static final class ScanResult {
        private final List<SourceFile> files;
        private final List<CallSite> calls;
        private final Set<String> literals;

        private ScanResult(List<SourceFile> files, List<CallSite> calls, Set<String> literals) {
            this.files = List.copyOf(files);
            this.calls = List.copyOf(calls);
            this.literals = Set.copyOf(literals);
        }

        List<SourceFile> files() {
            return files;
        }

        List<CallSite> calls() {
            return calls;
        }

        Set<String> literals() {
            return literals;
        }

        List<CallSite> callsOf(CallKind kind) {
            return calls.stream().filter(c -> c.kind() == kind).toList();
        }
    }

    static ScanResult scan() throws IOException {
        return scan(Path.of("src/main/java"));
    }

    static ScanResult scan(Path root) throws IOException {
        List<Path> paths;
        try (Stream<Path> files = Files.walk(root)) {
            paths = files.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        }

        List<SourceFile> files = new ArrayList<>();
        Map<Path, Map<String, String>> constantsByFile = new HashMap<>();
        Map<String, Map<String, String>> constantsByClass = new HashMap<>();
        Set<String> allLiterals = new LinkedHashSet<>();
        List<CallSite> calls = new ArrayList<>();

        // 先收齐全部文件的字符串常量：跨文件引用不依赖文件的处理顺序
        for (Path path : paths) {
            String raw = Files.readString(path, StandardCharsets.UTF_8);
            SourceFile file = new SourceFile(path, relative(root, path), raw, stripComments(raw));
            files.add(file);

            Map<String, String> constants = collectConstants(file.code());
            constantsByFile.put(path, constants);
            if (!constants.isEmpty()) {
                constantsByClass.put(className(path), constants);
            }
        }
        for (SourceFile file : files) {
            List<StringLiteral> literals = extractLiterals(file);
            for (StringLiteral literal : literals) {
                allLiterals.add(literal.value());
            }
            collectCalls(file, literals, constantsByFile, constantsByClass, calls);
        }

        return new ScanResult(files, calls, allLiterals);
    }

    private static String relative(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    private static String className(Path path) {
        String name = path.getFileName().toString();
        return name.endsWith(".java") ? name.substring(0, name.length() - 5) : name;
    }

    private static Map<String, String> collectConstants(String code) {
        Map<String, String> constants = new LinkedHashMap<>();
        Matcher m = CONSTANT.matcher(code);
        while (m.find()) {
            String value = literalValue(m.group(2));
            if (value != null) {
                constants.putIfAbsent(m.group(1), value);
            }
        }
        return constants;
    }

    private static String resolveValue(String raw, SourceFile file, Map<Path, Map<String, String>> constantsByFile, Map<String, Map<String, String>> constantsByClass) {
        String expr = raw.strip();
        String literal = literalValue(expr);
        if (literal != null) {
            return literal;
        }
        if (IDENTIFIER.matcher(expr).matches()) {
            Map<String, String> sameFile = constantsByFile.get(file.path());
            return sameFile != null ? sameFile.get(expr) : null;
        }
        Matcher qualified = QUALIFIED_CONSTANT.matcher(expr);
        if (qualified.matches()) {
            Map<String, String> byClass = constantsByClass.get(qualified.group(1));
            return byClass != null ? byClass.get(qualified.group(2)) : null;
        }
        return null;
    }

    private static void collectCalls(SourceFile file, List<StringLiteral> literals, Map<Path, Map<String, String>> constantsByFile, Map<String, Map<String, String>> constantsByClass, List<CallSite> out) {
        String code = file.code();
        Matcher m = CALL_START.matcher(code);
        while (m.find()) {
            String marker = m.group(1);
            List<String> arguments = arguments(code, m.end() - 1);
            if (arguments.isEmpty()) {
                continue;
            }
            int line = file.lineOf(m.start());
            String context = file.lineText(line);
            String filePath = file.relativePath();

            if (marker.startsWith("PluginLoggerUtil")) {
                if (arguments.size() == 1) {
                    String rawKey = arguments.get(0).strip();
                    String key = resolveValue(rawKey, file, constantsByFile, constantsByClass);
                    out.add(new CallSite(filePath, line, CallKind.LOG, key, null, rawKey, null, key == null, false, context));
                } else {
                    String rawModule = arguments.get(0).strip();
                    String module = resolveValue(rawModule, file, constantsByFile, constantsByClass);
                    String rawKey = arguments.get(1).strip();
                    String key = resolveValue(rawKey, file, constantsByFile, constantsByClass);
                    out.add(new CallSite(filePath, line, CallKind.LOG, key, module, rawKey, rawModule, key == null, module == null, context));
                }
            } else if (marker.endsWith("I18nService.tr")) {
                String rawKey = arguments.get(0).strip();
                String key = resolveValue(rawKey, file, constantsByFile, constantsByClass);
                out.add(new CallSite(filePath, line, CallKind.TR, key, null, rawKey, null, key == null, false, context));
            } else if (marker.startsWith("SkillResult") || marker.startsWith("SkillResultFormatter")) {
                String rawKey = arguments.get(0).strip();
                String key = resolveValue(rawKey, file, constantsByFile, constantsByClass);
                out.add(new CallSite(filePath, line, CallKind.SKILL_RESULT, key, null, rawKey, null, key == null, false, context));
            } else if (marker.equals("String.format") || marker.endsWith(".formatted")) {
                String rawKey;
                if (marker.equals("String.format")) {
                    rawKey = arguments.get(0).strip();
                } else {
                    rawKey = receiverExpression(code, m.start());
                    if (rawKey == null) {
                        rawKey = "";
                    }
                }
                String key = rawKey.isEmpty() ? null : literalValue(rawKey);
                out.add(new CallSite(filePath, line, CallKind.FORMAT, key, null, rawKey, null, key == null, false, context));
            }
        }

        checkBarePunctuation(file, code, literals, out);
    }

    private static void checkBarePunctuation(SourceFile file, String code, List<StringLiteral> literals, List<CallSite> out) {
        for (StringLiteral literal : literals) {
            String value = literal.value();
            if (value.length() != 1 || !isFullWidth(value.charAt(0))) {
                continue;
            }
            String before = code.substring(Math.max(0, literal.start() - 40), literal.start()).stripTrailing();
            String callee = before.endsWith("(") ? before.substring(0, before.length() - 1).stripTrailing() : "";
            boolean translated = callee.endsWith("I18nService.tr");
            boolean inspected = INSPECTION_CALLEE.matcher(callee).matches() || INSPECTION_RECEIVER.matcher(code).region(literal.end(), Math.min(code.length(), literal.end() + 40)).lookingAt();
            if (!translated && !inspected) {
                int line = file.lineOf(literal.start());
                out.add(new CallSite(file.relativePath(), line, CallKind.BARE_PUNCTUATION, value, null, "\"" + value + "\"", null, false, false, file.lineText(line)));
            }
        }
    }

    private static boolean isFullWidth(char c) {
        return (c >= '\u3000' && c <= '\u303f') || (c >= '\uff00' && c <= '\uffef');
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

    /**
     * 取 {@code ".formatted(" 之前的接收者字面量文本；不是简单字面量时返回 null。
     */
    private static String receiverExpression(String code, int dotIndex) {
        int end = dotIndex - 1;
        while (end >= 0 && Character.isWhitespace(code.charAt(end))) {
            end--;
        }
        if (end < 1 || code.charAt(end) != '"') {
            return null;
        }
        if (end >= 2 && code.charAt(end - 1) == '"' && code.charAt(end - 2) == '"') {
            return null;
        }
        for (int i = end - 1; i >= 0; i--) {
            if (code.charAt(i) != '"') {
                continue;
            }
            int backslashes = 0;
            for (int j = i - 1; j >= 0 && code.charAt(j) == '\\'; j--) {
                backslashes++;
            }
            if (backslashes % 2 == 0) {
                return code.substring(i, end + 1);
            }
        }
        return null;
    }

    private static List<StringLiteral> extractLiterals(SourceFile file) {
        List<StringLiteral> result = new ArrayList<>();
        String code = file.code();
        int n = code.length();
        int i = 0;
        while (i < n) {
            if (code.charAt(i) != '"') {
                i++;
                continue;
            }
            if (code.startsWith("\"\"\"", i)) {
                int end = code.indexOf("\"\"\"", i + 3);
                if (end < 0) {
                    break;
                }
                result.add(new StringLiteral(unescape(code.substring(i + 3, end)), i, end + 3));
                i = end + 3;
                continue;
            }
            int end = i + 1;
            while (end < n && code.charAt(end) != '"') {
                end += code.charAt(end) == '\\' ? 2 : 1;
            }
            if (end >= n) {
                break;
            }
            result.add(new StringLiteral(unescape(code.substring(i + 1, end)), i, end + 1));
            i = end + 1;
        }
        return result;
    }

    /**
     * 实参是字符串字面量或字符串常量时取其值，其余返回 null。
     */
    private static String literalValue(String expression) {
        if (expression == null) {
            return null;
        }
        String expr = expression.strip();
        if (expr.startsWith("\"\"\"") && expr.endsWith("\"\"\"") && expr.length() >= 6) {
            return unescape(expr.substring(3, expr.length() - 3));
        }
        if (expr.length() < 2 || expr.charAt(0) != '"' || expr.charAt(expr.length() - 1) != '"') {
            return null;
        }
        for (int i = 1; i < expr.length() - 1; i++) {
            char c = expr.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '"') {
                return null;
            }
        }
        return unescape(expr.substring(1, expr.length() - 1));
    }

    private static String unescape(String literal) {
        StringBuilder sb = new StringBuilder(literal.length());
        for (int i = 0; i < literal.length(); i++) {
            char c = literal.charAt(i);
            if (c == '\\' && i + 1 < literal.length()) {
                char next = literal.charAt(++i);
                switch (next) {
                    case 'n' -> sb.append('\n');
                    case 't' -> sb.append('\t');
                    case 'r' -> sb.append('\r');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 's' -> sb.append(' ');
                    case 'u' -> {
                        if (i + 4 < literal.length()) {
                            String hex = literal.substring(i + 1, i + 5);
                            try {
                                sb.append((char) Integer.parseInt(hex, 16));
                                i += 4;
                            } catch (NumberFormatException e) {
                                sb.append('\\').append(next);
                            }
                        } else {
                            sb.append('\\').append(next);
                        }
                    }
                    default -> sb.append(next);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 把注释换成空格（字符串、字符与文本块原样保留，长度与行号不变），Javadoc 里的示例不会被当成调用。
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
                while (end < n) {
                    char ch = src.charAt(end);
                    if (ch == '\\') {
                        end += 2;
                        continue;
                    }
                    if (ch == c) {
                        break;
                    }
                    end++;
                }
                int literalEnd = Math.min(end + 1, n);
                if (c == '"') {
                    out.append(src, i, literalEnd);
                } else {
                    for (int j = i; j < literalEnd; j++) {
                        out.append(j == i || j == literalEnd - 1 ? '\'' : ' ');
                    }
                }
                i = end + 1;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }
}
