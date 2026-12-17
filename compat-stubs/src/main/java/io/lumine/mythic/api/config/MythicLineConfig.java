// 编译桩：由 StubGen 依据 Mythic-Dist-5.12.0.jar 生成，只含签名、不含实现，不进发布包。请勿手工修改；重新生成方式见模块说明。
package io.lumine.mythic.api.config;

/**
 * io.lumine.mythic.api.config.MythicLineConfig 的编译桩。
 *
 * @author Zm_Mmm
 * @since 2026-12-15
 */
public interface MythicLineConfig {
    boolean getBoolean(java.lang.String p0);
    boolean getBoolean(java.lang.String p0, boolean p1);
    boolean getBoolean(java.lang.String[] p0, boolean p1);
    java.lang.Boolean getBooleanNullable(java.lang.String p0);
    java.lang.Boolean getBooleanNullable(java.lang.String[] p0);
    java.lang.String getString(java.lang.String p0);
    java.lang.String getString(java.lang.String p0, java.lang.String p1);
    java.lang.String getString(java.lang.String[] p0);
    java.lang.String getString(java.lang.String[] p0, java.lang.String p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderBoolean getPlaceholderBoolean(java.lang.String p0);
    io.lumine.mythic.api.skills.placeholders.PlaceholderBoolean getPlaceholderBoolean(java.lang.String[] p0);
    io.lumine.mythic.api.skills.placeholders.PlaceholderBoolean getPlaceholderBoolean(java.lang.String p0, java.lang.Boolean p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderBoolean getPlaceholderBoolean(java.lang.String[] p0, java.lang.Boolean p1);
    io.lumine.mythic.bukkit.utils.serialize.Chroma getColor(java.lang.String p0);
    io.lumine.mythic.bukkit.utils.serialize.Chroma getColor(java.lang.String p0, io.lumine.mythic.bukkit.utils.serialize.Chroma p1);
    io.lumine.mythic.bukkit.utils.serialize.Chroma getColor(java.lang.String[] p0);
    io.lumine.mythic.bukkit.utils.serialize.Chroma getColor(java.lang.String[] p0, io.lumine.mythic.bukkit.utils.serialize.Chroma p1);
    java.util.List<java.lang.String> parseStringList(java.lang.String p0);
    java.util.List<java.lang.String> getStringList(java.lang.String p0, java.lang.String p1);
    java.util.List<java.lang.String> getStringList(java.lang.String[] p0, java.lang.String p1);
    java.util.List<java.lang.String> getStringList(java.lang.String[] p0, java.lang.String p1, java.lang.String... p2);
    int getInteger(java.lang.String p0);
    int getInteger(java.lang.String p0, int p1);
    int getInteger(java.lang.String[] p0);
    int getInteger(java.lang.String[] p0, int p1);
    double getDouble(java.lang.String p0);
    double getDouble(java.lang.String p0, double p1);
    double getDouble(java.lang.String[] p0, double p1);
    float getFloat(java.lang.String p0);
    float getFloat(java.lang.String p0, float p1);
    float getFloat(java.lang.String[] p0, float p1);
    long getLong(java.lang.String[] p0, long p1);
    java.util.List<io.lumine.mythic.bukkit.utils.serialize.Locus> getLocationList(java.lang.String[] p0, java.util.List<io.lumine.mythic.bukkit.utils.serialize.Locus> p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderString getPlaceholderString(java.lang.String p0, java.lang.String p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderString getPlaceholderString(java.lang.String[] p0, java.lang.String p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderInt getPlaceholderInteger(java.lang.String p0, io.lumine.mythic.api.skills.placeholders.PlaceholderInt p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderInt getPlaceholderInteger(java.lang.String[] p0, io.lumine.mythic.api.skills.placeholders.PlaceholderInt p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderInt getPlaceholderInteger(java.lang.String p0, java.lang.String p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderInt getPlaceholderInteger(java.lang.String[] p0, java.lang.String p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderInt getPlaceholderInteger(java.lang.String p0, int p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderInt getPlaceholderInteger(java.lang.String[] p0, int p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderLong getPlaceholderLong(java.lang.String p0, io.lumine.mythic.api.skills.placeholders.PlaceholderLong p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderLong getPlaceholderLong(java.lang.String[] p0, io.lumine.mythic.api.skills.placeholders.PlaceholderLong p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderLong getPlaceholderLong(java.lang.String p0, java.lang.String p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderLong getPlaceholderLong(java.lang.String[] p0, java.lang.String p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderLong getPlaceholderLong(java.lang.String p0, long p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderLong getPlaceholderLong(java.lang.String[] p0, long p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderDouble getPlaceholderDouble(java.lang.String p0, java.lang.String p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderDouble getPlaceholderDouble(java.lang.String[] p0, java.lang.String p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderDouble getPlaceholderDouble(java.lang.String p0, double p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderDouble getPlaceholderDouble(java.lang.String[] p0, double p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderDouble getPlaceholderDouble(java.lang.String p0, io.lumine.mythic.api.skills.placeholders.PlaceholderDouble p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderDouble getPlaceholderDouble(java.lang.String[] p0, io.lumine.mythic.api.skills.placeholders.PlaceholderDouble p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderFloat getPlaceholderFloat(java.lang.String p0, java.lang.String p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderFloat getPlaceholderFloat(java.lang.String[] p0, java.lang.String p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderFloat getPlaceholderFloat(java.lang.String p0, float p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderFloat getPlaceholderFloat(java.lang.String[] p0, float p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderColor getPlaceholderColor(java.lang.String p0, java.lang.String p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderColor getPlaceholderColor(java.lang.String[] p0, java.lang.String p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderVector getPlaceholderVector(java.lang.String p0, java.lang.String p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderVector getPlaceholderVector(java.lang.String[] p0, java.lang.String p1);
    io.lumine.mythic.api.skills.placeholders.PlaceholderVector getPlaceholderVector(java.lang.String[] p0, java.lang.String p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderAngle getPlaceholderAngle(java.lang.String[] p0, io.lumine.mythic.bukkit.utils.numbers.AngleUnit p1, java.lang.String p2);
    io.lumine.mythic.api.skills.placeholders.PlaceholderAngle getPlaceholderAngle(java.lang.String[] p0, io.lumine.mythic.bukkit.utils.numbers.AngleUnit p1, java.lang.String p2, java.lang.String... p3);
    io.lumine.mythic.core.skills.SkillAudience getAudience(java.lang.String p0, java.lang.String p1);
    io.lumine.mythic.core.skills.SkillAudience getAudience(java.lang.String[] p0, java.lang.String p1, java.lang.String... p2);
    io.lumine.mythic.api.skills.placeholders.PolymorphicPlaceholder getPolymorphicPlaceholder(java.lang.String p0);
    io.lumine.mythic.api.skills.placeholders.PolymorphicPlaceholder getPolymorphicPlaceholder(java.lang.String p0, java.lang.String p1);
    io.lumine.mythic.api.skills.placeholders.PolymorphicPlaceholder getPolymorphicPlaceholder(java.lang.String[] p0);
    io.lumine.mythic.api.skills.placeholders.PolymorphicPlaceholder getPolymorphicPlaceholder(java.lang.String[] p0, java.lang.String p1);
    io.lumine.mythic.core.skills.variables.VariableScopedName getVariableScopedName(java.lang.String p0);
    io.lumine.mythic.core.skills.variables.VariableScopedName getVariableScopedName(java.lang.String p0, java.lang.String p1);
    io.lumine.mythic.core.skills.variables.VariableScopedName getVariableScopedName(java.lang.String[] p0);
    io.lumine.mythic.core.skills.variables.VariableScopedName getVariableScopedName(java.lang.String[] p0, java.lang.String p1);
    <T extends java.lang.Enum<T>>T getEnum(java.lang.String[] p0, java.lang.Class<T> p1, T p2);
    <T extends java.lang.Enum<T>>T getEnum(java.lang.String[] p0, java.lang.Class<T> p1, T p2, java.lang.String p3);
    java.lang.String getKey();
    java.lang.String getLine();
    java.lang.String getFileName();
    java.util.Set<java.util.Map.Entry<java.lang.String, java.lang.String>> entrySet();
}
