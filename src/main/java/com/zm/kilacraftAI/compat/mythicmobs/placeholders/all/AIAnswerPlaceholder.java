package com.zm.kilacraftAI.compat.mythicmobs.placeholders.all;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import io.lumine.mythic.api.adapters.AbstractEntity;
import io.lumine.mythic.api.skills.placeholders.PlaceholderString;
import io.lumine.mythic.core.skills.placeholders.PlaceholderContext;
import io.lumine.mythic.core.skills.placeholders.segments.types.ResolvedPlaceholderSegment;
import io.lumine.mythic.core.skills.placeholders.types.EntityScopedPlaceholder;
import io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholderTypes.StringPlaceholder;
import io.lumine.mythic.core.utils.annotations.MythicPlaceholder;
import org.bukkit.entity.Player;

import java.util.Objects;
import java.util.UUID;

/**
 * AI 回答占位符
 * 用法：<caster.ai.answer{type=人格ID或名称}>
 * 支持动态占位符：<caster.ai.answer{type=<skill.puppet>}>
 *
 * <p>推荐写 id：它是单个 token，不随语言和改名变化。type 与 /kila plugins 的人格参数走同一套解析规则，
 * 所以两边指向同一段对话历史。</p>
 *
 * @author Zm_Mmm
 * @since 2026-03-27
 */
@MythicPlaceholder(placeholder = "ai.answer", usedPlaceholderArguments = -1)
public class AIAnswerPlaceholder extends EntityScopedPlaceholder<String> implements StringPlaceholder {

    private final ResolvedPlaceholderSegment<PlaceholderString> typeSegment;

    public AIAnswerPlaceholder(EntityScopedPlaceholderArguments arguments) {
        super(arguments);
        // 获取 type 参数（保存为 ResolvedPlaceholderSegment，以便在 applyToScope 中解析动态占位符）
        this.typeSegment = this.<PlaceholderString>getResolver().mlcGetter(mythicLineConfig -> {
            String typeValue = mythicLineConfig.getString(new String[]{"type"}, null);
            return typeValue == null ? null : PlaceholderString.of(typeValue);
        }).segIndex(0).build().get();
        // 初始化动态参数支持
        initializeMetaKeywords();
    }

    @Override
    public String applyToScope(PlaceholderContext placeholderContext) {
        try {
            // 获取实体
            AbstractEntity entity = getEntity.get(placeholderContext);
            if (entity == null) {
                return I18nService.tr("[错误：无法获取实体]");
            }

            // 获取 UUID
            UUID casterId = null;
            org.bukkit.entity.Entity bukkitEntity = entity.getBukkitEntity();
            if (bukkitEntity instanceof Player) {
                casterId = bukkitEntity.getUniqueId();
            } else if (bukkitEntity != null) {
                casterId = bukkitEntity.getUniqueId();
            }

            if (casterId == null) {
                return I18nService.tr("[错误：无法获取 UUID]");
            }

            // 使用 placeholderContext 解析 typeSegment，支持动态占位符
            String type = null;
            if (typeSegment != null) {
                PlaceholderString resolvedPlaceholderString = typeSegment.value();
                if (resolvedPlaceholderString != null) {
                    // 使用 PlaceholderContext 解析占位符
                    type = resolvedPlaceholderString.get(placeholderContext);
                }
            }

            if (type == null || type.isEmpty()) {
                return I18nService.tr("[错误：必须指定 type 参数]");
            }

            // type 既可以是人格 id 也可以是显示名；对话历史按 id 保存，先解析再取
            String personalityId = KilacraftAI.getInstance().getPersonalitiesConfigManager().resolveId(type);
            PluginLoggerUtil.debug("AI占位符", "人格：{} (id={})", type, personalityId);

            // 从 ConversationManager 获取并清除 AI 回复（读取后自动删除）
            String response = personalityId == null ? null : KilacraftAI.getInstance().getConversationManager().pollLatestAIResponse(casterId, personalityId);

            // 如果没有数据，说明 AI 正在思考还未回复，返回等待标识
            return Objects.requireNonNullElse(response, "UNDEFINED");

        } catch (Exception e) {
            // 尝试获取插件实例记录错误
            try {
                PluginLoggerUtil.error("AI占位符", I18nService.tr("占位符解析失败: {}", e.getMessage()), e);
            } catch (Exception ignored) {
            }
            return I18nService.tr("[占位符解析错误]");
        }
    }
}
