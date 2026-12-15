// 编译桩：由 StubGen 依据 Mythic-Dist-5.12.0.jar 生成，只含签名、不含实现，不进发布包。请勿手工修改；重新生成方式见模块说明。
package io.lumine.mythic.api.skills.placeholders;

/**
 * io.lumine.mythic.api.skills.placeholders.PlaceholderManager 的编译桩。
 *
 * @author Zm_Mmm
 * @since 2026-12-15
 */
public interface PlaceholderManager {
    void register(java.lang.String[] p0, io.lumine.mythic.core.skills.placeholders.Placeholder p1);
    void register(java.lang.String p0, io.lumine.mythic.core.skills.placeholders.Placeholder p1);
    void register(java.lang.Class<?> p0);
    void register(java.lang.Class<?> p0, io.lumine.mythic.core.utils.annotations.MythicPlaceholder p1);
    io.lumine.mythic.core.skills.placeholders.PlaceholderExecutor.PlaceholderEntry getPlaceholder(java.lang.String p0);
    void registerParser(io.lumine.mythic.core.skills.placeholders.PlaceholderParser p0);
    void recheckForPlaceholders();
}
