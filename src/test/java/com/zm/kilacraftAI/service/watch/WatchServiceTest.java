package com.zm.kilacraftAI.service.watch;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.config.WatchConfigManager;
import com.zm.kilacraftAI.skills.framework.ProbeSource;
import com.zm.kilacraftAI.skills.framework.SkillManager;
import com.zm.kilacraftAI.skills.framework.Skill;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * {@link WatchService} + {@link ProbeValue} 单测。
 *
 * @author Zm_Mmm
 * @since 2026-07-22
 */
@DisplayName("玩家自定义监听")
class WatchServiceTest {

    private KilacraftAI plugin;
    private WatchConfigManager configManager;
    private WatchService service;
    private Player player;
    private SkillManager skillManager;

    @BeforeEach
    void setUp() {
        plugin = mock(KilacraftAI.class);
        configManager = mock(WatchConfigManager.class);
        when(configManager.getMaxPollingWatches()).thenReturn(3);
        when(configManager.getMaxEventWatches()).thenReturn(5);
        when(configManager.getMaxWatchesGlobal()).thenReturn(200);
        when(configManager.getPollIntervalTicks()).thenReturn(600L);
        when(configManager.getOfflineGraceMinutes()).thenReturn(5);
        when(configManager.getTriggerCooldownSeconds()).thenReturn(30);

        skillManager = mock(SkillManager.class);
        when(plugin.getSkillManager()).thenReturn(skillManager);

        service = new WatchService(plugin, configManager);

        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn("Tester");
        when(player.isOnline()).thenReturn(true);
        // 坐标距离事件创建时快照玩家位置（createEventWatch 对 furnace_smelt 等调 getLocation().clone()）
        org.bukkit.World world = mock(org.bukkit.World.class);
        when(world.getName()).thenReturn("world");
        when(player.getLocation()).thenReturn(new org.bukkit.Location(world, 0, 64, 0));
    }

    /** 创建一个 mock ProbeSource skill 供轮询型监听测试用。 */
    private Skill mockProbeSourceSkill(String skillName, Set<String> probeableActions) {
        Skill skill = mock(Skill.class, withSettings().extraInterfaces(ProbeSource.class));
        when(skill.getName()).thenReturn(skillName);
        when(((ProbeSource) skill).getProbeableActions()).thenReturn(probeableActions);
        when(skillManager.getSkill(skillName)).thenReturn(skill);
        return skill;
    }

    /** 事件型 watch 需要 Bukkit.getPluginManager()（mockStatic 桩）。在 try-with-resources 内使用。 */
    private org.mockito.MockedStatic<Bukkit> mockBukkitPluginManager() {
        org.mockito.MockedStatic<Bukkit> bk = mockStatic(Bukkit.class);
        PluginManager pm = mock(PluginManager.class);
        bk.when(Bukkit::getPluginManager).thenReturn(pm);
        return bk;
    }

    @Test
    @DisplayName("ProbeValue.from: Number → NUMBER")
    void probeValueFromNumber() {
        assertEquals(ProbeValue.Type.NUMBER, ProbeValue.from(42).type());
        assertEquals(42.0, ProbeValue.from(42).asNumber());
        assertEquals(3.14, ProbeValue.from(3.14).asNumber());
    }

    @Test
    @DisplayName("ProbeValue.from: Boolean → BOOLEAN")
    void probeValueFromBoolean() {
        assertEquals(ProbeValue.Type.BOOLEAN, ProbeValue.from(true).type());
        assertTrue(ProbeValue.from(true).asBoolean());
        assertFalse(ProbeValue.from(false).asBoolean());
    }

    @Test
    @DisplayName("ProbeValue.from: 字符串 true/false → BOOLEAN（宽容匹配）")
    void probeValueFromStringBoolean() {
        assertEquals(ProbeValue.Type.BOOLEAN, ProbeValue.from("true").type());
        assertTrue(ProbeValue.from("true").asBoolean());
        assertFalse(ProbeValue.from("FALSE").asBoolean());
    }

