// 编译桩：由 StubGen 依据 Mythic-Dist-5.12.0.jar 生成，只含签名、不含实现，不进发布包。请勿手工修改；重新生成方式见模块说明。
package io.lumine.mythic.core.skills.placeholders;

/**
 * io.lumine.mythic.core.skills.placeholders.PlaceholderExecutor 的编译桩。
 *
 * @author Zm_Mmm
 * @since 2026-12-15
 */
public class PlaceholderExecutor extends io.lumine.mythic.bukkit.utils.plugin.ReloadableModule<io.lumine.mythic.bukkit.MythicBukkit> implements io.lumine.mythic.api.skills.placeholders.PlaceholderManager {
    public PlaceholderExecutor(io.lumine.mythic.bukkit.MythicBukkit p0) {
        throw new UnsupportedOperationException("compile-time stub");
    }
    public void unload() { throw new UnsupportedOperationException("compile-time stub"); }
    public void load(io.lumine.mythic.bukkit.MythicBukkit p0) { throw new UnsupportedOperationException("compile-time stub"); }
    public void register(java.lang.Class<?> p0) { throw new UnsupportedOperationException("compile-time stub"); }
    public void register(java.lang.Class<?> p0, io.lumine.mythic.core.utils.annotations.MythicPlaceholder p1) { throw new UnsupportedOperationException("compile-time stub"); }
    public void register(java.lang.String[] p0, io.lumine.mythic.core.skills.placeholders.Placeholder p1) { throw new UnsupportedOperationException("compile-time stub"); }
    public void register(java.lang.String p0, io.lumine.mythic.core.skills.placeholders.Placeholder p1) { throw new UnsupportedOperationException("compile-time stub"); }
    public void register(java.lang.String[] p0, java.lang.Class<io.lumine.mythic.core.skills.placeholders.Placeholder> p1) { throw new UnsupportedOperationException("compile-time stub"); }
    public void register(java.lang.String p0, java.lang.Class<io.lumine.mythic.core.skills.placeholders.Placeholder> p1) { throw new UnsupportedOperationException("compile-time stub"); }
    public void register(java.lang.String p0, java.lang.Class<io.lumine.mythic.core.skills.placeholders.Placeholder> p1, io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder.GenericPlaceholderArguments p2, java.lang.reflect.Constructor<io.lumine.mythic.core.skills.placeholders.types.GenericPlaceholder<?>> p3) { throw new UnsupportedOperationException("compile-time stub"); }
    public io.lumine.mythic.core.skills.placeholders.PlaceholderExecutor.PlaceholderEntry getPlaceholder(java.lang.String p0) { throw new UnsupportedOperationException("compile-time stub"); }
    public void registerParser(io.lumine.mythic.core.skills.placeholders.PlaceholderParser p0) { throw new UnsupportedOperationException("compile-time stub"); }
    public void unregisterParser(io.lumine.mythic.core.skills.placeholders.PlaceholderParser p0) { throw new UnsupportedOperationException("compile-time stub"); }
    public void recheckForPlaceholders() { throw new UnsupportedOperationException("compile-time stub"); }
    public static java.util.List<java.lang.String> parsePlaceholders(java.lang.String p0) { throw new UnsupportedOperationException("compile-time stub"); }
    public static java.lang.String getFirstBraces(java.lang.String p0) { throw new UnsupportedOperationException("compile-time stub"); }
    public io.lumine.mythic.core.skills.placeholders.StaticPlaceholderRegistry getStaticPlaceholderRegistry() { throw new UnsupportedOperationException("compile-time stub"); }
    public java.util.List<io.lumine.mythic.core.skills.placeholders.PlaceholderParser> getParsers() { throw new UnsupportedOperationException("compile-time stub"); }
    public boolean isAcceptingRegisteredParsers() { throw new UnsupportedOperationException("compile-time stub"); }
    public void setAcceptingRegisteredParsers(boolean p0) { throw new UnsupportedOperationException("compile-time stub"); }

    /**
     * io.lumine.mythic.core.skills.placeholders.PlaceholderExecutor.PlaceholderEntry 的编译桩。
     *
     * @author Zm_Mmm
     * @since 2026-12-15
     */
    public static final class PlaceholderEntry {
        public PlaceholderEntry(io.lumine.mythic.core.skills.placeholders.Placeholder p0, java.lang.String p1) {
            throw new UnsupportedOperationException("compile-time stub");
        }
        public final java.lang.String toString() { throw new UnsupportedOperationException("compile-time stub"); }
        public final int hashCode() { throw new UnsupportedOperationException("compile-time stub"); }
        public final boolean equals(java.lang.Object p0) { throw new UnsupportedOperationException("compile-time stub"); }
        public io.lumine.mythic.core.skills.placeholders.Placeholder placeholder() { throw new UnsupportedOperationException("compile-time stub"); }
        public java.lang.String arg() { throw new UnsupportedOperationException("compile-time stub"); }
    }
}
