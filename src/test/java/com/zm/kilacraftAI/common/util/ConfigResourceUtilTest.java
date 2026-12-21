package com.zm.kilacraftAI.common.util;

import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link ConfigResourceUtil} 的资源枚举与四级链加载：JAR 与目录两种类加载器都能枚举，
 * 合并顺序为 JAR 基线 → 英文 catalog → 当前语言 catalog → 数据目录外部覆盖，各环节失败时降级。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class ConfigResourceUtilTest {

    @TempDir
    Path temp;

    @AfterEach
    void reset() {
        LanguageRegistry.configure("zh");
        ConfigResourceUtil.invalidateCatalogs();
    }

    private static void write(Path root, String relative, String content) throws IOException {
        Path target = root.resolve(relative);
        Files.createDirectories(target.getParent());
        Files.writeString(target, content, StandardCharsets.UTF_8);
    }

    /**
     * 只看得到 root 下资源的类加载器，充当插件 JAR
     */
    private static URLClassLoader loader(Path root) throws IOException {
        return new URLClassLoader(new URL[]{root.toUri().toURL()}, null);
    }

    private Path jar(String name, boolean directoryEntries) throws IOException {
        Path file = Files.createFile(temp.resolve(name));
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(file))) {
            if (directoryEntries) {
                out.putNextEntry(new JarEntry("skills/"));
                out.closeEntry();
                out.putNextEntry(new JarEntry("skills/a/"));
                out.closeEntry();
            }
            for (String entry : new String[]{"plugin.yml", "skills/a/X.yml", "skills/a/b/Y.yml"}) {
                out.putNextEntry(new JarEntry(entry));
                out.write("name: x\n".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return file;
    }

    private static Object nested(Map<String, Object> merged, String section, String key) {
        return ((Map<?, ?>) merged.get(section)).get(key);
    }

    @Test
    @DisplayName("目录类加载器：列出目录下全部文件（含子目录），路径带目录前缀并以 / 分隔")
    void listsFilesFromDirectoryClassLoader() {
        List<String> files = ConfigResourceUtil.listResourceFiles(getClass().getClassLoader(), "i18n/en");

        assertTrue(files.contains("i18n/en/language.yml"), files.toString());
        assertTrue(files.contains("i18n/en/skills/bukkit/BukkitStatsSkill.yml"), files.toString());
        assertTrue(files.contains("i18n/en/commands.md"), files.toString());
        assertFalse(files.contains("i18n/messages_en.yml"), files.toString());
        assertTrue(files.stream().allMatch(path -> path.startsWith("i18n/en/")), files.toString());
        assertEquals(files.stream().sorted().toList(), files);
        assertEquals(files, ConfigResourceUtil.listResourceFiles(getClass().getClassLoader(), "i18n/en/"));
        assertTrue(ConfigResourceUtil.listResourceFiles(getClass().getClassLoader(), "no/such/dir").isEmpty());
    }

    @Test
    @DisplayName("JAR 类加载器：有目录项与只有锚点资源两种打包方式都能枚举，不存在的目录返回空")
    void listsFilesFromJarClassLoader() throws IOException {
        List<String> expected = List.of("skills/a/X.yml", "skills/a/b/Y.yml");
        Path empty = Files.createDirectory(temp.resolve("empty"));
        try (URLClassLoader withEntries = loader(jar("with-entries.jar", true)); URLClassLoader withoutEntries = loader(jar("without-entries.jar", false)); URLClassLoader none = loader(empty)) {
            assertEquals(expected, ConfigResourceUtil.listResourceFiles(withEntries, "skills"));
            assertEquals(expected, ConfigResourceUtil.listResourceFiles(withoutEntries, "skills"));
            assertTrue(ConfigResourceUtil.listResourceFiles(withEntries, "nope").isEmpty());
            assertTrue(ConfigResourceUtil.listResourceFiles(none, "skills").isEmpty());
        }
    }

    @Test
    @DisplayName("JAR 文件系统：本次打开的用完即关，外部已打开的不被关闭")
    void closesOnlyTheFileSystemItOpened() throws IOException {
        Path file = jar("handles.jar", true);
        URI jarUri = URI.create("jar:" + file.toUri() + "!/");
        try (URLClassLoader loader = loader(file)) {
            assertEquals(2, ConfigResourceUtil.listResourceFiles(loader, "skills").size());
            assertThrows(FileSystemNotFoundException.class, () -> FileSystems.getFileSystem(jarUri));

            try (FileSystem external = FileSystems.newFileSystem(jarUri, Map.of())) {
                assertEquals(2, ConfigResourceUtil.listResourceFiles(loader, "skills").size());
                assertTrue(external.isOpen());
            }
        }
    }

    @Test
    @DisplayName("四级链：源语言只用基线；英文叠英文 catalog；外部覆盖只改写到的 key，列表整体替换")
    void mergesBaseCatalogAndExternalOverlay(@TempDir Path dataDir) throws IOException {
        write(temp, "demo.yml", """
                a: 中A
                b: 中B
                nested:
                  x: 中X
                  y: 中Y
                  list:
                    - 中1
                    - 中2
                """);
        write(temp, "i18n/en/demo.yml", """
                a: enA
                nested:
                  x: enX
                """);
        try (URLClassLoader loader = loader(temp)) {
            LanguageRegistry.configure("zh");
            Map<String, Object> zh = ConfigResourceUtil.loadMergedMap(loader, dataDir, "demo.yml");
            assertEquals("中A", zh.get("a"));
            assertEquals("中X", nested(zh, "nested", "x"));

            LanguageRegistry.configure("en");
            Map<String, Object> en = ConfigResourceUtil.loadMergedMap(loader, dataDir, "demo.yml");
            assertEquals("enA", en.get("a"));
            assertEquals("中B", en.get("b"));
            assertEquals("enX", nested(en, "nested", "x"));
            assertEquals("中Y", nested(en, "nested", "y"));
            assertEquals(List.of("中1", "中2"), nested(en, "nested", "list"));

            write(dataDir, "demo.yml", """
                    b: extB
                    nested:
                      list:
                        - ext
                    """);
            Map<String, Object> merged = ConfigResourceUtil.loadMergedMap(loader, dataDir, "demo.yml");
            assertEquals("enA", merged.get("a"));
            assertEquals("extB", merged.get("b"));
            assertEquals("enX", nested(merged, "nested", "x"));
            assertEquals("中Y", nested(merged, "nested", "y"));
            assertEquals(List.of("ext"), nested(merged, "nested", "list"));
        }
    }

    @Test
    @DisplayName("降级：损坏的外部文件与顶层不是映射的 catalog 被忽略，JAR 里没有基线时只剩外部覆盖")
    void fallsBackWhenAStageFails(@TempDir Path dataDir) throws IOException {
        write(temp, "demo.yml", "a: 中A\n");
        write(temp, "i18n/en/demo.yml", "- not\n- a mapping\n");
        write(temp, "i18n/en/other.yml", "a: enA\n");
        write(dataDir, "demo.yml", "a: [unclosed");
        write(dataDir, "only-external.yml", "x: ext\n");
        try (URLClassLoader loader = loader(temp)) {
            LanguageRegistry.configure("en");
            assertEquals(Map.of("a", "中A"), ConfigResourceUtil.loadMergedMap(loader, dataDir, "demo.yml"));
            assertEquals(Map.of("x", "ext"), ConfigResourceUtil.loadMergedMap(loader, dataDir, "only-external.yml"));
        }
    }

    @Test
    @DisplayName("catalog 按语言缓存：文件变化在清空缓存之后才可见")
    void cachesCatalogPerLanguage(@TempDir Path dataDir) throws IOException {
        write(temp, "demo.yml", "a: 中A\n");
        write(temp, "i18n/en/demo.yml", "a: first\n");
        try (URLClassLoader loader = loader(temp)) {
            LanguageRegistry.configure("en");
            assertEquals("first", ConfigResourceUtil.loadMergedMap(loader, dataDir, "demo.yml").get("a"));

            write(temp, "i18n/en/demo.yml", "a: second\n");
            assertEquals("first", ConfigResourceUtil.loadMergedMap(loader, dataDir, "demo.yml").get("a"));
            ConfigResourceUtil.invalidateCatalogs();
            assertEquals("second", ConfigResourceUtil.loadMergedMap(loader, dataDir, "demo.yml").get("a"));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("合并结果是独立副本：修改返回的映射不会写回 catalog 缓存")
    void mergedResultIsDetachedFromCatalog(@TempDir Path dataDir) throws IOException {
        write(temp, "demo.yml", """
                nested:
                  list:
                    - 中
                """);
        write(temp, "i18n/en/demo.yml", """
                nested:
                  list:
                    - en
                  extra: x
                """);
        try (URLClassLoader loader = loader(temp)) {
            LanguageRegistry.configure("en");
            Map<String, Object> first = ConfigResourceUtil.loadMergedMap(loader, dataDir, "demo.yml");
            ((Map<String, Object>) first.get("nested")).put("list", List.of("mutated"));
            ((Map<String, Object>) first.get("nested")).remove("extra");

            Map<String, Object> second = ConfigResourceUtil.loadMergedMap(loader, dataDir, "demo.yml");
            assertEquals(List.of("en"), nested(second, "nested", "list"));
            assertEquals("x", nested(second, "nested", "extra"));
        }
    }
}
