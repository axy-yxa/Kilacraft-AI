package com.zm.kilacraftAI.service.output;

import java.util.Objects;

/**
 * 一条已格式化消息的两种形态。
 *
 * <p>{@code plain} 用于不支持点击的载体与流式增量：Markdown 链接只保留标题。
 * {@code withLinks} 用于聊天栏：链接保持 {@code [标题](地址)} 形式，
 * 由 {@code MessageUtil.toChatComponents} 转成可点击的组件。两者只在链接上有差别。</p>
 *
 * @param plain     不含链接语法的文本（带 legacy 颜色码）
 * @param withLinks 保留链接语法的文本（带 legacy 颜色码）
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
public record FormattedMessage(String plain, String withLinks) {

    public FormattedMessage {
        Objects.requireNonNull(plain, "plain");
        Objects.requireNonNull(withLinks, "withLinks");
    }

    /**
     * 不含链接的消息：两种形态相同。
     */
    public static FormattedMessage plain(String message) {
        return new FormattedMessage(message, message);
    }
}
