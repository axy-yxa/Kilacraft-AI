package com.zm.kilacraftAI.service.fileops;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 文件操作审计投影——阻止原始 patch、整文件内容和敏感值进入通用审计链路。
 *
 * @author Zm_Mmm
 * @since 2026-08-20
 */
public final class FileOpsAuditSanitizer {

    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile("(?i)(\\b(?:api[_-]?key|client[_-]?key|access[_-]?key|private[_-]?key|password|secret|credential)\\b\\s*[:=]\\s*)([^,\\s}]+)");

    private FileOpsAuditSanitizer() {
    }

    /**
     * 生成只包含安全摘要的实体副本；文件内容字段不保留原文。
     */
    public static Map<String, String> sanitizeEntities(Map<String, String> entities) {
        if (entities == null || entities.isEmpty()) {
            return entities;
        }
        Map<String, String> safe = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : entities.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (isContentField(key)) {
                safe.put(key, summarize(value));
            } else {
                safe.put(key, value);
            }
        }
        return safe;
    }

    /**
     * 对面向审计、生命周期和历史的文本做敏感项掩码。
     */
    public static String sanitizeText(String text, SensitiveItemProtector protector) {
        if (text == null) {
            return text;
        }
        text = maskSecretAssignments(text);
        if (protector == null) {
            return text;
        }
        StringBuilder safe = new StringBuilder(text.length());
        String[] lines = text.split("\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String prefix = "";
            if (line.startsWith("+ ") || line.startsWith("- ") || line.startsWith("  ")) {
                prefix = line.substring(0, 2);
                line = line.substring(2);
            }
            safe.append(prefix).append(protector.mask(line));
            if (i + 1 < lines.length) {
                safe.append('\n');
            }
        }
        return safe.toString();
    }

    private static boolean isContentField(String key) {
        return "old_text".equals(key) || "new_text".equals(key) || "content".equals(key);
    }

    /**
     * 密钥形态掩码（不依赖运行时配置）：键值对形态的敏感值替换为 ***，
     * 供无 skill 上下文、无法取配置消费方的兜底脱敏（如裁决 reasoning）。
     */
    public static String maskSecretAssignments(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        return SECRET_ASSIGNMENT.matcher(text).replaceAll("$1***");
    }

    private static String summarize(String value) {
        if (value == null) {
            return "<omitted:null>";
        }
        return "<omitted:length=" + value.length() + ",sha256=" + sha256(value) + ">";
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
