package com.tanishk.classesreborn.rpg.classes.assassin;

import com.tanishk.classesreborn.network.SyncRpgDataPayload;
import com.tanishk.classesreborn.rpg.AllyHelper;
import com.tanishk.classesreborn.rpg.ClassStatManager;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.RpgClass;
import com.tanishk.classesreborn.rpg.skill.Skill;
import com.tanishk.classesreborn.rpg.skill.SkillRegistry;
import com.tanishk.classesreborn.rpg.skill.SkillTier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;

public final class AssassinSkills {
    public static final String INVISIBILITY = "assassin_invisibility";
    public static final String WATCH_YOUR_BACK = "assassin_watch_your_back";
    public static final String DISENGAGE = "assassin_disengage";
    public static final String BARRAGE = "assassin_barrage";

    private static final int INVISIBILITY_COOLDOWN_TICKS = 400;
    private static final int INVISIBILITY_BASE_TICKS = 240;
    private static final int WATCH_COOLDOWN_TICKS = 300;
    private static final int DISENGAGE_COOLDOWN_TICKS = 360;
    private static final int DISENGAGE_IFRAME_TICKS = 8;
    private static final int BARRAGE_DURATION_TICKS = 20;
    private static final int BARRAGE_COOLDOWN_TICKS = 1200;
    private static final String[] DAGGER_PATH_PARTS = {"dagger", "knife", "dirk"};

    private static final Map<UUID, Long> STEALTH_UNTIL_TICK = new HashMap<>();
    private static final Map<UUID, Long> DODGE_IFRAME_UNTIL_TICK = new HashMap<>();
    private static final Map<UUID, BarrageState> ACTIVE_BARRAGES = new HashMap<>();
    private static final Map<UUID, TargetRotationLock> TARGET_ROTATION_LOCKS = new HashMap<>();
    private static final Map<UUID, BackstabInfo> BACKSTAB_KILLS = new HashMap<>();
    private static final Set<UUID> BARRAGE_DAMAGE_IN_PROGRESS = new HashSet<>();
    private static Boolean daggerWeaponInstalled;

    private record BarrageState(long startTick, long endTick, int slashCount, int slashesDone) {
        BarrageState withSlashesDone(int done) {
            return new BarrageState(startTick, endTick, slashCount, done);
        }
    }

    private record TargetRotationLock(ResourceKey<Level> dimension, float yaw, float pitch, long endTick) {}
    private record BackstabInfo(UUID attackerId, long expiresAtTick) {}

    private AssassinSkills() {}

    public static void register(Consumer<Skill> registrar) {
        registrar.accept(new Skill(INVISIBILITY, Component.translatable("skill.classesreborn.assassin_invisibility"),
                RpgClass.ASSASSIN, 1, INVISIBILITY_COOLDOWN_TICKS, AssassinSkills::castInvisibility));
        registrar.accept(new Skill(WATCH_YOUR_BACK, Component.translatable("skill.classesreborn.assassin_watch_your_back"),
                RpgClass.ASSASSIN, 1, WATCH_COOLDOWN_TICKS, AssassinSkills::castWatchYourBack));
        registrar.accept(new Skill(DISENGAGE, Component.translatable("skill.classesreborn.assassin_disengage"),
                RpgClass.ASSASSIN, 1, DISENGAGE_COOLDOWN_TICKS, AssassinSkills::castDisengage));
        registrar.accept(new Skill(BARRAGE, Component.translatable("skill.classesreborn.assassin_barrage"),
                RpgClass.ASSASSIN, 1, BARRAGE_COOLDOWN_TICKS, AssassinSkills::castBarrage));
    }

    public static boolean isStealthed(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(STEALTH_UNTIL_TICK, playerId, gameTime) > 0;
    }

    public static int getStealthTicksLeft(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(STEALTH_UNTIL_TICK, playerId, gameTime);
    }

    public static void setStealthTicksLeft(UUID playerId, long gameTime, int ticksLeft) {
        SkillRegistry.setUntil(STEALTH_UNTIL_TICK, playerId, gameTime, ticksLeft);
    }

    public static boolean hasDodgeIFrame(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(DODGE_IFRAME_UNTIL_TICK, playerId, gameTime) > 0;
    }

