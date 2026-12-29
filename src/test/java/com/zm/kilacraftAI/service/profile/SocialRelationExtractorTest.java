package com.zm.kilacraftAI.service.profile;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SocialRelationExtractor 的技能日志查询语句测试。
 *
 * <p>水位名按 server_id 分片，读取必须同样分片，否则群组服里同一条日志会被多个子服重复处理。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-29
 */
class SocialRelationExtractorTest {

    @Test
    @DisplayName("recentSkillLogSql：server_id 非空追加本服谓词，为空不追加")
    void recentSkillLogSqlFollowsServerScope() {
        String unscoped = SocialRelationExtractor.recentSkillLogSql("kca_", "'market_action'", "");
        assertFalse(unscoped.contains("server_id"), "单机服不应出现 server_id 条件");
        assertEquals(1, unscoped.chars().filter(c -> c == '?').count(), "只有水位一个占位符");

        String scoped = SocialRelationExtractor.recentSkillLogSql("kca_", "'market_action','watch'", "survival");
        assertTrue(scoped.endsWith("AND server_id = ?"), "谓词追加在 WHERE 末尾");
        assertEquals(2, scoped.chars().filter(c -> c == '?').count(), "水位在前、server_id 在后");
        assertTrue(scoped.startsWith("SELECT player_uuid, skill_name, entities FROM kca_skill_log"), "表前缀参与拼接");
    }
}
