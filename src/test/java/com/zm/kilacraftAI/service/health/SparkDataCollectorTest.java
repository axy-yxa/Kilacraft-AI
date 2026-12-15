package com.zm.kilacraftAI.service.health;

import com.zm.kilacraftAI.service.health.SparkDataCollector.HealthSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link SparkDataCollector#checkThresholds} 阈值判定逻辑单测。
 *
 * <p>checkThresholds 是纯函数式实例方法（只读 snapshot + thresholds 参数 + 连续计数内部状态），
 * 可直接 new SparkDataCollector 实例构造 HealthSnapshot 测试，不依赖 Spark 插件。
 * debug 日志在 getInstance() == null 时自动跳过（isDebugEnabled 返回 false），无需 mock。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-03
 */
@DisplayName("健康监控阈值判定")
class SparkDataCollectorTest {

    private SparkDataCollector collector;
    private Map<String, Double> thresholds;

    /** 默认阈值（与 admin.yml 新默认值一致）。 */
    private static Map<String, Double> defaultThresholds() {
        Map<String, Double> t = new HashMap<>();
        t.put("tps_threshold", 15.0);
        t.put("mspt_max_threshold", 50.0);
        t.put("mspt_median_threshold", 60.0);
        t.put("mspt_p95_threshold", 100.0);
        t.put("cpu_threshold", 90.0);
        return t;
    }

    /**
     * 构造快照。仅传关键 MSPT/CPU 字段，其余用健康值填充，避免误触发无关路径。
     *
     * @param mspt10sMax    10s 窗口 max
     * @param mspt10sMedian 10s 窗口 median（-1 表示不可用，触发回退）
     */
    private static HealthSnapshot snapshot(double mspt10sMax, double mspt10sMedian, double msptP95, double cpuProcess) {
        return new HealthSnapshot(20.0, 20.0, 20.0, 10.0, 10.0, msptP95, mspt10sMax, mspt10sMedian, cpuProcess, 10.0, Map.of());
    }

    @BeforeEach
    void setUp() {
        collector = new SparkDataCollector();
        thresholds = defaultThresholds();
    }

    @Nested
    @DisplayName("MSPT max median 门控")
    class MsptMedianGate {

        @Test
        @DisplayName("max 高 + median 低（健康服微尖峰形态）→ 不告警、计数归零")
        void maxHighMedianLow_noAlert() {
            HealthSnapshot s = snapshot(80.0, 8.0, 20.0, 10.0);
            for (int i = 0; i < 5; i++) {
                List<String> alerts = collector.checkThresholds(s, thresholds, 3, 3);
                assertTrue(alerts.isEmpty(), "健康服形态不应告警，轮询 " + i);
            }
        }

        @Test
        @DisplayName("max 高 + median 高（卡顿形态）→ 计数累计但不立即告警")
        void maxHighMedianHigh_counting() {
            HealthSnapshot s = snapshot(120.0, 65.0, 90.0, 10.0);
            List<String> alerts1 = collector.checkThresholds(s, thresholds, 3, 3);
            List<String> alerts2 = collector.checkThresholds(s, thresholds, 3, 3);
            assertTrue(alerts1.isEmpty(), "第 1 次仅计数不应告警");
            assertTrue(alerts2.isEmpty(), "第 2 次仍不足确认阈值");
        }

        @Test
        @DisplayName("卡顿形态 ×3 → 第 3 次告警且计数清零")
        void confirmedOnThird() {
            HealthSnapshot s = snapshot(120.0, 65.0, 90.0, 10.0);
            collector.checkThresholds(s, thresholds, 3, 3);
            collector.checkThresholds(s, thresholds, 3, 3);
            List<String> alerts3 = collector.checkThresholds(s, thresholds, 3, 3);
            assertEquals(1, alerts3.size(), "第 3 次应告警");
            assertTrue(alerts3.get(0).contains("MSPT max"), "告警文本应含 MSPT max 子串");
            // 计数清零后再次卡顿应从 1 重新计数
            List<String> alerts4 = collector.checkThresholds(s, thresholds, 3, 3);
            assertTrue(alerts4.isEmpty(), "告警后计数清零，下一次仅计数");
        }