    public static boolean isBarrageDamageInProgress(UUID playerId) {
        return BARRAGE_DAMAGE_IN_PROGRESS.contains(playerId);
    }

    public static void onPlayerMeleeAttack(ServerPlayer attacker, PlayerRpgData data, LivingIncomingDamageEvent event) {
        if (data.getSelectedClass() != RpgClass.ASSASSIN || BARRAGE_DAMAGE_IN_PROGRESS.contains(attacker.getUUID())) return;
        LivingEntity target = event.getEntity();
        long gameTime = attacker.level().getGameTime();

        float amount = event.getAmount();
        boolean ambush = isStealthed(attacker.getUUID(), gameTime);
        if (ambush) {
            amount *= 1.35f;
            breakStealth(attacker, data, gameTime, true);
        }

        if (AllyHelper.isHostileTarget(target, attacker)) {
            amount += getDaggerProficiencyBonus(attacker, data);
            if (isBackstab(attacker, target)) {
                amount *= getBackstabMultiplier(data);
                BACKSTAB_KILLS.put(target.getUUID(), new BackstabInfo(attacker.getUUID(), gameTime + 2));
            }
        }
        event.setAmount(Math.min(38.0f, amount));
    }

    public static void onTargetKilled(ServerPlayer killer, LivingEntity target, long gameTime) {
        if (PlayerRpgData.get(killer).getSelectedClass() != RpgClass.ASSASSIN) return;
        BackstabInfo info = BACKSTAB_KILLS.remove(target.getUUID());
        if (info == null || !info.attackerId().equals(killer.getUUID()) || gameTime > info.expiresAtTick()) return;
        float health = Math.min(killer.getMaxHealth(), killer.getHealth() + 2.5f);
        killer.setHealth(health);
        killer.serverLevel().sendParticles(ParticleTypes.HEART, killer.getX(), killer.getY() + 1.0, killer.getZ(),
                4, 0.3, 0.35, 0.3, 0.02);
    }

    public static void tick(ServerPlayer player, PlayerRpgData data, long gameTime) {
        tickStealth(player, data, gameTime);
        tickBarrage(player, data, gameTime);
        tickTargetRotationLocks(player, gameTime);
        if (!hasDodgeIFrame(player.getUUID(), gameTime)) DODGE_IFRAME_UNTIL_TICK.remove(player.getUUID());
        BACKSTAB_KILLS.entrySet().removeIf(entry -> gameTime > entry.getValue().expiresAtTick());
    }

    private static void tickStealth(ServerPlayer player, PlayerRpgData data, long gameTime) {
        long endTick = data.getActiveWindowEndTick(INVISIBILITY);
        if (endTick <= 0 || gameTime < endTick) return;
        finishStealth(player, data, gameTime, false);
        PacketDistributor.sendToPlayer(player, SyncRpgDataPayload.from(data));
    }

    private static void tickBarrage(ServerPlayer player, PlayerRpgData data, long gameTime) {
        UUID id = player.getUUID();
        BarrageState state = ACTIVE_BARRAGES.get(id);
        if (state == null) return;
        int elapsed = (int) Math.max(0L, Math.min(BARRAGE_DURATION_TICKS, gameTime - state.startTick()));
        int due = elapsed * state.slashCount() / BARRAGE_DURATION_TICKS;
        int done = state.slashesDone();
        while (done < due) {
            boolean ambush = isStealthed(id, gameTime);
            if (performBarrageSlash(player, data, gameTime, ambush)) {
                if (ambush) breakStealth(player, data, gameTime, true);
            }
            done++;
        }
        ACTIVE_BARRAGES.put(id, state.withSlashesDone(done));

        if (gameTime >= state.endTick()) {
            ACTIVE_BARRAGES.remove(id);
            data.clearActiveWindow(BARRAGE);
            data.startCooldown(BARRAGE, gameTime, BARRAGE_COOLDOWN_TICKS);
            PacketDistributor.sendToPlayer(player, SyncRpgDataPayload.from(data));
        }
    }

