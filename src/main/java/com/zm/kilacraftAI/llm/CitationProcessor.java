package com.zm.kilacraftAI.llm;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.zm.kilacraftAI.i18n.I18nService;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DeepSeek 联网搜索回复的引用处理：清掉正文里的内部标记，把真实来源整理成 Markdown 列表。
 *
 * <p>模型搜索后会在正文里写 {@code [citationurl:N]} 这样的标记。N 与返回的 sources 下标对不上，
 * 位置也对不上 annotations 区间，所以标记只删除、不编号。搜索结果不会带到下一轮对话，
 * 来源必须作为正文的一部分写回去，下一轮模型才能复述。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
public final class CitationProcessor {

    private static final int MAX_SOURCES = 5;
    private static final int MAX_TITLE_CODE_POINTS = 80;
    private static final String MARKER_HEAD = "[citationurl:";
    private static final String MARKER_REGEX = "(?i:\\[citationurl:\\d+])";
    /**
     * 行首的列表符 + 来源标签 + 冒号；其后是否只剩标记另行判断
     */
    private static final Pattern SOURCE_LABEL_LINE = Pattern.compile(
            "^\\s*(?:(?:[-+•]|\\d+[.)])\\s*)*(?:来源链接|资料来源|参考链接|参考资料|参考来源|引用来源|来源|参考|引用|(?i:references?|sources?))\\s*[：:](.*)$");
    private static final Pattern MARKER = Pattern.compile(MARKER_REGEX);
    private static final Pattern EMPHASIS_MARKS = Pattern.compile("[*_]");
    private static final Pattern MARKER_SEPARATORS = Pattern.compile("[\\s,，、;；]+");
    private static final Pattern EXTRA_SPACES = Pattern.compile("[ \\t]{2,}");
    private static final Pattern BLANK_RUNS = Pattern.compile("\\n{3,}");
    private static final Pattern NUMERIC_FRAGMENT = Pattern.compile("#\\d+$");

    private CitationProcessor() {
    }

    /**
     * 一条来源
     *
     * @param title 页面标题（已清理，非空）
     * @param url   页面地址（http/https，可直接放进 Markdown 链接）
     */
    public record Source(String title, String url) {
    }

    /**
     * 处理结果
     *
     * @param text    清理后的回答；有来源时末尾带「来源」块
     * @param sources 清理、去重后的来源，保持返回顺序
     */
    public record Result(String text, List<Source> sources) {
    }

    /**
     * 清理回答正文并附上来源
     *
     * @param raw         模型返回的完整正文
     * @param annotations 流式响应末分片里的 {@code delta.annotations}，没有则为 null
     * @return 清理后的回答与来源列表
     */
    public static Result process(String raw, @Nullable JsonArray annotations) {
        List<Source> sources = collectSources(annotations);
        String body = cleanBody(raw == null ? "" : raw);
        if (sources.isEmpty()) {
            return new Result(body, sources);
        }

        StringBuilder text = new StringBuilder(body.length() + 64);
        if (!body.isEmpty()) {
            text.append(body).append("\n\n");
        }
        // 「来源」单独作键会与诊断报告的表格列头撞车，这里用完整标签
        text.append(I18nService.tr("**来源**"));
        for (Source source : sources) {
            text.append("\n- [").append(source.title()).append("](").append(source.url()).append(")");
        }
        return new Result(text.toString(), sources);
    }

    /**
     * 流式输出期间的显示文本：去掉完整的标记；末尾若是半个标记，先扣住不显示
     *
     * @param accumulated 到目前为止累积的正文
     * @return 可以显示的文本
     */
    public static String forDisplay(String accumulated) {
        if (accumulated == null || accumulated.isEmpty()) {
            return "";
        }
        String cleaned = stripMarkers(accumulated);
        int bracket = cleaned.lastIndexOf('[');
        if (bracket >= 0 && isPartialMarker(cleaned.substring(bracket))) {
            return cleaned.substring(0, bracket);
        }
        return cleaned;
    }

