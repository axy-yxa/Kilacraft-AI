package com.zm.kilacraftAI.service.fileops;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * 文件内容搜索（大小写不敏感子串）——定位原语，杜绝全文件逐轮扫描。
 *
 * <p>目标可为单文件或目录（目录递归至多 {@link #MAX_DEPTH} 层、仅文本扩展名、扫描文件数封顶）。
 * 命中行原文返回（敏感值可能出现在行内——掩码由调用方按需应用于结果文本）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public final class FileContentSearcher {

    /**
     * 目录递归深度上限
     */
    private static final int MAX_DEPTH = 3;

    /**
     * 目录模式下最多扫描的文件数（防巨目录全遍历）
     */
    private static final int MAX_FILES = 500;
    private static final long MAX_SCAN_BYTES = 64L * 1024L * 1024L;
    private static final int MAX_LINE_CHARS = 16_384;

    private static final List<String> TEXT_EXTENSIONS = List.of(".yml", ".yaml", ".txt", ".log", ".json", ".properties", ".md", ".sk", ".conf", ".cfg", ".gz");

    /**
     * 命中行：文件相对显示路径 + 行号 + 行文本（已 trim 至合理长度）。
     */
    public record SearchHit(String file, int line, String text) {
    }

    private FileContentSearcher() {
    }

    /**
     * 在目标（文件或目录）中搜索模式串，命中数达 maxResults 即止。
     */
    public static List<SearchHit> search(Path target, String pattern, int maxResults) throws IOException {
        List<SearchHit> hits = new ArrayList<>();
        String needle = pattern.toLowerCase(Locale.ROOT);
        if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            searchFile(target, target, needle, maxResults, hits);
            return hits;
        }
        try (Stream<Path> walk = Files.walk(target, MAX_DEPTH)) {
            List<Path> files = walk.filter(path -> !Files.isSymbolicLink(path)).filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)).filter(FileContentSearcher::isTextFile).limit(MAX_FILES).toList();
            for (Path f : files) {
                if (hits.size() >= maxResults) {
                    break;
                }
                searchFile(f, target, needle, maxResults, hits);
            }
        }
        return hits;
    }

    private static void searchFile(Path file, Path displayBase, String needle, int maxResults, List<SearchHit> hits) throws IOException {
        try (BufferedReader reader = openReader(file)) {
            String line;
            int lineNo = 0;
            long scannedBytes = 0;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                scannedBytes += line.getBytes(StandardCharsets.UTF_8).length + 1L;
                if (scannedBytes > MAX_SCAN_BYTES) {
                    return;
                }
                if (line.length() > MAX_LINE_CHARS) {
                    line = line.substring(0, MAX_LINE_CHARS);
                }
                if (line.toLowerCase(Locale.ROOT).contains(needle)) {
                    String trimmed = line.length() > 200 ? line.substring(0, 200) + "..." : line;
                    String display = displayBase.equals(file) ? file.getFileName().toString() : displayBase.relativize(file).toString().replace('\\', '/');
                    hits.add(new SearchHit(display, lineNo, trimmed));
                    if (hits.size() >= maxResults) {
                        return;
                    }
                }
            }
        }
    }

    private static BufferedReader openReader(Path file) throws IOException {
        InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
        if (file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".gz")) {
            input = new GZIPInputStream(input);
        }
        return new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
    }

    private static boolean isTextFile(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return TEXT_EXTENSIONS.stream().anyMatch(name::endsWith);
    }
}
