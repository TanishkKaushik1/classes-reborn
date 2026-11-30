package com.tanishk.classesreborn.event;

import com.tanishk.classesreborn.rpg.ClassStatManager;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.RpgClass;
import com.tanishk.classesreborn.rpg.classes.archer.ArcherSkills;
import com.tanishk.classesreborn.rpg.classes.assassin.AssassinSkills;
import com.tanishk.classesreborn.rpg.classes.swordsman.SwordsmanSkills;
import com.tanishk.classesreborn.rpg.classes.tank.TankSkills;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingExperienceDropEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;

public class RpgCombatEvents {
    private static final float MAX_RANGED_HIT_DAMAGE = 45.0f;
    private static final float MAX_MELEE_HIT_DAMAGE = 38.0f;
    private static final double MAX_TEMP_RANGED_BONUS = 8.0;
    private static final float MAX_MARK_MULTIPLIER = 1.40f;

    @SubscribeEvent
    public void onUseItemTick(LivingEntityUseItemEvent.Tick event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Item item = event.getItem().getItem();
        if (!(item instanceof BowItem || item instanceof CrossbowItem)) return;

        int remaining = event.getDuration();
        if (remaining <= 1) return;

        int useDuration = event.getItem().getUseDuration(player);
        int elapsed = useDuration - remaining;
        if (elapsed <= 0) return;

        PlayerRpgData data = PlayerRpgData.get(player);
        if (!data.hasSelectedClass()) return;

        int extraTicks = ClassStatManager.getExtraBowDrawTicksPerTick(player, data);
        if (extraTicks <= 0) return;

        event.setDuration(Math.max(1, remaining - extraTicks));
    }

    @SubscribeEvent
    public void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        if (!(event.getEntity() instanceof AbstractArrow arrow)) return;
        if (!(arrow.getOwner() instanceof ServerPlayer player)) return;
        ItemStack weapon = arrow.getWeaponItem();
        boolean bowShot = weapon != null && (weapon.getItem() instanceof BowItem || weapon.getItem() instanceof CrossbowItem);
        if (!bowShot) return;

        PlayerRpgData data = PlayerRpgData.get(player);
        if (data.getSelectedClass() != RpgClass.ARCHER) return;

