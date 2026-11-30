package com.tanishk.classesreborn.rpg.classes.healer;

import com.tanishk.classesreborn.item.ModItems;
import com.tanishk.classesreborn.network.SyncRpgDataPayload;
import com.tanishk.classesreborn.rpg.AllyHelper;
import com.tanishk.classesreborn.rpg.ClassStatManager;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.RpgClass;
import com.tanishk.classesreborn.rpg.skill.Skill;
import com.tanishk.classesreborn.rpg.skill.SkillRegistry;
import com.tanishk.classesreborn.rpg.skill.SkillTier;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

public final class HealerSkills {
    public static final String HEAL = "healer_heal";
    public static final String HEALING_CIRCLE = "healer_healing_circle";
    public static final String COOLDOWN_REDUCTION = "healer_cd_reduction";
    public static final String MENDING = "healer_mending";

    private static final int HEAL_CAST_TICKS = 20;
    private static final int CIRCLE_DURATION_TICKS = 200;
    private static final int MENDING_CAST_TICKS = 20;
    private static final int HEAL_COOLDOWN_TICKS = 240;
    private static final int CIRCLE_COOLDOWN_TICKS = 1200;
    private static final int REDUCTION_COOLDOWN_TICKS = 2400;
    private static final int MENDING_COOLDOWN_TICKS = 3600;
    private static final int CIRCLE_RING_INTERVAL_TICKS = 2;

    private static final Map<UUID, SkillRegistry.PendingCast> PENDING_CASTS = new HashMap<>();
    private static final Map<UUID, UUID> PENDING_HEAL_TARGETS = new HashMap<>();
    private static final Map<UUID, HealingCircle> ACTIVE_CIRCLES = new HashMap<>();

    private static final class HealingCircle {
        final ServerLevel level;
        Vec3 center;
        final long endTick;
        final double radius;
        final SkillTier tier;
        long nextPulseTick;
        long nextRingTick;

        HealingCircle(ServerLevel level, Vec3 center, long startTick, double radius, SkillTier tier) {
            this.level = level;
            this.center = center;
            this.endTick = startTick + CIRCLE_DURATION_TICKS;
            this.nextPulseTick = startTick + 20;
            this.nextRingTick = startTick;
            this.radius = radius;
            this.tier = tier;
        }
    }

    private HealerSkills() {}

    public static void register(Consumer<Skill> registrar) {
        registrar.accept(new Skill(HEAL, Component.translatable("skill.classesreborn.healer_heal"), RpgClass.HEALER, 1,
                HEAL_COOLDOWN_TICKS, HealerSkills::beginHealCast));
        registrar.accept(new Skill(HEALING_CIRCLE, Component.translatable("skill.classesreborn.healer_healing_circle"), RpgClass.HEALER, 1,
                CIRCLE_COOLDOWN_TICKS, HealerSkills::castHealingCircle));
        registrar.accept(new Skill(COOLDOWN_REDUCTION, Component.translatable("skill.classesreborn.healer_cd_reduction"), RpgClass.HEALER, 1,
                REDUCTION_COOLDOWN_TICKS, HealerSkills::castCooldownReduction));
        registrar.accept(new Skill(MENDING, Component.translatable("skill.classesreborn.healer_mending"), RpgClass.HEALER, 1,
                MENDING_COOLDOWN_TICKS, HealerSkills::beginMendingCast));
    }

    public static int getPendingHealTicksLeft(UUID playerId, long gameTime) {
        SkillRegistry.PendingCast pending = PENDING_CASTS.get(playerId);
        return pending != null && (HEAL.equals(pending.skillId()) || MENDING.equals(pending.skillId()))
                && gameTime < pending.completeAtGameTime()
                ? (int) Math.min(Integer.MAX_VALUE, pending.completeAtGameTime() - gameTime) : 0;
    }

