// 编译桩：由 StubGen 依据 Mythic-Dist-5.12.0.jar 生成，只含签名、不含实现，不进发布包。请勿手工修改；重新生成方式见模块说明。
package io.lumine.mythic.api.adapters;

/**
 * io.lumine.mythic.api.adapters.AbstractPlayer 的编译桩。
 *
 * @author Zm_Mmm
 * @since 2026-12-15
 */
public interface AbstractPlayer extends io.lumine.mythic.api.adapters.AbstractEntity {
    boolean hasPermission(java.lang.String p0);
    boolean isInCreativeMode();
    boolean isInSpectatorMode();
    void sendMessage(java.lang.String p0);
    float getExperience();
    void setExperience(float p0);
    void hidePlayer(io.lumine.mythic.api.adapters.AbstractPlayer p0);
    void hideEntity(io.lumine.mythic.api.adapters.AbstractEntity p0);
    boolean canSee(io.lumine.mythic.api.adapters.AbstractPlayer p0);
    boolean canSee(io.lumine.mythic.api.adapters.AbstractEntity p0);
    boolean isOnline();
    int getLevel();
    void setLevel(int p0);
    void setHealthScale(double p0);
    void setHealthScaled(boolean p0);
    void setPersonalTime(long p0, boolean p1);
    void resetPersonalTime();
    void setPersonalWeather(java.lang.String p0);
    void resetPersonalWeather();
    void setAllowFlight(boolean p0);
    boolean getAllowFlight();
    void showPlayer(io.lumine.mythic.api.adapters.AbstractPlayer p0);
    void showEntity(io.lumine.mythic.api.adapters.AbstractEntity p0);
    void setFlying(boolean p0);
    void setFlyingSpeed(float p0);
    void setWalkSpeed(float p0);
    int getFoodLevel();
    void setFoodLevel(int p0);
    float getFoodSaturation();
    void setFoodSaturation(float p0);
    void setGameMode(io.lumine.mythic.api.adapters.AbstractGameMode p0);
    io.lumine.mythic.api.adapters.AbstractGameMode getGameMode();
    void sendActionBarMessage(java.lang.String p0);
    int getRemainingAir();
    void setRemainingAir(int p0);
    int getMaximumAir();
    void setMaximumAir(int p0);
    void sendTitle(java.lang.String p0, java.lang.String p1, int p2, int p3, int p4);
    void updateInventory();
    int getFortuneLevel();
    float getItemGroupCooldownPercent(java.lang.String p0);
    boolean isItemGroupOnCooldown(java.lang.String p0);
    void setItemGroupCooldown(java.lang.String p0, int p1);
    void removeItemGroupCooldown(java.lang.String p0);
}
