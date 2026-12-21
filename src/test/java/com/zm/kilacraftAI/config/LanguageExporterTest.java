package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.Yaml;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link LanguageExporter} 的行为契约：按范围把当前语言完整有效的资源写到 {@code exports/<语言代码>/}，
 * 内容与四级链合并结果逐项相等、可原样解析回读；已经写下的外部覆盖也体现在导出里。用出厂资源做端到端校验。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class LanguageExporterTest {

    @TempDir
    Path dataDir;

    @AfterEach
    void reset() {
        LanguageRegistry.configure("zh");
        ConfigResourceUtil.invalidateCatalogs();
    }

    private KilacraftAI plugin(String language) {
        LanguageRegistry.configure(language);
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getDataFolder()).thenReturn(dataDir.toFile());
        return plugin;
    }

    private String exported(String language, String resource) throws Exception {
        return Files.readString(dataDir.resolve("exports/" + language).resolve(resource), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("中文 all：language / intent / personalities 与全部内置技能导出到 exports/zh/，每个文件回读后等于合并结果")
    void exportsEverythingInChinese() throws Exception {
        KilacraftAI plugin = plugin("zh");
        LanguageExporter exporter = new LanguageExporter(plugin);
        int skills = exporter.resources("skills").size();

        LanguageExporter.Result result = exporter.export("all");

        assertTrue(skills >= 20, "内置技能配置数量: " + skills);
        assertEquals(List.of("language.yml", "intent_prompts.yml", "personalities.yml"), result.exported().subList(0, 3));
        assertEquals(3 + skills, result.exported().size());
        assertTrue(result.failed().isEmpty());
        assertEquals(dataDir.resolve("exports/zh"), result.directory());
        for (String resource : result.exported()) {
            String text = exported("zh", resource);
            assertTrue(text.startsWith("# ====="), resource + " 应以说明头开始");
            assertTrue(text.contains("插件不读取 exports/ 目录") && text.contains("The plugin never reads exports/"), resource + " 说明头应中英俱全");
            assertEquals(ConfigResourceUtil.loadMergedMap(plugin, resource), new Yaml().load(text), resource + " 回读结果应与合并结果一致");
        }
        assertTrue(exported("zh", "intent_prompts.yml").contains(": |"), "多行提示词应以块标量呈现");
    }

    @Test
    @DisplayName("英文 language：导出的是 catalog 叠加后的英文，而不是中文基线")
    void exportsEnglishText() throws Exception {
        KilacraftAI plugin = plugin("en");

        new LanguageExporter(plugin).export("language");

        String text = exported("en", "language.yml");
        @SuppressWarnings("unchecked") Map<String, Object> loaded = (Map<String, Object>) new Yaml().load(text);
        @SuppressWarnings("unchecked") Map<String, Object> commands = (Map<String, Object>) loaded.get("commands");
        assertEquals(ConfigResourceUtil.loadMergedMap(plugin, "language.yml").get("commands"), commands);
        assertNotEquals(new Yaml().load(ConfigResourceUtil.readResourceText(getClass().getClassLoader(), "language.yml")), loaded, "不应原样导出中文基线");
        assertFalse(Files.exists(dataDir.resolve("exports/zh")));
    }

    @Test
    @DisplayName("已经写下的外部覆盖体现在导出里")
    void externalOverlayIsPartOfTheExport() throws Exception {
        KilacraftAI plugin = plugin("zh");
        Files.writeString(dataDir.resolve("personalities.yml"), """
                personalities:
                  strict_teacher:
                    prompt: "改过的提示词"
                """, StandardCharsets.UTF_8);

        new LanguageExporter(plugin).export("personalities");

        String text = exported("zh", "personalities.yml");
        assertTrue(text.contains("改过的提示词"));
        assertTrue(text.contains("严厉教师"), "未覆盖的条目仍在导出里");
    }

    @Test
    @DisplayName("范围清单：单文件范围各一个资源，skills 只含技能配置，未知范围不被支持")
    void scopesMapToResources() {
        LanguageExporter exporter = new LanguageExporter(plugin("zh"));

        assertEquals(List.of("language.yml"), exporter.resources("language"));
        assertEquals(List.of("intent_prompts.yml"), exporter.resources("intent"));
        assertEquals(List.of("personalities.yml"), exporter.resources("personalities"));
        assertTrue(exporter.resources("skills").stream().allMatch(path -> path.startsWith("skills/") && path.endsWith(".yml")));
        assertEquals(exporter.resources("language").size() + 2 + exporter.resources("skills").size(), exporter.resources("all").size());
        assertTrue(LanguageExporter.supports("all"));
        assertFalse(LanguageExporter.supports("everything"), "未知范围不被支持");
        assertFalse(LanguageExporter.supports(null));
    }
}
