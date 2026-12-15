package com.zm.kilacraftAI.command;

import com.google.gson.JsonObject;
import com.zm.kilacraftAI.command.impl.CacheCommand;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.llm.cache.CacheMetricsCollector;
import com.zm.kilacraftAI.llm.cache.CacheMetricsParser;
import com.zm.kilacraftAI.llm.cache.CacheMetricsResult;
import org.bukkit.ChatColor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 大模型缓存命令展示测试。
 * <p>
 * 验证单屏紧凑格式的全局摘要、逐类型展示和未报告缓存时的降级文案。
 *
 * @author Zm_Mmm
 * @since 2026-07-31
 */
class CacheCommandTest {

    private static final LanguageManager LM = new LanguageManager(new YamlConfiguration());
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
    @DisplayName("无统计数据时显示无数据提示和说明")
    void displaysNoDataState() {
        List<String> lines = CacheCommand.buildGameLines(collector.getSnapshot(), LM);
        String joined = ChatColor.stripColor(String.join("\n", lines));

        assertTrue(lines.get(0).contains("大模型缓存"), "应显示大模型缓存标题");
        assertTrue(joined.contains("暂无数据"));
        assertTrue(joined.contains("重启清零"));
    }

    @Test
    @DisplayName("所有类型在一页紧凑展示，包含全局和逐类型指标")
    void displaysAllTypesInCompactFormat() {
        collector.record(CacheCallTypeEnum.INTENT_PHASE1, "deepseek-chat", supported(800, 200), 2_000);
        collector.record(CacheCallTypeEnum.NORMAL_CHAT, "gpt-4.1-mini", supported(100, 900), 2_000);

        List<String> lines = CacheCommand.buildGameLines(collector.getSnapshot(), LM);
        String joined = ChatColor.stripColor(String.join("\n", lines));

        // 标题行应包含主模型名和全局命中率
        assertTrue(joined.contains("deepseek-chat"), "标题应包含主模型");
        assertTrue(joined.contains("平均命中率"), "标题应包含平均命中率字样");
        assertTrue(joined.contains("45.0%"), "标题应包含全局命中率");
        assertTrue(joined.contains("命中率"), "标题应包含命中率");
        assertTrue(joined.contains("意图识别-Phase1"), "应显示 P1 类型");
        assertTrue(joined.contains("普通对话"), "应显示聊天类型");
    }

    @Test
    @DisplayName("两行式：所有数据行的条形图 [ 字符位置一致")
    void barsAtSameColumn() {
        collector.record(CacheCallTypeEnum.INTENT_PHASE1, "m", supported(800, 200), 2_000);
        collector.record(CacheCallTypeEnum.PENDING_RESUME, "m", supported(600, 400), 2_000);
        collector.record(CacheCallTypeEnum.NORMAL_CHAT, "m", unsupported(), 500);

        List<String> lines = CacheCommand.buildGameLines(collector.getSnapshot(), LM);
        int barIdx = -1;
        for (String line : lines) {
            String plain = ChatColor.stripColor(line);
            int idx = plain.indexOf('[');
            if (idx < 0) continue;
            if (barIdx < 0) {
                barIdx = idx;
            } else {
                assertEquals(barIdx, idx,
                        "各数据行的条形图 [ 应在同一列: " + plain);
            }
        }
    }

    @Test
    @DisplayName("未报告缓存时显示 N/A 而非伪造零命中")
    void displaysUnsupportedProviderState() {
        collector.record(CacheCallTypeEnum.NORMAL_CHAT, "provider-model", unsupported(), 500);

        List<String> lines = CacheCommand.buildGameLines(collector.getSnapshot(), LM);
        String joined = ChatColor.stripColor(String.join("\n", lines));

        assertTrue(joined.contains("provider-model"), "标题应包含模型名");
        assertTrue(joined.contains("N/A"), "未报告应显示 N/A");
    }

    @Test
    @DisplayName("空数据时不崩溃")
    void handlesEmptySnapshot() {
        List<String> lines = CacheCommand.buildGameLines(collector.getSnapshot(), LM);
        assertTrue(lines.size() >= 3, "至少包含 header、空数据和说明");
    }

    /**
     * 构造 DeepSeek 风格的命中/未命中数据，经 parser 归一化后返回。
     */
    private CacheMetricsResult supported(long hitTokens, long missTokens) {
        JsonObject usage = new JsonObject();
        usage.addProperty("prompt_cache_hit_tokens", hitTokens);
        usage.addProperty("prompt_cache_miss_tokens", missTokens);
        return CacheMetricsParser.parse(usage, hitTokens + missTokens);
    }

    private CacheMetricsResult unsupported() {
        return CacheMetricsParser.parse(null, 0);
    }
}