    public static void setPendingHealTicksLeft(UUID playerId, long gameTime, int ticksLeft) {
        if (ticksLeft > 0) PENDING_CASTS.put(playerId, new SkillRegistry.PendingCast(HEAL, gameTime + ticksLeft));
        else {
            PENDING_CASTS.remove(playerId);
            PENDING_HEAL_TARGETS.remove(playerId);
        }
    }

    public static float computeHealOutput(PlayerRpgData data) {
        int skillLevel = Math.max(1, data.getSkillLevel(HEAL));
        SkillTier tier = SkillTier.fromSkillLevel(skillLevel);
        double multiplier = ClassStatManager.getEffectiveHealingMultiplier(data);
        double skillScale = 1.0 + (skillLevel - 1) * 0.05;
        return (float) ((6.0 + (data.getLevel() - 1) * 0.75) * multiplier * skillScale * tier.getPowerMultiplier());
    }

    public static boolean tryStartHealCast(ServerPlayer player, PlayerRpgData data) {
        int level = Math.max(1, data.getSkillLevel(HEAL));
        return beginHealCast(player, data, level, SkillTier.fromSkillLevel(level));
    }

    public static void tick(ServerPlayer player, PlayerRpgData data, long gameTime) {
        UUID id = player.getUUID();
        SkillRegistry.PendingCast pending = PENDING_CASTS.get(id);
        if (pending != null && HEAL.equals(pending.skillId())) {
            Player target = getPendingHealTarget(player);
            if (target == null || !isValidHealTarget(player, target, 10.0)) {
                PENDING_CASTS.remove(id);
                PENDING_HEAL_TARGETS.remove(id);
                data.clearActiveWindow(HEAL);
                player.displayClientMessage(Component.literal("Heal cast interrupted."), true);
                PacketDistributor.sendToPlayer(player, SyncRpgDataPayload.from(data));
            } else if (gameTime >= pending.completeAtGameTime()) {
                PENDING_CASTS.remove(id);
                PENDING_HEAL_TARGETS.remove(id);
                data.clearActiveWindow(HEAL);
                finishHeal(player, target, data, gameTime);
            }
        } else if (pending != null && MENDING.equals(pending.skillId()) && gameTime >= pending.completeAtGameTime()) {
            PENDING_CASTS.remove(id);
            data.clearActiveWindow(MENDING);
            finishMending(player, data, gameTime);
        }

        tickHealingCircle(player, data, gameTime);
    }

    private static boolean beginHealCast(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (PENDING_CASTS.containsKey(player.getUUID())) return false;
        Player target = findLookedAtTeammate(player, 10.0);
        if (target == null) {
            player.displayClientMessage(Component.literal("No teammate in sight to heal!"), true);
            return false;
        }
        long now = player.level().getGameTime();
        PENDING_HEAL_TARGETS.put(player.getUUID(), target.getUUID());
        PENDING_CASTS.put(player.getUUID(), new SkillRegistry.PendingCast(HEAL, now + HEAL_CAST_TICKS));
        data.startActiveWindow(HEAL, now, HEAL_CAST_TICKS);
        player.displayClientMessage(Component.literal("Casting Heal (1.0s)..."), true);
        return true;
    }

    private static void finishHeal(ServerPlayer caster, Player target, PlayerRpgData data, long gameTime) {
        float amount = computeHealOutput(data);
        applyHealing(target, amount);
        startCooldown(data, HEAL, gameTime, HEAL_COOLDOWN_TICKS);
        caster.getCooldowns().addCooldown(ModItems.HEALER_STAFF.get(), HEAL_COOLDOWN_TICKS);
        ServerLevel level = caster.serverLevel();
        level.sendParticles(ParticleTypes.HEART, target.getX(), target.getY() + target.getBbHeight() + 0.25,
                target.getZ(), 6, 0.35, 0.25, 0.35, 0.02);
        level.playSound(null, target.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 1.0f, 1.3f);
        caster.displayClientMessage(Component.literal("Healed " + target.getName().getString() + "!"), true);
        PacketDistributor.sendToPlayer(caster, SyncRpgDataPayload.from(data));
    }

