package com.zm.kilacraftAI.compat.mythicmobs;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.mythicmobs.placeholders.all.AIAnswerPlaceholder;
import com.zm.kilacraftAI.i18n.I18nService;
import io.lumine.mythic.api.skills.placeholders.PlaceholderManager;
import io.lumine.mythic.bukkit.MythicBukkit;
import io.lumine.mythic.bukkit.events.MythicPlaceholdersLoadEvent;
import io.lumine.mythic.core.skills.placeholders.PlaceholderExecutor;
import io.lumine.mythic.core.utils.annotations.MythicPlaceholder;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MythicMobs 占位符的登记时机。
 *
 * <p>MythicMobs 分词时会把占位符的查找结果（包括「没找到」）缓存起来，之后才登记的占位符
 * 要等 /mm reload 才会被识别。它每次加载占位符体系都会发 {@link MythicPlaceholdersLoadEvent}——
 * 在清缓存之后、解析配置之前。所以本插件的契约是：<b>在 MythicMobs 启用之前把监听器挂上，
 * 事件到达时用事件携带的管理器登记</b>。</p>
 *
 * <p>这里刻意不 mock {@code MythicBukkit.inst()}：那个值在 MythicMobs 未启用时是什么，
 * 正是被验证的事实本身，mock 它等于把假设当成前提（2026-12-17 的回归就是这么漏掉的）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-17
 */
class MythicMobsPlaceholderManagerTest {

    private static final String RELOAD_HINT = "MythicMobs 已加载完配置，ai.answer 占位符要执行 /mm reload 后才生效";

    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<PluginLoggerUtil> logger;
    private PluginManager pluginManager;
    private Plugin mythicMobs;
    private MythicMobsPlaceholderManager manager;
    private Listener registeredListener;

    @BeforeEach
    void setUp() {
        bukkit = mockStatic(Bukkit.class);
        logger = mockStatic(PluginLoggerUtil.class);
        pluginManager = mock(PluginManager.class);
        mythicMobs = mock(Plugin.class);
        when(mythicMobs.isEnabled()).thenReturn(false);
        when(mythicMobs.getName()).thenReturn("MythicMobs");

        bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
        when(pluginManager.getPlugin("MythicMobs")).thenReturn(mythicMobs);
        // 捕获真正注册进去的监听器，后续用事件驱动它
        doAnswer(inv -> {
            registeredListener = inv.getArgument(0);
            return null;
        }).when(pluginManager).registerEvents(any(Listener.class), any(KilacraftAI.class));

        manager = new MythicMobsPlaceholderManager(mock(KilacraftAI.class));
        registeredListener = null;
    }

    @AfterEach
    void tearDown() {
        bukkit.close();
        logger.close();
    }

    @Test
    @DisplayName("MythicMobs 未启用时：只挂监听器，不碰它的占位符体系")
    void registersListenerOnlyWhenMythicMobsIsNotYetEnabled() {
        manager.registerPlaceholders();

        assertNotNull(registeredListener, "监听器必须在本插件启用时就挂上，才接得住 MythicMobs 随后发出的事件");
        assertEquals(manager, registeredListener);
        verify(pluginManager).registerEvents(eq(manager), any(KilacraftAI.class));
        logger.verify(() -> PluginLoggerUtil.warn("MythicMobs", RELOAD_HINT), never());
        logger.verify(() -> PluginLoggerUtil.info("MythicMobs", "已加载 MythicMobs 占位符"), never());
    }

    @Test
    @DisplayName("MythicPlaceholdersLoadEvent 到达时，用事件携带的管理器登记 ai.answer")
    void registersIntoTheManagerCarriedByTheEvent() {
        manager.registerPlaceholders();
        PlaceholderManager carried = mock(PlaceholderManager.class);

        // 模拟 MythicMobs 随后启用、发出事件：桩的构造会抛异常，故用 mock 事件并打桩 getManager()
        MythicPlaceholdersLoadEvent event = mock(MythicPlaceholdersLoadEvent.class);
        when(event.getManager()).thenReturn(carried);
        manager.onPlaceholdersLoad(event);

        verify(carried).register(eq(AIAnswerPlaceholder.class), any(MythicPlaceholder.class));
        logger.verify(() -> PluginLoggerUtil.info("MythicMobs", "已加载 MythicMobs 占位符"));
    }

    @Test
    @DisplayName("每次 MythicMobs 重载都会再发事件：重复登记无害，占位符不丢")
    void reRegistersOnEveryReload() {
        manager.registerPlaceholders();

        PlaceholderManager first = mock(PlaceholderManager.class);
        manager.onPlaceholdersLoad(eventCarrying(first));
        PlaceholderManager second = mock(PlaceholderManager.class);
        manager.onPlaceholdersLoad(eventCarrying(second));

        verify(first).register(eq(AIAnswerPlaceholder.class), any(MythicPlaceholder.class));
        verify(second).register(eq(AIAnswerPlaceholder.class), any(MythicPlaceholder.class));
    }

