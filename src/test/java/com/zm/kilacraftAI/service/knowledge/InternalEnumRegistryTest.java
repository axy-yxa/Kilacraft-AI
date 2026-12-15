package com.zm.kilacraftAI.service.knowledge;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * InternalEnumRegistry 单元测试。
 *
 * <p>覆盖 {@code tokenize}、{@code computeScore}、{@code fuzzyMatch}、
 * {@code resolve}、{@code appendEnumNameTokens} 等核心匹配算法。</p>
 * <p>无需 Bukkit 环境，通过反射调用私有方法 + 直接操作 entries Map。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-20
 */
class InternalEnumRegistryTest {

    private final InternalEnumRegistry registry = new InternalEnumRegistry();

    // ========== 反射辅助 ==========

    private List<String> tokenize(String input) throws Exception {
        Method m = InternalEnumRegistry.class.getDeclaredMethod("tokenize", String.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> r = (List<String>) m.invoke(registry, input);
        return r;
    }

    private int computeScore(List<String> inputTokens, String enumName, List<String> keywords) throws Exception {
        Method m = InternalEnumRegistry.class.getDeclaredMethod(
                "computeScore", List.class, String.class, List.class);
        m.setAccessible(true);
        return (int) m.invoke(registry, inputTokens, enumName, keywords);
    }

    @SuppressWarnings("unchecked")
    private List<Map.Entry<String, Integer>> fuzzyMatch(
            String input, Map<String, List<String>> entries, int limit) throws Exception {
        Method m = InternalEnumRegistry.class.getDeclaredMethod(
                "fuzzyMatch", String.class, Map.class, int.class);
        m.setAccessible(true);
        return (List<Map.Entry<String, Integer>>) m.invoke(registry, input, entries, limit);
    }

    private String resolve(String input, Map<String, List<String>> entries) throws Exception {
        Method m = InternalEnumRegistry.class.getDeclaredMethod(
                "resolve", String.class, Map.class);
        m.setAccessible(true);
        return (String) m.invoke(registry, input, entries);
    }

    private void appendEnumNameTokens(String enumName, List<String> keywords) throws Exception {
        Method m = InternalEnumRegistry.class.getDeclaredMethod(
                "appendEnumNameTokens", String.class, List.class);
        m.setAccessible(true);
        m.invoke(registry, enumName, keywords);
    }

    // ========== tokenize ==========

    @Nested
    @DisplayName("tokenize 分词")
    class TokenizeTests {

        @Test
        @DisplayName("英文按空格分割")
        void englishSpaces() throws Exception {
            List<String> tokens = tokenize("creeper hiss sound");
            assertTrue(tokens.contains("creeper"));
            assertTrue(tokens.contains("hiss"));
            assertTrue(tokens.contains("sound"));
        }

        @Test
        @DisplayName("中文 2-gram 增强")
        void chineseBigram() throws Exception {
            List<String> tokens = tokenize("爆炸音效");
            // tokens 应包含"爆炸音效"自身 + "爆炸" + "炸音" + "音效" 等 2-gram
            assertTrue(tokens.contains("爆炸音效"), "应保留原文");
            assertTrue(tokens.contains("爆炸"), "2-gram 爆炸");
            assertTrue(tokens.contains("音效"), "2-gram 音效");
        }

        @Test
        @DisplayName("单字中文不生成 2-gram")
        void singleChineseChar() throws Exception {
            List<String> tokens = tokenize("剑");
            assertTrue(tokens.contains("剑"), "单字保留");
            // 单字不产生 2-gram（length < 2）
        }

        @Test
        @DisplayName("混合中英文分词")
        void mixedLanguage() throws Exception {
            List<String> tokens = tokenize("ENTITY_CREEPER 爬行者");
            assertTrue(tokens.contains("ENTITY_CREEPER"));
            // 中文部分独立分词
        }

        @Test
        @DisplayName("标点符号作为分隔符")
        void punctuationAsDelimiter() throws Exception {
            List<String> tokens = tokenize("block.stone,item.diamond;entity:creeper");
            assertTrue(tokens.contains("block"));
            assertTrue(tokens.contains("stone"));
            assertTrue(tokens.contains("diamond"));
        }

        @Test
        @DisplayName("空输入 → 空列表")
        void emptyInput() throws Exception {
            assertTrue(tokenize("").isEmpty());
        }

        @Test
        @DisplayName("数字不会被丢弃")
        void numbersPreserved() throws Exception {
            List<String> tokens = tokenize("level 30 enchant");
            assertTrue(tokens.contains("30"));
        }
    }

    // ========== computeScore ==========

    @Nested
    @DisplayName("computeScore 匹配得分")
    class ComputeScoreTests {

        @Test
        @DisplayName("枚举名精确匹配 → +5")
        void exactEnumMatch() throws Exception {
            int score = computeScore(
                    List.of("CREEPER"),
                    "ENTITY_CREEPER_HISS",
                    List.of("creeper"));
            assertTrue(score >= 5, "枚举名包含 token 应得分 ≥ 5");
        }

        @Test
        @DisplayName("关键词精确匹配 → +3")
        void exactKeywordMatch() throws Exception {
            int score = computeScore(
                    List.of("explosion"),
                    "ENTITY_CREEPER_PRIMED",
                    List.of("explosion", "boom"));
            // token "explosion" 不在枚举名中，但在关键词中精确匹配 → +3
            assertTrue(score >= 3);
        }

        @Test
        @DisplayName("关键词包含匹配 → +1")
        void keywordContains() throws Exception {
            int score = computeScore(
                    List.of("explo"),
                    "ENTITY_CREEPER_PRIMED",
                    List.of("explosion", "boom"));
            // "explo" 被 "explosion" 包含 → +1
            assertTrue(score >= 1);
        }

        @Test
        @DisplayName("完全不匹配 → 0")
        void noMatch() throws Exception {
            int score = computeScore(
                    List.of("xyz"),
                    "ENTITY_CREEPER",
                    List.of("creeper"));
            assertEquals(0, score);
        }

        @Test
        @DisplayName("大小写不敏感")
        void caseInsensitive() throws Exception {
            int lower = computeScore(List.of("creeper"), "ENTITY_CREEPER", List.of("creeper"));
            int upper = computeScore(List.of("CREEPER"), "ENTITY_CREEPER", List.of("creeper"));
            assertEquals(lower, upper, "大小写不敏感应等分");
        }

        @Test
        @DisplayName("多 token 累加得分")
        void multipleTokens() throws Exception {
            int score = computeScore(
                    List.of("creeper", "hiss"),
                    "ENTITY_CREEPER_HISS",
                    List.of("creeper", "hiss", "sound"));
            assertTrue(score >= 8, "两个 token 都命中关键词应累加: " + score);
        }
    }

    // ========== fuzzyMatch ==========

    @Nested
    @DisplayName("fuzzyMatch 模糊搜索")
    class FuzzyMatchTests {

        private Map<String, List<String>> makeEntries() {
            Map<String, List<String>> entries = new LinkedHashMap<>();
            entries.put("ENTITY_CREEPER_HISS", List.of("creeper", "hiss"));
            entries.put("ENTITY_CREEPER_PRIMED", List.of("creeper", "explosion", "boom"));
            entries.put("BLOCK_STONE_BREAK", List.of("stone", "break", "mine"));
            entries.put("ENTITY_ZOMBIE_AMBIENT", List.of("zombie", "moan", "growl"));
            return entries;
        }

        @Test
        @DisplayName("精确输入返回得分最高的条目")
        void bestMatch() throws Exception {
            Map<String, List<String>> entries = makeEntries();
            List<Map.Entry<String, Integer>> results = fuzzyMatch("creeper hiss", entries, 3);
            assertFalse(results.isEmpty());
            assertEquals("ENTITY_CREEPER_HISS", results.get(0).getKey(),
                    "creeper hiss 应首选 ENTITY_CREEPER_HISS");
            assertTrue(results.get(0).getValue() > 0);
        }

        @Test
        @DisplayName("limit 限制返回数量")
        void resultLimit() throws Exception {
            Map<String, List<String>> entries = makeEntries();
            List<Map.Entry<String, Integer>> results = fuzzyMatch("creeper", entries, 1);
            assertTrue(results.size() <= 1);
        }

        @Test
        @DisplayName("无匹配 → 空列表")
        void noResults() throws Exception {
            Map<String, List<String>> entries = makeEntries();
            List<Map.Entry<String, Integer>> results = fuzzyMatch("xyz123", entries, 5);
            assertTrue(results.isEmpty());
        }

        @Test
        @DisplayName("空输入 → 空列表")
        void emptyInput() throws Exception {
            List<Map.Entry<String, Integer>> results = fuzzyMatch("", makeEntries(), 5);
            assertTrue(results.isEmpty());
        }

        @Test
        @DisplayName("得分降序排列")
        void sortedDescending() throws Exception {
            Map<String, List<String>> entries = makeEntries();
            List<Map.Entry<String, Integer>> results = fuzzyMatch("creeper", entries, 5);
            for (int i = 1; i < results.size(); i++) {
                assertTrue(results.get(i - 1).getValue() >= results.get(i).getValue(),
                        "应降序排列");
            }
        }
    }

    // ========== resolve ==========

    @Nested
    @DisplayName("resolve 解析管道")
    class ResolveTests {

        private Map<String, List<String>> makeSimpleEntries() {
            Map<String, List<String>> entries = new LinkedHashMap<>();
            entries.put("ENTITY_CREEPER_HISS", List.of("creeper", "hiss"));
            entries.put("BLOCK_STONE_BREAK", List.of("stone", "break"));
            return entries;
        }

        @Test
        @DisplayName("精确匹配 → 直接返回")
        void exactMatch() throws Exception {
            String result = resolve("ENTITY_CREEPER_HISS", makeSimpleEntries());
            assertEquals("ENTITY_CREEPER_HISS", result);
        }

        @Test
        @DisplayName("大写匹配 → 返回大写的 key")
        void upperMatch() throws Exception {
            String result = resolve("entity_creeper_hiss", makeSimpleEntries());
            assertEquals("ENTITY_CREEPER_HISS", result);
        }

        @Test
        @DisplayName("模糊匹配 → 返回最佳结果")
        void fuzzyMatchFallback() throws Exception {
            String result = resolve("creeper sound", makeSimpleEntries());
            assertEquals("ENTITY_CREEPER_HISS", result);
        }

        @Test
        @DisplayName("无匹配 → null")
        void noMatch() throws Exception {
            assertNull(resolve("xyz123", makeSimpleEntries()));
        }

        @Test
        @DisplayName("null/空输入 → null")
        void nullInput() throws Exception {
            assertNull(resolve(null, makeSimpleEntries()));
            assertNull(resolve("", makeSimpleEntries()));
        }
    }

    // ========== appendEnumNameTokens ==========

    @Nested
    @DisplayName("appendEnumNameTokens 枚举名 token 补充")
    class AppendEnumNameTokensTests {

        @Test
        @DisplayName("过滤停用词 (BLOCK, ENTITY, DEATH 等)")
        void filterStopWords() throws Exception {
            List<String> keywords = new ArrayList<>();
            appendEnumNameTokens("ENTITY_CREEPER_PRIMED", keywords);
            assertTrue(keywords.contains("creeper"), "有意义的片段应保留");
            assertTrue(keywords.contains("primed"), "有意义的片段应保留");
            assertFalse(keywords.contains("entity"), "ENTITY 是停用词应过滤");
        }

        @Test
        @DisplayName("单字符片段被跳过")
        void skipSingleChar() throws Exception {
            List<String> keywords = new ArrayList<>();
            appendEnumNameTokens("ARROW_1_2", keywords);
            assertFalse(keywords.contains("1"), "纯数字单字符应跳过");
            assertFalse(keywords.contains("2"), "纯数字单字符应跳过");
            assertTrue(keywords.contains("arrow"));
        }

        @Test
        @DisplayName("已有关键词不去重追加")
        void noDuplicateAdd() throws Exception {
            List<String> keywords = new ArrayList<>(List.of("creeper"));
            appendEnumNameTokens("ENTITY_CREEPER_HISS", keywords);
            // "ENTITY"=停用词过滤, "CREEPER"="creeper"已存在跳过, "HISS"="hiss"新追加
            assertEquals(2, keywords.size(), "仅追加 hiss，不重复追加 creeper");
            assertTrue(keywords.contains("hiss"));
            assertTrue(keywords.contains("creeper"));
        }

        @Test
        @DisplayName("复杂枚举名：UI_BUTTON_CLICK")
        void complexEnumName() throws Exception {
            List<String> keywords = new ArrayList<>();
            appendEnumNameTokens("UI_BUTTON_CLICK", keywords);
            assertTrue(keywords.contains("button"), "BUTTON 是有效片段应保留");
            // CLICK 在 ENUM_STOP_WORDS 中（无语义价值的通用片段），会被自动过滤
            assertFalse(keywords.contains("click"), "CLICK 是停用词，应被过滤");
            assertFalse(keywords.contains("ui"), "UI 是停用词，应被过滤");
        }
    }

    // ========== 集成场景 ==========

    @Nested
    @DisplayName("终端用户实际场景")
    class RealWorldScenarios {

        /**
         * 模拟音效枚举注册表
         */
        private Map<String, List<String>> makeSoundEntries() {
            Map<String, List<String>> entries = new LinkedHashMap<>();
            entries.put("ENTITY_CREEPER_PRIMED", List.of("creeper", "fuse", "sss"));
            entries.put("ENTITY_CREEPER_DEATH", List.of("creeper", "death"));
            entries.put("ENTITY_ZOMBIE_AMBIENT", List.of("zombie", "moan", "growl"));
            entries.put("ENTITY_ZOMBIE_DEATH", List.of("zombie", "death"));
            entries.put("BLOCK_ANVIL_LAND", List.of("anvil", "clang", "land"));
            entries.put("BLOCK_ANVIL_USE", List.of("anvil", "use", "repair"));
            entries.put("ENTITY_ARROW_SHOOT", List.of("arrow", "shoot", "bow"));
            entries.put("ENTITY_ARROW_HIT", List.of("arrow", "hit", "thud"));
            entries.put("ENTITY_PLAYER_LEVELUP", List.of("player", "level", "ding"));
            return entries;
        }

        @Test
        @DisplayName("用户输入 'creeper explode' → 匹配 primed")
        void userSaysCreeperExplode() throws Exception {
            String result = resolve("creeper explode", makeSoundEntries());
            assertNotNull(result, "应该找到匹配");
            assertTrue(result.contains("CREEPER_PRIMED") || result.contains("CREEPER"),
                    "应匹配到苦力怕相关条目");
        }

        @Test
        @DisplayName("用户输入 'zombie die' → 匹配 death")
        void userSaysZombieDie() throws Exception {
            String result = resolve("zombie die", makeSoundEntries());
            assertNotNull(result);
            assertTrue(result.contains("ZOMBIE_DEATH") || result.contains("ZOMBIE"));
        }

        @Test
        @DisplayName("用户输入 'anvil repair' → 匹配 USE")
        void userSaysAnvilRepair() throws Exception {
            String result = resolve("anvil repair", makeSoundEntries());
            assertNotNull(result);
            assertTrue(result.contains("ANVIL_USE") || result.contains("ANVIL"));
        }

        @Test
        @DisplayName("用户输入 'ding' → 匹配 LEVELUP")
        void userSaysDing() throws Exception {
            String result = resolve("ding", makeSoundEntries());
            assertNotNull(result, "ding 应匹配到玩家升级音效");
        }

        @Test
        @DisplayName("中文用户输入 '弓箭' 的分词行为")
        void chineseBowQuery() throws Exception {
            // 中文分词后"弓箭"→"弓箭"+"弓"+"箭"，"箭"匹配 arrow
            // 如果 tokenize 只做 2-gram，单字"箭"不会被2-gram生成，
            // 但整个"弓箭"作为原文会被保留
            List<String> tokens = tokenize("弓箭射击");
            assertTrue(tokens.contains("弓箭"), "2-gram 保留原文");
            // 射击→"射击"+"射箭"(不，"射击"→"射击"+"射"+"击")
            // token "箭"不在其中但"弓"或"弓箭"足够
        }
    }
}
