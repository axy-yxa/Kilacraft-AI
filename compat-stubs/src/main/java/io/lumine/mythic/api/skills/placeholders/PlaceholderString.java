// 编译桩：由 StubGen 依据 Mythic-Dist-5.12.0.jar 生成，只含签名、不含实现，不进发布包。请勿手工修改；重新生成方式见模块说明。
package io.lumine.mythic.api.skills.placeholders;

/**
 * io.lumine.mythic.api.skills.placeholders.PlaceholderString 的编译桩。
 *
 * @author Zm_Mmm
 * @since 2026-12-15
 */
public interface PlaceholderString extends io.lumine.mythic.api.skills.placeholders.IPlaceholder {
    static io.lumine.mythic.api.skills.placeholders.PlaceholderString of(java.lang.String p0) { throw new UnsupportedOperationException("compile-time stub"); }
    java.lang.String get();
    java.lang.String get(io.lumine.mythic.core.skills.placeholders.PlaceholderContext p0);
    java.lang.String get(io.lumine.mythic.api.adapters.AbstractEntity p0);
    java.lang.String get(io.lumine.mythic.core.skills.placeholders.PlaceholderMeta p0, io.lumine.mythic.api.adapters.AbstractEntity p1);
    java.lang.String get(io.lumine.mythic.core.skills.placeholders.PlaceholderMeta p0, io.lumine.mythic.api.adapters.AbstractLocation p1);
    java.lang.String get(io.lumine.mythic.api.skills.SkillCaster p0);
    java.lang.String get(io.lumine.mythic.core.skills.placeholders.PlaceholderMeta p0, io.lumine.mythic.api.adapters.AbstractItemStack p1);
    java.lang.String get(io.lumine.mythic.core.skills.placeholders.PlaceholderMeta p0);
    boolean isStaticallyEqualTo(java.lang.String p0);
}