    @Test
    @DisplayName("ProbeValue.from: 纯数字字符串 → NUMBER")
    void probeValueFromStringNumber() {
        assertEquals(ProbeValue.Type.NUMBER, ProbeValue.from("48").type());
        assertEquals(48.0, ProbeValue.from("48").asNumber());
    }

    @Test
    @DisplayName("ProbeValue.from: 非数字字符串 → STRING")
    void probeValueFromStringText() {
        assertEquals(ProbeValue.Type.STRING, ProbeValue.from("OBSIDIAN").type());
        assertEquals("OBSIDIAN", ProbeValue.from("OBSIDIAN").asString());
        assertEquals("Y", ProbeValue.from("Y").asString());
    }

    @Test
    @DisplayName("ProbeValue.from: null → STRING(\"\")")
    void probeValueFromNull() {
        ProbeValue v = ProbeValue.from(null);
        assertEquals(ProbeValue.Type.STRING, v.type());
        assertEquals("", v.asString());
    }

    @Test
    @DisplayName("ProbeValue.from: NaN/Infinity 字符串不当 NUMBER，回退 STRING")
    void probeValueFromNaNInfinity() {
        assertEquals(ProbeValue.Type.STRING, ProbeValue.from("NaN").type());
        assertEquals(ProbeValue.Type.STRING, ProbeValue.from("Infinity").type());
    }

    @Test
    @DisplayName("createPollingWatch 成功")
    void createPollingWatchSuccess() {
        mockProbeSourceSkill("test_skill", Set.of("query_value"));
        WatchService.CreateResult result = service.createPollingWatch(
                player, "test_skill", "query_value", "value",
                Map.of(), "less_than", "10",
                null, true, "低血量");
        assertTrue(result.success());
        assertNotNull(result.watchId());
    }

    @Test
    @DisplayName("createPollingWatch 未知 skill → 失败")
    void createPollingWatchUnknownSkill() {
        when(skillManager.getSkill("nonexistent")).thenReturn(null);
        WatchService.CreateResult result = service.createPollingWatch(
                player, "nonexistent", "query_value", "value",
                Map.of(), "equal", "1", null, true, null);
        assertFalse(result.success());
    }

    @Test
    @DisplayName("createPollingWatch skill 未实现 ProbeSource → 失败")
    void createPollingWatchNotProbeSource() {
        Skill plainSkill = mock(Skill.class);
        when(skillManager.getSkill("plain_skill")).thenReturn(plainSkill);
        WatchService.CreateResult result = service.createPollingWatch(
                player, "plain_skill", "query_value", "value",
                Map.of(), "equal", "1", null, true, null);
        assertFalse(result.success());
    }

    @Test
    @DisplayName("createPollingWatch action 不在可监听集合 → 失败")
    void createPollingWatchActionNotProbeable() {
        mockProbeSourceSkill("test_skill", Set.of("query_a"));
        WatchService.CreateResult result = service.createPollingWatch(
                player, "test_skill", "query_b", "value",
                Map.of(), "equal", "1", null, true, null);
        assertFalse(result.success());
    }

    @Test
    @DisplayName("createPollingWatch result_path 为空 → 失败")
    void createPollingWatchEmptyResultPath() {
        mockProbeSourceSkill("test_skill", Set.of("query_value"));
        WatchService.CreateResult result = service.createPollingWatch(
                player, "test_skill", "query_value", "",
                Map.of(), "equal", "1", null, true, null);
        assertFalse(result.success());
    }

    @Test
    @DisplayName("createPollingWatch display_name 为 null 不 NPE")
    void createPollingWatchNullDisplayNameNoNpe() {
        mockProbeSourceSkill("test_skill", Set.of("query_value"));
        WatchService.CreateResult result = service.createPollingWatch(
                player, "test_skill", "query_value", "value",
                Map.of(), "less_than", "10", null, true, null);
        assertTrue(result.success());
    }

