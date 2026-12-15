package com.zm.kilacraftAI.command;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.command.impl.DoctorCommand;
import com.zm.kilacraftAI.command.impl.DoctorCommand.CheckResult;
import com.zm.kilacraftAI.command.impl.DoctorCommand.Status;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.common.enums.DatabaseTypeEnum;
import com.zm.kilacraftAI.config.AdminConfigManager;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.config.PersonalitiesConfigManager;
import com.zm.kilacraftAI.db.DatabaseManager;
import com.zm.kilacraftAI.db.model.DatabaseConfig;
import com.zm.kilacraftAI.llm.ThinkingModelConfig;
import com.zm.kilacraftAI.skills.command.CommandSkill;
import com.zm.kilacraftAI.skills.framework.SkillManager;
import me.lucko.spark.api.Spark;
import me.lucko.spark.api.SparkProvider;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * DoctorCommand 同步检查逻辑测试（runSyncChecks：17 项诊断分组）。
 *
 * <p>Spark 检测经 SparkDataCollector 走 SparkProvider API（兼容内置 Spark 服务端），
 * 单元测试用 mockStatic(SparkProvider) 控制可用性。runLlmPing 属集成范畴不在此覆盖。</p>
 */
class DoctorCommandChecksTest {

    private KilacraftAI mockPlugin(boolean dbOk, boolean knowledge, boolean embedding, int personas) throws SQLException {
        KilacraftAI plugin = mock(KilacraftAI.class);

        DatabaseManager dbm = mock(DatabaseManager.class);
        DatabaseConfig cfg = mock(DatabaseConfig.class);
        when(cfg.getType()).thenReturn(DatabaseTypeEnum.H2);
        when(dbm.getConfig()).thenReturn(cfg);
        if (dbOk) {
            when(dbm.getConnection()).thenReturn(mock(Connection.class));
        } else {
            when(dbm.getConnection()).thenThrow(new SQLException("down"));
        }
        when(plugin.getDatabaseManager()).thenReturn(dbm);

        ConfigManager cm = mock(ConfigManager.class);
        when(cm.isKnowledgeEnabled()).thenReturn(knowledge);
        when(cm.isEmbeddingEnabled()).thenReturn(embedding);
        when(cm.isProfileInjectionEnabled()).thenReturn(true);
        when(cm.isPendingResumeEnabled()).thenReturn(true);
        when(cm.isSecurityPlayerIsolationEnabled()).thenReturn(true);
        when(cm.isAgentEnabled()).thenReturn(true);
        when(cm.isAgentEnableChatListener()).thenReturn(true);
        when(cm.isAgentEnableCommand()).thenReturn(true);
        when(cm.isGreetingEnabled()).thenReturn(true);
        when(plugin.getConfigManager()).thenReturn(cm);

        // CommandSkill 始终注册：mock SkillManager 返回 command skill，使命令技能自检通过
        SkillManager sm = mock(SkillManager.class);
        when(sm.getSkill("command")).thenReturn(mock(CommandSkill.class));
        when(plugin.getSkillManager()).thenReturn(sm);

        PersonalitiesConfigManager pcm = mock(PersonalitiesConfigManager.class);
        when(pcm.getAllPersonalities()).thenReturn(IntStream.range(0, personas).mapToObj(i -> "persona" + i).collect(Collectors.toSet()));
        when(plugin.getPersonalitiesConfigManager()).thenReturn(pcm);

        AdminConfigManager admin = mock(AdminConfigManager.class);
        when(admin.isGuardianEnabled()).thenReturn(true);
        when(admin.isNotificationEnabled()).thenReturn(false);
        when(admin.getNotificationChannels()).thenReturn(List.of());
        when(admin.isThinkingModelConfigured()).thenReturn(true);
        when(admin.getThinkingModelConfig()).thenReturn(new ThinkingModelConfig("u", "k", "deepseek-v4-pro", 4096, 120));
        when(plugin.getAdminConfigManager()).thenReturn(admin);
        when(plugin.getLanguageManager()).thenReturn(new LanguageManager(new YamlConfiguration()));

        return plugin;
    }

    private CheckResult find(List<CheckResult> checks, String nameContains) {
        return checks.stream().filter(c -> c.name().contains(nameContains)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("全绿：DB/知识库/Embedding/人格/Spark/环境=PASS")
    void allHealthy() throws SQLException {
        KilacraftAI plugin = mockPlugin(true, true, true, 3);
        try (MockedStatic<FoliaCompat> f = mockStatic(FoliaCompat.class); MockedStatic<SparkProvider> sp = mockStatic(SparkProvider.class)) {
            f.when(FoliaCompat::isFolia).thenReturn(false);
            sp.when(SparkProvider::get).thenReturn(mock(Spark.class));
            List<CheckResult> checks = DoctorCommand.runSyncChecks(plugin);
            assertEquals(Status.PASS, find(checks, "数据库").status());
            assertEquals(Status.PASS, find(checks, "知识库").status());
            assertEquals(Status.PASS, find(checks, "Embedding").status());
            assertEquals(Status.PASS, find(checks, "人格").status());
            assertEquals(Status.PASS, find(checks, "Spark").status());
            assertEquals(Status.PASS, find(checks, "运行环境").status());
        }
    }

    @Test
    @DisplayName("DB 连接失败 → 数据库检查 FAIL")
    void dbFailure() throws SQLException {
        KilacraftAI plugin = mockPlugin(false, true, true, 1);
        try (MockedStatic<FoliaCompat> f = mockStatic(FoliaCompat.class); MockedStatic<SparkProvider> sp = mockStatic(SparkProvider.class)) {
            f.when(FoliaCompat::isFolia).thenReturn(false);
            sp.when(SparkProvider::get).thenReturn(null);
            List<CheckResult> checks = DoctorCommand.runSyncChecks(plugin);
            assertEquals(Status.FAIL, find(checks, "数据库").status());
            assertTrue(find(checks, "数据库").detail().contains("失败"));
        }
    }

    @Test
    @DisplayName("未安装 Spark → WARN；未加载人格 → WARN")
    void missingSparkAndPersonas() throws SQLException {
        KilacraftAI plugin = mockPlugin(true, false, false, 0);
        try (MockedStatic<FoliaCompat> f = mockStatic(FoliaCompat.class); MockedStatic<SparkProvider> sp = mockStatic(SparkProvider.class)) {
            f.when(FoliaCompat::isFolia).thenReturn(false);
            sp.when(SparkProvider::get).thenReturn(null);
            List<CheckResult> checks = DoctorCommand.runSyncChecks(plugin);
            assertEquals(Status.WARN, find(checks, "Spark").status());
            assertEquals(Status.WARN, find(checks, "人格").status());
        }
    }
}
