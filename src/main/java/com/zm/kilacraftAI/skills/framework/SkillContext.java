package com.zm.kilacraftAI.skills.framework;

import lombok.Getter;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;

/**
 * Skill 执行上下文
 *
 * <p>封装 Skill 执行时所需的所有信息。</p>
 *
 * @author Zm_Mmm
 * @since 2026-03-30
 */
@Getter
public class SkillContext {

    /**
     * 玩家对象（可能为 null）
     */
    private final Player player;
    /**
     * LLM 识别出的动作
     */
    private final String action;
    /**
     * LLM 提取的实体参数
     */
    private final Map<String, String> entities;

    /**
     * 审计用：用户原始消息（可选，由调用方注入）
     */
    private String triggerMessage;

    /**
     * 审计用：触发来源（可选，如 "agent" / "pending_resume"）
     */
    private String executionSource;

    /**
     * 框架确认位：待确认续体恢复执行时由框架置 true，Skill 用 {@link #isConfirmed()} 读取。
     * 普通执行始终为 false。getter 由类级 {@code @Getter} 生成。
     */
    private boolean confirmed;

    /**
     * 请求归属的会话 ID（0 = 第三方技能/无会话上下文）。编排层注入，技能经
     * {@link #getSessionId()} 取用——skill 内部 LLM 调用（SkillInternalCallSupport）与
     * 文件编辑暂存等会话键控组件以此为会话归属来源。
     */
    private long sessionId;

    /**
     * 循环执行的轮数（1 起算，最小 1，不存在 0）：
     * 1 = 单轮（maxRounds&lt;=1，不走裁决直接转述）；2+ = 裁决循环的修正轮（maxRounds&gt;=2）。
     * 默认 1（单次执行即 1 轮）；BatchReActLoop 按轮次 withRound(round) 覆盖（1,2,3...）。
     */
    private int round = 1;

    /**
     * 创建 SkillContext
     */
    public SkillContext(Player player, String action, Map<String, String> entities) {
        this.player = player;
        this.action = action;
        this.entities = entities != null ? entities : new HashMap<>();
    }

    /**
     * 设置审计上下文（链式调用）
     *
     * @param triggerMessage  用户原始消息
     * @param executionSource 触发来源
     * @return this
     */
    public SkillContext withAudit(String triggerMessage, String executionSource) {
        this.triggerMessage = triggerMessage;
        this.executionSource = executionSource;
        return this;
    }

    /**
     * 设置框架确认位（链式，框架内部使用）。
     */
    public SkillContext withConfirmed(boolean confirmed) {
        this.confirmed = confirmed;
        return this;
    }

    /**
     * 设置循环轮数（链式，框架内部使用；1 起算，最小 1）。
     */
    public SkillContext withRound(int round) {
        this.round = round;
        return this;
    }

    /**
     * 获取循环轮数（1 起算；供 synthesizeResults 为裁决输入标注步骤执行轮次）。
     */
    public int getRound() {
        return round;
    }

    /**
     * 设置会话归属（链式，框架内部使用；TaskExecutor 构造时注入）。
     */
    public SkillContext withSessionId(long sessionId) {
        this.sessionId = sessionId;
        return this;
    }

    /**
     * 获取指定的实体参数
     *
     * @param key 参数键
     * @return 参数值，如果不存在则返回 null
     */
    public String getEntity(String key) {
        return entities.get(key);
    }
}