    private static boolean castHealingCircle(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (!(player.level() instanceof ServerLevel level) || ACTIVE_CIRCLES.containsKey(player.getUUID())) return false;
        long now = level.getGameTime();
        double radius = 4.5 + tier.tierIndex() * 0.5;
        ACTIVE_CIRCLES.put(player.getUUID(), new HealingCircle(level, player.position(), now, radius, tier));
        data.startActiveWindow(HEALING_CIRCLE, now, CIRCLE_DURATION_TICKS);
        level.playSound(null, player.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.8f, 1.25f);
        player.displayClientMessage(Component.literal("Healing Circle deployed (10s)."), true);
        return true;
    }

    private static void tickHealingCircle(ServerPlayer caster, PlayerRpgData data, long gameTime) {
        UUID id = caster.getUUID();
        HealingCircle circle = ACTIVE_CIRCLES.get(id);
        if (circle == null) return;
        if (circle.level != caster.level()) {
            ACTIVE_CIRCLES.remove(id);
            data.clearActiveWindow(HEALING_CIRCLE);
            startCooldown(data, HEALING_CIRCLE, gameTime, CIRCLE_COOLDOWN_TICKS);
            PacketDistributor.sendToPlayer(caster, SyncRpgDataPayload.from(data));
            return;
        }
        circle.center = caster.position();
        if (gameTime >= circle.nextRingTick && gameTime < circle.endTick) {
            spawnDustRing(circle.level, circle.center, circle.radius,
                    new DustParticleOptions(new Vector3f(0x44 / 255.0f, 0xFF / 255.0f, 0x66 / 255.0f), 1.15f), 40);
            circle.nextRingTick = gameTime + CIRCLE_RING_INTERVAL_TICKS;
        }
        if (gameTime >= circle.nextPulseTick && gameTime <= circle.endTick) {
            pulseCircle(caster, circle);
            circle.nextPulseTick += 20;
        }
        if (gameTime >= circle.endTick) {
            ACTIVE_CIRCLES.remove(id);
            data.clearActiveWindow(HEALING_CIRCLE);
            startCooldown(data, HEALING_CIRCLE, gameTime, CIRCLE_COOLDOWN_TICKS);
            PacketDistributor.sendToPlayer(caster, SyncRpgDataPayload.from(data));
        }
    }

    private static void pulseCircle(ServerPlayer caster, HealingCircle circle) {
        double allyAmount = 1.5 * ClassStatManager.getEffectiveHealingMultiplier(PlayerRpgData.get(caster))
                * circle.tier.getPowerMultiplier();
        double radiusSq = circle.radius * circle.radius;
        for (Player target : circle.level.getEntitiesOfClass(Player.class,
                new AABB(circle.center, circle.center).inflate(circle.radius, 2.5, circle.radius), Player::isAlive)) {
            if (Math.abs(target.getY() - circle.center.y) > 2.5) continue;
            double dx = target.getX() - circle.center.x;
            double dz = target.getZ() - circle.center.z;
            if (dx * dx + dz * dz > radiusSq) continue;
            if (target != caster && !AllyHelper.isTeammate(caster, target)) continue;
            double amount = target == caster ? allyAmount * 0.5 : allyAmount;
            applyHealing(target, (float) amount);
            circle.level.sendParticles(ParticleTypes.HEART, target.getX(), target.getY() + target.getBbHeight() + 0.25,
                    target.getZ(), 2, 0.25, 0.2, 0.25, 0.02);
        }
        circle.level.playSound(null, net.minecraft.core.BlockPos.containing(circle.center), SoundEvents.EXPERIENCE_ORB_PICKUP,
                SoundSource.PLAYERS, 0.35f, 1.5f);
    }

