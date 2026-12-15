package com.zm.kilacraftAI.command;

import com.zm.kilacraftAI.command.impl.DoctorCommand;
import com.zm.kilacraftAI.command.impl.SessionCommand;
import com.zm.kilacraftAI.command.impl.MemoryCommand;
import com.zm.kilacraftAI.command.impl.SkillsCommand;
import com.zm.kilacraftAI.config.LanguageManager;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 命令纯函数助手测试（包级可见方法）。
 *
 * <p>覆盖分页解析、数值判定、文本截断、时长格式化、API Key 脱敏等用户可感知的细节逻辑。</p>
 */
class CommandHelpersTest {

    /** 默认中文文案实例（LanguageManager 测试构造器，回退内置默认值） */
    private static final LanguageManager LM = new LanguageManager(new YamlConfiguration());

    // ========== SessionCommand ==========

    @Test
    @DisplayName("SessionCommand.parsePage：null/空/非数字 → 默认 1")
    void historyParsePage_invalid() {
        assertEquals(1, SessionCommand.parsePage(null));
        assertEquals(1, SessionCommand.parsePage(""));
        assertEquals(1, SessionCommand.parsePage("abc"));
    }

    @Test
    @DisplayName("SessionCommand.parsePage：负数与 0 钳制为 1")
    void historyParsePage_clamped() {
        assertEquals(1, SessionCommand.parsePage("-1"));
        assertEquals(1, SessionCommand.parsePage("0"));
    }

    @Test
    @DisplayName("SessionCommand.parsePage：合法数字原样返回")
    void historyParsePage_valid() {
        assertEquals(2, SessionCommand.parsePage("2"));
        assertEquals(10, SessionCommand.parsePage("10"));
    }

    @Test
    @DisplayName("SessionCommand.isNumeric：各种输入")
    void historyIsNumeric() {
        assertFalse(SessionCommand.isNumeric(null));
        assertFalse(SessionCommand.isNumeric(""));
        assertFalse(SessionCommand.isNumeric("abc"));
        assertTrue(SessionCommand.isNumeric("1"));
        assertTrue(SessionCommand.isNumeric("-3"));
    }

    @Test
    @DisplayName("SessionCommand.truncate：null → 空串；超长截断加省略号")
    void historyTruncate() {
        assertEquals("", SessionCommand.truncate(null, 5));
        assertEquals("abc", SessionCommand.truncate("abc", 5));
        assertEquals("abcde…", SessionCommand.truncate("abcdefg", 5));
    }

    // ========== SkillsCommand ==========

    @Test
    @DisplayName("SkillsCommand.parsePage：与 History 一致的钳制语义")
    void skillsParsePage() {
        assertEquals(1, SkillsCommand.parsePage(null));
        assertEquals(1, SkillsCommand.parsePage("0"));
        assertEquals(3, SkillsCommand.parsePage("3"));
    }

    // ========== MemoryCommand.formatDuration ==========

    @Test
    @DisplayName("formatDuration：0 与负数 → 0 分")
    void formatDuration_zeroAndNegative() {
        assertEquals("0分", MemoryCommand.formatDuration(0, LM));
        assertEquals("0分", MemoryCommand.formatDuration(-5, LM));
    }

    @Test
    @DisplayName("formatDuration：分钟级")
    void formatDuration_minutes() {
        assertEquals("1分", MemoryCommand.formatDuration(60_000, LM));
        assertEquals("59分", MemoryCommand.formatDuration(59 * 60_000, LM));
    }

    @Test
    @DisplayName("formatDuration：小时级")
    void formatDuration_hours() {
        assertEquals("1小时0分", MemoryCommand.formatDuration(3_600_000, LM));
        assertEquals("2小时30分", MemoryCommand.formatDuration(2 * 3_600_000 + 30 * 60_000, LM));
    }

    @Test
    @DisplayName("formatDuration：天级")
    void formatDuration_days() {
        assertEquals("1天1小时", MemoryCommand.formatDuration(90_000_000, LM));
    }

    // ========== DoctorCommand.redactKey ==========

    @Test
    @DisplayName("redactKey：null/空 → 未配置")
    void redactKey_empty() {
        assertEquals("（未配置）", DoctorCommand.redactKey(null));
        assertEquals("（未配置）", DoctorCommand.redactKey(""));
    }

    @Test
    @DisplayName("redactKey：长度 ≤ 4 全掩码（不泄露）")
    void redactKey_short() {
        assertEquals("****", DoctorCommand.redactKey("ab"));
        assertEquals("****", DoctorCommand.redactKey("abcd"));
    }

    @Test
    @DisplayName("redactKey：长度 > 4 仅保留后四位")
    void redactKey_long() {
        assertEquals("****bcde", DoctorCommand.redactKey("abcde"));
        assertEquals("****1234", DoctorCommand.redactKey("sk-live-1234"));
    }
}
