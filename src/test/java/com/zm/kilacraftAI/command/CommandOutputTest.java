package com.zm.kilacraftAI.command;

import com.zm.kilacraftAI.command.impl.DoctorCommand;
import com.zm.kilacraftAI.command.impl.SessionCommand;
import com.zm.kilacraftAI.command.impl.MemoryCommand;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.db.dao.ConversationDao.HistoryEntry;
import com.zm.kilacraftAI.model.profile.PlayerProfile;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 命令输出格式化逻辑测试（history/memory/doctor 的纯 build 方法）。
 *
 * <p>这些方法把查询结果转为玩家可见的聊天行，是用户感知最强的逻辑层。
 * 覆盖空数据、正常数据、截断、画像分析状态、自检图标等。</p>
 */
class CommandOutputTest {

    /** 默认中文文案实例（LanguageManager 测试构造器，回退内置默认值） */
    private static final LanguageManager LM = new LanguageManager(new YamlConfiguration());

    // ========== SessionCommand.buildLines ==========

    @Test
    @DisplayName("history buildLines：空历史 → 提示无记录")
    void historyEmpty() {
        List<String> lines = SessionCommand.buildLines("Steve", 1, 1, List.of(), LM, false);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("暂无对话历史"));
    }

    @Test
    @DisplayName("history buildLines：含 user/assistant 行，超长内容截断")
    void historyWithEntries() {
        String longAi = "这是一段超过五十个字符阈值的超长AI回复内容它会被截断逻辑处理为带省略号的形式一二三四五六七八九十十一十二十三";
        List<HistoryEntry> entries = List.of(
                new HistoryEntry("user", "你好", 1000L),
                new HistoryEntry("assistant", longAi, 2000L));
        List<String> lines = SessionCommand.buildLines("Steve", 2, 3, entries, LM, false);
        assertTrue(lines.get(0).contains("Steve") && lines.get(0).contains("第 2/3 页"));
        assertTrue(lines.get(1).contains("你好"));
        assertTrue(lines.get(2).contains("…"), "超长 AI 回复应被截断");
    }

    @Test
    @DisplayName("history buildLines：full=true → 超长内容不截断，完整展示")
    void historyFullNoTruncate() {
        String longAi = "这是一段超过五十个字符阈值的超长AI回复内容它不应被截断逻辑处理一二三四五六七八九十十一十二十三";
        List<HistoryEntry> entries = List.of(new HistoryEntry("assistant", longAi, 1000L));
        List<String> lines = SessionCommand.buildLines("Steve", 1, 1, entries, LM, true);
        String aiLine = lines.get(1);
        assertFalse(aiLine.contains("…"), "full 模式不应截断");
        assertTrue(aiLine.contains(longAi), "应含完整原文");
    }

    // ========== MemoryCommand.buildLines ==========

    @Test
    @DisplayName("memory buildLines：无画像 → 提示无数据")
    void memoryNullProfile() {
        List<String> lines = MemoryCommand.buildLines("Steve", null, LM);
        assertTrue(lines.get(0).contains("画像"));
        assertTrue(lines.get(1).contains("暂无画像数据"));
    }

    @Test
    @DisplayName("memory buildLines：已分析画像 → 显示已分析")
    void memoryAnalyzed() {
        PlayerProfile p = PlayerProfile.builder()
                .firstLogin(1000L).lastLogin(2000L).loginCount(5)
                .totalPlaytimeMs(3_600_000L).profileAnalyzedAt(1500L).build();
        List<String> lines = MemoryCommand.buildLines("Steve", p, LM);
        String joined = String.join("\n", lines);
        assertTrue(joined.contains("登录次数"));
        assertTrue(joined.contains("已分析"));
    }

    @Test
    @DisplayName("memory buildLines：未分析画像 → 显示暂未分析")
    void memoryNotAnalyzed() {
        PlayerProfile p = PlayerProfile.builder()
                .firstLogin(1000L).lastLogin(2000L).loginCount(1)
                .totalPlaytimeMs(0L).profileAnalyzedAt(0L).build();
        List<String> lines = MemoryCommand.buildLines("Steve", p, LM);
        String joined = String.join("\n", lines);
        assertTrue(joined.contains("暂未分析"));
        assertFalse(joined.contains("游戏风格"), "暂未分析时不应显示八维度详情");
    }

    // ========== DoctorCommand.buildInGameSummary ==========

    @Test
    @DisplayName("doctor buildInGameSummary：PASS/FAIL/WARN 三种图标均渲染")
    void doctorSummaryIcons() {
        List<String> lines = DoctorCommand.buildInGameSummary(List.of(
                DoctorCommand.pass(DoctorCommand.Group.BASE, "数据库", "正常"),
                DoctorCommand.fail(DoctorCommand.Group.BASE, "LLM 连通", "Key 无效"),
                DoctorCommand.warn(DoctorCommand.Group.BASE, "Spark", "未安装")), LM);
        String joined = String.join("\n", lines);
        assertTrue(joined.contains("✅"), "PASS 显示绿色勾");
        assertTrue(joined.contains("✗"), "FAIL 显示叉");
        assertTrue(joined.contains("⚠"), "WARN 显示警告");
        assertTrue(joined.contains("数据库"));
        assertTrue(joined.contains("LLM 连通"));
        assertTrue(joined.contains("控制台"), "末尾提示控制台详情");
    }

    @Test
    @DisplayName("doctor buildInGameSummary：空检查列表 → 仅标题与提示")
    void doctorSummaryEmpty() {
        List<String> lines = DoctorCommand.buildInGameSummary(List.of(), LM);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).contains("自检报告"));
    }
}