    /**
     * 整理 annotations 里的来源：只留可用的 http(s) 地址，按地址去重，保持顺序，最多 {@value #MAX_SOURCES} 条
     */
    private static List<Source> collectSources(@Nullable JsonArray annotations) {
        if (annotations == null) {
            return List.of();
        }
        List<Source> sources = new ArrayList<>();
        Set<String> seenUrls = new LinkedHashSet<>();
        for (JsonElement element : annotations) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonElement citationElement = element.getAsJsonObject().get("url_citation");
            if (citationElement == null || !citationElement.isJsonObject()) {
                continue;
            }
            JsonObject citation = citationElement.getAsJsonObject();
            String url = usableUrl(stringValue(citation, "url"));
            if (url == null || !seenUrls.add(url)) {
                continue;
            }
            sources.add(new Source(cleanTitle(stringValue(citation, "title"), url), url));
            if (sources.size() == MAX_SOURCES) {
                break;
            }
        }
        return List.copyOf(sources);
    }

    /**
     * 地址要同时满足两端的要求：客户端用 {@code URI.create} 打开链接，聊天渲染以第一个右括号结束。
     * 注释里的地址大多带 {@code #1} 这样的纯数字结尾，是引用标记而不是页面锚点，去掉
     */
    private static String usableUrl(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String trimmed = NUMERIC_FRAGMENT.matcher(url.trim()).replaceFirst("");
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return null;
        }
        if (trimmed.indexOf(')') >= 0 || trimmed.indexOf(']') >= 0 || hasWhitespace(trimmed)) {
            return null;
        }
        try {
            URI uri = new URI(trimmed);
            String authority = uri.getRawAuthority();
            if (uri.getScheme() == null || authority == null || authority.isEmpty()) {
                return null;
            }
            return trimmed;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static boolean hasWhitespace(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 标题去掉会破坏 Markdown 链接的方括号与换行；为空时用地址本身
     */
    private static String cleanTitle(String title, String url) {
        if (title == null) {
            return url;
        }
        String cleaned = title.replace("[", "").replace("]", "").replace("\r", " ").replace("\n", " ");
        cleaned = EXTRA_SPACES.matcher(cleaned).replaceAll(" ").strip();
        return truncate(cleaned.isEmpty() ? url : cleaned, MAX_TITLE_CODE_POINTS);
    }

    /**
     * 按码点截断，不切开代理对
     */
    private static String truncate(String text, int maxCodePoints) {
        if (text.codePointCount(0, text.length()) <= maxCodePoints) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, maxCodePoints)) + "…";
    }

    private static String stringValue(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    /**
     * 清理正文：只有来源标签与标记的行整行删除，其余位置的标记删除并收拢空白
     */
    private static String cleanBody(String raw) {
        StringBuilder text = new StringBuilder(raw.length());
        boolean lineRemoved = false;
        for (String line : raw.split("\n", -1)) {
            if (isSourceOnlyLine(line)) {
                lineRemoved = true;
                continue;
            }
            if (!text.isEmpty()) {
                text.append('\n');
            }
            text.append(stripMarkers(line));
        }
        String body = lineRemoved ? BLANK_RUNS.matcher(text.toString()).replaceAll("\n\n") : text.toString();
        return dropTrailingPartialMarker(body).strip();
    }

    /**
     * 整行是否只有「列表符 + 来源标签 + 冒号 + 标记」。判断前先去掉强调符；
     * 至少要有一个标记，末尾的标记允许只剩半个（输出被截断）
     */
    private static boolean isSourceOnlyLine(String line) {
        Matcher label = SOURCE_LABEL_LINE.matcher(EMPHASIS_MARKS.matcher(line).replaceAll(""));
        if (!label.matches()) {
            return false;
        }
        String rest = label.group(1).strip();
        if (rest.endsWith(".") || rest.endsWith("。")) {
            rest = rest.substring(0, rest.length() - 1).stripTrailing();
        }
        if (rest.isEmpty()) {
            return false;
        }
        String[] tokens = MARKER_SEPARATORS.split(rest);
        for (int i = 0; i < tokens.length; i++) {
            boolean last = i == tokens.length - 1;
            if (tokens[i].isEmpty() || (!MARKER.matcher(tokens[i]).matches() && !(last && isPartialMarker(tokens[i])))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 输出被截断时，文本末尾可能只剩半个标记，把它去掉
     */
    private static String dropTrailingPartialMarker(String text) {
        int bracket = text.lastIndexOf('[');
        return bracket >= 0 && isPartialMarker(text.substring(bracket)) ? text.substring(0, bracket) : text;
    }

    /**
     * 删掉文本里的标记；标记所在的行收拢多出来的空白，其余行原样返回
     */
    private static String stripMarkers(String text) {
        if (!MARKER.matcher(text).find()) {
            return text;
        }
        StringBuilder cleaned = new StringBuilder(text.length());
        for (String line : text.split("\n", -1)) {
            String stripped = MARKER.matcher(line).replaceAll("");
            if (!cleaned.isEmpty()) {
                cleaned.append('\n');
            }
            cleaned.append(stripped.length() == line.length() ? line : EXTRA_SPACES.matcher(stripped).replaceAll(" ").stripTrailing());
        }
        return cleaned.toString();
    }

    /**
     * {@code tail} 是否是某个标记的前缀（从 {@code [} 开始，到冒号后的数字为止）
     */
    private static boolean isPartialMarker(String tail) {
        String lower = tail.toLowerCase(Locale.ROOT);
        if (lower.isEmpty() || lower.charAt(0) != '[') {
            return false;
        }
        int common = 0;
        int limit = Math.min(lower.length(), MARKER_HEAD.length());
        while (common < limit && lower.charAt(common) == MARKER_HEAD.charAt(common)) {
            common++;
        }
        // 超出共同前缀的部分：还没走完 "[citationurl:" 就偏离了，不是标记
        if (common < lower.length() && common < MARKER_HEAD.length()) {
            return false;
        }
        for (int i = common; i < lower.length(); i++) {
            if (!Character.isDigit(lower.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
