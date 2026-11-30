package com.tanishk.classesreborn.rpg.classes.tank;

import com.tanishk.classesreborn.network.SyncRpgDataPayload;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.RpgClass;
import com.tanishk.classesreborn.rpg.skill.Skill;
import com.tanishk.classesreborn.rpg.skill.SkillRegistry;
import com.tanishk.classesreborn.rpg.skill.SkillTier;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.WitherSkeleton;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;

public final class TankSkills {
    public static final String SHIELD_BASH = "tank_shield_bash";
    public static final String GATHER = "tank_gather";
    public static final String MINIONS = "tank_minions";
    public static final String SHADOW_SOLDIER_TAG = "classesreborn_shadow_soldier";

    private static final int ONE_MINUTE_TICKS = 1200;
    private static final int TWO_MINUTES_TICKS = 2400;
    private static final int THREE_MINUTES_TICKS = 3600;

    private static final int SHIELD_BASH_MAX_TICKS = 40; // 2.0 seconds
    private static final int STUN_TICKS_BASH = 50;       // 2.5 seconds
    private static final int GATHER_CAST_TICKS = 20;     // 1.0 second cast
    private static final int GATHER_STUN_TICKS = 40;     // 2.0 seconds total (1s cast + 1s after)
    private static final int GATHER_INVINCIBLE_TICKS = 20; // 1.0 second after cast

    private static final Map<UUID, Long> TAUNT_UNTIL_TICK = new HashMap<>();
    private static final Map<UUID, Long> INVINCIBLE_UNTIL_TICK = new HashMap<>();
    private static final Map<UUID, BashState> ACTIVE_BASH = new HashMap<>();
    private static final Map<UUID, GatherState> ACTIVE_GATHER = new HashMap<>();
    private static final Map<UUID, List<UUID>> ACTIVE_MINIONS = new HashMap<>();

    private static final class BashState {
        final double dirX;
        final double dirZ;
        final long startTick;
        final long endTick;
        final SkillTier tier;
        final Set<Integer> hitEntityIds = new HashSet<>();

        BashState(double dirX, double dirZ, long startTick, long endTick, SkillTier tier) {
            this.dirX = dirX;
            this.dirZ = dirZ;
            this.startTick = startTick;
            this.endTick = endTick;
            this.tier = tier;
        }
    }

    private record GatherState(long endTick, double radius, SkillTier tier) {}

    private TankSkills() {
    }

    public static void register(Consumer<Skill> registrar) {
        registrar.accept(new Skill(SHIELD_BASH, Component.translatable("skill.classesreborn.tank_shield_bash"),
                RpgClass.TANK, 1, ONE_MINUTE_TICKS, TankSkills::castShieldBash));
        registrar.accept(new Skill(GATHER, Component.translatable("skill.classesreborn.tank_gather"),
                RpgClass.TANK, 1, TWO_MINUTES_TICKS, TankSkills::castGather));
        registrar.accept(new Skill(MINIONS, Component.translatable("skill.classesreborn.tank_minions"),
                RpgClass.TANK, 1, THREE_MINUTES_TICKS, TankSkills::castMinions));
    }

    public static boolean isTaunting(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(TAUNT_UNTIL_TICK, playerId, gameTime) > 0;
    }

    public static int getTauntTicksLeft(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(TAUNT_UNTIL_TICK, playerId, gameTime);
    }

    public static void setTauntTicksLeft(UUID playerId, long gameTime, int ticksLeft) {
        SkillRegistry.setUntil(TAUNT_UNTIL_TICK, playerId, gameTime, ticksLeft);
    }

    public static boolean isInvincible(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(INVINCIBLE_UNTIL_TICK, playerId, gameTime) > 0;
    }

    /** Passive: Hammer Proficiency & Claymore Proficiency. */
    public static void onPlayerMeleeAttack(ServerPlayer attacker, PlayerRpgData data, LivingIncomingDamageEvent event) {
        if (data.getSelectedClass() != RpgClass.TANK) return;
        ItemStack weapon = attacker.getMainHandItem();
        if (weapon.isEmpty()) return;

        String path = BuiltInRegistries.ITEM.getKey(weapon.getItem()).getPath().toLowerCase(Locale.ROOT);
        boolean isHammer = path.contains("hammer") || path.contains("mace");
        boolean isClaymore = path.contains("claymore") || path.contains("cleaver") || path.contains("greatsword");
        if (isHammer || isClaymore) {
            float bonus = 3.5f + Math.min(3.5f, (data.getLevel() - 1) * 0.25f);
            event.setAmount(event.getAmount() + bonus);
        }
    }

