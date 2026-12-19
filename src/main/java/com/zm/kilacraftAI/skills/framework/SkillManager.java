package com.zm.kilacraftAI.skills.framework;

import com.google.gson.Gson;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.db.dao.SkillLogDao;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.metrics.MetricsCollector;
import com.zm.kilacraftAI.metrics.SkillInfo;
import com.zm.kilacraftAI.service.fileops.FileOpsAuditSanitizer;
import com.zm.kilacraftAI.service.fileops.SensitiveItemProtector;
import com.zm.kilacraftAI.skills.framework.lifecycle.LifecycleHookRegistry;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.SkillLogEvent;
import com.zm.kilacraftAI.skills.framework.resume.PendingResumeManager;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 技能管理器
 *
 * <p>负责注册和管理所有技能（基于 LLM 意图识别）</p>
 *
 * @author Zm_Mmm
 * @since 2026-03-30
 */
public class SkillManager {

    private static final Gson GSON = new Gson();

    private final Map<String, Skill> skills;
    private final Map<String, String> skillSourcePlugins;
    private final KilacraftAI plugin;

    public SkillManager() {
        this.skills = new ConcurrentHashMap<>();
        this.skillSourcePlugins = new ConcurrentHashMap<>();
        this.plugin = KilacraftAI.getInstance();
    }

    /**
     * 注册技能
     *
     * @param skill 技能实例
     */
    public void registerSkill(Skill skill) {
        if (skill == null) {
            throw new IllegalArgumentException(I18nService.tr("技能不能为空"));
        }

        String name = skill.getName();
        if (skills.containsKey(name)) {
            throw new IllegalArgumentException(I18nService.tr("技能已注册：{}", name));
        }

        skills.put(name, skill);
    }

    /**
     * 注册技能（带来源插件信息）
     *
     * @param skill        技能实例
     * @param sourcePlugin 来源插件名
     */
    public void registerSkill(Skill skill, String sourcePlugin) {
        registerSkill(skill);
        skillSourcePlugins.put(skill.getName(), sourcePlugin);
    }

    /**
     * 注销技能
     *
     * @param skillName 技能名称
     */
    public void unregisterSkill(String skillName) {
        skills.remove(skillName);
        skillSourcePlugins.remove(skillName);
    }

    /**
     * 获取已注册的技能
     *
     * @param skillName 技能名称
     * @return 技能实例，不存在则返回 null
     */
    public Skill getSkill(String skillName) {
        return skills.get(skillName);
    }

    /**
     * 获取所有已注册的技能
     *
     * @return 技能列表
     */
    public List<Skill> getAllSkills() {
        return new ArrayList<>(skills.values());
    }

    /**
     * 获取调用者有权使用的技能集合（权限预检过滤的唯一真源）。
     * 过滤规则与意图识别提示词预检一致：技能未声明权限节点时不予过滤；
     * 否则按 Player.hasPermission 实时校验，无权限的技能不返回。
     * 意图识别、/kila skills 列举、/kila run 校验均应调用本方法，保证三处同源。
     * 调用者通常为在线玩家；保留 caller 的 null 防御仅作容错。
     */
    public List<Skill> getAvailableSkills(Player caller) {
        List<Skill> result = new ArrayList<>();
        for (Skill skill : skills.values()) {
            String perm = skill.getRequiredPermission();
            if (perm != null && caller != null && !caller.hasPermission(perm)) {
                continue;
            }
            // web_search 受玩家级开关控制（Mod UI）：Mod 玩家未开启不进候选；非 Mod 玩家与
            // caller==null 不过滤（无 UI 开关可操作，默认 false 会让他们永远用不了）。
            if (caller != null && "web_search".equals(skill.getName()) && plugin.getModConnectionManager() != null && plugin.getModConnectionManager().isModReady(caller.getUniqueId()) && plugin.getPlayerOptionManager() != null && !plugin.getPlayerOptionManager().isWebSearchEnabled(caller.getUniqueId())) {
                continue;
            }
            result.add(skill);
        }
        return result;
    }

