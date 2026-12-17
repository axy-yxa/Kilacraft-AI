package com.zm.kilacraftAI.service.suggestion;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 对话推荐输出的解析：模型先判断「有没有可往下走的话题」，再给推荐。
 *
 * <p>判断阶段把闲聊、反复问同一件事挡在推荐之外。解析必须稳：模型不一定严格按格式输出，
 * 判断句和理由都不能被当成推荐展示给玩家。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-17
 */
class SuggestionServiceParseTest {

    @Test
    @DisplayName("判断为「有」：第一行是判断，其后每行一条推荐")
    void verdictYesThenSuggestions() {
        List<String> out = SuggestionService.extractVerdictThenSuggestions(
                "有：玩家在查金价，可以顺着聊走势。\n金价最近一周走势怎么样\n国内金价现在多少钱一克\n影响金价的因素有哪些");
        assertEquals(List.of("金价最近一周走势怎么样", "国内金价现在多少钱一克", "影响金价的因素有哪些"), out);
    }

    @Test
    @DisplayName("判断为「没有」：即使后面带了别的字样也不推荐")
    void verdictNoYieldsNothing() {
        assertTrue(SuggestionService.extractVerdictThenSuggestions(
                "没有 —— 玩家只是闲聊晚餐吃什么，与服务器无关，没有可延伸的具体话题。\n\nNONE").isEmpty());
        assertTrue(SuggestionService.extractVerdictThenSuggestions(
                "第一步：没有。玩家连续三次问同一个孤立的事实。\nNONE").isEmpty());
        assertTrue(SuggestionService.extractVerdictThenSuggestions(
                "没有。玩家问的是现实层面的“晚上吃啥”，属于闲聊。").isEmpty());
    }

    @Test
    @DisplayName("带「第一步：」前缀的判断照常识别")
    void verdictWithStepPrefix() {
        List<String> out = SuggestionService.extractVerdictThenSuggestions(
                "第一步：有。玩家在问怎么去末地，可以延伸到传送门搭法。\n末地传送门框架怎么摆\n末影之眼怎么获得");
        assertEquals(2, out.size());
        assertEquals("末地传送门框架怎么摆", out.get(0));
    }

    @Test
    @DisplayName("英文判断：Yes / No")
    void englishVerdict() {
        assertEquals(List.of("How do I build an End portal"),
                SuggestionService.extractVerdictThenSuggestions("Yes: the player is asking about the End.\nHow do I build an End portal"));
        assertTrue(SuggestionService.extractVerdictThenSuggestions("No. The player is just chatting.\nNONE").isEmpty());
        assertTrue(SuggestionService.extractVerdictThenSuggestions("Step 1: No — small talk only.").isEmpty());
    }

    @Test
    @DisplayName("旧格式兼容：没有判断行时整段都是推荐，第一条不会丢")
    void legacyOutputWithoutVerdictIsKeptIntact() {
        List<String> out = SuggestionService.extractVerdictThenSuggestions("末地传送门怎么搭\n末影之眼在哪里找");
        assertEquals(List.of("末地传送门怎么搭", "末影之眼在哪里找"), out);
    }

    @Test
    @DisplayName("以「有」开头但紧跟名词的是推荐，不是判断句：旧格式下第一条不会丢")
    void suggestionStartingWithYouIsNotMistakenForVerdict() {
        // 「有人在线吗」的「有」后面直接接名词，不是判断句——整段按旧格式当推荐
        List<String> out = SuggestionService.extractVerdictThenSuggestions("有人在线吗\n有几个附魔台");
        assertEquals(List.of("有人在线吗", "有几个附魔台"), out);

        // 对比：「有：」「有。」后面是标点，是判断句
        assertEquals(List.of("有人在线吗"), SuggestionService.extractVerdictThenSuggestions("有：可以延伸。\n有人在线吗"));
    }

    @Test
    @DisplayName("列表前缀、空行、CRLF 都不影响")
    void tolerantToFormatting() {
        List<String> out = SuggestionService.extractVerdictThenSuggestions(
                "有：可以延伸。\r\n\r\n1. 金价走势怎么样\r\n- 国内金价多少\r\n② 加息的影响\r\n");
        assertEquals(List.of("金价走势怎么样", "国内金价多少", "加息的影响"), out);
    }

    @Test
    @DisplayName("空输入、只有判断没有推荐：返回空")
    void degenerateInputs() {
        assertTrue(SuggestionService.extractVerdictThenSuggestions(null).isEmpty());
        assertTrue(SuggestionService.extractVerdictThenSuggestions("").isEmpty());
        assertTrue(SuggestionService.extractVerdictThenSuggestions("有：可以延伸。").isEmpty());
    }
}
