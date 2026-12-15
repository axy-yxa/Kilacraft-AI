package com.zm.kilacraftAI.compat.folia;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

/**
 * FoliaCompat 单元测试。
 *
 * <p>聚焦 H2 修复：callSync / callSyncOnEntity 在主线程时直接执行 supplier（短路），
 * 不再 callSyncMethod 排队导致主线程自死锁。通过反射将 initialized 置 true 使
 * ensureInitialized 直接返回（跳过 Bukkit.getServer 运行时检测），再桩定
 * Bukkit.isPrimaryThread 验证短路路径。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class FoliaCompatTest {

    @AfterEach
    void resetStatic() throws Exception {
        // 恢复静态状态，避免影响其他测试
        setStatic("initialized", false);
        setStatic("FOLIA", false);
    }

    private static void setStatic(String name, Object value) throws Exception {
        Field f = FoliaCompat.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, value);
    }

    @Test
    @DisplayName("callSync 在主线程直接执行 supplier，不调度到 getScheduler（H2 修复）")
    void callSyncPrimaryThreadShortCircuits() throws Exception {
        setStatic("initialized", true);
        setStatic("FOLIA", false);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            Supplier<String> supplier = () -> "direct-result";
            String result = FoliaCompat.callSync(mock(Plugin.class), supplier, 5);
            assertEquals("direct-result", result);
            // 主线程短路：不应走 callSyncMethod（不触达 getScheduler）
            bukkit.verify(() -> Bukkit.getScheduler(), never());
        }
    }

    // ========== runTask / runTaskLater（非 Folia 调度）==========

    @Test
    @DisplayName("runTask 在非 Folia 环境下走 Bukkit.getScheduler().runTask")
    void runTaskNonFolia() throws Exception {
        setStatic("initialized", true);
        setStatic("FOLIA", false);
        org.bukkit.plugin.Plugin plugin = mock(org.bukkit.plugin.Plugin.class);
        Runnable task = () -> {};
        org.bukkit.scheduler.BukkitScheduler scheduler = mock(org.bukkit.scheduler.BukkitScheduler.class);
        try (MockedStatic<org.bukkit.Bukkit> bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(org.bukkit.Bukkit::getScheduler).thenReturn(scheduler);
            FoliaCompat.runTask(plugin, task);
            verify(scheduler).runTask(eq(plugin), any(Runnable.class));
        }
    }

    @Test
    @DisplayName("runTaskLater 在非 Folia 环境下走 Bukkit.getScheduler().runTaskLater")
    void runTaskLaterNonFolia() throws Exception {
        setStatic("initialized", true);
        setStatic("FOLIA", false);
        org.bukkit.plugin.Plugin plugin = mock(org.bukkit.plugin.Plugin.class);
        Runnable task = mock(Runnable.class);
        org.bukkit.scheduler.BukkitScheduler scheduler = mock(org.bukkit.scheduler.BukkitScheduler.class);
        try (MockedStatic<org.bukkit.Bukkit> bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(org.bukkit.Bukkit::getScheduler).thenReturn(scheduler);
            FoliaCompat.runTaskLater(plugin, task, 20L);
            verify(scheduler).runTaskLater(plugin, task, 20L);
        }
    }

    @Test
    @DisplayName("dispatchCommand 在主线程直接执行（不调 scheduler）")
    void dispatchCommandPrimaryThread() throws Exception {
        setStatic("initialized", true);
        setStatic("FOLIA", false);
        org.bukkit.command.CommandSender sender = mock(org.bukkit.command.CommandSender.class);
        try (MockedStatic<org.bukkit.Bukkit> bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(org.bukkit.Bukkit::isPrimaryThread).thenReturn(true);
            FoliaCompat.dispatchCommand(sender, "list");
            // 主线程短路不调 scheduler（与 callSync/callSyncOnEntity 同理，防止自死锁）
            bukkit.verify(() -> org.bukkit.Bukkit.getScheduler(), never());
        }
    }

    @Test
    @DisplayName("callSyncOnEntity 在主线程直接执行 supplier（H2 修复）")
    void callSyncOnEntityPrimaryThreadShortCircuits() throws Exception {
        setStatic("initialized", true);
        setStatic("FOLIA", false);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            org.bukkit.entity.Player player = mock(org.bukkit.entity.Player.class);
            Integer result = FoliaCompat.callSyncOnEntity(player, () -> 7, 5);
            assertEquals(7, result);
            bukkit.verify(() -> Bukkit.getScheduler(), never());
        }
    }
}
