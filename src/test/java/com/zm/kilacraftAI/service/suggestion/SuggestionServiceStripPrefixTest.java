package com.zm.kilacraftAI.service.suggestion;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 推荐项去列表前缀测试。
 * <p>
 * 覆盖 LLM 常见违规输出（数字编号、中文序号、项目符号、复合前缀）与防误伤边界
 * （小数、版本号、英文句号缩写）。
 *
 * @author Zm_Mmm
 * @since 2026-08-06
 */
class SuggestionServiceStripPrefixTest {

    @ParameterizedTest(name = "[{index}] \"{0}\" → \"{1}\"")
    @DisplayName("各类列表前缀被正确去除")
    @CsvSource(delimiter = '|', value = {
            "1. 1.21版本具体加了哪些新内容|1.21版本具体加了哪些新内容",
            "2. 现在最新版本的红石机制有什么变化|现在最新版本的红石机制有什么变化",
            "1、怎么去末地|怎么去末地",
            "1) 怎么搭末地传送门|怎么搭末地传送门",
            "(1)末影之眼在哪里找|末影之眼在哪里找",
            "① 怎么挖钻石|怎么挖钻石",
            "二、服务器怎么联机|服务器怎么联机",
            "- 帮我查在线人数|帮我查在线人数",
            "* 金价还会涨吗|金价还会涨吗",
            "• BOSS刷新了吗|BOSS刷新了吗",
            "- 1. 怎么建商店|怎么建商店",
    })
    void stripsListPrefixes(String input, String expected) {
        assertEquals(expected, SuggestionService.stripListPrefix(input));
    }

    @ParameterizedTest
    @DisplayName("非列表前缀的正常内容不被误伤")
    @ValueSource(strings = {
            "1.21版本具体加了哪些新内容",
            "1.5倍速是什么意思",
            "v1.2.3更新了什么",
            "U.S.服务器在哪",
            "怎么去末地",
            "末地传送门怎么搭"
    })
    void preservesNonPrefixContent(String input) {
        assertEquals(input, SuggestionService.stripListPrefix(input));
    }
}
