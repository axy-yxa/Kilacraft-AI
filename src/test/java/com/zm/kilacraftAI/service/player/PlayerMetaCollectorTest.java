package com.zm.kilacraftAI.service.player;

import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.service.translate.ItemTranslator;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * {@link PlayerMetaCollector} 单测：验证格式化产物、空场景省略、单字段异常隔离与边界。
 *
 * <p>测试环境无插件实例，I18nService.tr() 原样返回中文 key；故断言针对中文标签/枚举值。
 * ItemTranslator 经无参构造置为实例（翻译表为空），材质名原样返回，用于验证格式而非翻译。</p>
 */
class PlayerMetaCollectorTest {

    private MockedStatic<FoliaCompat> foliaMock;

    @BeforeAll
    static void initTranslator() {
        // 置 ItemTranslator.instance 为非空（空翻译表），使 formatItemStack 走翻译路径不抛 NPE
        new ItemTranslator();
    }

    @BeforeEach
    void runSyncCallsInline() {
        // collect() 回主线程读取：测试环境没有服务端，让同步调用直接执行读取本身
        foliaMock = mockStatic(FoliaCompat.class);
        foliaMock.when(() -> FoliaCompat.callSyncOnEntity(any(Player.class), any(), anyLong()))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(1)).get());
    }

    @AfterEach
    void closeFoliaMock() {
        foliaMock.close();
    }

    @Test
    @DisplayName("null / 离线玩家返回空串，不抛异常")
    void nullAndOfflineReturnEmpty() {
        assertEquals("", PlayerMetaCollector.collect(null));

        Player offline = mock(Player.class);
        when(offline.isOnline()).thenReturn(false);
        assertEquals("", PlayerMetaCollector.collect(offline));
    }

    @Test
    @DisplayName("空手无效果玩家产出最小块：含身份/位置/生命/环境，无装备/药水/动作")
    void minimalBlockOmitsConditionalSections() {
        Player player = basePlayer();
        String result = PlayerMetaCollector.collect(player);

        assertTrue(result.startsWith("【玩家实时状态（系统自动注入）】"), "应以头标签开头: " + result);
        assertContains(result, "玩家名称: TestPlayer");
        assertContains(result, "游戏模式: 生存模式 | 管理员: 否");
        assertContains(result, "所在世界: survival");
        assertContains(result, "所在位置: X=10, Y=64, Z=-20");
        assertContains(result, "生命状态: 20/20");
        assertContains(result, "环境信息: 正午 (晴天)");
        assertFalse(result.contains("装备信息"), "空手不应有装备行");
        assertFalse(result.contains("药水效果"), "无效果不应有药水行");
        assertFalse(result.contains("动作状态"), "无激活动作不应有动作行");
    }

    @Test
    @DisplayName("全套装备+药水+飞行产出完整块，行数受控")
    void fullBlockIncludesAllSections() {
        Player player = basePlayer();
        PlayerInventory inv = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inv);
        // 先构造 mock 物品（其内部含 when()），避免在 inv 的 thenReturn 参数里嵌套桩
        ItemStack sword = mockItem(Material.DIAMOND_SWORD, 361);
        ItemStack shield = mockItem(Material.SHIELD, 0);
        ItemStack helmet = mockItem(Material.DIAMOND_HELMET, 163);
        ItemStack chest = mockItem(Material.DIAMOND_CHESTPLATE, 228);
        ItemStack legs = mockItem(Material.DIAMOND_LEGGINGS, 245);
        ItemStack boots = mockItem(Material.DIAMOND_BOOTS, 207);
        when(inv.getItemInMainHand()).thenReturn(sword);
        when(inv.getItemInOffHand()).thenReturn(shield);
        when(inv.getHelmet()).thenReturn(helmet);
        when(inv.getChestplate()).thenReturn(chest);
        when(inv.getLeggings()).thenReturn(legs);
        when(inv.getBoots()).thenReturn(boots);

        PotionEffectType speed = mock(PotionEffectType.class);
        when(speed.getName()).thenReturn("SPEED");
        PotionEffectType nightVision = mock(PotionEffectType.class);
        when(nightVision.getName()).thenReturn("NIGHT_VISION");
        PotionEffect eff1 = mock(PotionEffect.class);
        when(eff1.getType()).thenReturn(nightVision);
        when(eff1.getAmplifier()).thenReturn(0);
        when(eff1.getDuration()).thenReturn(20 * 300);
        PotionEffect eff2 = mock(PotionEffect.class);
        when(eff2.getType()).thenReturn(speed);
        when(eff2.getAmplifier()).thenReturn(1);
        when(eff2.getDuration()).thenReturn(20 * 150);
        when(player.getActivePotionEffects()).thenReturn(List.of(eff1, eff2));

        when(player.isFlying()).thenReturn(true);

        String result = PlayerMetaCollector.collect(player);

        assertContains(result, "装备信息:");
        assertContains(result, "主手[DIAMOND_SWORD (耐久 1200/1561)]");
        assertContains(result, "盔甲[");
        assertContains(result, "药水效果: NIGHT_VISION I");
        assertContains(result, "SPEED II");
        assertContains(result, "动作状态: 飞行中");

        int lines = result.split("\n").length;
        assertTrue(lines <= 12, "完整块应 ≤12 行，实际 " + lines + ":\n" + result);
    }

    @Test
    @DisplayName("主手可损坏物品带耐久，非损坏物品不带耐久")
    void durabilityOnlyForDamageable() {
        Player player = basePlayer();
        PlayerInventory inv = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inv);
        ItemStack pick = mockItem(Material.DIAMOND_PICKAXE, 61);
        ItemStack torch = mockItem(Material.TORCH, 0);
        when(inv.getItemInMainHand()).thenReturn(pick);
        when(inv.getItemInOffHand()).thenReturn(torch);

        String result = PlayerMetaCollector.collect(player);

        assertContains(result, "主手[DIAMOND_PICKAXE (耐久 1500/1561)]");
        assertContains(result, "副手[TORCH]");
        assertFalse(result.contains("TORCH (耐久"), "非损坏物品不应带耐久");
    }

    @Test
    @DisplayName("白昼四段映射：清晨/正午/黄昏/夜晚")
    void dayTimePhases() {
        assertEquals("清晨", phaseFor(0));
        assertEquals("清晨", phaseFor(5999));
        assertEquals("正午", phaseFor(6000));
        assertEquals("正午", phaseFor(11999));
        assertEquals("黄昏", phaseFor(12000));
        assertEquals("夜晚", phaseFor(18000));
        assertEquals("夜晚", phaseFor(23999));
    }

    @Test
    @DisplayName("天气映射：雷雨/雨天/晴天")
    void weatherMapping() {
        assertEquals("雷雨", weatherFor(true, true));
        assertEquals("雨天", weatherFor(true, false));
        assertEquals("晴天", weatherFor(false, false));
    }

    @Test
    @DisplayName("水中时生命行附氧气剩余")
    void underwaterShowsAir() {
        Player player = basePlayer();
        when(player.isInWater()).thenReturn(true);
        when(player.getRemainingAir()).thenReturn(20 * 8);

        String result = PlayerMetaCollector.collect(player);
        assertContains(result, "水下, 剩余氧气 8 秒");
    }

    @Test
    @DisplayName("单字段采集抛异常时整体不中断，仍返回其余分组")
    void sectionFailureIsIsolated() {
        Player player = basePlayer();
        when(player.getHealth()).thenThrow(new RuntimeException("boom"));

        String result = assertDoesNotThrow(() -> PlayerMetaCollector.collect(player));
        assertNotNull(result);
        assertContains(result, "玩家名称: TestPlayer");
        assertContains(result, "所在世界: survival");
        assertFalse(result.contains("生命状态"), "生命组异常时应被跳过");
    }

    @Test
    @DisplayName("OP 与创造模式正确映射")
    void opAndCreativeMode() {
        Player player = basePlayer();
        when(player.isOp()).thenReturn(true);
        when(player.getGameMode()).thenReturn(GameMode.CREATIVE);

        String result = PlayerMetaCollector.collect(player);
        assertContains(result, "游戏模式: 创造模式 | 管理员: 是");
    }

    // ==================== helpers ====================

    private String phaseFor(long time) {
        Player player = basePlayer();
        when(player.getWorld().getTime()).thenReturn(time);
        String result = PlayerMetaCollector.collect(player);
        int envStart = result.indexOf("环境信息:");
        int lparen = result.indexOf("(", envStart);
        return result.substring(envStart, lparen).replace("环境信息: ", "").trim();
    }

    private String weatherFor(boolean storm, boolean thunder) {
        Player player = basePlayer();
        when(player.getWorld().hasStorm()).thenReturn(storm);
        when(player.getWorld().isThundering()).thenReturn(thunder);
        String result = PlayerMetaCollector.collect(player);
        int envStart = result.indexOf("环境信息:");
        int lparen = result.indexOf("(", envStart);
        int rparen = result.indexOf(")", lparen);
        return result.substring(lparen + 1, rparen);
    }

    private Player basePlayer() {
        Player player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);
        when(player.getName()).thenReturn("TestPlayer");
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.isOp()).thenReturn(false);

        World world = mock(World.class);
        when(world.getName()).thenReturn("survival");
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.getDifficulty()).thenReturn(org.bukkit.Difficulty.NORMAL);
        when(world.getPVP()).thenReturn(false);
        when(world.getTime()).thenReturn(6000L);
        when(world.hasStorm()).thenReturn(false);
        when(world.isThundering()).thenReturn(false);
        when(world.getBiome(anyInt(), anyInt(), anyInt())).thenReturn(Biome.PLAINS);
        when(player.getWorld()).thenReturn(world);

        Location loc = mock(Location.class);
        when(loc.getBlockX()).thenReturn(10);
        when(loc.getBlockY()).thenReturn(64);
        when(loc.getBlockZ()).thenReturn(-20);
        when(player.getLocation()).thenReturn(loc);

        when(player.getHealth()).thenReturn(20.0);
        when(player.getMaxHealth()).thenReturn(20.0);
        when(player.getAbsorptionAmount()).thenReturn(0.0);
        when(player.getFoodLevel()).thenReturn(20);
        when(player.getLevel()).thenReturn(0);
        when(player.isInWater()).thenReturn(false);
        when(player.getRemainingAir()).thenReturn(300);

        when(player.getActivePotionEffects()).thenReturn(List.of());
        when(player.isFlying()).thenReturn(false);
        when(player.isGliding()).thenReturn(false);
        when(player.isSwimming()).thenReturn(false);
        when(player.getFireTicks()).thenReturn(-1);

        PlayerInventory inv = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inv);
        when(inv.getItemInMainHand()).thenReturn(null);
        when(inv.getItemInOffHand()).thenReturn(null);
        when(inv.getHelmet()).thenReturn(null);
        when(inv.getChestplate()).thenReturn(null);
        when(inv.getLeggings()).thenReturn(null);
        when(inv.getBoots()).thenReturn(null);

        return player;
    }

    /** 构造 mock 物品：真实材质常量（自带 name()/maxDurability）+ 已用耐久。 */
    private ItemStack mockItem(Material material, int usedDurability) {
        ItemStack item = mock(ItemStack.class);
        when(item.getType()).thenReturn(material);
        when(item.hasItemMeta()).thenReturn(false);
        when(item.getDurability()).thenReturn((short) usedDurability);
        return item;
    }

    private static void assertContains(String haystack, String needle) {
        assertTrue(haystack.contains(needle), "期望包含 [" + needle + "]，实际:\n" + haystack);
    }
}