    /**
     * 获取所有 Skill 的元信息列表（用于 bStats 上报）
     *
     * @return SkillInfo 列表
     */
    public List<SkillInfo> getAllSkillInfoList() {
        List<SkillInfo> result = new ArrayList<>();
        for (Skill skill : skills.values()) {
            String skillName = skill.getName();
            String sourcePlugin = skillSourcePlugins.getOrDefault(skillName, "KilacraftAI");
            String type = isThirdPartySkill(skill) ? "third_party" : "built_in";
            result.add(new SkillInfo(skillName, type, sourcePlugin));
        }
        return result;
    }

    /**
     * 判断是否为第三方 Skill
     *
     * @param skill Skill 实例
     * @return true 表示第三方，false 表示内置
     */
    public static boolean isThirdPartySkill(Skill skill) {
        if (skill == null) return true;
        Package pkg = skill.getClass().getPackage();
        if (pkg == null) return true;
        String packageName = pkg.getName();
        // 内置 Skill 都在 com.zm.kilacraftAI 包下
        return !packageName.startsWith("com.zm.kilacraftAI");
    }

    /**
     * 根据意图执行技能（带错误隔离和安全消毒）
     *
     * <p>第三方 Skill 的异常会被 try-catch 捕获，不会影响 KilacraftAI 核心流程。</p>
     * <p>捕获范围含 {@link LinkageError}：服务器上的第三方插件与编译目标版本不一致时，
     * 技能会在同步路径上抛出 {@code NoSuchMethodError} 之类，同样按技能失败处理。</p>
     * <p>执行前会通过 {@link SkillSecurityFilter} 对entities进行安全消毒。</p>
     *
     * @param skillName 技能名称
     * @param context   执行上下文（含 action/entities/player/audit）
     * @return 执行结果
     */
    public CompletableFuture<SkillResult> executeSkill(String skillName, SkillContext context) {
        String action = context.getAction();
        if (skillName == null || skillName.isEmpty()) {
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("无法识别你的意图，请详细描述你的需求")));
        }

        Skill skill = skills.get(skillName);

        if (skill == null) {
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("抱歉，我没有找到名为 '{}' 的技能", skillName)));
        }

        try {
            if (!skill.isAvailable(context)) {
                return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("抱歉，该功能暂时不可用")));
            }
        } catch (Exception | LinkageError e) {
            PluginLoggerUtil.warn("技能管理", I18nService.tr("检查技能可用性时异常：{} - {}", skillName, e.getMessage()), e);
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("抱歉，该功能暂时不可用")));
        }

        // 安全消毒：扫描entities中所有Value，在线玩家名不是自己则替换
        Map<String, String> sanitizedEntities = SkillSecurityFilter.sanitize(skillName, action, context);
        if (sanitizedEntities == null) {
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("执行上下文异常")));
        }

        // 如果entities被消毒过，需要重建SkillContext
        SkillContext executionContext = context;
        if (sanitizedEntities != context.getEntities()) {
            executionContext = new SkillContext(context.getPlayer(), context.getAction(), sanitizedEntities);
            // 保留审计字段
            executionContext.withAudit(context.getTriggerMessage(), context.getExecutionSource());
            // 保留确认位（消毒重建不得丢失）
            executionContext.withConfirmed(context.isConfirmed());
            // 保留 ReAct 轮次标记（消毒重建不得丢失）
            executionContext.withRound(context.getRound());
            executionContext.withSessionId(context.getSessionId());
        }
        // executionContext 可能被重新赋值（非 effectively final），lambda 需 final 局部捕获
        final SkillContext execContext = executionContext;

        PluginLoggerUtil.debug("技能管理", "开始执行技能：{}, action={}", skillName, action);

        MetricsCollector.getInstance().recordSkillAction(skillName, action);
        MetricsCollector.getInstance().recordSkillSource(skill);

        String playerUuid = context.getPlayer() != null ? context.getPlayer().getUniqueId().toString() : null;
        String triggerMessage = context.getTriggerMessage();
        String executionSource = context.getExecutionSource() != null ? context.getExecutionSource() : ("file_ops".equals(skillName) ? "FILE_OP" : "agent");
        long startTime = System.currentTimeMillis();

        // 执行技能（带错误隔离，第三方 Skill 异常不影响核心流程）
        try {
            return skill.execute(execContext).thenApply(result -> {
                submitSkillLog(playerUuid, execContext.getSessionId(), skillName, action, sanitizedEntities, result, System.currentTimeMillis() - startTime, triggerMessage, executionSource, execContext.getRound());
                // needInfo 时捕获续体快照（此为单意图/多步骤 step 的统一咽喉）
                if (result.getStatus() == SkillStatus.NEED_INFO && execContext.getPlayer() != null) {
                    PendingResumeManager.getInstance().save(execContext.getPlayer().getUniqueId(), execContext.getSessionId(), skillName, action, sanitizedEntities, result.getMessage());
                }
                return result;
            }).exceptionally(ex -> {
                PluginLoggerUtil.error("技能管理", I18nService.tr("技能执行异常（可能为第三方技能）：{} - {}", skillName, ex.getMessage()), ex);
                submitSkillLog(playerUuid, execContext.getSessionId(), skillName, action, sanitizedEntities, SkillResult.failure(ex.getMessage()), System.currentTimeMillis() - startTime, triggerMessage, executionSource, execContext.getRound());
                return SkillResult.failure(I18nService.tr("技能执行出错，请联系管理员"));
            });
        } catch (Exception | LinkageError e) {
            PluginLoggerUtil.error("技能管理", I18nService.tr("技能执行失败：{} - {}", skillName, e.getMessage()), e);
            submitSkillLog(playerUuid, execContext.getSessionId(), skillName, action, sanitizedEntities, SkillResult.failure(e.getMessage()), System.currentTimeMillis() - startTime, triggerMessage, executionSource, execContext.getRound());
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("技能执行出错，请联系管理员")));
        }
    }

    /**
     * 提交技能执行审计日志（异步写入 DB）
     */
    private void submitSkillLog(String playerUuid, long sessionId, String skillName, String action, Map<String, String> entities, SkillResult result, long elapsedMs, String triggerMessage, String executionSource, int round) {
        if (plugin.getDatabaseManager() == null || playerUuid == null) return;

        try {
            boolean fileOperation = "file_ops".equals(skillName);
            var configManager = plugin.getConfigManager();
            SensitiveItemProtector protector = fileOperation ? new SensitiveItemProtector(configManager != null ? configManager.getServerOpsSensitiveKeys() : SensitiveItemProtector.DEFAULT_SENSITIVE_KEYS) : null;
            Map<String, String> auditEntities = fileOperation ? FileOpsAuditSanitizer.sanitizeEntities(entities) : entities;
            String entitiesJson = auditEntities != null ? GSON.toJson(auditEntities) : null;
            String auditMessage = fileOperation ? FileOpsAuditSanitizer.sanitizeText(result.getMessage(), protector) : result.getMessage();
            String auditTrigger = fileOperation ? FileOpsAuditSanitizer.sanitizeText(triggerMessage, protector) : triggerMessage;
            SkillResult auditResult = fileOperation ? SkillResult.auditProjection(result, auditMessage) : result;

            // 生命周期钩子：skill 审计写入。文件操作只发布脱敏投影。
            LifecycleHookRegistry.getInstance().fireSkillLog(new SkillLogEvent(UUID.fromString(playerUuid), sessionId, skillName, action, entitiesJson, auditResult, executionSource, round));

            FoliaCompat.getIOPool().submit(() -> {
                try (var conn = plugin.getDatabaseManager().getConnection()) {
                    var skillLogDao = new SkillLogDao(plugin.getDatabaseManager().getTablePrefix());
                    String serverId = plugin.getDatabaseManager().getConfig().getServerId();
                    skillLogDao.insert(conn, playerUuid, skillName, action, entitiesJson, auditResult.isSuccess(), auditResult.getMessage(), auditTrigger, elapsedMs, executionSource, round, serverId != null ? serverId : "");
                } catch (Exception e) {
                    PluginLoggerUtil.debug("技能管理", "写入审计日志失败: {}", e.getMessage());
                }
            });
        } catch (Exception e) {
            // 审计日志不应影响技能执行
            PluginLoggerUtil.debug("技能管理", "提交审计日志失败: {}", e.getMessage());
        }
    }

}