    private static boolean castCooldownReduction(ServerPlayer caster, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (!(caster.level() instanceof ServerLevel level)) return false;
        double radius = 8.0 + tier.tierIndex();
        double fraction = 0.20 + tier.tierIndex() * 0.04;
        spawnExpandingDustRings(level, caster.position(), radius,
                new DustParticleOptions(new Vector3f(0x33 / 255.0f, 0xCC / 255.0f, 0xFF / 255.0f), 1.2f), 5);
        AABB area = caster.getBoundingBox().inflate(radius);
        for (Player target : level.getEntitiesOfClass(Player.class, area, Player::isAlive)) {
            if (target == caster || !AllyHelper.isTeammate(caster, target) || target.distanceToSqr(caster) > radius * radius) continue;
            PlayerRpgData targetData = PlayerRpgData.get(target);
            boolean changed = targetData.reduceRemainingCooldowns(COOLDOWN_REDUCTION, level.getGameTime(), fraction, 20);
            if (!changed) continue;
            PacketDistributor.sendToPlayer((ServerPlayer) target, SyncRpgDataPayload.from(targetData));
            level.sendParticles(ParticleTypes.END_ROD, target.getX(), target.getY() + 1.0, target.getZ(), 10, 0.35, 0.5, 0.35, 0.02);
            level.sendParticles(ParticleTypes.ENCHANT, target.getX(), target.getY() + 1.0, target.getZ(), 18, 0.4, 0.6, 0.4, 0.8);
            target.displayClientMessage(Component.literal("Cooldowns reduced!"), true);
        }
        level.playSound(null, caster.blockPosition(), SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 0.8f, 1.15f);
        caster.displayClientMessage(Component.literal("Cooldown Reduction cast."), true);
        return true;
    }

    private static boolean beginMendingCast(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (PENDING_CASTS.containsKey(player.getUUID())) return false;
        long now = player.level().getGameTime();
        PENDING_CASTS.put(player.getUUID(), new SkillRegistry.PendingCast(MENDING, now + MENDING_CAST_TICKS));
        data.startActiveWindow(MENDING, now, MENDING_CAST_TICKS);
        player.displayClientMessage(Component.literal("Channeling Mending (1.0s)..."), true);
        return true;
    }

    private static void finishMending(ServerPlayer caster, PlayerRpgData data, long gameTime) {
        SkillTier tier = SkillTier.fromSkillLevel(Math.max(1, data.getSkillLevel(MENDING)));
        double radius = 8.0 + tier.tierIndex();
        double fraction = 0.15 + tier.tierIndex() * 0.05;
        int repairedPlayers = 0;
        ServerLevel level = caster.serverLevel();
        spawnDustRing(level, caster.position(), radius,
                new DustParticleOptions(new Vector3f(0xFF / 255.0f, 0xD2 / 255.0f, 0x3F / 255.0f), 1.25f), 48);
        for (Player target : level.getEntitiesOfClass(Player.class,
                caster.getBoundingBox().inflate(radius), Player::isAlive)) {
            if (target != caster && (!AllyHelper.isTeammate(caster, target) || target.distanceToSqr(caster) > radius * radius)) continue;
            if (repairEquippedGear(target, fraction) > 0) {
                repairedPlayers++;
                level.sendParticles(ParticleTypes.WAX_ON, target.getX(), target.getY() + 1.0,
                        target.getZ(), 10, 0.45, 0.6, 0.45, 0.02);
                level.sendParticles(ParticleTypes.ELECTRIC_SPARK, target.getX(), target.getY() + 1.0,
                        target.getZ(), 12, 0.4, 0.55, 0.4, 0.04);
            }
        }
        level.playSound(null, caster.blockPosition(), SoundEvents.ANVIL_USE, SoundSource.PLAYERS, 0.8f, 1.1f);
        caster.displayClientMessage(Component.literal("Mending repaired gear for " + repairedPlayers + " player(s)."), true);
        startCooldown(data, MENDING, gameTime, MENDING_COOLDOWN_TICKS);
        PacketDistributor.sendToPlayer(caster, SyncRpgDataPayload.from(data));
    }

