package com.zm.kilacraftAI.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@link ConfigSchemaMarker} 的读写契约：四项属性原样往返、原子写不留临时文件；
 * 文件不存在、无法解析、缺少 schema 一律视为不存在；更高版本的标记原样读出，由调用方决定如何处置。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class ConfigSchemaMarkerTest {

    @TempDir
    Path dataFolder;

    private static void writeText(Path folder, String content) throws IOException {
        Files.createDirectories(folder);
        Files.writeString(folder.resolve(ConfigSchemaMarker.FILE_NAME), content, StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("写入的标记四项齐全可原样读回，目录里只留下标记文件本身")
    void writtenMarkerRoundTrips() throws IOException {
        ConfigSchemaMarker.Marker marker = new ConfigSchemaMarker.Marker(ConfigSchemaMarker.CURRENT_SCHEMA, "3.0.0", "en", "2026-12-21T00:00:00+08:00");

        ConfigSchemaMarker.write(dataFolder, marker);

        assertEquals(marker, ConfigSchemaMarker.read(dataFolder));
        assertEquals("""
                schema=3
                plugin=3.0.0
                language=en
                at=2026-12-21T00:00:00+08:00
                """, Files.readString(dataFolder.resolve(ConfigSchemaMarker.FILE_NAME), StandardCharsets.UTF_8));
        try (var files = Files.list(dataFolder)) {
            assertEquals(List.of(ConfigSchemaMarker.FILE_NAME), files.map(path -> path.getFileName().toString()).toList());
        }
    }

    @Test
    @DisplayName("文件不存在、不是属性格式、缺少 schema 或 schema 非正整数时视为不存在")
    void unreadableMarkerCountsAsAbsent() throws IOException {
        assertNull(ConfigSchemaMarker.read(dataFolder));

        for (String content : new String[]{"", "not a properties file at all", "schema=abc", "schema=0", "schema=-1", "plugin=3.0.0"}) {
            writeText(dataFolder, content);
            assertNull(ConfigSchemaMarker.read(dataFolder), "应视为不存在：" + content);
        }
    }

    @Test
    @DisplayName("更高版本的标记原样读出，多余属性被忽略，重复写入以后者为准")
    void futureMarkerIsReadVerbatim() throws IOException {
        writeText(dataFolder, """
                schema=4
                plugin=9.9.9
                language=zh
                at=x
                extra=ignored
                """);

        assertEquals(new ConfigSchemaMarker.Marker(4, "9.9.9", "zh", "x"), ConfigSchemaMarker.read(dataFolder));

        ConfigSchemaMarker.write(dataFolder, new ConfigSchemaMarker.Marker(3, "3.0.0", "en", "later"));
        assertEquals(new ConfigSchemaMarker.Marker(3, "3.0.0", "en", "later"), ConfigSchemaMarker.read(dataFolder));
    }

    @Test
    @DisplayName("数据目录还不存在时，写入会创建目录")
    void writeCreatesMissingDataFolder() throws IOException {
        Path nested = dataFolder.resolve("plugins/Kilacraft-AI");

        ConfigSchemaMarker.write(nested, new ConfigSchemaMarker.Marker(3, "3.0.0", "zh", "t"));

        assertEquals(new ConfigSchemaMarker.Marker(3, "3.0.0", "zh", "t"), ConfigSchemaMarker.read(nested));
    }
}
