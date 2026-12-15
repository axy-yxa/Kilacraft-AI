package com.zm.kilacraftAI.llm.cache;

import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 大模型缓存指标累加器测试。
 * <p>
 * Collector 是全局单例，测试前后重置以保证统计结果不受其他测试影响。
 *
 * @author Zm_Mmm
 * @since 2026-07-31
 */
class CacheMetricsCollectorTest {

    private final CacheMetricsCollector collector = CacheMetricsCollector.getInstance();

    @BeforeEach
    void resetBefore() {
        collector.reset();
    }

    @AfterEach
    void resetAfter() {
        collector.reset();
    }

    @Test
    @DisplayName("按类型累计请求、输入 Token 和缓存指标")
    void aggregatesMetricsByType() {
        collector.record(CacheCallTypeEnum.INTENT_PHASE1, "model-a", CacheMetricsResult.supported(1_000, 0, 1_000, 800), 1_000);
        collector.record(CacheCallTypeEnum.INTENT_PHASE1, "model-b", CacheMetricsResult.supported(1_000, 0, 1_000, 300), 1_000);

        CacheStatsSnapshot snapshot = collector.getSnapshot();
        TypeSnapshot type = snapshot.types.get(0);

        assertEquals(2, snapshot.totalRequests);
        assertEquals(2_000, snapshot.totalInputTokens);
        assertEquals(1_100, snapshot.totalCacheReadTokens);
        assertEquals(900, snapshot.totalInputTokens - snapshot.totalCacheReadTokens);
        assertEquals(0.55, snapshot.getGlobalHitRate());
        assertEquals("model-a", type.modelName, "同一类型保留首次记录的模型名");
        assertTrue(type.supported);
    }

    @Test
    @DisplayName("未报告缓存指标的调用仍计入请求和输入 Token")
    void countsUnsupportedCallsWithoutInventingMetrics() {
        collector.record(CacheCallTypeEnum.NORMAL_CHAT, "model-a", CacheMetricsResult.unsupported(), 500);

        CacheStatsSnapshot snapshot = collector.getSnapshot();
        TypeSnapshot type = snapshot.types.get(0);

        assertEquals(1, snapshot.totalRequests);
        assertEquals(500, snapshot.totalInputTokens);
        assertEquals(0, snapshot.totalCacheReadTokens);
        assertFalse(type.supported);
        assertEquals(1, snapshot.types.size());
    }

    @Test
    @DisplayName("快照按调用类型枚举顺序排列，重置后清空")
    void sortsSnapshotsAndResets() {
        collector.record(CacheCallTypeEnum.SUGGESTION, "model-a", CacheMetricsResult.supported(2, 0, 2, 1), 2);
        collector.record(CacheCallTypeEnum.INTENT_PHASE1, "model-a", CacheMetricsResult.supported(2, 0, 2, 1), 2);

        List<TypeSnapshot> types = collector.getSnapshot().types;
        assertEquals(List.of(CacheCallTypeEnum.INTENT_PHASE1, CacheCallTypeEnum.SUGGESTION),
                types.stream().map(type -> type.type).toList());

        collector.reset();
        CacheStatsSnapshot snapshot = collector.getSnapshot();
        assertTrue(snapshot.types.isEmpty());
        assertEquals(0, snapshot.totalRequests);
    }
}