    /** Passive: Tank's shield takes 50% less durability damage when blocking. */
    public static void onShieldBlock(ServerPlayer blocker, PlayerRpgData data, LivingShieldBlockEvent event) {
        if (data.getSelectedClass() != RpgClass.TANK) return;
        float reduced = Math.max(0.0f, event.shieldDamage() * 0.5f);
        event.setShieldDamage(reduced);
    }

    /** Handles Gather's 1-second post-cast invincibility. */
    public static void onPlayerIncomingDamage(ServerPlayer defender, PlayerRpgData data, LivingIncomingDamageEvent event) {
        if (data.getSelectedClass() != RpgClass.TANK) return;
        long gameTime = defender.level().getGameTime();
        if (isInvincible(defender.getUUID(), gameTime)) {
            event.setCanceled(true);
        }
    }

    /** Returns the nearest active Tank Soldier within 14 blocks of the given mob, if any. */
    public static @Nullable Mob findNearestActiveMinion(Mob attacker, double maxRange) {
        if (!(attacker.level() instanceof ServerLevel level) || ACTIVE_MINIONS.isEmpty()) return null;
        double maxSq = maxRange * maxRange;
        Mob best = null;
        double bestSq = maxSq;
        for (List<UUID> ids : ACTIVE_MINIONS.values()) {
            for (UUID id : ids) {
                Entity e = level.getEntity(id);
                if (e instanceof Mob minion && minion.isAlive()) {
                    double d = minion.distanceToSqr(attacker);
                    if (d < bestSq) {
                        bestSq = d;
                        best = minion;
                    }
                }
            }
        }
        return best;
    }

    public static void tick(ServerPlayer player, PlayerRpgData data, long gameTime) {
        UUID id = player.getUUID();
        if (!isTaunting(id, gameTime)) TAUNT_UNTIL_TICK.remove(id);
        if (!isInvincible(id, gameTime)) INVINCIBLE_UNTIL_TICK.remove(id);

        if (!(player.level() instanceof ServerLevel level)) return;

        boolean synced = false;
        synced |= tickShieldBash(player, data, level, gameTime);
        synced |= tickGather(player, data, level, gameTime);
        synced |= tickMinions(player, data, level, gameTime);

        if (synced) {
            PacketDistributor.sendToPlayer(player, SyncRpgDataPayload.from(data));
        }
    }

    // ── Skill 1: Shield Bash ───────────────────────────────────────────────────
    private static boolean castShieldBash(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (!(player.level() instanceof ServerLevel level)) return false;
        UUID id = player.getUUID();
        if (ACTIVE_BASH.containsKey(id)) return false;

        long gameTime = level.getGameTime();
        double yawRad = Math.toRadians(player.getYRot());
        double dirX = -Math.sin(yawRad);
        double dirZ = Math.cos(yawRad);

        ACTIVE_BASH.put(id, new BashState(dirX, dirZ, gameTime, gameTime + SHIELD_BASH_MAX_TICKS, tier));
        data.startActiveWindow(SHIELD_BASH, gameTime, SHIELD_BASH_MAX_TICKS);
        TAUNT_UNTIL_TICK.put(id, gameTime + SHIELD_BASH_MAX_TICKS + STUN_TICKS_BASH);

        level.playSound(null, player.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 1.0f, 0.85f);
        player.displayClientMessage(Component.literal("Shield Bash!"), true);
        return true;
    }

