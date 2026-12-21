package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link LanguageManager} 的 JAR 基线 + 数据目录外部覆盖加载：
 * 外部旧文件缺新 key 时读取 JAR 基线英文（而不是代码中的中文默认值），外部定制与列表替换保留，
 * 外部文件损坏时基线仍可用。
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
class LanguageManagerLoadTest {

    @AfterEach
    void resetLanguage() {
        LanguageRegistry.configure("zh");
    }

    private static KilacraftAI plugin(Path dataDir, String language, String resourceName) throws Exception {
        LanguageRegistry.configure(language);
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getDataFolder()).thenReturn(dataDir.toFile());
        byte[] base = Files.readAllBytes(Path.of("src/main/resources", resourceName));
        when(plugin.getResource(resourceName)).thenAnswer(inv -> new ByteArrayInputStream(base));
        return plugin;
    }

    @Test
    @DisplayName("英文外部旧文件缺新 key 时从 JAR 基线补齐英文，外部覆盖与列表替换保留")
    void englishOverlayKeepsBaseAndExternalOverrides(@TempDir Path dataDir) throws Exception {
        KilacraftAI plugin = plugin(dataDir, "en", "language_en.yml");
        Files.writeString(dataDir.resolve("language_en.yml"), """
                commands:
                  reload-success: "§aCustom reload!"
                help:
                  messages:
                    - "custom help line"
                """, StandardCharsets.UTF_8);

        LanguageManager manager = new LanguageManager(plugin);

        assertEquals("§aCustom reload!", manager.getCommandReloadSuccess());
        // 外部文件没有这个 key，必须取 JAR 基线英文而非代码里的中文默认值
        YamlConfiguration base = YamlConfiguration.loadConfiguration(new java.io.File("src/main/resources/language_en.yml"));
        assertEquals(base.getString("commands.reload-failure"), manager.getCommandReloadFailure());
        assertFalse(manager.getCommandReloadFailure().contains("重载失败"));
        assertEquals(List.of("custom help line"), manager.getHelpMessages());
    }

    @Test
    @DisplayName("外部 YAML 损坏时仍使用 JAR 基线英文")
    void corruptedExternalFallsBackToBase(@TempDir Path dataDir) throws Exception {
        KilacraftAI plugin = plugin(dataDir, "en", "language_en.yml");
        Files.writeString(dataDir.resolve("language_en.yml"), "commands: [broken", StandardCharsets.UTF_8);

        LanguageManager manager = new LanguageManager(plugin);

        YamlConfiguration base = YamlConfiguration.loadConfiguration(new java.io.File("src/main/resources/language_en.yml"));
        assertEquals(base.getString("commands.reload-success"), manager.getCommandReloadSuccess());
        assertEquals(base.getString("commands.reload-failure"), manager.getCommandReloadFailure());
    }

    @Test
    @DisplayName("中文模式读取 language.yml 并保留外部覆盖")
    void chineseReadsLanguageYml(@TempDir Path dataDir) throws Exception {
        KilacraftAI plugin = plugin(dataDir, "zh", "language.yml");
        Files.writeString(dataDir.resolve("language.yml"), """
                commands:
                  reload-success: "§a自定义重载"
                """, StandardCharsets.UTF_8);

        LanguageManager manager = new LanguageManager(plugin);

        assertEquals("§a自定义重载", manager.getCommandReloadSuccess());
        assertEquals("§c配置重载失败：", manager.getCommandReloadFailure());
    }
}
