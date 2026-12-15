package com.zm.kilacraftAI.skills.server;

import com.zm.kilacraftAI.service.fileops.SandboxedFileAccess;
import com.zm.kilacraftAI.service.fileops.SensitiveItemProtector;
import com.zm.kilacraftAI.skills.framework.SkillContext;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ConfigReadSkill 执行层行为契约：raw/structure 双视图（嵌套键扁平化、行首与行中敏感掩码、
 * 列表折叠）、目录大小写不敏感定位、JAR 默认值对照（真实 diff / CRLF 归一 / 无默认条目）、
 * plugin_meta JAR 回退（含 permissions 解析与路径守卫）。
 *
 * <p>文件系统用 @TempDir 真实读写；JAR 用 JarOutputStream 真实构建。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-25
 */
class ConfigReadSkillTest {

    @TempDir
    Path serverRoot;

    private ConfigReadSkill skill;

    @BeforeEach
    void setUp() {
        skill = new TestableSkill(serverRoot);
    }

    private static final class TestableSkill extends ConfigReadSkill {
        private final Components components;

        private TestableSkill(Path serverRoot) {
            this.components = new Components(
                    new SandboxedFileAccess(serverRoot, List.of("plugins", "logs", "crash-reports")),
                    new SensitiveItemProtector(), 256 * 1024L, 1000);
        }

        @Override
        Components componentsConfig() {
            return components;
        }
    }

