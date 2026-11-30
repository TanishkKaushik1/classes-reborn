package com.tanishk.classesreborn.rpg;

import com.tanishk.classesreborn.rpg.classes.tank.TankSkills;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/** Shared rules for player and summoned-unit targeting. */
public final class AllyHelper {
    private AllyHelper() {}

    public static boolean isTeammate(Player a, Player b) {
        if (a == null || b == null) return false;
        if (a == b) return true;
        if (a.getTeam() != null && a.getTeam() == b.getTeam()) return true;
        return !a.canHarmPlayer(b);
    }

    public static boolean isShadowSoldier(Entity entity) {
        return entity != null && entity.getTags().contains(TankSkills.SHADOW_SOLDIER_TAG);
    }

    public static boolean isAlliedOrMinion(Entity target, Player caster) {
        if (target == null) return false;
        if (isShadowSoldier(target)) return true;
        return target instanceof Player player && isTeammate(caster, player);
    }

    public static boolean isHostileTarget(LivingEntity target, Player caster) {
        return target != null && target.isAlive() && !isAlliedOrMinion(target, caster)
                && (target instanceof net.minecraft.world.entity.monster.Enemy
                || target instanceof Player player && caster != null && caster.canHarmPlayer(player));
    }
}
