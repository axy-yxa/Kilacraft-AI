// 编译桩：由 StubGen 依据 Mythic-Dist-5.12.0.jar 生成，只含签名、不含实现，不进发布包。请勿手工修改；重新生成方式见模块说明。
package io.lumine.mythic.api.adapters;

/**
 * io.lumine.mythic.api.adapters.AbstractEntity 的编译桩。
 *
 * @author Zm_Mmm
 * @since 2026-12-15
 */
public interface AbstractEntity {
    io.lumine.mythic.api.adapters.AbstractLocation getLocation();
    org.bukkit.entity.Entity getBukkitEntity();
    boolean isLiving();
    boolean isMob();
    boolean isCreature();
    boolean isPlayer();
    boolean isAnimal();
    boolean isWaterMob();
    boolean isFlyingMob();
    java.util.UUID getUniqueId();
    default int getEntityId() { throw new UnsupportedOperationException("compile-time stub"); }
    boolean hasLineOfSight(io.lumine.mythic.api.adapters.AbstractEntity p0);
    void teleport(io.lumine.mythic.api.adapters.AbstractLocation p0);
    void teleport(io.lumine.mythic.api.adapters.AbstractLocation p0, io.lumine.mythic.api.adapters.AbstractTeleportData p1);
    void setRotation(float p0, float p1);
    void lookAt(io.lumine.mythic.api.adapters.AbstractLocation p0);
    void lookAt(io.lumine.mythic.api.adapters.AbstractEntity p0);
    void setRemoveWhenFarAway(boolean p0);
    void setPersistent(boolean p0);
    void setSaveToDisk(boolean p0);
    double getHealth();
    void setBlockInteractionRange(double p0);
    void setEntityInteractionRange(double p0);
    void setBlockBreakSpeed(double p0);
    boolean isDead();
    boolean isValid();
    boolean remove();
    double getMaxHealth();
    void setMaxHealth(double p0);
    void setHealth(double p0);
    void setHealthAndMax(double p0);
    double getDamage();
    double getDamageBase();
    void setDamage(double p0);
    double getArmor();
    double getArmorBase();
    void setArmor(double p0);
    double getArmorToughness();
    double getArmorToughnessBase();
    void setArmorToughness(double p0);
    double getModelScaleBase();
    double getModelScale();
    void setModelScale(double p0);
    void setStepHeight(double p0);
    void setBurningTime(double p0);
    void setExplosionKnockbackResistance(double p0);
    void setFallDamageMultiplier(double p0);
    void setGravityAttribute(double p0);
    void setJumpStrength(double p0);
    void setKnockbackResistance(double p0);
    void setMovementEfficiency(double p0);
    void setOxygenBonus(double p0);
    void setSafeFallDistance(double p0);
    void setSneakingSpeed(double p0);
    void setWaterMovementEfficiency(double p0);
    void setFireTicks(int p0);
    java.lang.Object getCustomName();
    void setPassenger(org.bukkit.entity.Entity p0);
    io.lumine.mythic.api.adapters.AbstractLocation getEyeLocation();
    double getEyeHeight();
    io.lumine.mythic.api.adapters.AbstractWorld getWorld();
    double getHeight();
    double getPassengerRidingOffset();
    float getPassengerRidingOffset(io.lumine.mythic.api.adapters.AbstractEntity p0);
    double getNameplateHeight();
    double getNameplateMountOffset();
    io.lumine.mythic.api.adapters.AbstractEntity getTarget();
    void setTarget(io.lumine.mythic.api.adapters.AbstractEntity p0);
    io.lumine.mythic.api.adapters.AbstractEntity getVehicle();
    boolean leaveVehicle();
    void eject();
    java.lang.String getName();
    java.util.Optional<java.lang.String> getFaction();
    boolean damage(float p0);
    boolean damage(float p0, io.lumine.mythic.api.adapters.AbstractEntity p1);
    void setPassenger(io.lumine.mythic.api.adapters.AbstractEntity p0);
    io.lumine.mythic.api.adapters.AbstractPlayer asPlayer();
    void setNoDamageTicks(int p0);
    int getNoDamageTicks();
    boolean isMonster();
    boolean isCitizensNPC();
    boolean isGliding();
    void addPotionEffect(io.lumine.mythic.api.adapters.AbstractPotionEffect p0);
    void removePotionEffect(java.lang.String p0);
    void removePotionEffectType(io.lumine.mythic.api.adapters.AbstractPotionEffect p0);
    boolean hasPotionEffect(java.lang.String p0);
    boolean hasPotionEffect(java.lang.String p0, io.lumine.mythic.bukkit.utils.numbers.RangedDouble p1, io.lumine.mythic.bukkit.utils.numbers.RangedDouble p2);
    boolean hasPotionEffect();
    boolean hasScoreboardTag(java.lang.String p0);
    void addScoreboardTag(java.lang.String p0);
    void removeScoreboardTag(java.lang.String p0);
    io.lumine.mythic.api.adapters.AbstractEntity getPassenger();
    void addPassenger(io.lumine.mythic.api.adapters.AbstractEntity p0);
    java.util.Collection<io.lumine.mythic.api.adapters.AbstractEntity> getPassengers();
    void removePassenger(org.bukkit.entity.Entity p0);
    boolean hasGravity();
    void setGravity(boolean p0);
    java.util.Optional<io.lumine.mythic.api.adapters.AbstractItemStack> getItemHead();
    void equipItemHead(io.lumine.mythic.api.adapters.AbstractItemStack p0);
    java.util.Optional<io.lumine.mythic.api.adapters.AbstractItemStack> getItemChest();
    void equipItemChest(io.lumine.mythic.api.adapters.AbstractItemStack p0);
    java.util.Optional<io.lumine.mythic.api.adapters.AbstractItemStack> getItemLegs();
    void equipItemLegs(io.lumine.mythic.api.adapters.AbstractItemStack p0);
    java.util.Optional<io.lumine.mythic.api.adapters.AbstractItemStack> getItemFeet();
    void equipItemFeet(io.lumine.mythic.api.adapters.AbstractItemStack p0);
    java.util.Optional<io.lumine.mythic.api.adapters.AbstractItemStack> getItemMainHand();
    void equipItemMainHand(io.lumine.mythic.api.adapters.AbstractItemStack p0);
    java.util.Optional<io.lumine.mythic.api.adapters.AbstractItemStack> getItemOffhand();
    void equipItemOffHand(io.lumine.mythic.api.adapters.AbstractItemStack p0);
    void setMovementSpeed(double p0);
    void setFlyingSpeed(double p0);
    void setFollowRange(double p0);
    void setAttackSpeed(double p0);
    void setStatAttributeModifier(java.lang.String p0, java.lang.String p1, double p2);
    void removeStatAttributeModifier(java.lang.String p0, java.lang.String p1);
    void clearAllStatAttributeModifiers();
    int getLuck();
    void setMetadata(java.lang.String p0, java.lang.Object p1);
    boolean hasMetadata(java.lang.String p0);
    void removeMetadata(java.lang.String p0);
    java.util.Optional<java.lang.Object> getMetadata(java.lang.String p0);
    boolean isLoaded();
    boolean hasAI();
    void setAI(boolean p0);
    boolean isAware();
    void setAware(boolean p0);
    void setVelocity(io.lumine.mythic.api.adapters.AbstractVector p0);
    int getEnchantmentLevel(java.lang.String p0);
    int getEnchantmentLevelHeld(java.lang.String p0);
    boolean isOnGround();
    io.lumine.mythic.api.adapters.AbstractVector getVelocity();
    boolean isDamageable();
    void setFreezingTicks(int p0);
    boolean isFreezing();
    int getFreezingTicks();
    int getMaxFreezingTicks();
    org.bukkit.persistence.PersistentDataContainer getDataContainer();
    void setSavesToDisk(boolean p0);
    boolean hasLineOfSight(io.lumine.mythic.api.adapters.AbstractLocation p0);
    void setCustomName(java.lang.String p0);
    void setAlwaysShowName(boolean p0);
    io.lumine.mythic.api.adapters.AbstractVector getMotion();
    double getAbsorption();
    default double distanceSquared(io.lumine.mythic.api.adapters.AbstractEntity p0, io.lumine.mythic.api.adapters.AbstractEntity.DistanceMode p1) { throw new UnsupportedOperationException("compile-time stub"); }

    /**
     * io.lumine.mythic.api.adapters.AbstractEntity.DistanceMode 的编译桩。
     *
     * @author Zm_Mmm
     * @since 2026-12-15
     */
    public enum DistanceMode {
        POS,
        SELF_BOX,
        OTHER_BOX,
        BOX;
    }
}