        ArcherSkills.primeBarrageArrow(player, data, arrow, level.getGameTime());
    }

    @SubscribeEvent
    public void onProjectileImpact(ProjectileImpactEvent event) {
        if (!(event.getProjectile() instanceof AbstractArrow arrow)) return;
        if (arrow.level().isClientSide()) return;

        if (ArcherSkills.isBarrageArrow(arrow) && event.getRayTraceResult() instanceof EntityHitResult hit
                && hit.getEntity() instanceof LivingEntity target) {
            target.invulnerableTime = 0;
        }

        ArcherSkills.tryTriggerBarrageImpact(arrow, event.getRayTraceResult().getLocation());
    }

    @SubscribeEvent
    public void onIncomingDamage(LivingIncomingDamageEvent event) {
        if (event.getEntity().level().isClientSide()) return;
        if (event.getEntity().getTags().contains(TankSkills.SHADOW_SOLDIER_TAG)) {
            if (!(event.getSource().getEntity() instanceof net.minecraft.world.entity.monster.Enemy)) {
                event.setCanceled(true);
                return;
            }
        }
        if (event.getSource().getDirectEntity() instanceof AbstractArrow arrow && ArcherSkills.isBarrageArrow(arrow)) {
            if (ArcherSkills.shouldCancelBarrageFriendlyHit(arrow, event.getEntity())) {
                event.setCanceled(true);
                return;
            }
            event.getEntity().invulnerableTime = 0;
        }
        long gameTime = event.getEntity().level().getGameTime();

        if (event.getEntity() instanceof ServerPlayer victim
                && AssassinSkills.hasDodgeIFrame(victim.getUUID(), gameTime)) {
            event.setCanceled(true);
            return;
        }

        if (event.getEntity() instanceof ServerPlayer victim && ArcherSkills.hasMarkIFrame(victim.getUUID(), gameTime)) {
            event.setCanceled(true);
            return;
        }

        if (event.getSource().getDirectEntity() instanceof Projectile projectile
                && projectile.getOwner() instanceof ServerPlayer shooter) {
            PlayerRpgData data = PlayerRpgData.get(shooter);
            if (data.hasSelectedClass()) {
                double mult = ClassStatManager.getEffectiveRangedMultiplier(data);
                double flatBonus = Math.min(MAX_TEMP_RANGED_BONUS, data.getActiveRangedDamageBonus(gameTime));
                float markMult = Math.min(MAX_MARK_MULTIPLIER,
                        ArcherSkills.getMarkedDamageMultiplier(event.getEntity().getUUID(), shooter.getUUID(), gameTime));
                float scaled = (float) Math.min(MAX_RANGED_HIT_DAMAGE, (event.getAmount() * mult + flatBonus) * markMult);
                event.setAmount(scaled);
            }
        }

        if (event.getEntity() instanceof ServerPlayer defender) {
            PlayerRpgData defenderData = PlayerRpgData.get(defender);
            SwordsmanSkills.onPlayerIncomingDamage(defender, defenderData, event);
            if (event.isCanceled()) return;
            TankSkills.onPlayerIncomingDamage(defender, defenderData, event);
            if (event.isCanceled()) return;
        }

        if (event.getSource().getEntity() instanceof ServerPlayer attacker
                && event.getSource().getDirectEntity() == attacker) {
            PlayerRpgData data = PlayerRpgData.get(attacker);
            if (data.getSelectedClass() == RpgClass.SWORDSMAN) {
                if (!SwordsmanSkills.isSkillDamageInProgress(attacker.getUUID())) {
                    SwordsmanSkills.onPlayerMeleeAttack(attacker, data, event);
                    event.setAmount(Math.min(MAX_MELEE_HIT_DAMAGE, event.getAmount()));
                }
            } else if (data.getSelectedClass() == RpgClass.TANK) {
                if (!TankSkills.isSkillDamageInProgress(attacker.getUUID())) {
                    TankSkills.onPlayerMeleeAttack(attacker, data, event);
                    event.setAmount(Math.min(MAX_MELEE_HIT_DAMAGE, event.getAmount()));
                }
            } else if (data.getSelectedClass() == RpgClass.ARCHER) {
                ItemStack weapon = attacker.getMainHandItem();
                if (weapon.is(ItemTags.SWORDS)) {
                    event.setAmount(Math.max(1.0f, event.getAmount() * 0.65f));
                }
                float markMult = Math.min(MAX_MARK_MULTIPLIER,
                        ArcherSkills.getMarkedDamageMultiplier(event.getEntity().getUUID(), attacker.getUUID(), gameTime));
                if (markMult > 1.0f) {
                    event.setAmount(Math.min(MAX_MELEE_HIT_DAMAGE, event.getAmount() * markMult));
                }
            } else if (data.getSelectedClass() == RpgClass.ASSASSIN
                    && !AssassinSkills.isBarrageDamageInProgress(attacker.getUUID())) {
                AssassinSkills.onPlayerMeleeAttack(attacker, data, event);
            }
        }
    }

    @SubscribeEvent
    public void onShieldBlock(LivingShieldBlockEvent event) {
        if (event.getEntity().level().isClientSide()) return;
        if (event.getEntity() instanceof ServerPlayer blocker) {
            PlayerRpgData data = PlayerRpgData.get(blocker);
            TankSkills.onShieldBlock(blocker, data, event);
        }
    }

    @SubscribeEvent
    public void onKnockback(LivingKnockBackEvent event) {
        if (event.getEntity().level().isClientSide()) return;
        SwordsmanSkills.onKnockback(event);
    }

    @SubscribeEvent
    public void onLivingDamagePost(LivingDamageEvent.Post event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer attacker)) return;
        if (event.getSource().getDirectEntity() != attacker) return;
        if (PlayerRpgData.get(attacker).getSelectedClass() != RpgClass.ASSASSIN) return;
        // Set after vanilla's hurt routine has assigned its default 10-tick lockout.
        event.getEntity().invulnerableTime = 6;
    }

    @SubscribeEvent
    public void onLivingDrops(LivingDropsEvent event) {
        if (event.getEntity().getTags().contains(TankSkills.SHADOW_SOLDIER_TAG)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void onLivingXpDrop(LivingExperienceDropEvent event) {
        if (event.getEntity().getTags().contains(TankSkills.SHADOW_SOLDIER_TAG)) {
            event.setCanceled(true);
        }
    }

}