    private static boolean performBarrageSlash(ServerPlayer attacker, PlayerRpgData data, long gameTime, boolean ambush) {
        ServerLevel level = attacker.serverLevel();
        Vec3 look = attacker.getLookAngle();
        Vec3 horizontalLook = new Vec3(look.x, 0.0, look.z);
        if (horizontalLook.lengthSqr() < 1.0E-5) return false;
        Vec3 direction = horizontalLook.normalize();
        AABB area = attacker.getBoundingBox().inflate(3.2, 1.0, 3.2);
        List<LivingEntity> targets = level.getEntitiesOfClass(LivingEntity.class, area,
                target -> AllyHelper.isHostileTarget(target, attacker) && isInBarrageCone(attacker, target, direction));
        if (targets.isEmpty()) return false;

        double weaponDamage = Math.max(0.0, attacker.getAttributeValue(Attributes.ATTACK_DAMAGE)
                + getDaggerProficiencyBonus(attacker, data));
        for (LivingEntity target : targets) {
            float enchantedWeaponDamage = EnchantmentHelper.modifyDamage(level, attacker.getMainHandItem(), target,
                    attacker.damageSources().playerAttack(attacker), (float) weaponDamage);
            float damage = enchantedWeaponDamage * 0.35f;
            boolean backstab = isBackstab(attacker, target);
            if (backstab) {
                damage *= getBackstabMultiplier(data);
                BACKSTAB_KILLS.put(target.getUUID(), new BackstabInfo(attacker.getUUID(), gameTime + 2));
            }
            if (ambush) damage *= 1.35f;

            target.invulnerableTime = 0;
            BARRAGE_DAMAGE_IN_PROGRESS.add(attacker.getUUID());
            try {
                target.hurt(attacker.damageSources().playerAttack(attacker), damage);
            } finally {
                BARRAGE_DAMAGE_IN_PROGRESS.remove(attacker.getUUID());
            }
            level.sendParticles(ParticleTypes.SWEEP_ATTACK, target.getX(), target.getY() + target.getBbHeight() * 0.55,
                    target.getZ(), 1, 0.15, 0.2, 0.15, 0.0);
            level.playSound(null, target.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.55f, 1.35f);
        }
        return true;
    }

    private static boolean isInBarrageCone(ServerPlayer attacker, LivingEntity target, Vec3 direction) {
        Vec3 toTarget = target.position().subtract(attacker.position());
        Vec3 horizontal = new Vec3(toTarget.x, 0.0, toTarget.z);
        double distanceSq = horizontal.lengthSqr();
        if (distanceSq < 0.01 || distanceSq > 3.2 * 3.2) return false;
        return direction.dot(horizontal.normalize()) >= 0.25;
    }

