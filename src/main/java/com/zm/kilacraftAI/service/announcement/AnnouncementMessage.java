package com.zm.kilacraftAI.service.announcement;

import org.jetbrains.annotations.Nullable;

import java.time.LocalDate;

/**
 * 官方公告条目（来自双仓库静态 announcement.json 的单条解析结果）
 *
 * <p>维护约定：{@code id} 日期前缀且全局唯一，修改内容必须换新 id（旧 id 的已读记录会让
 * 老玩家看不到新版）；{@code expire} 为最后有效日（服务器时区当天 23:59:59 仍生效，次日起
 * 失效），长期展示的公告填远期日期；{@code url} 可空，仅接受 https。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public record AnnouncementMessage(String id, Audience audience, String text, @Nullable String url, LocalDate expire) {

    /**
     * 受众：PLAYER=玩家、ADMIN=管理员、ALL=两者
     */
    public enum Audience {
        PLAYER, ADMIN, ALL
    }
}
