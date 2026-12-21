package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import com.zm.kilacraftAI.skills.framework.Skill;
import com.zm.kilacraftAI.skills.framework.SkillConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link SkillConfigManager} 的加载契约：以 JAR 内置资源清单为准，基线 → 英文 catalog → 当前语言 catalog →
 * 数据目录同名文件；没有 JAR 对应的文件属于第三方技能，按原样读取；配置不落盘，全新安装不建 {@code skills/} 目录。
 * 用出厂资源做端到端校验。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class SkillConfigManagerTest {

    private static final String BUILT_IN = "bukkit.BukkitStatsSkill";

    @TempDir
    Path dataDir;

    @AfterEach
    void reset() {
        LanguageRegistry.configure("zh");
        ConfigResourceUtil.invalidateCatalogs();
    }

    private KilacraftAI plugin() {
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getDataFolder()).thenReturn(dataDir.toFile());
        when(plugin.getResource(anyString())).thenAnswer(inv -> {
            InputStream in = getClass().getClassLoader().getResourceAsStream(inv.getArgument(0));
            return in;
        });
        return plugin;
    }

    private void write(String relative, String content) throws Exception {
        Path target = dataDir.resolve(relative);
        Files.createDirectories(target.getParent());
        Files.writeString(target, content, StandardCharsets.UTF_8);
    }

    @SuppressWarnings("unchecked")
    private static String catalogDescription(String language) throws Exception {
        try (InputStream in = SkillConfigManagerTest.class.getClassLoader().getResourceAsStream("i18n/" + language + "/skills/bukkit/BukkitStatsSkill.yml")) {
            return (String) ((Map<String, Object>) new Yaml().load(in)).get("description");
        }
    }

    @Test
    @DisplayName("中文：按 JAR 清单加载全部内置技能，不建 skills/ 目录")
    void loadsBuiltInSkillsWithoutWritingAnything() {
        LanguageRegistry.configure("zh");
        SkillConfigManager manager = new SkillConfigManager(plugin());

        manager.loadAllSkillConfigs();

        assertTrue(manager.getSkillConfig("bukkit", "BukkitStatsSkill") != null);
        assertTrue(manager.getSkillConfig("admin", "AuditLogSkill") != null);
        assertTrue(manager.getSkillConfig("websearch", "WebSearchSkill") != null);
        assertTrue(Files.notExists(dataDir.resolve("skills")), "全新安装不应出现 skills/ 目录");
    }

    @Test
    @DisplayName("英文：描述与提示来自 catalog；数据目录只写了一个键的覆盖文件时，其余键仍是 catalog 的英文")
    void englishSkillTextsComeFromCatalogAndSparseOverrideMerges() throws Exception {
        LanguageRegistry.configure("en");
        write("skills/bukkit/BukkitStatsSkill.yml", """
                hints:
                  - custom hint
                """);
        SkillConfigManager manager = new SkillConfigManager(plugin());

        manager.loadAllSkillConfigs();

        SkillConfig config = manager.getSkillConfig("bukkit", "BukkitStatsSkill");
        assertEquals(catalogDescription("en"), config.getDescription());
        assertEquals(List.of("custom hint"), config.getHints());
        assertFalse(config.getActionDescriptions().isEmpty(), "未覆盖的 action 描述从 JAR 补齐");
        try (var files = Files.walk(dataDir.resolve("skills"))) {
            assertEquals(1L, files.filter(Files::isRegularFile).count(), "不会为其他技能生成文件");
        }
    }

    @Test
    @DisplayName("中文下同一份稀疏覆盖：提示被替换，描述仍是中文基线")
    void sparseOverlayInChineseKeepsTheBaselineDescription() throws Exception {
        LanguageRegistry.configure("zh");
        write("skills/bukkit/BukkitStatsSkill.yml", """
                hints:
                  - 自定义提示
                """);
        SkillConfigManager manager = new SkillConfigManager(plugin());

        manager.loadAllSkillConfigs();

        SkillConfig config = manager.getSkillConfig("bukkit", "BukkitStatsSkill");
        assertNotEquals(catalogDescription("en"), config.getDescription());
        assertEquals(List.of("自定义提示"), config.getHints());
    }

    @Test
    @DisplayName("第三方技能：没有 JAR 对应的文件按原样读取，不翻译；旧版遗留的 *_en 文件被当成另一个技能，不影响同名内置技能")
    void thirdPartyFilesAreReadVerbatim() throws Exception {
        LanguageRegistry.configure("en");
        write("skills/myplugin/MySkill.yml", """
                description: 第三方技能的描述
                action_descriptions:
                  do: 做点什么
                """);
        write("skills/bukkit/BukkitStatsSkill_en.yml", """
                description: 旧版残留的英文副本
                """);
        SkillConfigManager manager = new SkillConfigManager(plugin());

        manager.loadAllSkillConfigs();

        SkillConfig thirdParty = manager.getSkillConfig("myplugin", "MySkill");
        assertEquals("第三方技能的描述", thirdParty.getDescription());
        assertEquals("做点什么", thirdParty.getActionDescriptions().get("do"));
        assertEquals("旧版残留的英文副本", manager.getSkillConfig("bukkit", "BukkitStatsSkill_en").getDescription());
        assertEquals(catalogDescription("en"), manager.getSkillConfig("bukkit", "BukkitStatsSkill").getDescription());
    }

    @Test
    @DisplayName("没有 JAR 资源也没有外部文件的技能：按需加载返回 null，不抛异常")
    void skillWithoutAnyConfigResolvesToNull() {
        SkillConfigManager manager = new SkillConfigManager(plugin());

        manager.loadAllSkillConfigs();

        assertNull(manager.getSkillConfig(mock(Skill.class)));
        assertNull(manager.getSkillConfig("nope", "Nothing"));
    }
}
