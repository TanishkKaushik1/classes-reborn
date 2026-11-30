package com.tanishk.classesreborn.rpg;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;

public final class ClassStatManager {
    private static final String MOD_ID = "classesreborn";

    private static final ResourceLocation MAX_HEALTH_ID =
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "class_max_health");
    private static final ResourceLocation ARMOR_ID =
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "class_armor");
    private static final ResourceLocation ARMOR_TOUGHNESS_ID =
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "class_armor_toughness");
    private static final ResourceLocation MOVEMENT_SPEED_ID =
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "class_movement_speed");
    private static final ResourceLocation ATTACK_DAMAGE_ID =
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "class_attack_damage");
    private static final ResourceLocation KNOCKBACK_RESISTANCE_ID =
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "class_knockback_resistance");
    private static final ResourceLocation ATTACK_SPEED_ID =
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "class_attack_speed");

    private ClassStatManager() {
    }

    private static double applySoftCap(int points, int softCapPoints, double baseRate, double reducedRate) {
        int clampedPts = Math.max(0, points);
        int normalPts = Math.min(clampedPts, softCapPoints);
        int extraPts = Math.max(0, clampedPts - softCapPoints);
        return normalPts * baseRate + extraPts * reducedRate;
    }

    public static void applyStats(Player player, PlayerRpgData data) {
        if (player.level().isClientSide()) return;

        RpgClass rpgClass = data.getSelectedClass();
        if (rpgClass == null) {
            clearStats(player);
            return;
        }

        int vitPts = Math.max(0, data.getStatPointsAllocated(PlayerRpgData.StatType.VITALITY));
        int guardPts = Math.max(0, data.getStatPointsAllocated(PlayerRpgData.StatType.GUARD));
        int mightPts = Math.max(0, data.getStatPointsAllocated(PlayerRpgData.StatType.MIGHT));
        int agilityPts = Math.max(0, data.getStatPointsAllocated(PlayerRpgData.StatType.AGILITY));

        boolean isArcher = rpgClass == RpgClass.ARCHER;
        double vitPerPt = isArcher ? 0.5 : 1.0;
        double armorPerPt = isArcher ? 0.35 : 0.75;
        double toughnessPerPt = isArcher ? 0.10 : 0.25;
        double agilityPerPt = isArcher ? 0.006 : 0.004;

        double mightBonus = isArcher
                ? Math.min(8.0, applySoftCap(mightPts, 20, 0.20, 0.08))
                : Math.min(22.0, applySoftCap(mightPts, 25, 0.50, 0.20));

        double maxHealthValue = rpgClass.getMaxHealthBonus() + (vitPts * vitPerPt);
        double armorValue = rpgClass.getArmorBonus() + (guardPts * armorPerPt);
        double toughnessValue = rpgClass.getArmorToughnessBonus() + (guardPts * toughnessPerPt);
        double speedBonus = Math.min(0.08, agilityPts * agilityPerPt);
        double speedValue = rpgClass.getMovementSpeedBonus() + speedBonus;
        double attackValue = rpgClass.getAttackDamageBonus() + mightBonus;
        double attackSpeedValue = getEffectiveAttackSpeedBonus(data);

        setModifier(player, Attributes.MAX_HEALTH, MAX_HEALTH_ID, maxHealthValue, AttributeModifier.Operation.ADD_VALUE);
        setModifier(player, Attributes.ARMOR, ARMOR_ID, armorValue, AttributeModifier.Operation.ADD_VALUE);
        setModifier(player, Attributes.ARMOR_TOUGHNESS, ARMOR_TOUGHNESS_ID, toughnessValue, AttributeModifier.Operation.ADD_VALUE);
        setModifier(player, Attributes.MOVEMENT_SPEED, MOVEMENT_SPEED_ID, speedValue, AttributeModifier.Operation.ADD_VALUE);
        setModifier(player, Attributes.ATTACK_DAMAGE, ATTACK_DAMAGE_ID, attackValue, AttributeModifier.Operation.ADD_VALUE);
        double kbRes = rpgClass == RpgClass.TANK ? com.tanishk.classesreborn.rpg.classes.tank.TankClass.KNOCKBACK_RESISTANCE_BONUS : 0.0;
        setModifier(player, Attributes.KNOCKBACK_RESISTANCE, KNOCKBACK_RESISTANCE_ID, kbRes, AttributeModifier.Operation.ADD_VALUE);
        setModifier(player, Attributes.ATTACK_SPEED, ATTACK_SPEED_ID, attackSpeedValue, AttributeModifier.Operation.ADD_VALUE);

        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
    }

    public static double getEffectiveAttackSpeedBonus(PlayerRpgData data) {
        int atkSpeedPts = Math.max(0, data.getStatPointsAllocated(PlayerRpgData.StatType.ATTACK_SPEED));
        double bonus = applySoftCap(atkSpeedPts, 15, 0.035, 0.012);
        return Math.min(0.55, bonus);
    }

    public static int getExtraBowDrawTicksPerTick(Player player, PlayerRpgData data) {
        if (player == null || data == null) return 0;
        double bonusAtkSpeed = getEffectiveAttackSpeedBonus(data);
        if (bonusAtkSpeed < 0.25) return 0;
        // Capped at +1 extra tick/tick so draw remains fast without skipping draw release timing
        return 1;
    }

    public static double getEffectiveRangedMultiplier(PlayerRpgData data) {
        RpgClass rpgClass = data.getSelectedClass();
        double base = rpgClass == null ? 1.0 : rpgClass.getRangedDamageMultiplier();
        int precisionPts = Math.max(0, data.getStatPointsAllocated(PlayerRpgData.StatType.PRECISION));
        double perPt = rpgClass == RpgClass.ARCHER ? 0.04 : 0.025;
        double reducedPerPt = rpgClass == RpgClass.ARCHER ? 0.015 : 0.01;
        double scaledBonus = applySoftCap(precisionPts, 25, perPt, reducedPerPt);
        return Math.min(3.0, Math.max(0.1, base + scaledBonus));
    }

    public static double getEffectiveHealingMultiplier(PlayerRpgData data) {
        RpgClass rpgClass = data.getSelectedClass();
        return rpgClass == null ? 1.0 : rpgClass.getHealingMultiplier();
    }

    public static double getEffectiveSaturationMultiplier(PlayerRpgData data) {
        return 1.0;
    }

    public static double getEffectiveAggroMultiplier(PlayerRpgData data) {
        RpgClass rpgClass = data.getSelectedClass();
        double base = rpgClass == null ? 1.0 : rpgClass.getAggroMultiplier();
        int presencePts = Math.max(0, data.getStatPointsAllocated(PlayerRpgData.StatType.PRESENCE));
        if (rpgClass == RpgClass.ARCHER) {
            return Math.max(0.25, base - Math.min(0.45, presencePts * 0.03));
        }
        return Math.max(0.1, base + presencePts * 0.04);
    }

    public static void clearStats(Player player) {
        if (player.level().isClientSide()) return;

        removeModifier(player, Attributes.MAX_HEALTH, MAX_HEALTH_ID);
        removeModifier(player, Attributes.ARMOR, ARMOR_ID);
        removeModifier(player, Attributes.ARMOR_TOUGHNESS, ARMOR_TOUGHNESS_ID);
        removeModifier(player, Attributes.MOVEMENT_SPEED, MOVEMENT_SPEED_ID);
        removeModifier(player, Attributes.ATTACK_DAMAGE, ATTACK_DAMAGE_ID);
        removeModifier(player, Attributes.KNOCKBACK_RESISTANCE, KNOCKBACK_RESISTANCE_ID);
        removeModifier(player, Attributes.ATTACK_SPEED, ATTACK_SPEED_ID);

        if (player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
    }

    private static void setModifier(
            Player player,
            Holder<Attribute> attribute,
            ResourceLocation id,
            double amount,
            AttributeModifier.Operation operation
    ) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance == null) return;

        instance.removeModifier(id);
        if (Math.abs(amount) > 1.0E-6) {
            instance.addTransientModifier(new AttributeModifier(id, amount, operation));
        }
    }

    private static void removeModifier(
            Player player,
            Holder<Attribute> attribute,
            ResourceLocation id
    ) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance != null) {
            instance.removeModifier(id);
        }
    }
}