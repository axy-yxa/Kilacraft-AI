package com.zm.kilacraftAI.service.fileops;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

    /**
     * 窗口读与内容搜索契约：行号锚定格式、窗口钳制、敏感掩码、大文件局部读取；
     * 搜索的单文件与目录模式、命中封顶、大小写不敏感。
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
class FileWindowReaderAndSearcherTest {

    @TempDir
    Path dir;

    private Path write(String name, String content) throws IOException {
        Path p = dir.resolve(name);
        Files.createDirectories(p.getParent() != null ? p.getParent() : dir);
        Files.writeString(p, content);
        return p;
    }

    @Test
    void windowReadNumbersLinesAndClamps() throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 10; i++) {
            sb.append("line").append(i).append('\n');
        }
        Path file = write("config.yml", sb.toString());

        FileWindowReader.ReadResult r = FileWindowReader.read(file, 3, 4, 1024 * 1024, 1000,
                new SensitiveItemProtector());
        assertEquals(10, r.totalLines());
        assertEquals(3, r.startLine());
        assertEquals(6, r.endLine());
        assertTrue(r.numberedText().startsWith("    3 | line3"));
        assertTrue(r.numberedText().contains("    6 | line6"));
        assertTrue(r.numberedText().lines().noneMatch(l -> l.contains("line7")),
                "窗口外行不得出现");
    }

    @Test
    void windowReadMasksSensitiveValues() throws IOException {
        Path file = write("llm.yml", "api_key: sk-real\nmodel: chat\n");
        FileWindowReader.ReadResult r = FileWindowReader.read(file, 1, 10, 1024 * 1024, 1000,
                new SensitiveItemProtector());
        assertTrue(r.numberedText().contains("api_key: ***"), "敏感值读侧掩码");
        assertTrue(!r.numberedText().contains("sk-real"), "密钥不得进入返回文本");
    }

    @Test
    void oversizedFileSupportsLocalWindow() throws IOException {
        Path file = write("big.log", "x".repeat(300 * 1024) + "\nneedle\n");
        FileWindowReader.ReadResult r = FileWindowReader.read(file, 2, 1, 256 * 1024, 1000,
                new SensitiveItemProtector());
        assertEquals(2, r.totalLines());
        assertTrue(r.numberedText().contains("needle"));
    }

    @Test
    void searchSingleFileCaseInsensitive() throws IOException {
        Path file = write("config.yml", "Top_N: 5\nother: 1\ntop_n_extra: 9\n");
        List<FileContentSearcher.SearchHit> hits = FileContentSearcher.search(file, "TOP_N", 10);
        assertEquals(2, hits.size());
        assertEquals(1, hits.get(0).line());
        assertEquals(3, hits.get(1).line());
        assertEquals("Top_N: 5", hits.get(0).text());
    }

    @Test
    void searchDirectoryRecursesAndCaps() throws IOException {
        write("plugins/A/config.yml", "target_key: 1\n");
        write("plugins/B/sub/deep.txt", "target_key: 2\n");
        write("plugins/C/skip.bin", "target_key: 3\n");
        List<FileContentSearcher.SearchHit> hits = FileContentSearcher.search(dir.resolve("plugins"), "target_key", 1);
        assertEquals(1, hits.size(), "maxResults 封顶");
        assertTrue(hits.get(0).file().endsWith(".yml") || hits.get(0).file().endsWith(".txt"));
    }

    @Test
    void searchLineTruncatedTo200Chars() throws IOException {
        Path file = write("long.txt", "a".repeat(300) + "\n");
        List<FileContentSearcher.SearchHit> hits = FileContentSearcher.search(file, "a", 10);
        assertEquals(1, hits.size());
        assertEquals(203, hits.get(0).text().length(), "超长行截断到 200 + 省略号");
    }
}
