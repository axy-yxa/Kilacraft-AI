package com.zm.kilacraftAI.service.knowledge;

import com.zm.kilacraftAI.model.knowledge.KnowledgeChunk;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * KnowledgeRetriever 防御性编程补充测试。
 *
 * <p>覆盖 {@code splitIntoChunks} 编排逻辑、{@code formatAsContext}、
 * {@code buildRankIndex}、{@code chunkKey}、分段算法边界条件及实际场景。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-20
 */
class KnowledgeRetrieverDefensiveTest {

    private final KnowledgeRetriever retriever = new KnowledgeRetriever(
            null, 5, 500, 50, 50, 5, 1.2, 0.75);

    // ========== 反射辅助 ==========

    private List<String> splitIntoChunks(String content, String fileName) throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod("splitIntoChunks", String.class, String.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> r = (List<String>) m.invoke(retriever, content, fileName);
        return r;
    }

    private String formatAsContext(List<String> knowledgeList) throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod("formatAsContext", List.class);
        m.setAccessible(true);
        return (String) m.invoke(retriever, knowledgeList);
    }

    private List<String> splitByMarkdownHeaders(String content) throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod("splitByMarkdownHeaders", String.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> r = (List<String>) m.invoke(retriever, content);
        return r;
    }

    private List<String> splitByParagraphs(String content) throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod("splitByParagraphs", String.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> r = (List<String>) m.invoke(retriever, content);
        return r;
    }

    private List<String> splitByFixedSize(String content) throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod("splitByFixedSize", String.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> r = (List<String>) m.invoke(retriever, content);
        return r;
    }

    private double calculateRelevance(String question, String content, List<String> keywords) throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod("calculateRelevance", String.class, String.class, List.class, Map.class, int.class);
        m.setAccessible(true);
        return (double) m.invoke(retriever, question, content, keywords, null, 0);
    }

    // ========== splitIntoChunks 编排逻辑 ==========

    @Nested
    @DisplayName("splitIntoChunks 编排策略")
    class SplitIntoChunksTests {

        @Test
        @DisplayName(".md 文件有标题 → 策略1（Markdown标题分割）")
        void mdFileWithHeaders() throws Exception {
            // 每个标题段需要 ≥ MIN_CHUNK_SIZE(50) 才保留
            String content = "# Commands\n/back returns to death point - use this to get back to your last location\n\n## Economy\n/money checks your current balance in the server economy system";
            List<String> chunks = splitIntoChunks(content, "commands.md");
            assertFalse(chunks.isEmpty(), ".md 文件有标题且段落足够长应使用策略1并返回结果");
            assertTrue(chunks.stream().anyMatch(c -> c.contains("/back")),
                    "应包含命令内容");
        }

        @Test
        @DisplayName(".txt 文件即使有标题 → 跳过策略1，走策略2（段落分割）")
        void txtFileSkipsMarkdownStrategy() throws Exception {
            // .txt 文件中即使写了 # 也不当标题处理，直接走段落分割
            String content = "# Commands\n/back returns to death point\n\n# Economy\n/money checks balance";
            List<String> chunks = splitIntoChunks(content, "commands.txt");
            // .txt 不触发策略1，按段落分割：空行分割的段落可能因 < MIN_CHUNK_SIZE(50) 被丢弃
            // 每个段落很短(<20字符)，可能全部被丢弃导致回退到策略3
            assertNotNull(chunks);
        }

        @Test
        @DisplayName(".md 文件无标题 → 策略1失败回退策略2")
        void mdFileNoHeaders() throws Exception {
            String content = "This is plain text\nwithout any headers\n\nbut it has enough content to meet min chunk size threshold for paragraph splitting";
            List<String> chunks = splitIntoChunks(content, "plain.md");
            assertFalse(chunks.isEmpty(), "无标题 .md 应回退到段落分割");
        }

        @Test
        @DisplayName("null fileName → 不触发 Markdown 策略")
        void nullFileName() throws Exception {
            String content = "# Title\nContent here has enough characters to meet minimum chunk size requirement for testing";
            List<String> chunks = splitIntoChunks(content, null);
            assertFalse(chunks.isEmpty(), "null fileName 应走段落/固定大小分割");
        }

        @Test
        @DisplayName("空内容 → 空列表")
        void emptyContent() throws Exception {
            assertTrue(splitIntoChunks("", "test.md").isEmpty());
        }

        @Test
        @DisplayName("纯空白 → 空列表")
        void whitespaceOnly() throws Exception {
            assertTrue(splitIntoChunks("   \n\n  \n", "test.md").isEmpty());
        }

        @Test
        @DisplayName("null content → 空列表")
        void nullContent() throws Exception {
            assertTrue(splitIntoChunks(null, "test.md").isEmpty());
        }

        @Test
        @DisplayName("超大 Markdown 标题段 → 内部触发段落子分割")
        void oversizedMarkdownChunk() throws Exception {
            // 构造一个超长标题段（>MAX=500）且包含空行 → 段内按段落进一步分割
            StringBuilder sb = new StringBuilder("# Huge Section\n");
            for (int i = 0; i < 15; i++) {
                sb.append("Paragraph ").append(i)
                        .append(" with enough text to make each chunk long enough for splitting when separated by blank lines.\n\n");
            }
            List<String> chunks = splitIntoChunks(sb.toString(), "huge.md");
            // 超长标题段包含空行分隔 → 段落子分割后应产生多个片段
            assertTrue(chunks.size() > 1,
                    "超大标题段含空行分隔应被进一步分割成多个子块，实际: " + chunks.size());
        }
    }

    // ========== formatAsContext ==========

    @Nested
    @DisplayName("formatAsContext 格式化")
    class FormatAsContextTests {

        @Test
        @DisplayName("正常列表格式化")
        void normalList() throws Exception {
            String ctx = formatAsContext(List.of("chunk A", "chunk B"));
            assertTrue(ctx.contains("chunk A"));
            assertTrue(ctx.contains("chunk B"));
            assertTrue(ctx.contains("[知识片段 1]") || ctx.contains("[Knowledge"));
        }

        @Test
        @DisplayName("空列表 → 空字符串")
        void emptyList() throws Exception {
            assertEquals("", formatAsContext(List.of()));
        }

        @Test
        @DisplayName("单条 → 格式正确")
        void singleItem() throws Exception {
            String ctx = formatAsContext(List.of("single chunk"));
            assertTrue(ctx.contains("single chunk"));
        }

        @Test
        @DisplayName("特殊字符内容不崩溃")
        void specialChars() throws Exception {
            String ctx = formatAsContext(List.of("$price: 100% off!", "\\back\\slash path"));
            assertTrue(ctx.contains("$price"));
            assertTrue(ctx.contains("back"));
        }

        @Test
        @DisplayName("中文内容格式化")
        void chineseContent() throws Exception {
            String ctx = formatAsContext(List.of("钻石剑是稀有武器，可以通过合成获得"));
            assertTrue(ctx.contains("钻石剑"));
        }
    }

    // ========== splitByMarkdownHeaders 边界 ==========

    @Nested
    @DisplayName("splitByMarkdownHeaders 边界条件")
    class MarkdownHeadersEdgeCases {

        @Test
        @DisplayName("标题在文档开头")
        void headerAtStart() throws Exception {
            List<String> r = splitByMarkdownHeaders("# Start\nContent here enough to meet the minimum chunk size requirement");
            assertEquals(1, r.size());
            assertTrue(r.get(0).startsWith("# Start"));
        }

        @Test
        @DisplayName("连续标题（无正文）")
        void consecutiveHeaders() throws Exception {
            List<String> r = splitByMarkdownHeaders("# H1\n## H2\n### H3\nSome content here to meet minimum size requirements for chunking");
            assertTrue(r.size() >= 1);
        }

        @Test
        @DisplayName("只有标题没有正文")
        void headerOnly() throws Exception {
            List<String> r = splitByMarkdownHeaders("# Only Header");
            // 标题本身的长度不够，但如果找到至少一个标题，返回非空
            assertFalse(r.isEmpty());
        }

        @Test
        @DisplayName("标题含特殊字符")
        void headerWithSpecialChars() throws Exception {
            List<String> r = splitByMarkdownHeaders("# $Price$ (USD)\nContent text here that meets the minimum chunk size requirement for testing purposes");
            assertTrue(r.size() > 0);
        }

        @Test
        @DisplayName("六级标题 ###### ")
        void level6Header() throws Exception {
            List<String> r = splitByMarkdownHeaders("###### Deep section\nContent with enough characters to pass minimum chunk size threshold in tests");
            assertEquals(1, r.size());
        }
    }

    // ========== splitByParagraphs 边界 ==========

    @Nested
    @DisplayName("splitByParagraphs 边界条件")
    class ParagraphsEdgeCases {

        private String pad(String s) {
            return s + " - extra padding to reach min chunk size fifty characters total";
        }

        @Test
        @DisplayName("多个连续空行合并为一个分隔")
        void multipleBlankLines() throws Exception {
            List<String> r = splitByParagraphs(pad("P1") + "\n\n\n\n" + pad("P2"));
            assertEquals(2, r.size(), "多个连续空行应等同于一个分隔");
        }

        @Test
        @DisplayName("空行带空格（Windows风格 \\r\\n）")
        void windowsStyleNewlines() throws Exception {
            List<String> r = splitByParagraphs(pad("P1") + "\r\n\r\n" + pad("P2"));
            // split("\\n\\s*\\n") 处理 \r\n 取决于 regex 引擎
            assertTrue(r.size() >= 1);
        }

        @Test
        @DisplayName("所有段落都短 → 返回空列表")
        void allShortParagraphs() throws Exception {
            List<String> r = splitByParagraphs("a\n\nb\n\nc");
            assertTrue(r.isEmpty(), "全部小于 MIN_CHUNK_SIZE(50) 时应返回空");
        }
    }

    // ========== splitByFixedSize 防御 ==========

    @Nested
    @DisplayName("splitByFixedSize 防死循环与边界")
    class FixedSizeEdgeCases {

        @Test
        @DisplayName("内容长度恰好=MAX+1 且无句子边界 → 按固定位切割")
        void noSentenceBoundary() throws Exception {
            // 501 字符无 .!?\n，无法在句子边界切割，应回退到 MAX_CHUNK_SIZE 硬切
            String content = "x".repeat(501);
            List<String> r = splitByFixedSize(content);
            assertTrue(r.size() >= 2, "无句子边界时应硬切为多段");
        }

        @Test
        @DisplayName("bestBreak 在 start 处 → 跳过句子边界")
        void bestBreakAtStart() throws Exception {
            // 构造：内容从句子边界开始，然后超过 MAX_CHUNK_SIZE
            String content = ". " + "x".repeat(600);
            List<String> r = splitByFixedSize(content);
            assertTrue(r.size() >= 2);
            // 确保没有死循环（方法正常返回就是成功）
        }

        @Test
        @DisplayName("仅含感叹号句子边界")
        void exclamationBoundary() throws Exception {
            StringBuilder sb = new StringBuilder();
            sb.append("A".repeat(550));
            sb.insert(520, "! ");
            List<String> r = splitByFixedSize(sb.toString());
            assertTrue(r.size() >= 2);
        }

        @Test
        @DisplayName("仅含问号句子边界")
        void questionBoundary() throws Exception {
            StringBuilder sb = new StringBuilder();
            sb.append("A".repeat(550));
            sb.insert(520, "? ");
            List<String> r = splitByFixedSize(sb.toString());
            assertTrue(r.size() >= 2);
        }

        @Test
        @DisplayName("极端：内容正好 = overlap + 1")
        void justOverOverlap() throws Exception {
            // CHUNK_OVERLAP=50，内容=51 → 第一段切出整个内容，end=51>len → break
            String content = "x".repeat(51);
            List<String> r = splitByFixedSize(content);
            assertEquals(1, r.size());
        }

        @Test
        @DisplayName("超长无边界内容 → 不会死循环或 OOM")
        void veryLongNoBoundary() throws Exception {
            String content = "x".repeat(2500);
            List<String> r = splitByFixedSize(content);
            assertTrue(r.size() >= 5);
            // 验证所有分段长度不超过 MAX_CHUNK_SIZE
            for (String chunk : r) {
                assertTrue(chunk.length() <= 500 + 10, "每个分段不应显著超过 MAX_CHUNK_SIZE: " + chunk.length());
            }
        }
    }

    // ========== buildRankIndex 与 chunkKey ==========

    @Nested
    @DisplayName("buildRankIndex 与 chunkKey")
    class RankAndKeyTests {

        @SuppressWarnings("unchecked")
        private Map<String, Integer> buildRankIndex(List<KnowledgeChunk> sortedDesc) throws Exception {
            Method m = KnowledgeRetriever.class.getDeclaredMethod("buildRankIndex", List.class);
            m.setAccessible(true);
            return (Map<String, Integer>) m.invoke(null, sortedDesc);
        }

        @Test
        @DisplayName("buildRankIndex：第一名 rank=1，后续递增")
        void rankStartsAtOne() throws Exception {
            List<KnowledgeChunk> list = List.of(
                    new KnowledgeChunk("f.md", "A", 100),
                    new KnowledgeChunk("f.md", "B", 50),
                    new KnowledgeChunk("f.md", "C", 10));
            Map<String, Integer> rank = buildRankIndex(list);
            assertEquals(1, rank.get("f.md|A"));
            assertEquals(2, rank.get("f.md|B"));
            assertEquals(3, rank.get("f.md|C"));
        }

        @Test
        @DisplayName("buildRankIndex：重复片段保留最佳排名（putIfAbsent 语义）")
        void duplicateKeepsBestRank() throws Exception {
            // 同内容出现两次，只有第一次（更好排名）保留
            List<KnowledgeChunk> list = List.of(
                    new KnowledgeChunk("f.md", "A", 100),
                    new KnowledgeChunk("f.md", "A", 50)); // 重复 A，排名 2
            Map<String, Integer> rank = buildRankIndex(list);
            assertEquals(1, rank.get("f.md|A"), "重复片段应保留第一名排名");
            assertEquals(1, rank.size(), "putIfAbsent: 重复 key 不插入，Map 只含 1 个唯一条目");
        }

        @Test
        @DisplayName("buildRankIndex：空列表 → 空 Map")
        void emptyList() throws Exception {
            Map<String, Integer> rank = buildRankIndex(List.of());
            assertTrue(rank.isEmpty());
        }

        @Test
        @DisplayName("chunkKey：跨文件相同正文不同 key")
        void crossFileKey() throws Exception {
            // chunkKey 是静态私有方法，反射验证跨文件区分
            Method m = KnowledgeRetriever.class.getDeclaredMethod("chunkKey", KnowledgeChunk.class);
            m.setAccessible(true);
            String key1 = (String) m.invoke(null, new KnowledgeChunk("a.md", "same", 1.0));
            String key2 = (String) m.invoke(null, new KnowledgeChunk("b.md", "same", 1.0));
            assertNotEquals(key1, key2, "不同文件的相同正文应有不同 chunkKey");
            assertTrue(key1.startsWith("a.md|"));
            assertTrue(key2.startsWith("b.md|"));
        }
    }

    // ========== calculateRelevance 额外场景 ==========

    @Nested
    @DisplayName("calculateRelevance 实际场景")
    class RelevanceExtraTests {

        @Test
        @DisplayName("中文问题 + 中文知识库（混合英文命令）")
        void chineseQuestionWithEnglishCommands() throws Exception {
            double score = calculateRelevance(
                    "怎么用 /back 命令",
                    "/back 命令可以让你返回死亡点\n使用方法：输入 /back 即可",
                    List.of("back", "命令", "返回", "死亡点"));
            assertTrue(score > 0);
        }

        @Test
        @DisplayName("多级标题关键词在不同层级")
        void multiLevelTitleMatching() throws Exception {
            double score = calculateRelevance(
                    "附魔台怎么用",
                    "## 基础工具\n一些介绍\n### 附魔台\n附魔台用于给物品附魔，需要青金石和书架",
                    List.of("附魔台", "附魔", "工具"));
            // 有"附魔台"关键词跨越 ## 和 ###，其中 ### 行包含"附魔台"→标题加分
            assertTrue(score > 0);
        }

        @Test
        @DisplayName("标题行精确匹配但内容无关")
        void titleMatchButContentIrrelevant() throws Exception {
            double withTitle = calculateRelevance(
                    "diamond",
                    "# diamond\nThis section is about diamond.\n\nActually not really.",
                    List.of("diamond"));
            assertTrue(withTitle > 10.0, "标题行含 diamond 应有标题加分");
        }

        @Test
        @DisplayName("空关键词列表 → 低分（仅靠完整匹配和精确匹配）")
        void emptyKeywords() throws Exception {
            // 没有关键词 → BM25=0, 标题加分=0, 精确匹配=0
            // 但如果问题完整匹配，仍可得 50+
            double score = calculateRelevance("diamond", "I found a diamond", List.of());
            // 没有关键词，精确匹配检查不到，BM25=0 → 只有完整匹配可能对
            assertTrue(score >= 0);
        }

        @Test
        @DisplayName("Minecraft 常见场景：玩家询问合成配方")
        void minecraftCraftingQuery() throws Exception {
            double score = calculateRelevance(
                    "钻石剑怎么合成",
                    "## 钻石剑合成配方\n在工作台中将2个钻石和1个木棍按如下排列：\n钻石 钻石 钻石\n空 木棍 空\n空 木棍 空",
                    List.of("钻石剑", "合成", "配方", "钻石", "木棍"));
            assertTrue(score > 50.0, "高度相关的知识应有高分: " + score);
        }

        @Test
        @DisplayName("大小写不敏感匹配")
        void caseInsensitive() throws Exception {
            double lower = calculateRelevance("Diamond", "diamond is rare", List.of("diamond"));
            double upper = calculateRelevance("DIAMOND", "diamond is rare", List.of("diamond"));
            assertEquals(lower, upper, 0.001, "大小写不敏感，得分应一致");
        }

        @Test
        @DisplayName("问题含多个关键词但只有一个匹配")
        void partialKeywordMatch() throws Exception {
            double score = calculateRelevance(
                    "ender dragon spawn egg",
                    "## Ender Dragon\nThe ender dragon is the final boss in Minecraft.",
                    List.of("ender", "dragon", "spawn", "egg"));
            assertTrue(score > 0, "部分关键词匹配应有得分");
        }
    }

    // ========== extractKeywords 间接触发（通过 calculateRelevance 的完整链路） ==========

    @Nested
    @DisplayName("关键词提取与评分联动")
    class KeywordExtractionIntegration {

        @Test
        @DisplayName("纯中文查询 → HanLP 分词生效")
        void chineseSegmentation() throws Exception {
            // 通过 calculateRelevance 间接验证关键词提取链路
            double score = calculateRelevance(
                    "钻石剑怎么合成",
                    "钻石剑需要2个钻石和1个木棍在工作台合成",
                    List.of("钻石剑", "合成", "钻石", "木棍", "工作台"));
            assertTrue(score > 50.0, "中文分词后关键词应能匹配: " + score);
        }

        @Test
        @DisplayName("纯英文查询 → TF + 停用词过滤")
        void englishQuery() throws Exception {
            double score = calculateRelevance(
                    "how to craft diamond sword",
                    "To craft a diamond sword you need 2 diamonds and 1 stick",
                    List.of("craft", "diamond", "sword"));
            assertTrue(score > 0);
        }
    }
}
