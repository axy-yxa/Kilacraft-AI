package com.zm.kilacraftAI.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 逃生配置规格的契约：{@code 2-to-3.yml} 的每条 {@code to} 路径存在于 3.0.0 出厂配置、每条 {@code from} 路径在 2.3.0 出厂文件里
 * 可读且类型一致；受保护路径与通配符被拒绝；跨版本链把改名折算回原始路径，缺步时不做回填。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class CarryOverSpecTest {

    private static final Path FIXTURES = Path.of("src/test/resources/fixtures/v2.3.0");
    private static final ClassLoader LOADER = CarryOverSpecTest.class.getClassLoader();

    @TempDir
    Path temp;

    @SuppressWarnings("unchecked")
    private static Map<String, Object> load(InputStream in) {
        return (Map<String, Object>) new Yaml().load(in);
    }

    @SuppressWarnings("unchecked")
    private static Object valueAt(Map<String, Object> root, String path) {
        Object current = root;
        for (String segment : path.split("\\.")) {
            current = ((Map<String, Object>) current).get(segment);
        }
        return current;
    }

    private static String type(Object value) {
        return value == null ? "null" : value instanceof Number ? "number" : value instanceof Boolean ? "boolean" : value instanceof List ? "list" : "string";
    }

    @Test
    @DisplayName("2→3 规格：每条 to 路径存在于 3.0.0 出厂配置，每条 from 路径在 2.3.0 出厂文件里可读且类型一致")
    void shippedSpecMatchesBothVersions() throws IOException {
        List<CarryOverSpec.Entry> entries = CarryOverSpec.step(LOADER, 2, 3);

        assertTrue(entries.size() >= 30, "规格条目数: " + entries.size());
        for (CarryOverSpec.Entry entry : entries) {
            assertTrue(FunctionalConfigFiles.FILES.contains(entry.file()), entry.file());
            try (InputStream in = LOADER.getResourceAsStream(entry.file())) {
                assertNotNull(in, "3.0.0 缺少文件 " + entry.file());
                Object target = valueAt(load(in), entry.currentPath());
                assertNotNull(target, "3.0.0 的 " + entry.file() + " 没有路径 " + entry.currentPath());
            }
            try (InputStream in = Files.newInputStream(FIXTURES.resolve(entry.file()))) {
                Object source = valueAt(load(in), entry.originalPath());
                assertNotNull(source, "2.3.0 的 " + entry.file() + " 没有路径 " + entry.originalPath());
                try (InputStream fresh = LOADER.getResourceAsStream(entry.file())) {
                    assertEquals(type(valueAt(load(fresh), entry.currentPath())), type(source), entry.file() + ":" + entry.originalPath() + " 两版类型不一致");
                }
            }
            assertFalse(entry.originalPath().contains("language"), "settings.language 不得进入逃生清单: " + entry.originalPath());
        }
        assertEquals(CarryOverSpec.step(LOADER, 2, 3), CarryOverSpec.chain(LOADER, 2, 3), "单步链就是规格本身");
        assertTrue(CarryOverSpec.step(LOADER, 2, 3).contains(new CarryOverSpec.Entry("database.yml", "group.server_id", "group.server_id")),
                "群组服子服标识必须随升级保留");
        assertEquals(CarryOverSpec.step(LOADER, 2, 3), CarryOverSpec.currentLayout(LOADER), "同结构清单：没有改名时新旧路径同名，条目与规格一致");
        assertEquals("config-schema/migrations/2-to-3.yml", CarryOverSpec.resource(2, 3));
    }

    @Test
    @DisplayName("规格校验：非功能配置文件、通配符、路径穿越、空路径、缺失 carry 都被拒绝")
    void invalidSpecsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> CarryOverSpec.parse("x", Map.of("carry", "nope")));
        assertThrows(IllegalArgumentException.class, () -> CarryOverSpec.parse("x", Map.of("carry", List.of("not-a-map"))));
        assertThrows(IllegalArgumentException.class, () -> CarryOverSpec.parse("x", Map.of("carry", List.of(Map.of("file", "language.yml", "paths", List.of("a"))))));
        assertThrows(IllegalArgumentException.class, () -> CarryOverSpec.parse("x", Map.of("carry", List.of(Map.of("file", "llm.yml", "paths", List.of("pool.*"))))));
        assertThrows(IllegalArgumentException.class, () -> CarryOverSpec.parse("x", Map.of("carry", List.of(Map.of("file", "llm.yml", "paths", List.of("../secrets"))))));
        assertThrows(IllegalArgumentException.class, () -> CarryOverSpec.parse("x", Map.of("carry", List.of(Map.of("file", "llm.yml", "paths", List.of(" "))))));
        assertEquals(List.of(new CarryOverSpec.Entry("llm.yml", "a.b", "a.b")), CarryOverSpec.parse("x", Map.of("carry", List.of(Map.of("file", "llm.yml", "from", "a.b")))), "省略 to 时与 from 同名");
        assertEquals(List.of(new CarryOverSpec.Entry("llm.yml", "a.b", "c.d")), CarryOverSpec.parse("x", Map.of("carry", List.of(Map.of("file", "llm.yml", "from", "a.b", "to", "c.d")))));
    }

    @Test
    @DisplayName("跨版本链：后一步的 from 是前一步改出来的路径时折算回原始路径；缺少任一步则不做回填")
    void chainFoldsRenamesBackToTheOriginalPath() throws IOException {
        Path root = Files.createDirectories(temp.resolve("config-schema/migrations"));
        Files.writeString(root.resolve("5-to-6.yml"), """
                from: 5
                to: 6
                carry:
                  - file: llm.yml
                    from: llm.old_name
                    to: llm.model
                  - file: database.yml
                    paths: [type]
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("6-to-7.yml"), """
                from: 6
                to: 7
                carry:
                  - file: llm.yml
                    paths: [llm.model, llm.api_key]
                  - file: database.yml
                    from: type
                    to: type
                """, StandardCharsets.UTF_8);
        try (URLClassLoader loader = new URLClassLoader(new java.net.URL[]{temp.toUri().toURL()}, LOADER)) {
            List<CarryOverSpec.Entry> chain = CarryOverSpec.chain(loader, 5, 7);

            assertTrue(chain.contains(new CarryOverSpec.Entry("llm.yml", "llm.old_name", "llm.model")), chain.toString());
            assertTrue(chain.contains(new CarryOverSpec.Entry("llm.yml", "llm.api_key", "llm.api_key")), chain.toString());
            assertTrue(chain.contains(new CarryOverSpec.Entry("database.yml", "type", "type")), chain.toString());
            assertEquals(3, chain.size(), "同一字段在两步里出现只复合成一条: " + chain);
            assertNull(CarryOverSpec.chain(loader, 2, 7), "缺少 2→3 … 4→5 的步骤时不做回填");
        }
    }

    @Test
    @DisplayName("规格文件不存在、不是映射或无法解析时返回 null")
    void missingOrBrokenSpecYieldsNull() {
        assertNull(CarryOverSpec.step(LOADER, 7, 8));
        assertNull(CarryOverSpec.load(LOADER, "config-schema/migrations/7-to-8.yml"));
        assertEquals(0, CarryOverSpec.parse("x", Map.of("carry", List.of())).size());
    }
}