        @Test
        @DisplayName("median 边界 59.9 不计数 / 60.1 计数")
        void medianBoundary() {
            // median 59.9 < 60 → 门控不放行 → 不计数
            HealthSnapshot justBelow = snapshot(120.0, 59.9, 90.0, 10.0);
            for (int i = 0; i < 5; i++) {
                assertTrue(collector.checkThresholds(justBelow, thresholds, 3, 3).isEmpty());
            }
            // median 60.1 > 60 → 门控放行 → 计数
            HealthSnapshot justAbove = snapshot(120.0, 60.1, 90.0, 10.0);
            collector.checkThresholds(justAbove, thresholds, 3, 3);
            collector.checkThresholds(justAbove, thresholds, 3, 3);
            List<String> alerts = collector.checkThresholds(justAbove, thresholds, 3, 3);
            assertEquals(1, alerts.size(), "median 60.1 连续 3 次应告警");
        }

        @Test
        @DisplayName("卡顿 ×2 → 恢复健康 → 计数清零；再卡顿从 1 重计")
        void counterResetOnRecovery() {
            HealthSnapshot lag = snapshot(120.0, 65.0, 90.0, 10.0);
            HealthSnapshot healthy = snapshot(20.0, 10.0, 20.0, 10.0);
            collector.checkThresholds(lag, thresholds, 3, 3);
            collector.checkThresholds(lag, thresholds, 3, 3);
            // 恢复 → 计数清零
            collector.checkThresholds(healthy, thresholds, 3, 3);
            // 再卡顿 2 次不应告警（从 1 重计）
            collector.checkThresholds(lag, thresholds, 3, 3);
            List<String> alerts = collector.checkThresholds(lag, thresholds, 3, 3);
            assertTrue(alerts.isEmpty(), "恢复后计数清零，再卡 2 次不应告警");
        }
    }

    @Nested
    @DisplayName("回退路径（老 Spark 兼容）")
    class Fallback {

        @Test
        @DisplayName("10s median 不可用（-1）→ 回退 max-only 确认（旧行为）")
        void medianUnavailable_fallbackOldBehavior() {
            // mspt10sMedian=-1 模拟老 Spark 无 percentile；max 走连续确认
            HealthSnapshot s = new HealthSnapshot(20.0, 20.0, 20.0, 10.0, 10.0, 20.0, 120.0, -1.0, 10.0, 10.0, Map.of());
            collector.checkThresholds(s, thresholds, 3, 3);
            collector.checkThresholds(s, thresholds, 3, 3);
            List<String> alerts = collector.checkThresholds(s, thresholds, 3, 3);
            assertEquals(1, alerts.size(), "median 不可用时应回退旧行为：max 连续 3 次告警");
            // 告警文本不含 median 信息
            assertFalse(alerts.get(0).contains("median"), "回退路径告警文本不应含 median");
        }

        @Test
        @DisplayName("10s 数据整体缺失（mspt10sMax<=0）→ 回退 1m max 即时告警")
        void tenSecondDataMissing_immediateAlert() {
            // mspt10sMax=-1 → has10sData=false → 用 1m msptMax；设 1m max 超标
            HealthSnapshot s = new HealthSnapshot(20.0, 20.0, 20.0, 80.0, 10.0, 20.0, -1.0, -1.0, 10.0, 10.0, Map.of());
            List<String> alerts = collector.checkThresholds(s, thresholds, 3, 3);
            assertEquals(1, alerts.size(), "10s 数据缺失应即时告警（旧行为）");
            assertTrue(alerts.get(0).startsWith("MSPT max="));
        }
    }

    @Nested
    @DisplayName("MSPT p95")
    class MsptP95 {

        @Test
        @DisplayName("p95 = 100 不触发 / 100.1 触发（边界）")
        void p95Boundary() {
            HealthSnapshot atThreshold = snapshot(10.0, 8.0, 100.0, 10.0);
            assertTrue(collector.checkThresholds(atThreshold, thresholds, 3, 3).isEmpty(), "p95=100 不应触发（>100 才触发）");

            HealthSnapshot justAbove = snapshot(10.0, 8.0, 100.1, 10.0);
            List<String> alerts = collector.checkThresholds(justAbove, thresholds, 3, 3);
            assertEquals(1, alerts.size(), "p95=100.1 应触发");
            assertTrue(alerts.get(0).contains("MSPT p95"));
        }
    }

    @Nested
    @DisplayName("CPU process 连续确认")
    class CpuConsecutive {

        @Test
        @DisplayName("CPU 92% ×3 → 第 3 次告警且计数清零")
        void confirmedOnThird() {
            HealthSnapshot s = snapshot(10.0, 8.0, 20.0, 92.0);
            assertTrue(collector.checkThresholds(s, thresholds, 3, 3).isEmpty(), "第 1 次仅计数");
            assertTrue(collector.checkThresholds(s, thresholds, 3, 3).isEmpty(), "第 2 次仍不足");
            List<String> alerts = collector.checkThresholds(s, thresholds, 3, 3);
            assertEquals(1, alerts.size(), "第 3 次应告警");
            assertTrue(alerts.get(0).contains("CPU"));
            // 计数清零
            assertTrue(collector.checkThresholds(s, thresholds, 3, 3).isEmpty(), "告警后清零，下一次仅计数");
        }

