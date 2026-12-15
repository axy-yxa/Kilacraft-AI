package com.zm.kilacraftAI.service.knowledge;

import com.zm.kilacraftAI.model.knowledge.KnowledgeChunk;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 软阈值 / 自适应阈值（Plan A 主线①）+ BM25 avgDocLength（主线②）单元测试。
 *
 * <p>Tier 1，零 Mock。反射调用 KnowledgeRetriever 的私有方法（applySoftThreshold / effectiveAvgDocLength），
 * 直接 set 私有字段，避免依赖 KnowledgeBaseManager。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-20
 */
class KnowledgeRetrieverSoftThresholdTest {

    // 构造参数沿用 KnowledgeRetrieverTest（knowledgeBase=null，本测试不触达它）
    private final KnowledgeRetriever retriever = new KnowledgeRetriever(
            null, 5, 500, 50, 50, 5, 1.2, 0.75);

    @SuppressWarnings("unchecked")
    private List<String> applySoftThreshold(List<KnowledgeChunk> sorted, double noiseFloor, double rel, int max) throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod(
                "applySoftThreshold", List.class, double.class, double.class, int.class);
        m.setAccessible(true);
        return (List<String>) m.invoke(retriever, sorted, noiseFloor, rel, max);
    }

    private void setField(String name, Object value) throws Exception {
        Field f = KnowledgeRetriever.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(retriever, value);
    }

    private int effectiveAvgDocLength() throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod("effectiveAvgDocLength");
        m.setAccessible(true);
        return (int) m.invoke(retriever);
    }

    /** 构造一个按给定分数降序的 chunk 列表 */
    private List<KnowledgeChunk> chunks(double... scores) {
        List<KnowledgeChunk> list = new ArrayList<>();
        for (double s : scores) {
            list.add(new KnowledgeChunk("f.md", "content-" + s, s));
        }
        return list;
    }

    // ========== applySoftThreshold ==========

    @Test @DisplayName("相对阈值滤噪：floor=max(noise, top×rel)") void relativeThresholdFilters() throws Exception {
        // top=60, rel=0.5 → floor=max(10, 30)=30；60/40 入选，25 被滤
        List<String> r = applySoftThreshold(chunks(60, 40, 25), 10.0, 0.5, 5);
        assertEquals(2, r.size(), "60、40 ≥30；25 <30 被滤");
    }

    @Test @DisplayName("top≥noiseFloor 时数学保证至少返回 1 条") void guaranteedNonEmpty() throws Exception {
        List<String> r = applySoftThreshold(chunks(15, 12, 7), 10.0, 0.5, 3);
        assertEquals(2, r.size(), "floor=max(10,7.5)=10；15、12 入选，7 被滤");
        assertFalse(r.isEmpty(), "top=15 ≥ noise=10 必非空");
    }

    @Test @DisplayName("top<noiseFloor 返回空（纯噪声）") void emptyWhenPureNoise() throws Exception {
        List<String> r = applySoftThreshold(chunks(8, 5), 10.0, 0.5, 3);
        assertTrue(r.isEmpty(), "top=8 < noise=10 → 空");
    }

    @Test @DisplayName("maxResults 上限生效") void maxResultsCap() throws Exception {
        List<String> r = applySoftThreshold(chunks(60, 50, 40), 10.0, 0.5, 1);
        assertEquals(1, r.size());
    }

    @Test @DisplayName("空列表 → 空") void emptyInput() throws Exception {
        assertTrue(applySoftThreshold(List.of(), 10.0, 0.5, 3).isEmpty());
    }

    @Test @DisplayName("Embedding 余弦尺度：noise=min_similarity，floor 由 noise 主导") void cosineScale() throws Exception {
        // top=0.8, rel=0.5 → floor=max(0.5, 0.4)=0.5；0.8/0.6 入选，0.45 被滤
        List<String> r = applySoftThreshold(chunks(0.8, 0.6, 0.45), 0.5, 0.5, 3);
        assertEquals(2, r.size());
    }

    @Test @DisplayName("仅最高分过线时返回 1 条（边界）") void onlyTopPasses() throws Exception {
        // top=12, floor=max(10,6)=10；12 入选，第二 9 <10 滤
        List<String> r = applySoftThreshold(chunks(12, 9), 10.0, 0.5, 3);
        assertEquals(1, r.size());
    }

    // ========== effectiveAvgDocLength ==========

    @Test @DisplayName("覆盖项优先于统计值") void overridePrecedence() throws Exception {
        setField("bm25AvgDocLengthOverride", 300);
        setField("avgDocLength", 150);
        assertEquals(300, effectiveAvgDocLength());
    }

    @Test @DisplayName("无覆盖时用运行时统计值") void useStats() throws Exception {
        setField("bm25AvgDocLengthOverride", 0);
        setField("avgDocLength", 175);
        assertEquals(175, effectiveAvgDocLength());
    }

    @Test @DisplayName("无统计时回退 500（旧默认，保证未统计前仍可运行）") void fallback500() throws Exception {
        setField("bm25AvgDocLengthOverride", 0);
        setField("avgDocLength", 0);
        assertEquals(500, effectiveAvgDocLength());
    }
}
