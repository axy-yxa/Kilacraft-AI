package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 可定制语言配置文件（意图提示词、人格）的 JAR 基线 + 数据目录外部覆盖加载。
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
class I18nConfigOverlayTest {

    @AfterEach
    void resetLanguage() {
        LanguageRegistry.configure("zh");
        ConfigResourceUtil.invalidateCatalogs();
    }

    private static KilacraftAI plugin(Path dataDir, String language, String resourceName, byte[] base) {
        LanguageRegistry.configure(language);
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getDataFolder()).thenReturn(dataDir.toFile());
        when(plugin.getResource(resourceName)).thenAnswer(inv -> new ByteArrayInputStream(base));
        return plugin;
    }

    @Test
    @DisplayName("意图提示词：外部覆盖单字段，其余从 JAR 基线英文补齐")
    void intentPromptsMergeBaseAndExternal(@TempDir Path dataDir) throws Exception {
        byte[] base = Files.readAllBytes(Path.of("src/main/resources/intent_prompts_en.yml"));
        KilacraftAI plugin = plugin(dataDir, "en", "intent_prompts_en.yml", base);
        Files.writeString(dataDir.resolve("intent_prompts_en.yml"), """
                phase2:
                  system_prompt: "Custom phase2"
                """, StandardCharsets.UTF_8);

        IntentPromptConfigManager manager = new IntentPromptConfigManager(plugin);
        YamlConfiguration baseConfig = YamlConfiguration.loadConfiguration(new File("src/main/resources/intent_prompts_en.yml"));

        assertTrue(manager.buildSystemPrompt("skills", Set.of()).startsWith("Custom phase2"));
        assertTrue(manager.buildPhase1SystemPrompt("skills").startsWith(baseConfig.getString("phase1.role_definition")));
    }

    @Test
    @DisplayName("人格配置：外部覆盖按基础路径叠加，内置人格的英文名称来自 catalog，自定义人格以名称为 id")
    void personalitiesMergeBaseCatalogAndExternal(@TempDir Path dataDir) throws Exception {
        LanguageRegistry.configure("en");
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getDataFolder()).thenReturn(dataDir.toFile());
        Files.writeString(dataDir.resolve("personalities.yml"), """
                personalities:
                  strict_teacher:
                    prompt: "Custom teacher"
                  狐狸:
                    name: 狐狸
                    prompt: "Custom fox"
                """, StandardCharsets.UTF_8);

        PersonalitiesConfigManager manager = new PersonalitiesConfigManager(plugin);

        String englishCommon = "You are an NPC in a Minecraft game, responding to players' common requests.";
        assertEquals(englishCommon + "\nCustom teacher", manager.getPersonalityPrompt("strict_teacher"));
        assertEquals("Strict Teacher", manager.getDisplayName("strict_teacher"), "只改提示词时显示名仍来自 catalog");
        assertEquals("strict_teacher", manager.resolveId("Strict Teacher"), "内置人格的显示名仍可作为别名");
        assertEquals("狐狸", manager.resolveId("狐狸"), "自定义人格的 id 就是显示名");
        assertEquals(englishCommon + "\nCustom fox", manager.getPersonalityPrompt("狐狸"));
        assertTrue(manager.getAllPersonalities().containsAll(Set.of("strict_teacher", "adventure_partner", "librarian", "shrewd_merchant", "狐狸")));
    }
}
