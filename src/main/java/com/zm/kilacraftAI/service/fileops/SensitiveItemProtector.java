package com.zm.kilacraftAI.service.fileops;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 敏感配置项防护——项级防线（文件级全部可写，敏感项绝不进入 AI 视野与产物）。
 *
 * <p>三重消费点：①读侧掩码——file_read 返回前 {@link #mask} 把敏感值替换为
 * {@code ***}，密钥从不进入 LLM 上下文/对话历史/trace/审计；②写侧拦截——行级编辑的
 * old/new 触及敏感项即拒绝；③含敏感项的文件禁整文件写（创作调用只见过掩码内容，
 * 整文件重写会把 {@code ***} 写回真实文件）。</p>
 *
 * <p>匹配规则：提取行内 key（{@code key: value} / {@code key=value} 形态），归一化
 * （小写 + 去 {@code _-} 分隔符）后做子串匹配。默认敏感词 {@link #DEFAULT_SENSITIVE_KEYS}
 * 不含裸 {@code token}——{@code max_tokens} 归一化为 {@code maxtokens} 含 {@code token}
 * 会误伤（llm.yml 的 token 配置是合法编辑目标），token 类密钥由服主按实际字段名追加。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public final class SensitiveItemProtector {

    /**
     * 默认敏感词（归一化后子串匹配）。服主可经配置追加。
     */
    public static final List<String> DEFAULT_SENSITIVE_KEYS = List.of("apikey", "password", "secret", "clientkey", "accesskey", "privatekey", "credential");

    /**
     * 行内 key=value / key: value 的 key 捕获（含 YAML 嵌套缩进与点分路径）。
     */
    private static final Pattern KEY_VALUE_LINE = Pattern.compile("^(\\s*[\\w.\\-]+)\\s*[:=].*$");

    /**
     * 行中部 key=value 对捕获（日志行形如「... (password=xxx) ...」）。值截止于空白与
     * 常见成对/分隔标点；仅读侧掩码使用，写侧拦截仍走行首精确判定。
     */
    private static final Pattern EMBEDDED_PAIR = Pattern.compile("([\\w.\\-]+)\\s*([:=])\\s*(\"[^\"]*\"|'[^']*'|[^\\s,;&)}\\]]+)");

    private final List<String> sensitiveKeys;

    public SensitiveItemProtector() {
        this(DEFAULT_SENSITIVE_KEYS);
    }

    public SensitiveItemProtector(List<String> sensitiveKeys) {
        this.sensitiveKeys = sensitiveKeys == null ? List.of() : sensitiveKeys.stream().filter(key -> key != null && !key.isBlank()).map(SensitiveItemProtector::normalizeKey).distinct().toList();
    }

    /**
     * 读侧掩码：敏感项的值替换为 {@code ***}（保留 key 与行结构，LLM 仍能看到配置项存在与位置）。
     */
    public String mask(String content) {
        if (content == null || content.isEmpty()) {
            return content;
        }
        StringBuilder sb = new StringBuilder(content.length());
        for (String line : content.split("\n", -1)) {
            sb.append(maskLine(line)).append('\n');
        }
        sb.setLength(sb.length() - 1);
        return sb.toString();
    }

    /**
     * 写侧判定：文本中是否存在敏感项行（触及即拒绝编辑/整文件写）。
     */
    public boolean containsSensitiveLine(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (String line : text.split("\n", -1)) {
            if (isSensitiveLine(line)) {
                return true;
            }
        }
        return false;
    }

    private boolean isSensitiveLine(String line) {
        Matcher m = KEY_VALUE_LINE.matcher(line);
        if (!m.matches()) {
            return false;
        }
        String normalizedKey = normalizeKey(m.group(1));
        for (String key : sensitiveKeys) {
            if (normalizedKey.contains(key)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeKey(String key) {
        return key.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
    }

    private String maskLine(String line) {
        Matcher m = KEY_VALUE_LINE.matcher(line);
        if (m.matches() && isSensitiveLine(line)) {
            return m.group(1) + ": ***";
        }
        return maskEmbeddedPairs(line);
    }

    /**
     * 行中部敏感对掩码：key 归一化后命中敏感词即把值替换为 ***（保留 key 与分隔符原形）。
     * 行首已由 {@link #maskLine} 折叠处理；此处覆盖日志行等 key 不在行首的形态。
     */
    private String maskEmbeddedPairs(String line) {
        Matcher m = EMBEDDED_PAIR.matcher(line);
        StringBuilder sb = new StringBuilder();
        boolean changed = false;
        while (m.find()) {
            String normalized = normalizeKey(m.group(1));
            boolean sensitive = sensitiveKeys.stream().anyMatch(normalized::contains);
            String replacement = sensitive ? m.group(1) + m.group(2) + "***" : m.group();
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
            changed |= sensitive;
        }
        if (!changed) {
            return line;
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