        @Test
        @DisplayName("CPU 92% ×2 → 85% → 计数清零不告警")
        void resetOnRecovery() {
            HealthSnapshot high = snapshot(10.0, 8.0, 20.0, 92.0);
            HealthSnapshot recovered = snapshot(10.0, 8.0, 20.0, 85.0);
            collector.checkThresholds(high, thresholds, 3, 3);
            collector.checkThresholds(high, thresholds, 3, 3);
            // 恢复 → 清零
            assertTrue(collector.checkThresholds(recovered, thresholds, 3, 3).isEmpty());
            // 再高 2 次不应告警（从 1 重计）
            collector.checkThresholds(high, thresholds, 3, 3);
            assertTrue(collector.checkThresholds(high, thresholds, 3, 3).isEmpty(), "恢复清零后需重新累计 3 次");
        }

        @Test
        @DisplayName("cpuProcess = -1 → 永不告警")
        void cpuUnavailable_neverAlerts() {
            HealthSnapshot s = new HealthSnapshot(20.0, 20.0, 20.0, 10.0, 10.0, 20.0, 10.0, 8.0, -1.0, 10.0, Map.of());
            for (int i = 0; i < 10; i++) {
                assertTrue(collector.checkThresholds(s, thresholds, 3, 3).isEmpty(), "cpuProcess<=0 应永不告警");
            }
        }
    }

    @Nested
    @DisplayName("TPS 1m")
    class TpsThreshold {

        @Test
        @DisplayName("tps1m 14.9 触发 / 15.0 不触发")
        void tpsBoundary() {
            HealthSnapshot justBelow = new HealthSnapshot(15.0, 14.9, 15.0, 10.0, 10.0, 20.0, 10.0, 8.0, 10.0, 10.0, Map.of());
            List<String> alerts = collector.checkThresholds(justBelow, thresholds, 3, 3);
            assertEquals(1, alerts.size(), "tps1m=14.9 < 15 应触发");
            assertTrue(alerts.get(0).contains("TPS"));

            HealthSnapshot atThreshold = new HealthSnapshot(15.0, 15.0, 15.0, 10.0, 10.0, 20.0, 10.0, 8.0, 10.0, 10.0, Map.of());
            assertTrue(collector.checkThresholds(atThreshold, thresholds, 3, 3).isEmpty(), "tps1m=15.0 不应触发（<15 才触发）");
        }

        @Test
        @DisplayName("tps1m=null → TPS 路径不触发（不抛 NPE）")
        void tpsNull_safe() {
            HealthSnapshot s = new HealthSnapshot(null, null, null, 10.0, 10.0, 20.0, 10.0, 8.0, 10.0, 10.0, Map.of());
            assertDoesNotThrow(() -> collector.checkThresholds(s, thresholds, 3, 3));
        }
    }

    @Test
    @DisplayName("全部健康 → 空告警列表")
    void allHealthy_noAlerts() {
        HealthSnapshot s = snapshot(15.0, 8.0, 20.0, 30.0);
        for (int i = 0; i < 5; i++) {
            assertTrue(collector.checkThresholds(s, thresholds, 3, 3).isEmpty());
        }
    }

    @Test
    @DisplayName("多路径同时命中 → 告警列表含多条")
    void multiplePathsHit() {
        // TPS + max(确认3次) + p95 + CPU(确认3次) 同时命中
        HealthSnapshot s = new HealthSnapshot(10.0, 10.0, 10.0, 120.0, 65.0, 150.0, 130.0, 65.0, 95.0, 10.0, Map.of());
        collector.checkThresholds(s, thresholds, 3, 3);
        collector.checkThresholds(s, thresholds, 3, 3);
        List<String> alerts = collector.checkThresholds(s, thresholds, 3, 3);
        // TPS（即时）+ max（第3次）+ p95（即时）+ CPU（第3次）= 4 条
        assertEquals(4, alerts.size(), "四路同时命中应产出 4 条告警");
        long tps = alerts.stream().filter(a -> a.contains("TPS")).count();
        long max = alerts.stream().filter(a -> a.contains("MSPT max")).count();
        long p95 = alerts.stream().filter(a -> a.contains("MSPT p95")).count();
        long cpu = alerts.stream().filter(a -> a.contains("CPU")).count();
        assertEquals(1, tps);
        assertEquals(1, max);
        assertEquals(1, p95);
        assertEquals(1, cpu);
    }
}
