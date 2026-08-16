package com.zm.kilacraftAI.common.enums;

/**
 * AI 响应输出场景枚举。
 *
 * <p>定义所有 AI 消息输出的业务场景，用于场景级载体配置（{@code output.yml} 的 scenarios 段）。
 * 同时承载「主动对话 vs 被动推送」的语义分类（{@link #isPlayerInitiated()}），供输出分流、
 * 流式判定、预算熔断优先级等共用同一判据。</p>
 *
 * <p>主动 / 被动分类标准：是否写入玩家内存对话历史（详情见 {@link #isPlayerInitiated()}）。
 * 写内存历史的进 Mod 窗口（历史从内存读取），不写的走原生载体。</p>
 *
 * @author Zm_Mmm
 * @since 2026-04-15
 */
public enum OutputScenarioEnum {

    /**
     * 普通 AI 对话（玩家主动，写主对话历史）。
     */
    NORMAL_CHAT,

    /**
     * 单意图技能执行结果（玩家主动，写主对话历史）。
     */
    SKILL_RESULT,

    /**
     * 多步骤任务执行结果（玩家主动，写主对话历史）。
     */
    TASK_RESULT,

    /**
     * AI 登录问候（被动推送，不写内存历史，仅写 DB 且加载时不回读）。
     */
    GREETING,

    /**
     * 错误消息（跟随触发场景，自身不独立写历史）。
     */
    ERROR,

    /**
     * 对话推荐（被动，只读历史快照，不写；由 SuggestionService 独立分流）。
     */
    SUGGESTION,

    /**
     * 被动通知（监听触发 / PlayerWatch 上下线，不写内存历史）。
     *
     * <p>与玩家主动的 {@link #SKILL_RESULT} 区分：监听 / 订阅触发不写主对话历史，按设计不进
     * Mod 窗口，走原生载体。载体配置未单独设置时回退到 {@code default_channel}。</p>
     */
    NOTIFICATION;

    /**
     * 是否为玩家主动发起的对话场景。
     *
     * <p>主动场景的共同特征：由玩家输入触发、写入玩家内存对话历史（主表），其回复应进入
     * Mod 窗口（Mod 玩家享流式、历史可在 UI 中回看）。被动场景（问候 / 通知 / 推荐 / 错误）
     * 不写内存历史，走原生载体。</p>
     *
     * <p>这是「该输出是否进 Mod 通道 / 走流式 / 永不熔断」的统一判据，集中在此声明，
     * 避免判据散落成各处的字符串黑名单。新增场景时在此一处归类即可，全链路自动生效。</p>
     *
     * @return 玩家主动对话返回 true；被动推送 / 辅助输出返回 false
     */
    public boolean isPlayerInitiated() {
        return this == NORMAL_CHAT || this == SKILL_RESULT || this == TASK_RESULT;
    }
}