    private void writeFile(String rel, String content) throws IOException {
        Path p = serverRoot.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, content, StandardCharsets.UTF_8);
    }

    private void writeJar(String rel, Map<String, String> entries) throws IOException {
        Path p = serverRoot.resolve(rel);
        Files.createDirectories(p.getParent());
        try (JarOutputStream jos = new JarOutputStream(Files.newOutputStream(p))) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                jos.putNextEntry(new JarEntry(e.getKey()));
                jos.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                jos.closeEntry();
            }
        }
    }

    private SkillResult run(String action, Map<String, String> entities) throws Exception {
        Player player = mock(Player.class);
        when(player.hasPermission(anyString())).thenReturn(true);
        return skill.execute(new SkillContext(player, action, entities)).get(10, TimeUnit.SECONDS);
    }

    private static Map<String, String> entities(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    void readRawReturnsNumberedWindow() throws Exception {
        writeFile("plugins/MyPlugin/config.yml", "a: 1\nb: 2\nc: 3\n");
        SkillResult r = run("read", entities("plugin", "MyPlugin"));
        assertTrue(r.isSuccess());
        assertEquals(3, r.getDataMap().get("total_lines"));
        assertTrue(r.getMessage().contains("| a: 1"), "raw 视图应带行号管道格式");
    }

    @Test
    void readStructureFlattensAndMasksNestedSecret() throws Exception {
        writeFile("plugins/MyPlugin/config.yml", """
                database:
                  host: localhost
                  password: secret123
                spawn:
                  enabled: true
                  worlds: [world, world_nether, world_the_end]
                """);
        SkillResult r = run("read", entities("plugin", "MyPlugin", "view", "structure"));
        assertTrue(r.isSuccess());
        String msg = r.getMessage();
        assertTrue(msg.contains("database.password: ***"), "嵌套敏感键应掩码");
        assertFalse(msg.contains("secret123"));
        assertTrue(msg.contains("spawn.enabled: true"));
        assertTrue(msg.contains("[world, world_nether, world_the_end]"), "短列表应折叠渲染");
    }

    @Test
    void readLocatesDirCaseInsensitiveAndSubdirFile() throws Exception {
        writeFile("plugins/myplugin/configs/advanced.yml", "x: 1\n");
        SkillResult r = run("read", entities("plugin", "MyPlugin", "file", "configs/advanced.yml"));
        assertTrue(r.isSuccess(), "目录名与插件名大小写不敏感匹配");
        assertTrue(r.getMessage().contains("x: 1"));
    }

    @Test
    void readRejectsMissingParamMissingDirAndTraversal() throws Exception {
        assertFalse(run("read", entities()).isSuccess(), "缺 plugin 参数应失败");
        assertFalse(run("read", entities("plugin", "Ghost")).isSuccess(), "不存在的插件目录应失败");
        assertFalse(run("read", entities("plugin", "../logs", "file", "latest.log")).isSuccess(),
                "路径上跳应被守卫拒绝");
    }

    @Test
    void compareDefaultsRendersRealDiff() throws Exception {
        writeJar("plugins/Demo.jar", Map.of(
                "plugin.yml", "name: Demo\nversion: 1.0.0\nmain: com.demo.Demo\n",
                "config.yml", "a: 1\nb: 2\n"));
        writeFile("plugins/Demo/config.yml", "a: 1\nb: 3\n");
        SkillResult r = run("compare_defaults", entities("plugin", "Demo"));
        assertTrue(r.isSuccess());
        assertEquals(Boolean.FALSE, r.getDataMap().get("identical"));
        assertTrue(r.getEvidence().contains("- b: 2"), "diff 应含默认值移除行");
        assertTrue(r.getEvidence().contains("+ b: 3"), "diff 应含当前值新增行");
        assertTrue(r.getMessage().contains("- 为 JAR 默认独有"), "消息须带侧向说明（无说明时下游会把两侧说反）");
        assertFalse(r.getMessage().contains("- b: 2"), "diff 明细不进 message");
    }

    @Test
    void compareDefaultsTreatsCrlfOnlyDifferenceAsIdentical() throws Exception {
        writeJar("plugins/Demo.jar", Map.of(
                "plugin.yml", "name: Demo\nversion: 1.0.0\nmain: com.demo.Demo\n",
                "config.yml", "a: 1\nb: 2\n"));
        writeFile("plugins/Demo/config.yml", "a: 1\r\nb: 2\r\n");
        SkillResult r = run("compare_defaults", entities("plugin", "Demo"));
        assertTrue(r.isSuccess());
        assertEquals(Boolean.TRUE, r.getDataMap().get("identical"), "仅换行差异不算变更");
        assertTrue(r.getMessage().contains("一致"));
    }

    @Test
    void compareDefaultsFailsWhenJarHasNoDefaultEntry() throws Exception {
        writeJar("plugins/Demo.jar", Map.of(
                "plugin.yml", "name: Demo\nversion: 1.0.0\nmain: com.demo.Demo\n"));
        writeFile("plugins/Demo/config.yml", "a: 1\n");
        assertFalse(run("compare_defaults", entities("plugin", "Demo")).isSuccess());
    }

    @Test
    void pluginMetaFallsBackToJarWithPermissionsParsed() throws Exception {
        writeJar("plugins/Demo.jar", Map.of("plugin.yml", """
                name: Demo
                version: 1.2.3
                main: com.demo.Demo
                api-version: '1.16'
                author: Tester
                commands:
                  demo:
                    description: demo command
                permissions:
                  demo.use:
                    description: use
                  demo.admin:
                    description: admin
                """));
        SkillResult r = run("plugin_meta", entities("plugin", "Demo"));
        assertTrue(r.isSuccess(), "Bukkit 不可用时应回退 JAR 元数据");
        Map<String, Object> data = r.getDataMap();
        assertEquals(Boolean.FALSE, data.get("loaded"));
        assertEquals("1.2.3", data.get("version"));
        assertEquals("Demo", data.get("name"));
        List<?> permissions = (List<?>) data.get("permissions");
        assertTrue(permissions.contains("demo.use") && permissions.contains("demo.admin"),
                "JAR 回退应解析 permissions 段为节点清单");
        assertTrue(r.getMessage().contains("demo"));
    }

    @Test
    void pluginMetaRejectsTraversalName() throws Exception {
        writeJar("evil.jar", Map.of("plugin.yml", "name: evil\nversion: 9.9.9\n"));
        SkillResult r = run("plugin_meta", entities("plugin", "../evil"));
        assertFalse(r.isSuccess(), "路径分隔符/上跳的插件名应被守卫拒绝，不得越出沙箱读 JAR");
    }

    @Test
    void pluginMetaFailsWhenPluginUnknown() throws Exception {
        assertFalse(run("plugin_meta", entities("plugin", "Ghost")).isSuccess());
    }
}