    private static boolean tickShieldBash(ServerPlayer player, PlayerRpgData data, ServerLevel level, long gameTime) {
        UUID id = player.getUUID();
        BashState bash = ACTIVE_BASH.get(id);
        if (bash == null) return false;

        boolean releasedW = (gameTime - bash.startTick) >= 4
                && SkillRegistry.getLastMoveInput(id, 1.0f, 0.0f).forward() <= 0.1f;
        boolean expired = gameTime >= bash.endTick;

        if (releasedW || expired) {
            ACTIVE_BASH.remove(id);
            data.clearActiveWindow(SHIELD_BASH);

            // Final stopping-area stun (2.0 blocks base + slow tier scaling)
            double stunRadius = 2.0 + bash.tier.tierIndex() * 0.5;
            AABB stunBox = player.getBoundingBox().inflate(stunRadius);
            for (Mob mob : level.getEntitiesOfClass(Mob.class, stunBox, m -> m instanceof Enemy && m.isAlive())) {
                applyStunAndTaunt(mob, player, STUN_TICKS_BASH);
            }

            level.playSound(null, player.blockPosition(), SoundEvents.RAVAGER_ROAR, SoundSource.PLAYERS, 0.85f, 0.9f);
            level.sendParticles(ParticleTypes.EXPLOSION, player.getX(), player.getY() + 0.5, player.getZ(), 1, 0, 0, 0, 0);

            // 1-minute cooldown begins ONLY after Shield Bash ends
            data.startCooldown(SHIELD_BASH, gameTime, ONE_MINUTE_TICKS);
            return true;
        }

        // Propel Tank forward in a straight line
        double speed = 0.65;
        player.setDeltaMovement(bash.dirX * speed, Math.min(player.getDeltaMovement().y, 0.05), bash.dirZ * speed);
        player.hurtMarked = true;

        // Gather & push enemies in front of the shield
        double frontX = player.getX() + bash.dirX * 1.45;
        double frontZ = player.getZ() + bash.dirZ * 1.45;
        AABB bashBox = player.getBoundingBox().inflate(1.25).move(bash.dirX * 0.9, 0.0, bash.dirZ * 0.9);
        float pushDamage = 3.0f + bash.tier.tierIndex() * 0.5f;

        for (Mob mob : level.getEntitiesOfClass(Mob.class, bashBox, m -> m instanceof Enemy && m.isAlive())) {
            mob.setPos(frontX, Math.max(mob.getY(), player.getY()), frontZ);
            mob.setDeltaMovement(bash.dirX * speed, 0.05, bash.dirZ * speed);
            applyStunAndTaunt(mob, player, STUN_TICKS_BASH);
            if (bash.hitEntityIds.add(mob.getId()) || (gameTime - bash.startTick) % 10 == 0) {
                mob.hurt(player.damageSources().playerAttack(player), pushDamage);
            }
        }

        if (gameTime % 2 == 0) {
            level.sendParticles(ParticleTypes.CLOUD, frontX, player.getY() + 0.4, frontZ, 2, 0.25, 0.15, 0.25, 0.02);
        }
        return false;
    }

    // ── Skill 2: Gather ────────────────────────────────────────────────────────
    private static boolean castGather(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (!(player.level() instanceof ServerLevel level)) return false;
        UUID id = player.getUUID();
        if (ACTIVE_GATHER.containsKey(id)) return false;

        long gameTime = level.getGameTime();
        double radius = 10.0 + tier.tierIndex() * 1.5;

        ACTIVE_GATHER.put(id, new GatherState(gameTime + GATHER_CAST_TICKS, radius, tier));
        data.startActiveWindow(GATHER, gameTime, GATHER_CAST_TICKS);

        // Stun nearby enemies for 2s total (1s cast + 1s after)
        AABB box = player.getBoundingBox().inflate(radius);
        for (Mob mob : level.getEntitiesOfClass(Mob.class, box, m -> m instanceof Enemy && m.isAlive())) {
            applyStunAndTaunt(mob, player, GATHER_STUN_TICKS);
        }

        level.playSound(null, player.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 1.0f, 0.8f);
        player.displayClientMessage(Component.literal("Gathering enemies (1.0s)..."), true);
        return true;
    }

    private static boolean tickGather(ServerPlayer player, PlayerRpgData data, ServerLevel level, long gameTime) {
        UUID id = player.getUUID();
        GatherState gather = ACTIVE_GATHER.get(id);
        if (gather == null) return false;

        // Pull enemies inward toward the Tank during the 1-second cast
        AABB box = player.getBoundingBox().inflate(gather.radius);
        for (Mob mob : level.getEntitiesOfClass(Mob.class, box, m -> m instanceof Enemy && m.isAlive())) {
            double dx = player.getX() - mob.getX();
            double dy = player.getY() - mob.getY();
            double dz = player.getZ() - mob.getZ();
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist > 1.8) {
                double pull = 0.45;
                mob.setDeltaMovement((dx / dist) * pull, Math.max(0.05, (dy / dist) * 0.25), (dz / dist) * pull);
                mob.hurtMarked = true;
            }
        }

        if (gameTime % 3 == 0) {
            level.sendParticles(ParticleTypes.ENCHANTED_HIT, player.getX(), player.getY() + 1.0, player.getZ(),
                    8, gather.radius * 0.3, 0.3, gather.radius * 0.3, 0.05);
        }

