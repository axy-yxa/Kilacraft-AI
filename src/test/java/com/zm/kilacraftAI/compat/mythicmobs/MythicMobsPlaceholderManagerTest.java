package com.zm.kilacraftAI.compat.mythicmobs;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.mythicmobs.placeholders.all.AIAnswerPlaceholder;
import io.lumine.mythic.bukkit.MythicBukkit;
import io.lumine.mythic.core.skills.placeholders.PlaceholderExecutor;
import io.lumine.mythic.core.utils.annotations.MythicPlaceholder;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;

/**
 * MythicMobs 占位符的登记时机。
 *
 * <p>MythicMobs 分词时会把占位符的查找结果（包括「没找到」）缓存起来，之后才登记的占位符
 * 要等 /mm reload 才会被识别。所以本插件必须先于 MythicMobs 启用，并在它尚未启用时就完成登记。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-17
 */
class MythicMobsPlaceholderManagerTest {

    private static final String RELOAD_HINT = "MythicMobs 已加载完配置，ai.answer 占位符要执行 /mm reload 后才生效";

    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<MythicBukkit> mythicStatic;
    private MockedStatic<PluginLoggerUtil> logger;
    private PluginManager pluginManager;
    private Plugin mythicMobs;
    private PlaceholderExecutor executor;
    private MythicMobsPlaceholderManager manager;

    @BeforeEach
    void setUp() {
        MythicBukkit mythicApi = mock(MythicBukkit.class);
        executor = mock(PlaceholderExecutor.class);
        when(mythicApi.getPlaceholderManager()).thenReturn(executor);

        bukkit = mockStatic(Bukkit.class);
        mythicStatic = mockStatic(MythicBukkit.class);
        logger = mockStatic(PluginLoggerUtil.class);
        pluginManager = mock(PluginManager.class);
        mythicMobs = mock(Plugin.class);
        when(mythicMobs.isEnabled()).thenReturn(false);

        bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
        when(pluginManager.getPlugin("MythicMobs")).thenReturn(mythicMobs);
        mythicStatic.when(MythicBukkit::inst).thenReturn(mythicApi);

        manager = new MythicMobsPlaceholderManager(mock(KilacraftAI.class));
    }

    @AfterEach
    void tearDown() {
        bukkit.close();
        mythicStatic.close();
        logger.close();
    }

    @Test
    @DisplayName("MythicMobs 尚未启用时照常登记占位符，不提示重载")
    void registersBeforeMythicMobsIsEnabled() {
        manager.registerPlaceholders();

        verify(executor).register(eq(AIAnswerPlaceholder.class), any(MythicPlaceholder.class));
        logger.verify(() -> PluginLoggerUtil.info("MythicMobs", "已加载 MythicMobs 占位符"));
        logger.verify(() -> PluginLoggerUtil.warn("MythicMobs", RELOAD_HINT), never());
    }

    @Test
    @DisplayName("MythicMobs 已加载完配置才登记时，提示需要 /mm reload")
    void warnsWhenMythicMobsAlreadyLoadedItsConfig() {
        when(mythicMobs.isEnabled()).thenReturn(true);

        manager.registerPlaceholders();

        verify(executor).register(eq(AIAnswerPlaceholder.class), any(MythicPlaceholder.class));
        logger.verify(() -> PluginLoggerUtil.warn("MythicMobs", RELOAD_HINT));
    }

    @Test
    @DisplayName("未安装 MythicMobs 时跳过登记，且不加载它的类")
    void skipsWithoutTouchingMythicMobsWhenItIsAbsent() {
        when(pluginManager.getPlugin("MythicMobs")).thenReturn(null);

        manager.registerPlaceholders();

        verifyNoInteractions(executor);
        mythicStatic.verifyNoInteractions();
        logger.verify(() -> PluginLoggerUtil.warn("MythicMobs", "MythicMobs 未启用，跳过占位符注册"));
    }

    @Test
    @DisplayName("plugin.yml 用 loadbefore 让本插件先于 MythicMobs 启用")
    void pluginYmlLoadsBeforeMythicMobs() {
        Map<String, Object> pluginYml;
        try (InputStream in = getClass().getResourceAsStream("/plugin.yml")) {
            pluginYml = new Yaml().load(in);
        } catch (Exception e) {
            throw new IllegalStateException("读取 plugin.yml 失败", e);
        }

        List<String> loadBefore = castList(pluginYml.get("loadbefore"));
        List<String> softDepend = castList(pluginYml.get("softdepend"));

        assertTrue(loadBefore.contains("MythicMobs"), "MythicMobs 必须在 loadbefore 里");
        assertFalse(softDepend.contains("MythicMobs"), "MythicMobs 不能在 softdepend 里，否则它先于本插件启用");
    }

    @SuppressWarnings("unchecked")
    private static List<String> castList(Object value) {
        return value == null ? List.of() : (List<String>) value;
    }
}
