package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link LanguageManager} 的四级链加载：JAR 基线 → 英文 catalog → 当前语言 catalog → 数据目录 {@code language.yml}
 * 的稀疏覆盖。外部文件没写的 key 取当前语言的 catalog（而不是代码里的中文默认值），外部定制与列表替换保留，
 * 外部文件损坏时其余环节仍可用，任何情况下都不向数据目录落盘。
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
class LanguageManagerLoadTest {

    @AfterEach
    void resetLanguage() {
        LanguageRegistry.configure("zh");
        ConfigResourceUtil.invalidateCatalogs();
    }

    private static KilacraftAI plugin(Path dataDir, String language) {
        LanguageRegistry.configure(language);
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getDataFolder()).thenReturn(dataDir.toFile());
        return plugin;
    }

    private static String englishCatalogValue(String path) throws Exception {
        try (InputStream in = LanguageManagerLoadTest.class.getClassLoader().getResourceAsStream("i18n/en/language.yml")) {
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)).getString(path);
        }
    }

    @Test
    @DisplayName("英文：外部稀疏覆盖只改写到的 key，其余取 catalog 英文，列表整体替换")
    void englishOverlayKeepsCatalogAndExternalOverrides(@TempDir Path dataDir) throws Exception {
        KilacraftAI plugin = plugin(dataDir, "en");
        Files.writeString(dataDir.resolve("language.yml"), """
                commands:
                  reload-success: "§aCustom reload!"
                help:
                  messages:
                    - "custom help line"
                """, StandardCharsets.UTF_8);

        LanguageManager manager = new LanguageManager(plugin);

        assertEquals("§aCustom reload!", manager.getCommandReloadSuccess());
        // 外部文件没有这个 key，必须取 catalog 英文而非代码里的中文默认值
        assertEquals(englishCatalogValue("commands.reload-failure"), manager.getCommandReloadFailure());
        assertFalse(manager.getCommandReloadFailure().contains("重载失败"));
        assertEquals(List.of("custom help line"), manager.getHelpMessages());
    }

    @Test
    @DisplayName("外部 YAML 损坏时仍使用 catalog 英文")
    void corruptedExternalFallsBackToCatalog(@TempDir Path dataDir) throws Exception {
        KilacraftAI plugin = plugin(dataDir, "en");
        Files.writeString(dataDir.resolve("language.yml"), "commands: [broken", StandardCharsets.UTF_8);

        LanguageManager manager = new LanguageManager(plugin);

        assertEquals(englishCatalogValue("commands.reload-success"), manager.getCommandReloadSuccess());
        assertEquals(englishCatalogValue("commands.reload-failure"), manager.getCommandReloadFailure());
    }

    @Test
    @DisplayName("中文：读取 language.yml 的外部覆盖，没写的 key 用基线")
    void chineseReadsLanguageYml(@TempDir Path dataDir) throws Exception {
        KilacraftAI plugin = plugin(dataDir, "zh");
        Files.writeString(dataDir.resolve("language.yml"), """
                commands:
                  reload-success: "§a自定义重载"
                """, StandardCharsets.UTF_8);

        LanguageManager manager = new LanguageManager(plugin);

        assertEquals("§a自定义重载", manager.getCommandReloadSuccess());
        assertEquals("§c配置重载失败：", manager.getCommandReloadFailure());
    }

    @Test
    @DisplayName("全新安装：没有任何外部文件时英文直接取 catalog，数据目录保持为空")
    void freshInstallUsesCatalogWithoutWritingFiles(@TempDir Path dataDir) throws Exception {
        KilacraftAI plugin = plugin(dataDir, "en");

        LanguageManager manager = new LanguageManager(plugin);

        assertEquals(englishCatalogValue("commands.reload-success"), manager.getCommandReloadSuccess());
        try (var files = Files.list(dataDir)) {
            assertEquals(0L, files.count(), "加载不应向数据目录写任何文件");
        }
    }
}
