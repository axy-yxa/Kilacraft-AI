package com.zm.kilacraftAI.service.fileops;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;

/**
 * 行号锚定的窗口化文件读取——LLM 空间定位的坐标系（读输出带行号）。
 *
 * <p>输出形如 {@code "%5d | %s"}，敏感项经 {@link SensitiveItemProtector} 掩码后返回——
 * 密钥从不进入 LLM 上下文。文件超出字节上限时拒绝全量读取，引导先搜索定位（防大日志撑爆上下文）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public final class FileWindowReader {

    /**
     * 窗口读取结果：窗口元信息 + 行号化文本（供 message 与 LLM 消费）。
     */
    public record ReadResult(int totalLines, int startLine, int endLine, String numberedText, boolean truncated) {
    }

    private FileWindowReader() {
    }

    /**
     * 读取文件窗口（1 起始行号；offset/limit 越界时收敛到有效范围）。
     *
     * <p>读取采用流式扫描，文件总大小不再阻断局部窗口；maxBytes 限制返回窗口的
     * UTF-8 字节数，防止大日志被整文件载入内存。</p>
     *
     * @param maxBytes 单次窗口输出字节上限
     * @param maxLines 单次窗口行数硬上限（limit 的钳制值）
     */
    public static ReadResult read(Path file, int offset, int limit, long maxBytes, int maxLines, SensitiveItemProtector protector) throws IOException {
        int requestedStart = Math.max(1, offset);
        int requestedLimit = Math.max(1, Math.min(limit, maxLines));
        int total = 0;
        int start = requestedStart;
        int end = requestedStart - 1;
        long outputBytes = 0;
        boolean outputCapped = false;
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = openReader(file)) {
            String line;
            while ((line = reader.readLine()) != null) {
                total++;
                if (total < requestedStart || total >= requestedStart + requestedLimit || outputCapped) {
                    continue;
                }
                String maskedLine = protector.mask(line);
                String numbered = String.format("%5d | %s", total, maskedLine);
                long lineBytes = numbered.getBytes(StandardCharsets.UTF_8).length;
                long separatorBytes = outputBytes == 0 ? 0 : 1;
                if (outputBytes + separatorBytes + lineBytes > maxBytes) {
                    outputCapped = true;
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(numbered);
                outputBytes += separatorBytes + lineBytes;
                end = total;
            }
        }
        if (end < start) {
            start = total == 0 ? 1 : Math.min(requestedStart, total);
            end = start - 1;
        }
        boolean truncated = end < total || start > 1;
        return new ReadResult(total, start, Math.max(start - 1, end), sb.toString(), truncated);
    }

    private static BufferedReader openReader(Path file) throws IOException {
        InputStream input = Files.newInputStream(file);
        if (file.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".gz")) {
            input = new GZIPInputStream(input);
        }
        return new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
    }
}
