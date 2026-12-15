package com.zm.kilacraftAI.i18n;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 中文文本处理器测试（Plan A 主线③）。
 *
 * <p>反射调用 {@code extractSlashCommands} / {@code isStopWord}（纯函数，不依赖 HanLP 字典数据）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-20
 */
class ChineseTextProcessorTest {

    private final ChineseTextProcessor processor = new ChineseTextProcessor();

    @SuppressWarnings("unchecked")
    private List<String> extractSlashCommands(String text) throws Exception {
        Method m = ChineseTextProcessor.class.getDeclaredMethod("extractSlashCommands", String.class);
        m.setAccessible(true);
        return (List<String>) m.invoke(null, text);
    }

    private boolean isStopWord(String word) throws Exception {
        Method m = ChineseTextProcessor.class.getDeclaredMethod("isStopWord", String.class);
        m.setAccessible(true);
        return (boolean) m.invoke(null, word);
    }

    // ========== extractSlashCommands（斜杠命令分词修复，Plan A 主线③）==========

    @Test @DisplayName("/cmd 粘合中文时仍能抽出命令名") void slashGluedToChinese() throws Exception {
        List<String> cmds = extractSlashCommands("/back冷却多久");
        assertTrue(cmds.contains("back"), "应从 /back冷却 抽出 back（核心修复点）");
    }

    @Test @DisplayName("/cmd 空格分隔正常") void slashSpaced() throws Exception {
        List<String> cmds = extractSlashCommands("/spawn 传送回主城 /home 回家");
        assertTrue(cmds.contains("spawn"));
        assertTrue(cmds.contains("home"));
    }

    @Test @DisplayName("多个命令全部抽出") void multipleCommands() throws Exception {
        List<String> cmds = extractSlashCommands("/back 和 /spawn");
        assertTrue(cmds.contains("back"));
        assertTrue(cmds.contains("spawn"));
    }

    @Test @DisplayName("无斜杠命令 → 空") void noCommand() throws Exception {
        assertTrue(extractSlashCommands("怎么圈地").isEmpty());
    }

    @Test @DisplayName("命令名含数字/下划线也能抽出") void commandWithDigits() throws Exception {
        assertTrue(extractSlashCommands("/tpa123 和 /home_set").contains("tpa123"));
        assertTrue(extractSlashCommands("/tpa123 和 /home_set").contains("home_set"));
    }

    // ========== isStopWord（停用词补全，Plan A 主线③）==========

    @Test @DisplayName("补全的疑问词停用词：多少/几个/为什么/为啥") void newStopWords() throws Exception {
        assertTrue(isStopWord("多少"));
        assertTrue(isStopWord("几个"));
        assertTrue(isStopWord("为什么"));
        assertTrue(isStopWord("为啥"));
        assertTrue(isStopWord("怎样"));
    }

    @Test @DisplayName("实义词不是停用词") void notStopWords() throws Exception {
        assertFalse(isStopWord("圈地"));
        assertFalse(isStopWord("命令"));
        assertFalse(isStopWord("钻石"));
    }

    @Test @DisplayName("单字停用词仍生效") void singleCharStopWords() throws Exception {
        assertTrue(isStopWord("的"));
        assertTrue(isStopWord("吗"));
        assertTrue(isStopWord("了"));
    }
}