    private static int repairEquippedGear(Player player, double fraction) {
        int repaired = 0;
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
                EquipmentSlot.FEET, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND}) {
            ItemStack stack = player.getItemBySlot(slot);
            if (!stack.isDamageableItem() || stack.getDamageValue() <= 0) continue;
            int repair = Math.max(25, (int) Math.round(stack.getMaxDamage() * fraction));
            int newDamage = Math.max(0, stack.getDamageValue() - repair);
            if (newDamage < stack.getDamageValue()) {
                stack.setDamageValue(newDamage);
                repaired++;
            }
        }
        return repaired;
    }

    private static void startCooldown(PlayerRpgData data, String skillId, long gameTime, int ticks) {
        data.startCooldown(skillId, gameTime, ticks);
    }

    private static void spawnDustRing(ServerLevel level, Vec3 center, double radius,
                                      DustParticleOptions dust, int points) {
        for (int i = 0; i < points; i++) {
            double angle = Math.PI * 2.0 * i / points;
            double x = center.x + Math.cos(angle) * radius;
            double z = center.z + Math.sin(angle) * radius;
            level.sendParticles(dust, x, center.y + 0.12, z, 1, 0.0, 0.0, 0.0, 0.0);
        }
    }

    private static void spawnExpandingDustRings(ServerLevel level, Vec3 center, double radius,
                                                DustParticleOptions dust, int bands) {
        for (int band = 1; band <= bands; band++) {
            spawnDustRing(level, center, radius * band / bands, dust, 48);
        }
    }

    private static void applyHealing(Player target, float amount) {
        if (amount <= 0.0f || !target.isAlive()) return;
        target.setHealth(Math.min(target.getMaxHealth(), target.getHealth() + amount));
    }

    private static @Nullable Player getPendingHealTarget(ServerPlayer caster) {
        UUID targetId = PENDING_HEAL_TARGETS.get(caster.getUUID());
        if (targetId == null || caster.getServer() == null) return null;
        return caster.getServer().getPlayerList().getPlayer(targetId);
    }

    private static boolean isValidHealTarget(ServerPlayer caster, Player target, double maxDistance) {
        if (target == caster || !target.isAlive() || target.level() != caster.level()
                || !AllyHelper.isTeammate(caster, target) || caster.distanceToSqr(target) > maxDistance * maxDistance) return false;
        Vec3 eye = caster.getEyePosition();
        HitResult hit = caster.level().clip(new ClipContext(eye, target.getEyePosition(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, caster));
        return hit.getType() != HitResult.Type.BLOCK;
    }

    private static @Nullable Player findLookedAtTeammate(ServerPlayer caster, double maxDistance) {
        Vec3 eyePos = caster.getEyePosition();
        Vec3 look = caster.getLookAngle().normalize();
        AABB search = caster.getBoundingBox().expandTowards(look.scale(maxDistance)).inflate(1.5);
        Player best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (Player candidate : caster.level().getEntitiesOfClass(Player.class, search,
                player -> player != caster && player.isAlive() && AllyHelper.isTeammate(caster, player))) {
            Vec3 toCenter = candidate.position().add(0.0, candidate.getBbHeight() * 0.5, 0.0).subtract(eyePos);
            double dist = toCenter.length();
            if (dist < 0.25 || dist > maxDistance) continue;
            Vec3 direction = toCenter.scale(1.0 / dist);
            double dot = look.dot(direction);
            if (dot < 0.97) continue;
            HitResult hit = caster.level().clip(new ClipContext(eyePos, candidate.getEyePosition(),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster));
            if (hit.getType() == HitResult.Type.BLOCK) continue;
            double score = dist + (1.0 - dot) * 20.0;
            if (score < bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        return best;
    }
}