        if (gameTime >= gather.endTick) {
            ACTIVE_GATHER.remove(id);
            data.clearActiveWindow(GATHER);

            // 1 second of invincibility after casting finishes
            INVINCIBLE_UNTIL_TICK.put(id, gameTime + GATHER_INVINCIBLE_TICKS);
            player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, GATHER_INVINCIBLE_TICKS, 4, false, true));
            level.playSound(null, player.blockPosition(), SoundEvents.ANVIL_LAND, SoundSource.PLAYERS, 0.7f, 1.2f);

            // 2-minute cooldown
            data.startCooldown(GATHER, gameTime, TWO_MINUTES_TICKS);
            return true;
        }
        return false;
    }

    // ── Skill 3: Minions ───────────────────────────────────────────────────────
    private static boolean castMinions(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (!(player.level() instanceof ServerLevel level)) return false;
        UUID id = player.getUUID();
        despawnMinions(id, level);

        long gameTime = level.getGameTime();
        int count = 1 + tier.tierIndex();
        double statPct = 0.20 + tier.tierIndex() * 0.05;
        double soldierHp = Math.max(4.0, player.getMaxHealth() * statPct);
        float soldierShield = (float) Math.max(0.0, player.getAbsorptionAmount() * statPct);
        double kbRes = Math.min(0.85, 0.50 + tier.tierIndex() * 0.05);

        List<UUID> spawned = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            WitherSkeleton soldier = EntityType.WITHER_SKELETON.create(level);
            if (soldier == null) continue;

            // Strip all attack/target AI so soldiers are 100% defensive and never attack
            soldier.goalSelector.removeAllGoals(g -> true);
            soldier.targetSelector.removeAllGoals(g -> true);

            double angle = (Math.PI * 2.0 * i) / count;
            double sx = player.getX() + Math.cos(angle) * 2.5;
            double sz = player.getZ() + Math.sin(angle) * 2.5;
            soldier.setPos(sx, player.getY(), sz);
            soldier.setCustomName(Component.literal("Tank Soldier"));
            soldier.setCustomNameVisible(false);
            soldier.setSilent(true);
            soldier.addTag(SHADOW_SOLDIER_TAG);
            soldier.setPersistenceRequired();

            AttributeInstance scaleAttr = soldier.getAttribute(Attributes.SCALE);
            if (scaleAttr != null) scaleAttr.setBaseValue(0.85);

            AttributeInstance maxHpAttr = soldier.getAttribute(Attributes.MAX_HEALTH);
            if (maxHpAttr != null) maxHpAttr.setBaseValue(soldierHp);
            soldier.setHealth((float) soldierHp);
            if (soldierShield > 0.0f) {
                soldier.setAbsorptionAmount(soldierShield);
            }

            AttributeInstance kbAttr = soldier.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
            if (kbAttr != null) kbAttr.setBaseValue(kbRes);

            // Visually copy the summoning player's armor and equip a shield, with 0% drop chance
            soldier.setItemSlot(EquipmentSlot.HEAD, player.getItemBySlot(EquipmentSlot.HEAD).copy());
            soldier.setItemSlot(EquipmentSlot.CHEST, player.getItemBySlot(EquipmentSlot.CHEST).copy());
            soldier.setItemSlot(EquipmentSlot.LEGS, player.getItemBySlot(EquipmentSlot.LEGS).copy());
            soldier.setItemSlot(EquipmentSlot.FEET, player.getItemBySlot(EquipmentSlot.FEET).copy());
            soldier.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                soldier.setDropChance(slot, 0.0f);
            }

            level.addFreshEntity(soldier);
            spawned.add(soldier.getUUID());
        }

        ACTIVE_MINIONS.put(id, spawned);
        data.startActiveWindow(MINIONS, gameTime, ONE_MINUTE_TICKS);

        level.playSound(null, player.blockPosition(), SoundEvents.EVOKER_CAST_SPELL, SoundSource.PLAYERS, 1.0f, 0.9f);
        player.displayClientMessage(Component.literal("Summoned " + spawned.size() + " Tank Soldier(s) for 1m!"), true);
        return true;
    }

    private static boolean tickMinions(ServerPlayer player, PlayerRpgData data, ServerLevel level, long gameTime) {
        UUID id = player.getUUID();
        long endTick = data.getActiveWindowEndTick(MINIONS);
        List<UUID> minionIds = ACTIVE_MINIONS.get(id);
        if (endTick <= 0 && (minionIds == null || minionIds.isEmpty())) return false;

        if (endTick > 0 && gameTime >= endTick) {
            despawnMinions(id, level);
            data.clearActiveWindow(MINIONS);
            // 3-minute cooldown starts ONLY after Minions duration expires
            data.startCooldown(MINIONS, gameTime, THREE_MINUTES_TICKS);
            return true;
        }

        if (minionIds == null || minionIds.isEmpty()) return false;

        // Direct nearby enemy aggro onto the defensive soldiers and steer soldiers defensively
        List<Mob> aliveSoldiers = new ArrayList<>(minionIds.size());
        for (UUID mid : minionIds) {
            Entity e = level.getEntity(mid);
            if (e instanceof Mob m && m.isAlive()) {
                aliveSoldiers.add(m);
            }
        }

        if (aliveSoldiers.isEmpty()) return false;

        AABB aggroArea = player.getBoundingBox().inflate(14.0);
        List<Mob> nearbyEnemies = level.getEntitiesOfClass(Mob.class, aggroArea, m -> m instanceof Enemy && m.isAlive());
        List<Player> nearbyPlayers = level.getEntitiesOfClass(Player.class, aggroArea, LivingEntity::isAlive);

        if (gameTime % 5 == 0) {
            for (Mob enemy : nearbyEnemies) {
                Mob nearestSoldier = null;
                double bestSq = Double.MAX_VALUE;
                for (Mob soldier : aliveSoldiers) {
                    double d = soldier.distanceToSqr(enemy);
                    if (d < bestSq) {
                        bestSq = d;
                        nearestSoldier = soldier;
                    }
                }
                if (nearestSoldier != null && enemy.getTarget() != nearestSoldier) {
                    enemy.setTarget(nearestSoldier);
                }
            }
        }

        // Defensive positioning: keep soldiers ~2.5-3.5 blocks away from players (especially near Creepers)
        for (int i = 0; i < aliveSoldiers.size(); i++) {
            Mob soldier = aliveSoldiers.get(i);
            Mob threat = findClosestEnemy(soldier, nearbyEnemies);

            double targetX;
            double targetZ;
            if (threat instanceof Creeper) {
                // Intercept creepers at a safe distance away from nearby players
                Player closestPlayer = findClosestPlayer(threat, nearbyPlayers);
                if (closestPlayer != null) {
                    double dx = threat.getX() - closestPlayer.getX();
                    double dz = threat.getZ() - closestPlayer.getZ();
                    double len = Math.max(0.01, Math.sqrt(dx * dx + dz * dz));
                    targetX = closestPlayer.getX() + (dx / len) * Math.max(3.5, Math.min(5.0, len));
                    targetZ = closestPlayer.getZ() + (dz / len) * Math.max(3.5, Math.min(5.0, len));
                } else {
                    targetX = threat.getX();
                    targetZ = threat.getZ();
                }
            } else {
                double angle = (Math.PI * 2.0 * i) / aliveSoldiers.size();
                targetX = player.getX() + Math.cos(angle) * 3.0;
                targetZ = player.getZ() + Math.sin(angle) * 3.0;
            }

            // Avoid crowding too close to any player (< 2.2 blocks)
            for (Player p : nearbyPlayers) {
                double dx = targetX - p.getX();
                double dz = targetZ - p.getZ();
                double distSq = dx * dx + dz * dz;
                if (distSq < 4.84 && distSq > 1.0E-4) {
                    double dist = Math.sqrt(distSq);
                    targetX = p.getX() + (dx / dist) * 2.5;
                    targetZ = p.getZ() + (dz / dist) * 2.5;
                }
            }

            soldier.getNavigation().moveTo(targetX, player.getY(), targetZ, 1.15);
            if (gameTime % 4 == (i & 3)) {
                level.sendParticles(ParticleTypes.SQUID_INK, soldier.getX(), soldier.getY() + 0.9, soldier.getZ(),
                        2, 0.2, 0.4, 0.2, 0.01);
            }
        }

        return false;
    }

    private static void despawnMinions(UUID playerId, ServerLevel level) {
        List<UUID> ids = ACTIVE_MINIONS.remove(playerId);
        if (ids == null) return;
        for (UUID id : ids) {
            Entity e = level.getEntity(id);
            if (e != null) {
                e.discard();
            }
        }
    }

    private static void applyStunAndTaunt(Mob mob, ServerPlayer tank, int stunTicks) {
        mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, stunTicks, 10, false, true));
        mob.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, stunTicks, 2, false, true));
        mob.getNavigation().stop();
        mob.setTarget(tank);
    }

    private static @Nullable Mob findClosestEnemy(Mob soldier, List<Mob> enemies) {
        Mob best = null;
        double bestSq = Double.MAX_VALUE;
        for (Mob e : enemies) {
            double d = e.distanceToSqr(soldier);
            if (d < bestSq) {
                bestSq = d;
                best = e;
            }
        }
        return best;
    }

    private static @Nullable Player findClosestPlayer(Mob mob, List<Player> players) {
        Player best = null;
        double bestSq = Double.MAX_VALUE;
        for (Player p : players) {
            double d = p.distanceToSqr(mob);
            if (d < bestSq) {
                bestSq = d;
                best = p;
            }
        }
        return best;
    }
}
