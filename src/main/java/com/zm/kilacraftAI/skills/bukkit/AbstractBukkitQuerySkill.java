package com.zm.kilacraftAI.skills.bukkit;

import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.config.SkillConfigManager;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.skills.framework.ProbeSource;
import com.zm.kilacraftAI.skills.framework.Skill;
import com.zm.kilacraftAI.skills.framework.SkillConfig;
import com.zm.kilacraftAI.skills.framework.SkillContext;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Bukkit 只读查询类 Skill 的共享基类
 *
 * <p>5 个 {@code Bukkit*Skill} 子技能（player.inventory/status/info、world、server）的共同骨架，
 * 承载 skill-creator-kilacraft 标准结构：常量区、构造器自注册配置、getConfig 实时读、标准 getter、
 * execute 固定执行序（玩家空检 → 权限复查 → action 派发）。</p>
 *
 * <p><b>线程模型</b>：{@link #execute} 把整个 {@link #executeActions} 交给
 * {@code FoliaCompat.callSyncOnEntity} 在主线程（Folia 下为玩家所在区域线程）上执行，
 * 调用方仍是 IO 线程、结果照常以 {@code CompletableFuture} 返回。原因：技能读的实体状态里，
 * 姿势、潜行、疾跑、游泳、睡眠、氧气等存在 NMS 的 {@code SynchedEntityData} 中——底层是普通数组，
 * 主线程每 tick 写、异步线程读没有可见性保证，会读到陈旧值（真机上出现过玩家在飞行却返回「站立」）。
 * 一次查询在主线程上只花几十微秒，成本几乎全在等主线程下一个 tick（≤50ms），相对于秒级的 LLM 请求可忽略。
 * handler 内部已有的 {@code callSync} 在主线程上会直接执行，不会死锁，无需改动。<br>
 * handler 只应读取实体状态与组装结果，不要在主线程上做 IO、网络或耗时计算。</p>
 *
 * <p>子类职责：定义 {@code SKILL_NAME}/{@code LOG_PREFIX} 常量、实现 {@link #getName()}/
 * {@link #getRequiredPermission()}/{@link #getLogPrefix()}/{@link #executeActions}，
 * 并实现 {@link ProbeSource#getProbeableActions()} 返回各自只读 action 集合。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-03
 */
public abstract class AbstractBukkitQuerySkill implements Skill, ProbeSource {

    private final SkillConfigManager configManager;

    protected AbstractBukkitQuerySkill() {
        this.configManager = SkillConfigManager.getInstance();
        if (configManager != null && configManager.getSkillConfig(this) == null) {
            configManager.saveDefaultSkillConfig(this);
            configManager.loadSingleSkillConfig(this);
        }
    }

    /**
     * 实时读取当前 Skill 的配置快照（支持热重载）。
     */
    protected SkillConfig getConfig() {
        if (configManager == null) {
            return null;
        }
        return configManager.getSkillConfig(this);
    }

    @Override
    public String getDescription() {
        SkillConfig config = getConfig();
        if (config != null && !config.getDescription().isEmpty()) {
            return config.getDescription();
        }
        return null;
    }

    @Override
    public Map<String, String> getActions() {
        SkillConfig config = getConfig();
        if (config != null && config.getActionDescriptions() != null && !config.getActionDescriptions().isEmpty()) {
            return new LinkedHashMap<>(config.getActionDescriptions());
        }
        return Collections.emptyMap();
    }

    @Override
    public List<String> getHints() {
        SkillConfig config = getConfig();
        if (config != null && config.getHints() != null && !config.getHints().isEmpty()) {
            return new ArrayList<>(config.getHints());
        }
        return Collections.emptyList();
    }

    @Override
    public CompletableFuture<SkillResult> execute(SkillContext context) {
        String action = context.getAction();
        Player player = context.getPlayer();

        if (player == null) {
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("此功能仅限玩家使用")));
        }

        String permission = getRequiredPermission();
        if (!player.hasPermission(permission)) {
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("你没有权限使用此功能: {}", permission)));
        }

        try {
            // 离线判定放在同步调用之前：Folia 的 EntityScheduler 对已卸载的实体只执行 retired 回调而不跑任务，
            // 传 null 时要等到超时才返回
            if (!player.isOnline()) {
                return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("玩家已离线")));
            }
            // 整个 executeActions 回主线程执行：其中的实体状态读取才有可见性保证（见类注释的线程模型）。
            // 同步调用超时会抛 RuntimeException，由下面的 catch 转成技能失败
            SkillResult result = FoliaCompat.callSyncOnEntity(player, () -> executeActions(action, player, context.getEntities()), 5);
            return CompletableFuture.completedFuture(result);
        } catch (Exception e) {
            PluginLoggerUtil.error(getLogPrefix(), I18nService.tr("执行失败: {}", e.getMessage()), e);
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("执行失败: {}", e.getMessage())));
        }
    }

    /**
     * 子类实现：按 action 派发到具体 handler。
     */
    protected abstract SkillResult executeActions(String action, Player player, Map<String, String> entities);

    /**
     * 子类提供的日志模块名（如「Bukkit状态查询」），用于 {@link PluginLoggerUtil}。
     */
    protected abstract String getLogPrefix();
}
