package com.zm.kilacraftAI.skills.admin;

import com.zm.kilacraftAI.service.update.UpdateChecker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link VersionInfoSkill} check_update 消息组装单元测试——三分支（落后/一致/抢先体验）语义。
 *
 * <p>抢先体验分支（当前版本号高于最新发布版本）必须明确标注且不再输出「已是最新版」——
 * 否则消息内部自相矛盾，下游裁决会误判 RETRY 空转一轮。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-13
 */
class VersionInfoSkillTest {

    private UpdateChecker.ReleaseInfo release(String tag) {
        return new UpdateChecker.ReleaseInfo(tag, tag + " 更新", "https://example.com/" + tag, "2026-08-08", "更新内容正文");
    }

    @Test
    @DisplayName("当前版本落后于最新发布 → 提示不是最新版")
    void behindLatest() {
        String msg = VersionInfoSkill.buildCheckUpdateMessage("2.1.0", release("v2.2.0"));

        assertTrue(msg.startsWith("当前版本 v2.1.0 不是最新版。"), msg);
        assertTrue(msg.contains("最新版本: v2.2.0"), msg);
    }

    @Test
    @DisplayName("当前版本与最新发布一致 → 已是最新版")
    void equalsLatest() {
        String msg = VersionInfoSkill.buildCheckUpdateMessage("2.2.0", release("v2.2.0"));

        assertTrue(msg.startsWith("当前版本 v2.2.0 已是最新版。"), msg);
        assertTrue(msg.contains("最新版本: v2.2.0"), msg);
    }

    @Test
    @DisplayName("当前版本高于最新发布 → 抢先体验版（仍属最新版范畴，不算矛盾）")
    void aheadOfLatest() {
        String msg = VersionInfoSkill.buildCheckUpdateMessage("2.3.0", release("v2.2.0"));

        assertTrue(msg.startsWith("当前版本 v2.3.0 高于最新正式发布版 v2.2.0，属抢先体验版"), msg);
        assertTrue(msg.contains("仍属最新版范畴"), msg);
        assertTrue(msg.contains("最新版本: v2.2.0"), msg);
    }
}