    @Test
    @DisplayName("轮询型上限（3个）")
    void createPollingWatchPerPlayerLimit() {
        mockProbeSourceSkill("test_skill", Set.of("query_value"));
        for (int i = 0; i < 3; i++) {
            WatchService.CreateResult r = service.createPollingWatch(
                    player, "test_skill", "query_value", "value",
                    Map.of(), "less_than", "5", null, true, "watch" + i);
            assertTrue(r.success(), "第 " + (i + 1) + " 个应成功");
        }
        WatchService.CreateResult over = service.createPollingWatch(
                player, "test_skill", "query_value", "value",
                Map.of(), "less_than", "5", null, true, "over");
        assertFalse(over.success());
    }

    @Test
    @DisplayName("createEventWatch 成功")
    void createEventWatchSuccess() {
        try (var bk = mockBukkitPluginManager()) {
            WatchService.CreateResult result = service.createEventWatch(
                    player, "furnace_smelt", Map.of("result_type", "IRON_INGOT"),
                    null, true, "盯熔炉");
            assertTrue(result.success());
            assertNotNull(result.watchId());
        }
    }

    @Test
    @DisplayName("createEventWatch 不支持的 eventType → 失败")
    void createEventWatchUnsupportedType() {
        WatchService.CreateResult result = service.createEventWatch(
                player, "nonexistent_event", Map.of(),
                null, true, null);
        assertFalse(result.success());
    }

    @Test
    @DisplayName("事件型上限（5个）")
    void createEventWatchPerPlayerLimit() {
        try (var bk = mockBukkitPluginManager()) {
            for (int i = 0; i < 5; i++) {
                WatchService.CreateResult r = service.createEventWatch(
                        player, "player_death", Map.of(),
                        null, true, "death" + i);
                assertTrue(r.success(), "第 " + (i + 1) + " 个应成功");
            }
            WatchService.CreateResult over = service.createEventWatch(
                    player, "player_death", Map.of(),
                    null, true, "over");
            assertFalse(over.success());
        }
    }

    @Test
    @DisplayName("listWatches 返回列表")
    void listWatches() {
        mockProbeSourceSkill("test_skill", Set.of("query_value"));
        service.createPollingWatch(player, "test_skill", "query_value", "value",
                Map.of(), "less_than", "10", null, true, "低血量");
        try (var bk = mockBukkitPluginManager()) {
            service.createEventWatch(player, "player_death", Map.of(), null, true, "死亡监听");
        }
        var result = service.listWatches(player.getUniqueId());
        assertTrue(result.isSuccess());
        assertNotNull(result.getDataMap());
        assertEquals(2, result.getDataMap().get("total"));
    }

    @Test
    @DisplayName("cancelWatch 按 description 模糊匹配")
    void cancelWatchByDescription() {
        mockProbeSourceSkill("test_skill", Set.of("query_value"));
        service.createPollingWatch(player, "test_skill", "query_value", "value",
                Map.of(), "less_than", "10", null, true, "低血量监听");
        var result = service.cancelWatch(player.getUniqueId(), null, "低血量");
        assertTrue(result.isSuccess());
    }

    @Test
    @DisplayName("cancelWatch 多匹配 → needInfo")
    void cancelWatchMultipleMatch() {
        mockProbeSourceSkill("test_skill", Set.of("query_value"));
        service.createPollingWatch(player, "test_skill", "query_value", "value",
                Map.of(), "less_than", "10", null, true, "低血量A");
        try (var bk = mockBukkitPluginManager()) {
            service.createEventWatch(player, "player_death", Map.of(), null, true, "低血量B");
        }
        var result = service.cancelWatch(player.getUniqueId(), null, "低血量");
        assertEquals(com.zm.kilacraftAI.skills.framework.SkillStatus.NEED_INFO, result.getStatus());
    }
}
