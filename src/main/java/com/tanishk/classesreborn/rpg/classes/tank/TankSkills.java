package com.tanishk.classesreborn.rpg.classes.tank;

import com.tanishk.classesreborn.network.SyncRpgDataPayload;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.AllyHelper;
import com.tanishk.classesreborn.rpg.RpgClass;
import com.tanishk.classesreborn.rpg.skill.Skill;
import com.tanishk.classesreborn.rpg.skill.SkillRegistry;
import com.tanishk.classesreborn.rpg.skill.SkillTier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import java.util.concurrent.ConcurrentHashMap;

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
    private static final int ASSIST_ENGAGEMENT_TICKS = 1200;

    private static final Map<UUID, Long> TAUNT_UNTIL_TICK = new HashMap<>();
    private static final Map<UUID, MobTaunt> MOB_TAUNTS = new HashMap<>();
    private static final Map<UUID, Long> INVINCIBLE_UNTIL_TICK = new HashMap<>();
    private static final Map<UUID, BashState> ACTIVE_BASH = new HashMap<>();
    private static final Map<UUID, GatherState> ACTIVE_GATHER = new HashMap<>();
    private static final Map<UUID, List<UUID>> ACTIVE_MINIONS = new HashMap<>();
    private static final Set<UUID> SKILL_DAMAGE_IN_PROGRESS = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, Map<UUID, Long>> ENGAGED_TARGETS = new HashMap<>();

    private static final class BashState {
        final double dirX;
        final double dirZ;
        final long startTick;
        final long endTick;
        final SkillTier tier;
        final Map<Integer, Long> nextDamageTickByEntityId = new HashMap<>();

        BashState(double dirX, double dirZ, long startTick, long endTick, SkillTier tier) {
            this.dirX = dirX;
            this.dirZ = dirZ;
            this.startTick = startTick;
            this.endTick = endTick;
            this.tier = tier;
        }
    }

    private record GatherState(long endTick, double radius, SkillTier tier) {}
    private record MobTaunt(UUID tankId, long untilTick) {}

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

    public static boolean isSkillDamageInProgress(UUID playerId) {
        return SKILL_DAMAGE_IN_PROGRESS.contains(playerId);
    }

    public static void recordEngagement(ServerPlayer tank, LivingEntity target, long gameTime) {
        if (target == null || !AllyHelper.isHostileTarget(target, tank)) return;
        ENGAGED_TARGETS.computeIfAbsent(target.getUUID(), ignored -> new HashMap<>())
                .put(tank.getUUID(), gameTime + ASSIST_ENGAGEMENT_TICKS);
    }

    public static boolean wasEngagedBy(ServerPlayer tank, LivingEntity target, long gameTime) {
        Map<UUID, Long> engagements = ENGAGED_TARGETS.get(target.getUUID());
        if (engagements == null) return false;
        engagements.entrySet().removeIf(entry -> gameTime >= entry.getValue());
        boolean engaged = engagements.containsKey(tank.getUUID());
        if (engagements.isEmpty()) ENGAGED_TARGETS.remove(target.getUUID());
        return engaged;
    }

    public static void clearEngagement(LivingEntity target) {
        ENGAGED_TARGETS.remove(target.getUUID());
    }

    public static @Nullable UUID getTauntOwner(Mob mob, long gameTime) {
        MobTaunt taunt = MOB_TAUNTS.get(mob.getUUID());
        if (taunt == null) return null;
        if (gameTime >= taunt.untilTick()) {
            MOB_TAUNTS.remove(mob.getUUID());
            return null;
        }
        return taunt.tankId();
    }

    /** Passive: Hammer Proficiency & Claymore Proficiency. */
    public static void onPlayerMeleeAttack(ServerPlayer attacker, PlayerRpgData data, LivingIncomingDamageEvent event) {
        if (data.getSelectedClass() != RpgClass.TANK) return;
        recordEngagement(attacker, event.getEntity(), attacker.level().getGameTime());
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

    public static @Nullable UUID getMinionOwner(Entity minion) {
        if (minion == null) return null;
        UUID minionId = minion.getUUID();
        for (Map.Entry<UUID, List<UUID>> entry : ACTIVE_MINIONS.entrySet()) {
            if (entry.getValue().contains(minionId)) return entry.getKey();
        }
        return null;
    }

    public static void tick(ServerPlayer player, PlayerRpgData data, long gameTime) {
        UUID id = player.getUUID();
        if (!isTaunting(id, gameTime)) TAUNT_UNTIL_TICK.remove(id);
        if (!isInvincible(id, gameTime)) INVINCIBLE_UNTIL_TICK.remove(id);

        if (!(player.level() instanceof ServerLevel level)) return;

        boolean synced = false;
        enforceMobTaunts(player, level, gameTime);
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
            for (Mob mob : level.getEntitiesOfClass(Mob.class, stunBox,
                    m -> AllyHelper.isHostileTarget(m, player) && m.distanceToSqr(player) <= stunRadius * stunRadius)) {
                applyStunAndTaunt(mob, player, STUN_TICKS_BASH);
            }
            TAUNT_UNTIL_TICK.put(id, gameTime + STUN_TICKS_BASH);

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

        for (Mob mob : level.getEntitiesOfClass(Mob.class, bashBox, m -> AllyHelper.isHostileTarget(m, player))) {
            mob.setPos(frontX, Math.max(mob.getY(), player.getY()), frontZ);
            mob.setDeltaMovement(bash.dirX * speed, 0.05, bash.dirZ * speed);
            applyStunAndTaunt(mob, player, STUN_TICKS_BASH);
            Long nextDamageTick = bash.nextDamageTickByEntityId.get(mob.getId());
            if (nextDamageTick == null || gameTime >= nextDamageTick) {
                SKILL_DAMAGE_IN_PROGRESS.add(player.getUUID());
                try {
                    mob.hurt(player.damageSources().playerAttack(player), pushDamage);
                } finally {
                    SKILL_DAMAGE_IN_PROGRESS.remove(player.getUUID());
                }
                bash.nextDamageTickByEntityId.put(mob.getId(), gameTime + 10);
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
        TAUNT_UNTIL_TICK.put(id, gameTime + GATHER_STUN_TICKS);

        // Stun nearby enemies for 2s total (1s cast + 1s after)
        AABB box = player.getBoundingBox().inflate(radius);
        for (Mob mob : level.getEntitiesOfClass(Mob.class, box,
                m -> AllyHelper.isHostileTarget(m, player) && m.distanceToSqr(player) <= radius * radius)) {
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
        for (Mob mob : level.getEntitiesOfClass(Mob.class, box,
                m -> AllyHelper.isHostileTarget(m, player) && m.distanceToSqr(player) <= gather.radius * gather.radius)) {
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
        double statPct = 0.40 + tier.tierIndex() * 0.05;
        double soldierHp = Math.max(12.0, player.getMaxHealth() * statPct);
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

            Vec3 spawn = findSafeSpawn(level, player, i, count, soldier);
            if (spawn == null) {
                soldier.discard();
                continue;
            }
            soldier.setPos(spawn.x, spawn.y, spawn.z);
            soldier.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, ONE_MINUTE_TICKS, 0, false, false));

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
        List<Mob> nearbyEnemies = level.getEntitiesOfClass(Mob.class, aggroArea,
                m -> AllyHelper.isHostileTarget(m, player) && m.distanceToSqr(player) <= 196.0);
        List<Player> nearbyPlayers = level.getEntitiesOfClass(Player.class, aggroArea, LivingEntity::isAlive);

        if (gameTime % 5 == 0) {
            for (Mob enemy : nearbyEnemies) {
                if (getTauntOwner(enemy, gameTime) != null) continue;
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
                    UUID ownerId = getMinionOwner(nearestSoldier);
                    ServerPlayer owner = ownerId == null ? null : level.getServer().getPlayerList().getPlayer(ownerId);
                    if (owner != null) recordEngagement(owner, enemy, gameTime);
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
        recordEngagement(tank, mob, tank.level().getGameTime());
        MOB_TAUNTS.put(mob.getUUID(), new MobTaunt(tank.getUUID(), tank.level().getGameTime() + stunTicks));
        mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, stunTicks, 10, false, true));
        mob.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, stunTicks, 2, false, true));
        mob.getNavigation().stop();
        mob.setTarget(tank);
    }

    private static void enforceMobTaunts(ServerPlayer tank, ServerLevel level, long gameTime) {
        Iterator<Map.Entry<UUID, MobTaunt>> iterator = MOB_TAUNTS.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, MobTaunt> entry = iterator.next();
            MobTaunt taunt = entry.getValue();
            if (gameTime >= taunt.untilTick()) {
                iterator.remove();
                continue;
            }
            if (!taunt.tankId().equals(tank.getUUID())) continue;
            Entity entity = level.getEntity(entry.getKey());
            if (entity instanceof Mob mob && mob.isAlive() && mob.getTarget() != tank) {
                mob.setTarget(tank);
            } else if (!(entity instanceof Mob)) {
                iterator.remove();
            }
        }
    }

    private static boolean isShadowSoldier(Entity entity) {
        return entity.getTags().contains(SHADOW_SOLDIER_TAG);
    }

    private static @Nullable Vec3 findSafeSpawn(ServerLevel level, ServerPlayer player, int index, int count, WitherSkeleton soldier) {
        for (int attempt = 0; attempt < 16; attempt++) {
            double angle = Math.PI * 2.0 * (index / (double) count + attempt / 16.0);
            double radius = attempt < 8 ? 2.5 : 1.5;
            double x = player.getX() + Math.cos(angle) * radius;
            double z = player.getZ() + Math.sin(angle) * radius;
            BlockPos base = BlockPos.containing(x, player.getY(), z);
            for (int dy : new int[]{0, 1, -1}) {
                BlockPos feet = base.offset(0, dy, 0);
                BlockPos floor = feet.below();
                if (!level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) continue;
                double sx = feet.getX() + 0.5;
                double sy = feet.getY();
                double sz = feet.getZ() + 0.5;
                soldier.setPos(sx, sy, sz);
                if (level.noCollision(soldier)) return new Vec3(sx, sy, sz);
            }
        }
        BlockPos feet = player.blockPosition();
        if (level.getBlockState(feet.below()).isFaceSturdy(level, feet.below(), Direction.UP)) {
            soldier.setPos(player.getX(), player.getY(), player.getZ());
            if (level.noCollision(soldier)) return player.position();
        }
        return null;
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