    @Test
    @DisplayName("MythicMobs 已启用才来挂监听（接不到开服那次事件）：直接登记并提示需要 /mm reload")
    void fallsBackToDirectRegistrationWhenMythicMobsIsAlreadyEnabled() {
        // 这条路径的前提就是「MythicMobs 已启用」，此时它的占位符体系必然已建好——这不是待验证的事实
        MythicBukkit mythicApi = mock(MythicBukkit.class);
        PlaceholderExecutor executor = mock(PlaceholderExecutor.class);
        when(mythicApi.getPlaceholderManager()).thenReturn(executor);
        try (MockedStatic<MythicBukkit> mythicStatic = mockStatic(MythicBukkit.class)) {
            mythicStatic.when(MythicBukkit::inst).thenReturn(mythicApi);
            when(mythicMobs.isEnabled()).thenReturn(true);

            manager.registerPlaceholders();

            verify(executor).register(eq(AIAnswerPlaceholder.class), any(MythicPlaceholder.class));
        }

        logger.verify(() -> PluginLoggerUtil.warn("MythicMobs", RELOAD_HINT));
    }

    @Test
    @DisplayName("未安装 MythicMobs 时跳过，不注册监听器也不触碰它的类")
    void skipsEntirelyWhenMythicMobsIsAbsent() {
        when(pluginManager.getPlugin("MythicMobs")).thenReturn(null);

        manager.registerPlaceholders();

        verify(pluginManager, never()).registerEvents(any(), any());
        assertNull(registeredListener);
        logger.verify(() -> PluginLoggerUtil.info("MythicMobs", "MythicMobs 未启用，跳过占位符注册"));
    }

    @Test
    @DisplayName("兼容模块的加载开关：未安装时为 false，安装了（哪怕未启用）为 true")
    void compatLoadSwitchFollowsPresenceNotEnabledState() {
        when(pluginManager.getPlugin("MythicMobs")).thenReturn(null);
        assertFalse(KilacraftAI.shouldLoadMythicMobsCompat(), "未安装时绝不能去加载引用了 MythicMobs 类型的模块类");

        when(pluginManager.getPlugin("MythicMobs")).thenReturn(mythicMobs);
        when(mythicMobs.isEnabled()).thenReturn(false);
        assertTrue(KilacraftAI.shouldLoadMythicMobsCompat(), "已安装但未启用时仍要加载——要赶在它启用前挂好监听器");
    }

    @Test
    @DisplayName("入口方法：未安装 MythicMobs 时不触碰管理类，不报错")
    void entryMethodReturnsBeforeTouchingTheManagerWhenAbsent() throws Exception {
        when(pluginManager.getPlugin("MythicMobs")).thenReturn(null);
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
        try (MockedStatic<I18nService> i18n = mockStatic(I18nService.class)) {
            i18n.when(() -> I18nService.tr(anyString())).thenAnswer(inv -> inv.getArgument(0));
            java.lang.reflect.Method entry = KilacraftAI.class.getDeclaredMethod("registerMythicMobsPlaceholders");
            entry.setAccessible(true);

            // 真机上没装 MythicMobs 时，加载管理类会抛 NoClassDefFoundError。测试 classpath 上有编译桩所以
            // 加载不会失败，于是改为断言「没有走到加载之后的那一步」：既没登记监听器，也没有报错
            assertDoesNotThrow(() -> entry.invoke(plugin));

            verify(pluginManager, never()).registerEvents(any(), any());
            logger.verify(() -> PluginLoggerUtil.error(eq("MythicMobs"), anyString()), never());
            logger.verify(() -> PluginLoggerUtil.info("MythicMobs", "MythicMobs 未启用，跳过占位符注册"));
        }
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

    @Test
    @DisplayName("监听方法存在于管理器上且标注 @EventHandler")
    void listenerMethodIsAnnotatedEventHandler() throws Exception {
        Method m = MythicMobsPlaceholderManager.class.getMethod("onPlaceholdersLoad", MythicPlaceholdersLoadEvent.class);

        assertNotNull(m.getAnnotation(EventHandler.class));
    }

    /**
     * 构造一个携带指定管理器的假事件。桩的构造会抛 UnsupportedOperationException，故用 mock。
     */
    private static MythicPlaceholdersLoadEvent eventCarrying(PlaceholderManager manager) {
        MythicPlaceholdersLoadEvent event = mock(MythicPlaceholdersLoadEvent.class);
        when(event.getManager()).thenReturn(manager);
        return event;
    }

    @SuppressWarnings("unchecked")
    private static List<String> castList(Object value) {
        return value == null ? List.of() : (List<String>) value;
    }
}
