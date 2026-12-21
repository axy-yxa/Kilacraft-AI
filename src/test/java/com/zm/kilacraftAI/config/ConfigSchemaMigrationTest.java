package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ConfigSchemaMigration#prepare} 在不涉及归档重建的四种初始状态下的行为：全新初始化生成并写标记；
 * 标记为当前版本时只补缺失文件且用标记记录的生成语言；没有标记但已有配置、标记版本不同，都不改动任何文件。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class ConfigSchemaMigrationTest {

    private static final Path DATA = Path.of("data");

    @TempDir
    Path temp;

    @AfterEach
    void reset() {
        LanguageRegistry.configure("zh");
        ConfigResourceUtil.invalidateCatalogs();
    }

    /**
     * 充当插件 JAR：8 个功能配置各有一份中文基线，config.yml 另有英文译文
     */
    private URLClassLoader jar() throws IOException {
        for (String file : FunctionalConfigFiles.FILES) {
            Path target = temp.resolve("jar").resolve(file);
            Files.createDirectories(target.getParent());
            Files.writeString(target, "value: 中文\n", StandardCharsets.UTF_8);
        }
        Files.createDirectories(temp.resolve("jar/i18n/en"));
        Files.writeString(temp.resolve("jar/i18n/en/config.yml"), "value: English\n", StandardCharsets.UTF_8);
        return new URLClassLoader(new URL[]{temp.resolve("jar").toUri().toURL()}, null);
    }

    private Path dataFolder() throws IOException {
        return Files.createDirectories(temp.resolve(DATA));
    }

    private static String content(Path data, String file) throws IOException {
        return Files.readString(data.resolve(file), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("全新初始化：按安装包语言生成全部功能配置，最后写标记")
    void freshInstallGeneratesEverythingAndWritesMarker() throws IOException {
        Path data = dataFolder();
        LanguageRegistry.configure("en");
        try (URLClassLoader jar = jar()) {
            ConfigSchemaMigration.prepare(jar, data, "3.0.0");
        }

        for (String file : FunctionalConfigFiles.FILES) {
            assertTrue(Files.exists(data.resolve(file)), file);
        }
        assertEquals("value: English\n", content(data, "config.yml"));
        assertEquals("value: 中文\n", content(data, "llm.yml"));
        ConfigSchemaMarker.Marker marker = ConfigSchemaMarker.read(data);
        assertEquals(ConfigSchemaMarker.CURRENT_SCHEMA, marker.schema());
        assertEquals("3.0.0", marker.plugin());
        assertEquals("en", marker.language());
        assertFalse(marker.at().isBlank());
    }

    @Test
    @DisplayName("标记为当前版本：只补缺失的文件，且用标记记录的生成语言而不是当前语言")
    void currentMarkerFillsMissingFilesInMarkerLanguage() throws IOException {
        Path data = dataFolder();
        ConfigSchemaMarker.write(data, new ConfigSchemaMarker.Marker(ConfigSchemaMarker.CURRENT_SCHEMA, "3.0.0", "en", "t"));
        Files.writeString(data.resolve("llm.yml"), "value: 服主改过\n");
        LanguageRegistry.configure("zh");
        try (URLClassLoader jar = jar()) {
            ConfigSchemaMigration.prepare(jar, data, "3.0.1");
        }

        assertEquals("value: 服主改过\n", content(data, "llm.yml"));
        assertEquals("value: English\n", content(data, "config.yml"));
        assertEquals("value: 中文\n", content(data, "web.yml"));
        assertEquals("3.0.0", ConfigSchemaMarker.read(data).plugin(), "补齐不改写已有标记");
    }

    @Test
    @DisplayName("没有标记但数据目录已有功能配置：不生成、不写标记、不动任何文件")
    void configsWithoutMarkerAreLeftUntouched() throws IOException {
        Path data = dataFolder();
        Files.writeString(data.resolve("config.yml"), "value: 旧版\n");
        try (URLClassLoader jar = jar()) {
            ConfigSchemaMigration.prepare(jar, data, "3.0.0");
        }

        assertEquals("value: 旧版\n", content(data, "config.yml"));
        assertFalse(Files.exists(data.resolve("llm.yml")));
        assertNull(ConfigSchemaMarker.read(data));
    }

    @Test
    @DisplayName("标记版本与当前不同（更低或更高）：不改动任何文件，标记原样保留")
    void differentSchemaVersionIsLeftUntouched() throws IOException {
        for (int schema : new int[]{ConfigSchemaMarker.CURRENT_SCHEMA - 1, ConfigSchemaMarker.CURRENT_SCHEMA + 1}) {
            Path data = dataFolder();
            ConfigSchemaMarker.write(data, new ConfigSchemaMarker.Marker(schema, "x", "en", "t"));

            try (URLClassLoader jar = jar()) {
                ConfigSchemaMigration.prepare(jar, data, "3.0.0");
            }

            assertFalse(Files.exists(data.resolve("config.yml")));
            assertEquals(schema, ConfigSchemaMarker.read(data).schema());
        }
    }

    @Test
    @DisplayName("标记缺少生成语言时按安装包语言补齐")
    void markerWithoutLanguageUsesPackageLanguage() throws IOException {
        Path data = dataFolder();
        ConfigSchemaMarker.write(data, new ConfigSchemaMarker.Marker(ConfigSchemaMarker.CURRENT_SCHEMA, "3.0.0", "", "t"));
        LanguageRegistry.configure("zh");
        try (URLClassLoader jar = jar()) {
            ConfigSchemaMigration.prepare(jar, data, "3.0.0");
        }

        assertEquals("value: 中文\n", content(data, "config.yml"));
    }
}