    private static boolean castInvisibility(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        long gameTime = player.serverLevel().getGameTime();
        if (data.isSkillActive(INVISIBILITY, gameTime)) return false;
        int duration = (int) Math.round((INVISIBILITY_BASE_TICKS + Math.min(100, (data.getLevel() - 1) * 6)
                + (skillLevel - 1) * 8) * Math.sqrt(tier.getPowerMultiplier()));
        STEALTH_UNTIL_TICK.put(player.getUUID(), gameTime + duration);
        data.startActiveWindow(INVISIBILITY, gameTime, duration);
        player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, duration, 0, false, false));
        player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, duration, 0, false, false));

        AABB area = player.getBoundingBox().inflate(14.0 + tier.tierIndex());
        for (Mob mob : player.serverLevel().getEntitiesOfClass(Mob.class, area,
                target -> target.getTarget() == player && AllyHelper.isHostileTarget(target, player))) {
            mob.setTarget(null);
        }
        ServerLevel level = player.serverLevel();
        level.playSound(null, player.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.7f, 1.4f);
        level.sendParticles(ParticleTypes.SMOKE, player.getX(), player.getY() + 1.0, player.getZ(), 12, 0.3, 0.4, 0.3, 0.02);
        player.displayClientMessage(Component.literal("Vanished! (" + tier.getDisplayName() + " Lv." + skillLevel + ")"), true);
        return true;
    }

    private static boolean castWatchYourBack(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        double range = tier.ordinal() >= SkillTier.MYTHIC.ordinal() ? 18.0
                : tier.ordinal() >= SkillTier.RARE.ordinal() ? 16.0 : 14.0;
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        EntityHitResult hit = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(
                player, eye, eye.add(look.scale(range)), player.getBoundingBox().expandTowards(look.scale(range)).inflate(1.5),
                entity -> entity instanceof LivingEntity target && AllyHelper.isHostileTarget(target, player), range * range);
        if (hit == null || !(hit.getEntity() instanceof LivingEntity target)) {
            player.displayClientMessage(Component.literal("No hostile target in sight to blink behind!"), true);
            return false;
        }
        if (player.serverLevel().clip(new ClipContext(eye, target.getEyePosition(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.BLOCK) {
            player.displayClientMessage(Component.literal("Target is blocked from view!"), true);
            return false;
        }

        Vec3 destination = findSafeBlinkDestination(player, target);
        if (destination == null) {
            player.displayClientMessage(Component.literal("No safe space behind that target!"), true);
            return false;
        }
        Vec3 destinationEye = new Vec3(destination.x, destination.y + player.getEyeHeight(), destination.z);
        Vec3 toTarget = target.getEyePosition().subtract(destinationEye);
        double horizontalDistance = Math.sqrt(toTarget.x * toTarget.x + toTarget.z * toTarget.z);
        float yaw = (float) Math.toDegrees(Math.atan2(-toTarget.x, toTarget.z));
        float pitch = (float) Math.toDegrees(Math.atan2(-toTarget.y, horizontalDistance));
        Vec3 origin = player.position();
        ServerLevel level = player.serverLevel();
        player.teleportTo(level, destination.x, destination.y, destination.z, Set.of(), yaw, pitch);
        player.fallDistance = 0.0f;
        player.setDeltaMovement(Vec3.ZERO);

        long gameTime = player.serverLevel().getGameTime();
        target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 10, 9, false, true));
        TARGET_ROTATION_LOCKS.put(target.getUUID(), new TargetRotationLock(player.serverLevel().dimension(),
                target.getYRot(), target.getXRot(), gameTime + 10));
        level.playSound(null, origin.x, origin.y, origin.z, SoundEvents.ENDERMAN_TELEPORT,
                SoundSource.PLAYERS, 0.8f, 1.4f);
        level.playSound(null, player.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.8f, 1.4f);
        level.sendParticles(ParticleTypes.LARGE_SMOKE, origin.x, origin.y + 0.6, origin.z, 12, 0.35, 0.45, 0.35, 0.03);
        level.sendParticles(ParticleTypes.PORTAL, player.getX(), player.getY() + 1.0, player.getZ(), 18, 0.4, 0.5, 0.4, 0.1);
        return true;
    }

    private static @Nullable Vec3 findSafeBlinkDestination(ServerPlayer player, LivingEntity target) {
        ServerLevel level = player.serverLevel();
        Vec3 targetFacing = new Vec3(target.getLookAngle().x, 0.0, target.getLookAngle().z);
        if (targetFacing.lengthSqr() < 1.0E-5) targetFacing = new Vec3(0.0, 0.0, 1.0);
        targetFacing = targetFacing.normalize();
        List<Vec3> candidates = new ArrayList<>();
        candidates.add(new Vec3(target.getX() - targetFacing.x * 1.5, target.getY(), target.getZ() - targetFacing.z * 1.5));
        for (int i = 0; i < 8; i++) {
            double angle = Math.PI * 2.0 * i / 8.0;
            candidates.add(new Vec3(target.getX() + Math.cos(angle) * 1.8, target.getY(),
                    target.getZ() + Math.sin(angle) * 1.8));
        }

        for (Vec3 candidate : candidates) {
            for (int dy : new int[]{0, 1, -1}) {
                double x = candidate.x;
                double y = Math.floor(candidate.y) + dy;
                double z = candidate.z;
                BlockPos feet = BlockPos.containing(x, y, z);
                if (!level.hasChunkAt(feet) || y <= level.getMinBuildHeight() + 1) continue;
                BlockPos floorPos = feet.below();
                if (!level.getBlockState(floorPos).isFaceSturdy(level, floorPos, Direction.UP)) continue;
                BlockState feetState = level.getBlockState(feet);
                BlockState headState = level.getBlockState(feet.above());
                if (!feetState.getCollisionShape(level, feet).isEmpty()
                        || !headState.getCollisionShape(level, feet.above()).isEmpty()
                        || feetState.getFluidState().is(Fluids.LAVA)
                        || headState.getFluidState().is(Fluids.LAVA)) continue;
                AABB destinationBox = player.getBoundingBox().move(x - player.getX(), y - player.getY(), z - player.getZ());
                if (level.getBlockCollisions(player, destinationBox).iterator().hasNext()) continue;
                return new Vec3(x, y, z);
            }
        }
        return null;
    }

    private static boolean castDisengage(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        ServerLevel level = player.serverLevel();
        long gameTime = level.getGameTime();
        SkillRegistry.MoveInput input = SkillRegistry.getLastMoveInput(player.getUUID(), 0.0f, 0.0f);
        double yaw = Math.toRadians(player.getYRot());
        double forwardX = -Math.sin(yaw);
        double forwardZ = Math.cos(yaw);
        double rightX = Math.cos(yaw);
        double rightZ = Math.sin(yaw);
        double dx = forwardX * input.forward() + rightX * input.strafe();
        double dz = forwardZ * input.forward() + rightZ * input.strafe();
        Vec3 direction = new Vec3(dx, 0.0, dz);
        if (direction.lengthSqr() < 0.01) direction = new Vec3(-forwardX, 0.0, -forwardZ);
        else direction = direction.normalize();

        player.setDeltaMovement(direction.x * 1.25, 0.28, direction.z * 1.25);
        player.hurtMarked = true;
        player.fallDistance = 0.0f;
        SkillRegistry.setUntil(DODGE_IFRAME_UNTIL_TICK, player.getUUID(), gameTime, DISENGAGE_IFRAME_TICKS);

        AABB smokeArea = player.getBoundingBox().inflate(3.5);
        for (Mob mob : level.getEntitiesOfClass(Mob.class, smokeArea,
                target -> AllyHelper.isHostileTarget(target, player) && target.distanceToSqr(player) <= 3.5 * 3.5)) {
            mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 50, 1, false, true));
            mob.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 50, 0, false, true));
            mob.setTarget(null);
        }
        level.playSound(null, player.blockPosition(), SoundEvents.WIND_CHARGE_THROW, SoundSource.PLAYERS, 0.8f, 1.1f);
        level.sendParticles(ParticleTypes.LARGE_SMOKE, player.getX(), player.getY() + 0.2, player.getZ(),
                24, 0.7, 0.25, 0.7, 0.03);
        level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, player.getX(), player.getY() + 0.5, player.getZ(),
                18, 0.7, 0.5, 0.7, 0.02);
        player.displayClientMessage(Component.literal("Disengage!"), true);
        return true;
    }

    private static boolean castBarrage(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        long gameTime = player.serverLevel().getGameTime();
        if (ACTIVE_BARRAGES.containsKey(player.getUUID())) return false;
        int slashCount = 5 + (tier.tierIndex() + 1) / 2;
        if (ClassStatManager.getEffectiveAttackSpeedBonus(data) >= 0.50) slashCount++;
        ACTIVE_BARRAGES.put(player.getUUID(), new BarrageState(gameTime, gameTime + BARRAGE_DURATION_TICKS, slashCount, 0));
        data.startActiveWindow(BARRAGE, gameTime, BARRAGE_DURATION_TICKS);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 1.0f, 1.5f);
        player.serverLevel().sendParticles(ParticleTypes.SWEEP_ATTACK, player.getX(), player.getY() + 1.0,
                player.getZ(), 8, 0.6, 0.5, 0.6, 0.02);
        player.displayClientMessage(Component.literal("Barrage! " + slashCount + " slashes over 1s."), true);
        return true;
    }

    private static void breakStealth(ServerPlayer player, PlayerRpgData data, long gameTime, boolean ambush) {
        finishStealth(player, data, gameTime, ambush);
        PacketDistributor.sendToPlayer(player, SyncRpgDataPayload.from(data));
    }

    private static void finishStealth(ServerPlayer player, PlayerRpgData data, long gameTime, boolean ambush) {
        STEALTH_UNTIL_TICK.remove(player.getUUID());
        player.removeEffect(MobEffects.INVISIBILITY);
        player.removeEffect(MobEffects.MOVEMENT_SPEED);
        data.clearActiveWindow(INVISIBILITY);
        data.startCooldown(INVISIBILITY, gameTime, INVISIBILITY_COOLDOWN_TICKS);
        if (ambush) {
            ServerLevel level = player.serverLevel();
            level.sendParticles(ParticleTypes.SMOKE, player.getX(), player.getY() + 1.0, player.getZ(), 8, 0.25, 0.3, 0.25, 0.02);
            level.playSound(null, player.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.55f, 1.65f);
        }
    }

    private static void tickTargetRotationLocks(ServerPlayer player, long gameTime) {
        ServerLevel level = player.serverLevel();
        Iterator<Map.Entry<UUID, TargetRotationLock>> iterator = TARGET_ROTATION_LOCKS.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, TargetRotationLock> entry = iterator.next();
            TargetRotationLock lock = entry.getValue();
            if (gameTime >= lock.endTick()) {
                iterator.remove();
                continue;
            }
            if (!lock.dimension().equals(level.dimension())) continue;
            Entity entity = level.getEntity(entry.getKey());
            if (!(entity instanceof LivingEntity target) || !target.isAlive()) {
                iterator.remove();
                continue;
            }
            target.setYRot(lock.yaw());
            target.yRotO = lock.yaw();
            target.setXRot(lock.pitch());
            target.xRotO = lock.pitch();
            if (target instanceof Mob mob) {
                mob.setYHeadRot(lock.yaw());
                mob.setYBodyRot(lock.yaw());
            }
        }
    }

    private static boolean isBackstab(ServerPlayer attacker, LivingEntity target) {
        Vec3 targetForward = new Vec3(target.getLookAngle().x, 0.0, target.getLookAngle().z);
        Vec3 attackerToTarget = new Vec3(target.getX() - attacker.getX(), 0.0, target.getZ() - attacker.getZ());
        if (targetForward.lengthSqr() < 1.0E-5 || attackerToTarget.lengthSqr() < 1.0E-5) return false;
        return targetForward.normalize().dot(attackerToTarget.normalize()) > 0.35;
    }

    private static float getBackstabMultiplier(PlayerRpgData data) {
        return (float) (1.40 + Math.min(0.10, Math.max(0, data.getLevel() - 1) * 0.005));
    }

    private static float getDaggerProficiencyBonus(ServerPlayer player, PlayerRpgData data) {
        ItemStack weapon = player.getMainHandItem();
        String path = BuiltInRegistries.ITEM.getKey(weapon.getItem()).getPath().toLowerCase(Locale.ROOT);
        if (isDaggerPath(path)) return (float) (2.0 + Math.min(3.5, Math.max(0, data.getLevel() - 1) * 0.2));
        if (weapon.is(ItemTags.SWORDS) && !hasDaggerWeaponInstalled()) return 1.0f;
        return 0.0f;
    }

    /** Used by the stat manager to apply the dagger's extra swing speed while it is held. */
    public static boolean isDaggerWeapon(ItemStack weapon) {
        if (weapon == null || weapon.isEmpty()) return false;
        String path = BuiltInRegistries.ITEM.getKey(weapon.getItem()).getPath().toLowerCase(Locale.ROOT);
        return isDaggerPath(path);
    }

    private static boolean isDaggerPath(String path) {
        for (String part : DAGGER_PATH_PARTS) if (path.contains(part)) return true;
        return false;
    }

    private static boolean hasDaggerWeaponInstalled() {
        if (daggerWeaponInstalled != null) return daggerWeaponInstalled;
        daggerWeaponInstalled = false;
        for (net.minecraft.resources.ResourceLocation key : BuiltInRegistries.ITEM.keySet()) {
            if (isDaggerPath(key.getPath().toLowerCase(Locale.ROOT))) {
                daggerWeaponInstalled = true;
                break;
            }
        }
        return daggerWeaponInstalled;
    }
}
