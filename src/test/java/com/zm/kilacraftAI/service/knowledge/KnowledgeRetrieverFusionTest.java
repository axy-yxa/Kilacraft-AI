package com.zm.kilacraftAI.service.knowledge;

import com.zm.kilacraftAI.model.knowledge.KnowledgeChunk;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RRF 融合（BM25 + Embedding）单元测试。
 *
 * <p>反射调用 {@code fuseByRRF}（纯函数，不依赖 KnowledgeBaseManager / Embedding API）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-20
 */
class KnowledgeRetrieverFusionTest {

    // 构造参数沿用 KnowledgeRetrieverTest（knowledgeBase=null，本测试不触达它）
    private final KnowledgeRetriever retriever = new KnowledgeRetriever(
            null, 5, 500, 50, 50, 5, 1.2, 0.75);

    @SuppressWarnings("unchecked")
    private List<KnowledgeChunk> fuseByRRF(List<KnowledgeChunk> bm25, List<KnowledgeChunk> embed, double k) throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod("fuseByRRF", List.class, List.class, double.class);
        m.setAccessible(true);
        return (List<KnowledgeChunk>) m.invoke(retriever, bm25, embed, k);
    }

    private KnowledgeChunk chunk(String content, double score) {
        return new KnowledgeChunk("f.md", content, score);
    }

    @Test @DisplayName("两路都靠前的共同片段融合后居首") void commonItemRanksTop() throws Exception {
        // BM25 路（已按分降序）：A > B > C
        List<KnowledgeChunk> bm25 = List.of(chunk("A", 100), chunk("B", 50), chunk("C", 10));
        // Embedding 路（已按分降序）：C > A > D
        List<KnowledgeChunk> embed = List.of(chunk("C", 0.9), chunk("A", 0.8), chunk("D", 0.7));

        List<KnowledgeChunk> fused = fuseByRRF(bm25, embed, 60.0);

        assertEquals(4, fused.size(), "并集为 4 个片段");
        // A：bm25 rank1 + embed rank2 = 1/61 + 1/62 ≈ 0.03252（最高）
        // C：bm25 rank3 + embed rank1 = 1/63 + 1/61 ≈ 0.03226（次之）
        assertEquals("A", fused.get(0).getContent(), "A 两路都靠前，RRF 最高");
        assertEquals("C", fused.get(1).getContent(), "C 次之");
    }

    @Test @DisplayName("仅出现在一路的片段按该路排名计分") void singleSourceItem() throws Exception {
        List<KnowledgeChunk> bm25 = List.of(chunk("onlyBm25", 100));   // bm25 rank1
        List<KnowledgeChunk> embed = List.of(chunk("onlyEmbed", 0.9)); // embed rank1

        List<KnowledgeChunk> fused = fuseByRRF(bm25, embed, 60.0);

        assertEquals(2, fused.size());
        // 两者各自路的 rank1，RRF 相同（1/61），都应保留
        assertTrue(fused.stream().anyMatch(c -> c.getContent().equals("onlyBm25")));
        assertTrue(fused.stream().anyMatch(c -> c.getContent().equals("onlyEmbed")));
    }

    @Test @DisplayName("RRF 得分为两路贡献之和") void rrfScoreSum() throws Exception {
        List<KnowledgeChunk> bm25 = List.of(chunk("X", 100));   // bm25 rank1
        List<KnowledgeChunk> embed = List.of(chunk("X", 0.9));  // embed rank1

        List<KnowledgeChunk> fused = fuseByRRF(bm25, embed, 60.0);

        // X：1/(60+1) + 1/(60+1) = 2/61 ≈ 0.032787
        assertEquals(2.0 / 61.0, fused.get(0).getScore(), 0.000001);
    }

    @Test @DisplayName("跨文件相同正文不合并（文件名维度隔离）") void crossFileNotMerged() throws Exception {
        // 两个不同文件、相同正文 "dup"
        KnowledgeChunk dupFromFile1 = new KnowledgeChunk("file1.md", "dup", 100); // bm25 rank1
        KnowledgeChunk dupFromFile2 = new KnowledgeChunk("file2.md", "dup", 0.9); // embed rank1

        List<KnowledgeChunk> fused = fuseByRRF(List.of(dupFromFile1), List.of(dupFromFile2), 60.0);

        assertEquals(2, fused.size(), "不同文件的相同正文应作为两个独立片段，不被合并");
    }

    @Test @DisplayName("两路均为空 → 空") void emptyLists() throws Exception {
        assertTrue(fuseByRRF(List.of(), List.of(), 60.0).isEmpty());
    }
}
