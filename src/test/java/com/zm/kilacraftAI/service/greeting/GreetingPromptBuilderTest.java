package com.zm.kilacraftAI.service.greeting;

import com.zm.kilacraftAI.common.enums.ServerEventTypeEnum;
import com.zm.kilacraftAI.model.event.ServerEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * GreetingPromptBuilder 纯逻辑单元测试（流程驱动 F8：字符串格式化工具）。
 *
 * <p>Tier 1。仅覆盖无 I18nService 依赖的纯字符串操作。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class GreetingPromptBuilderTest {

    private final GreetingPromptBuilder builder = new GreetingPromptBuilder();

    private String invoke(String name, Class<?>[] pTypes, Object... args) throws Exception {
        Method m = GreetingPromptBuilder.class.getDeclaredMethod(name, pTypes);
        m.setAccessible(true);
        return (String) m.invoke(builder, args);
    }

    // ========== simplifyMethodName ==========

    @Test @DisplayName("提取 # 后部分") void methodHash() throws Exception {
        assertEquals("tick", invoke("simplifyMethodName", new Class[]{String.class}, "a.b.Server#tick"));
    }

    @Test @DisplayName("无 # 原样") void methodNoHash() throws Exception {
        assertEquals("run", invoke("simplifyMethodName", new Class[]{String.class}, "run"));
    }

    @Test @DisplayName("$N 被移除") void methodDollar() throws Exception {
        String r = invoke("simplifyMethodName", new Class[]{String.class}, "c.Skill$1#run");
        assertFalse(r.contains("$1"));
        assertTrue(r.contains("run"));
    }

    @Test @DisplayName("null/空安全") void methodNull() throws Exception {
        assertEquals("", invoke("simplifyMethodName", new Class[]{String.class}, ""));
    }

    // ========== simplifyTriggerPath ==========

    @Test @DisplayName("去掉包名前缀") void pathStrip() throws Exception {
        String r = invoke("simplifyTriggerPath", new Class[]{String.class}, "net.mc.Server.tick → com.plugin.A.onEnable");
        assertNotNull(r);
        assertFalse(r.contains("net.mc."));
    }

    @Test @DisplayName("null/空安全") void pathNull() throws Exception {
        assertEquals("", invoke("simplifyTriggerPath", new Class[]{String.class}, ""));
    }

    // ========== formatLevelChange ==========

    @Test @DisplayName("等级变化解析") void levelChange() throws Exception {
        String r = invoke("formatLevelChange", new Class[]{String.class}, "5 → 10");
        assertTrue(r.contains("5"));
        assertTrue(r.contains("10"));
    }

    @Test @DisplayName("等级变化空数据") void levelChangeEmpty() throws Exception {
        assertEquals("", invoke("formatLevelChange", new Class[]{String.class}, ""));
    }

    // ========== formatMoneyAmount ==========

    @Test @DisplayName("金额格式化") void moneyAmount() throws Exception {
        String r = invoke("formatMoneyAmount", new Class[]{String.class}, "100.5");
        assertTrue(r.contains("100"));
    }

    @Test @DisplayName("金额为空/无效") void moneyAmountEmpty() throws Exception {
        assertNotNull(invoke("formatMoneyAmount", new Class[]{String.class}, ""));
    }

    // ========== formatDuration (ms → 可读) ==========

    @Test @DisplayName("≤0 ms → 刚刚") void durationZero() throws Exception {
        assertTrue(invoke("formatDuration", new Class[]{long.class}, 0L).contains("刚刚"));
        assertTrue(invoke("formatDuration", new Class[]{long.class}, -100L).contains("刚刚"));
    }

    @Test @DisplayName("< 1 小时 → 仅分钟") void durationMinutes() throws Exception {
        String r = invoke("formatDuration", new Class[]{long.class}, 30L * 60 * 1000); // 30 min
        assertTrue(r.contains("30"), "应包含 30 分钟: " + r);
    }

    @Test @DisplayName("1 小时 ≤ t < 24h → 小时 + 分钟") void durationHours() throws Exception {
        String r = invoke("formatDuration", new Class[]{long.class}, 2L * 3600 * 1000 + 30L * 60 * 1000); // 2h30m
        assertTrue(r.contains("2"), "应包含 2 小时: " + r);
        assertTrue(r.contains("30"), "应包含 30 分钟: " + r);
    }

    @Test @DisplayName("整小时无分钟") void durationExactHour() throws Exception {
        String r = invoke("formatDuration", new Class[]{long.class}, 3L * 3600 * 1000); // 3h
        assertTrue(r.contains("3"), "应包含 3: " + r);
    }

    @Test @DisplayName("≥ 24 小时 → 天") void durationDays() throws Exception {
        String r = invoke("formatDuration", new Class[]{long.class}, 3L * 24 * 3600 * 1000); // 3 days
        assertTrue(r.contains("3"), "应包含 3 天: " + r);
    }

    // ========== formatSessionDuration (分钟 → 可读) ==========

    @Test @DisplayName("≤0 分钟 → 空串") void sessionZero() throws Exception {
        assertEquals("", invoke("formatSessionDuration", new Class[]{long.class}, 0L));
    }

    @Test @DisplayName("< 1 小时 → 仅分钟") void sessionMinutes() throws Exception {
        String r = invoke("formatSessionDuration", new Class[]{long.class}, 45L);
        assertTrue(r.contains("45"), "应包含 45: " + r);
    }

    @Test @DisplayName("≥ 24 小时 → 天") void sessionDays() throws Exception {
        String r = invoke("formatSessionDuration", new Class[]{long.class}, 3L * 24 * 60); // 3 days
        assertTrue(r.contains("3"), "应包含 3 天: " + r);
    }

    // ========== formatWorldName ==========

    @Test @DisplayName("world → 主世界") void worldOverworld() throws Exception {
        assertTrue(invoke("formatWorldName", new Class[]{String.class}, "world").contains("主世界"));
    }

    @Test @DisplayName("world_nether → 下界") void worldNether() throws Exception {
        assertTrue(invoke("formatWorldName", new Class[]{String.class}, "world_nether").contains("下界"));
    }

    @Test @DisplayName("world_the_end → 末地") void worldEnd() throws Exception {
        assertTrue(invoke("formatWorldName", new Class[]{String.class}, "world_the_end").contains("末地"));
    }

    @Test @DisplayName("非标准世界名 → 原样返回") void worldCustom() throws Exception {
        assertEquals("my_custom_world", invoke("formatWorldName", new Class[]{String.class}, "my_custom_world"));
    }

    // ========== formatMetricDescription ==========

    @Test @DisplayName("tps_1m 指标描述") void metricTps() throws Exception {
        String r = invoke("formatMetricDescription", new Class[]{String.class, double.class, double.class}, "tps_1m", 15.0, 18.0);
        assertTrue(r.contains("TPS") || r.contains("tps"), "应包含 TPS 或 tps: " + r);
    }

    @Test @DisplayName("mspt_max 指标描述") void metricMspt() throws Exception {
        String r = invoke("formatMetricDescription", new Class[]{String.class, double.class, double.class}, "mspt_max", 50.0, 45.0);
        assertTrue(r.contains("MSPT") || r.contains("mspt"), "应包含 MSPT: " + r);
    }

    @Test @DisplayName("未知指标 → 退化为 metric(value)") void metricUnknown() throws Exception {
        String r = invoke("formatMetricDescription", new Class[]{String.class, double.class, double.class}, "custom", 5.0, 10.0);
        assertTrue(r.contains("custom"), "应包含指标名: " + r);
    }

    // ========== formatDamageCause ==========

    @Test @DisplayName("已知伤害原因") void damageCauseKnown() throws Exception {
        String r = invoke("formatDamageCause", new Class[]{String.class}, "ENTITY_ATTACK");
        assertNotNull(r);
        assertFalse(r.isEmpty());
    }

    @Test @DisplayName("未知伤害原因 → 原样") void damageCauseUnknown() throws Exception {
        String r = invoke("formatDamageCause", new Class[]{String.class}, "UNKNOWN_CAUSE");
        assertEquals("UNKNOWN_CAUSE", r);
    }

    // ========== summarizeEvent（核心事件摘要） ==========

    private ServerEvent evt(ServerEventTypeEnum type, String data) {
        return ServerEvent.builder().eventType(type).data(data).createdAt(System.currentTimeMillis()).build();
    }

    private String summarize(String playerName, ServerEventTypeEnum type, List<ServerEvent> events) throws Exception {
        Method m = GreetingPromptBuilder.class.getDeclaredMethod("summarizeEvent", String.class, ServerEventTypeEnum.class, List.class);
        m.setAccessible(true);
        return (String) m.invoke(builder, playerName, type, events);
    }

    @Test @DisplayName("死亡 1 次（带原因）") void eventDeath() throws Exception {
        String r = summarize("P", ServerEventTypeEnum.PLAYER_DEATH, List.of(evt(ServerEventTypeEnum.PLAYER_DEATH, "fall")));
        assertTrue(r.contains("P"));
        assertTrue(r.contains("fall"), "应包含死亡原因: " + r);
    }

    @Test @DisplayName("死亡多次（按原因分组）") void eventDeathMultiple() throws Exception {
        List<ServerEvent> events = new ArrayList<>();
        events.add(evt(ServerEventTypeEnum.PLAYER_DEATH, "fall"));
        events.add(evt(ServerEventTypeEnum.PLAYER_DEATH, "fall"));
        events.add(evt(ServerEventTypeEnum.PLAYER_DEATH, "lava"));
        String r = summarize("P", ServerEventTypeEnum.PLAYER_DEATH, events);
        assertTrue(r.contains("3"), "应包含死亡次数: " + r);
    }

    @Test @DisplayName("成就（单个）") void eventAdvancement() throws Exception {
        String r = summarize("P", ServerEventTypeEnum.PLAYER_ADVANCEMENT, List.of(evt(ServerEventTypeEnum.PLAYER_ADVANCEMENT, "Stone Age")));
        assertTrue(r.contains("P"));
        assertTrue(r.contains("Stone Age"), "应包含成就名: " + r);
    }

    @Test @DisplayName("成就（多个）") void eventAdvancementMultiple() throws Exception {
        List<ServerEvent> events = new ArrayList<>();
        events.add(evt(ServerEventTypeEnum.PLAYER_ADVANCEMENT, "A"));
        events.add(evt(ServerEventTypeEnum.PLAYER_ADVANCEMENT, "B"));
        String r = summarize("P", ServerEventTypeEnum.PLAYER_ADVANCEMENT, events);
        assertTrue(r.contains("2"), "应包含成就数量: " + r);
    }

    @Test @DisplayName("升级（单次 含等级变化）") void eventLevelUp() throws Exception {
        String r = summarize("P", ServerEventTypeEnum.PLAYER_LEVEL_UP, List.of(evt(ServerEventTypeEnum.PLAYER_LEVEL_UP, "5 → 6")));
        assertTrue(r.contains("P"));
        assertTrue(r.contains("5"), "应包含起始等级: " + r);
    }

    @Test @DisplayName("升级（多次）") void eventLevelUpMultiple() throws Exception {
        List<ServerEvent> events = new ArrayList<>();
        events.add(evt(ServerEventTypeEnum.PLAYER_LEVEL_UP, "3 → 4"));
        events.add(evt(ServerEventTypeEnum.PLAYER_LEVEL_UP, "4 → 5"));
        String r = summarize("P", ServerEventTypeEnum.PLAYER_LEVEL_UP, events);
        assertTrue(r.contains("2"), "应包含升级次数: " + r);
    }

    @Test @DisplayName("市场售出（单件）") void eventMarketSold() throws Exception {
        String r = summarize("P", ServerEventTypeEnum.MARKET_ITEM_SOLD, List.of(evt(ServerEventTypeEnum.MARKET_ITEM_SOLD, "Diamond")));
        assertTrue(r.contains("P"));
        assertTrue(r.contains("卖出"), "应包含'卖出': " + r);
    }

    @Test @DisplayName("击杀 BOSS") void eventDefeatBoss() throws Exception {
        String r = summarize("P", ServerEventTypeEnum.PLAYER_DEFEAT_BOSS, List.of(evt(ServerEventTypeEnum.PLAYER_DEFEAT_BOSS, "ENDER_DRAGON")));
        assertTrue(r.contains("P"));
        assertTrue(r.contains("末影龙") || r.contains("ENDER_DRAGON"), "应包含实体名: " + r);
    }

    @Test @DisplayName("工具断裂") void eventToolBreak() throws Exception {
        String r = summarize("P", ServerEventTypeEnum.PLAYER_TOOL_BREAK, List.of(evt(ServerEventTypeEnum.PLAYER_TOOL_BREAK, "DIAMOND_PICKAXE")));
        assertTrue(r.contains("P"));
        assertTrue(r.contains("钻石镐"), "应包含可读物品名: " + r);
    }

    @Test @DisplayName("钓到宝藏") void eventCatchTreasure() throws Exception {
        String r = summarize("P", ServerEventTypeEnum.PLAYER_CATCH_TREASURE, List.of(evt(ServerEventTypeEnum.PLAYER_CATCH_TREASURE, "DIAMOND")));
        assertTrue(r.contains("P"));
    }

    @Test @DisplayName("PVP 击杀") void eventPvpKill() throws Exception {
        String r = summarize("P", ServerEventTypeEnum.PLAYER_PVP_KILL, List.of(evt(ServerEventTypeEnum.PLAYER_PVP_KILL, "Steve")));
        assertTrue(r.contains("P"));
        assertTrue(r.contains("Steve"), "应包含目标玩家名: " + r);
    }

    @Test @DisplayName("挖掘远古残骸") void eventAncientDebris() throws Exception {
        String r = summarize("P", ServerEventTypeEnum.PLAYER_MINE_ANCIENT_DEBRIS, List.of(evt(ServerEventTypeEnum.PLAYER_MINE_ANCIENT_DEBRIS, "")));
        assertTrue(r.contains("P"));
        assertTrue(r.contains("远古残骸"), "应包含'远古残骸': " + r);
    }

    @Test @DisplayName("default 分支（未知事件类型）") void eventDefault() throws Exception {
        String r = summarize("P", ServerEventTypeEnum.PLAYER_BUILD_WITHER, List.of(evt(ServerEventTypeEnum.PLAYER_BUILD_WITHER, "")));
        assertTrue(r.contains("P"));
        assertTrue(r.contains("召唤了凋灵") || r.contains("1"), "应包含事件描述: " + r);
    }

    // ========== formatHealthAlert (JSON → 可读告警) ==========

    @Test @DisplayName("完整合法 JSON → 含异常指标+插件+热点方法")
    void healthAlertComplete() throws Exception {
        String json = """
            {"alerts":[{"metric":"tps_1m","value":15.0,"threshold":18.0}],
             "plugin_hotspots":{"MyPlugin":45.2},
             "top_hotspots":[{"method":"c.MyPlugin#onTick","percentage":30.5,"trigger_path":"Server.tick → MyPlugin.onTick"}]}""";
        String r = invoke("formatHealthAlert", new Class[]{String.class}, json);
        assertTrue(r.contains("TPS") || r.contains("tps"), "应包含 TPS: " + r);
        assertTrue(r.contains("MyPlugin"), "应包含插件名: " + r);
    }

    @Test @DisplayName("仅含 alerts → 只输出异常指标")
    void healthAlertAlertsOnly() throws Exception {
        String json = "{\"alerts\":[{\"metric\":\"mspt_max\",\"value\":50.0,\"threshold\":45.0}]}";
        String r = invoke("formatHealthAlert", new Class[]{String.class}, json);
        assertTrue(r.contains("MSPT") || r.contains("mspt"), "应包含 MSPT: " + r);
        assertFalse(r.contains("涉及插件"), "无插件信息不应含'涉及插件': " + r);
    }

    @Test @DisplayName("null → 告警详情不可用")
    void healthAlertNull() throws Exception {
        String r = invoke("formatHealthAlert", new Class[]{String.class}, (String) null);
        assertTrue(r.contains("不可用") || r.contains("告警"), "null 应返回不可用: " + r);
    }

    @Test @DisplayName("空串 → 告警详情不可用")
    void healthAlertEmpty() throws Exception {
        String r = invoke("formatHealthAlert", new Class[]{String.class}, "");
        assertTrue(r.contains("不可用") || r.contains("告警"), "空串应返回不可用: " + r);
    }

    @Test @DisplayName("畸形 JSON → 解析失败")
    void healthAlertMalformed() throws Exception {
        String r = invoke("formatHealthAlert", new Class[]{String.class}, "{not valid json");
        assertTrue(r.contains("解析失败") || r.contains("失败"), "畸形 JSON 应返回解析失败: " + r);
    }

    @Test @DisplayName("空 alerts 数组 → 告警详情不可用")
    void healthAlertEmptyAlerts() throws Exception {
        String r = invoke("formatHealthAlert", new Class[]{String.class}, "{\"alerts\":[]}");
        assertTrue(r.contains("不可用") || r.contains("告警"), "空 alerts 应返回不可用: " + r);
    }

    // ========== buildAnnouncementSection ==========

    @Test @DisplayName("公告段：null 返回空串")
    void announcementNull() {
        assertEquals("", builder.buildAnnouncementSection(null));
    }

    @Test @DisplayName("公告段：正文渲染 + 链接独占一行 + 边界声明与转达约束")
    void announcementFull() {
        var msg = new com.zm.kilacraftAI.service.announcement.AnnouncementMessage(
                "20260820-ui", com.zm.kilacraftAI.service.announcement.AnnouncementMessage.Audience.ALL,
                "Kilacraft-UI 正式版发布了", "https://example.com/release", java.time.LocalDate.of(2099, 1, 1));
        String r = builder.buildAnnouncementSection(msg);
        assertTrue(r.contains("【官方公告】"));
        assertTrue(r.contains("Kilacraft-UI 正式版发布了"));
        assertTrue(r.lines().anyMatch(l -> l.equals("https://example.com/release")), "链接必须独占一行: " + r);
        assertTrue(r.contains("官方公告，不是服务器或其他插件的内容"));
        assertTrue(r.contains("完整转达"));
    }

    @Test @DisplayName("公告段：无链接时不渲染链接行")
    void announcementNoUrl() {
        var msg = new com.zm.kilacraftAI.service.announcement.AnnouncementMessage(
                "x", com.zm.kilacraftAI.service.announcement.AnnouncementMessage.Audience.PLAYER,
                "纯文本公告", null, java.time.LocalDate.of(2099, 1, 1));
        String r = builder.buildAnnouncementSection(msg);
        assertTrue(r.contains("纯文本公告"));
        assertFalse(r.contains("https://"));
    }
}
