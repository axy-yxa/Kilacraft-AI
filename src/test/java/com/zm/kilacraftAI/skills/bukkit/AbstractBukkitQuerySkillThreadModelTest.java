package com.zm.kilacraftAI.skills.bukkit;

import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.skills.framework.SkillContext;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Bukkit 只读查询技能的线程契约：{@code executeActions} 必须经 {@code FoliaCompat.callSyncOnEntity}
 * 在主线程上执行。技能读的实体状态（姿势、潜行、疾跑、生命…）部分存放在实体的同步数据里，
 * 异步线程直接读会得到陈旧值；这个契约只靠代码评审守不住，所以在这里锁死。
 *
 * @author Zm_Mmm
 * @since 2026-12-17
 */
class AbstractBukkitQuerySkillThreadModelTest {

    /** 最小的查询技能：只记录 executeActions 是否被调用、被调了几次。 */
    private static class ProbeSkill extends AbstractBukkitQuerySkill {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        protected SkillResult executeActions(String action, Player player, Map<String, String> entities) {
            calls.incrementAndGet();
            return SkillResult.success("ok", Map.of());
        }

        @Override
        protected String getLogPrefix() {
            return "probe";
        }

        @Override
        public String getName() {
            return "probe";
        }

        @Override
        public String getRequiredPermission() {
            return "probe.use";
        }

        @Override
        public java.util.Set<String> getProbeableActions() {
            return java.util.Set.of("any");
        }
    }

    @Test
    @DisplayName("executeActions 只在 callSyncOnEntity 的 supplier 里执行：不模拟主线程时它一次都不该跑")
    void executeActionsOnlyRunsInsideTheSyncCall() {
        Player player = mock(Player.class);
        when(player.hasPermission("probe.use")).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        ProbeSkill skill = new ProbeSkill();

        // 只拦截 callSyncOnEntity，但**不**执行传入的 supplier——模拟主线程还没来得及处理
        try (MockedStatic<FoliaCompat> folia = mockStatic(FoliaCompat.class)) {
            folia.when(() -> FoliaCompat.callSyncOnEntity(eq(player), any(), eq(5L))).thenReturn(null);

            skill.execute(new SkillContext(player, "any", Map.of())).join();

            assertEquals(0, skill.calls.get(), "executeActions 不得绕过同步通道直接执行");
        }
    }

    @Test
    @DisplayName("主线程执行 supplier 时，executeActions 恰好执行一次，结果原样返回")
    void executeActionsRunsOnceWhenTheMainThreadRunsTheSupplier() {
        Player player = mock(Player.class);
        when(player.hasPermission("probe.use")).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        ProbeSkill skill = new ProbeSkill();

        try (MockedStatic<FoliaCompat> folia = mockStatic(FoliaCompat.class)) {
            // 模拟主线程：立刻执行 supplier
            folia.when(() -> FoliaCompat.callSyncOnEntity(eq(player), any(), eq(5L)))
                    .thenAnswer(inv -> ((java.util.function.Supplier<?>) inv.getArgument(1)).get());

            SkillResult result = skill.execute(new SkillContext(player, "any", Map.of())).join();

            assertEquals(1, skill.calls.get());
            assertTrue(result.isSuccess());
        }
    }

    @Test
    @DisplayName("同步调用抛出异常（超时）时转为技能失败，不穿出执行链")
    void syncTimeoutBecomesAFailedResult() {
        Player player = mock(Player.class);
        when(player.hasPermission("probe.use")).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        ProbeSkill skill = new ProbeSkill();

        try (MockedStatic<FoliaCompat> folia = mockStatic(FoliaCompat.class)) {
            folia.when(() -> FoliaCompat.callSyncOnEntity(eq(player), any(), eq(5L)))
                    .thenThrow(new RuntimeException("实体同步调用超时"));

            SkillResult result = skill.execute(new SkillContext(player, "any", Map.of())).join();

            assertEquals(0, skill.calls.get());
            assertTrue(!result.isSuccess());
        }
    }
}
