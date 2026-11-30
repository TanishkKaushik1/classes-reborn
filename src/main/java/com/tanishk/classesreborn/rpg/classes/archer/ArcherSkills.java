package com.tanishk.classesreborn.rpg.classes.archer;

import com.tanishk.classesreborn.network.PlaySkillAnimationPayload;
import com.tanishk.classesreborn.network.SyncRpgDataPayload;
import com.tanishk.classesreborn.rpg.AllyHelper;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.RpgClass;
import com.tanishk.classesreborn.rpg.skill.Skill;
import com.tanishk.classesreborn.rpg.skill.SkillRegistry;
import com.tanishk.classesreborn.rpg.skill.SkillTier;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.entity.projectile.SpectralArrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class ArcherSkills {
    public static final String DASH = "archer_dash";
    public static final String MARK = "archer_mark";
    public static final String LEAP = "archer_leap";
    public static final String ARROW_BARRAGE = "archer_arrow_barrage";

    private static final int TWO_MINUTES_TICKS = 2400;
    private static final int ONE_MINUTE_TICKS = 1200;
    private static final int LEAP_RECAST_DELAY_TICKS = 75;
    private static final int MARK_DURATION_TICKS = 360;
    private static final int MARK_COOLDOWN_TICKS = 440;
    private static final int MARK_SLIDE_TICKS = 13;
    private static final double MARK_SLIDE_MAX_DISTANCE = 10.5;
    private static final int MARK_IFRAME_TICKS = 13;
    private static final int BARRAGE_WINDOW_TICKS = 300;
    private static final int BARRAGE_RAIN_DURATION_TICKS = 40;
    private static final String MARK_SLIDE_ANIMATION = "slide";
    private static final String BARRAGE_RAIN_ARROW_TAG = "classesreborn_arrow_barrage_rain";

    public record MarkedInfo(UUID archerId, long expiresAtTick, float damageMultiplier) {}

    private record BarrageRainZone(
            UUID archerId,
            ResourceKey<Level> dimension,
            Vec3 center,
            ItemStack arrowStack,
            ItemStack weaponStack,
            double baseDamage,
            boolean crit,
            long endTick,
            int intervalTicks,
            double radius
    ) {}

    private static final Map<UUID, Long> DASH_BOOST_UNTIL_TICK = new HashMap<>();
    private static final Map<UUID, Long> MARK_IFRAME_UNTIL_TICK = new HashMap<>();
    private static final Map<UUID, MarkSlideState> ACTIVE_MARK_SLIDES = new HashMap<>();
    private static final Map<UUID, MarkedInfo> MARKED_TARGETS = new HashMap<>();
    private static final Map<UUID, Integer> BARRAGE_POWER_TIER = new HashMap<>();
    private static final Map<UUID, Integer> BARRAGE_ARROW_POWER_TIER = new HashMap<>();
    private static final Set<UUID> PRIMED_BARRAGE_ARROWS = ConcurrentHashMap.newKeySet();
    private static final List<BarrageRainZone> ACTIVE_BARRAGE_ZONES = new ArrayList<>();

    private static final class MarkSlideState {
        final ResourceKey<Level> dimension;
        final double directionX;
        final double directionZ;
        double totalDistance;
        final double startY;
        final long startTick;
        final long endTick;
        final boolean previousNoPhysics;
        double movedDistance;

        MarkSlideState(ServerPlayer player, double directionX, double directionZ, double totalDistance, long startTick) {
            this.dimension = player.level().dimension();
            this.directionX = directionX;
            this.directionZ = directionZ;
            this.totalDistance = totalDistance;
            this.startY = player.getY();
            this.startTick = startTick;
            this.endTick = startTick + MARK_SLIDE_TICKS;
            this.previousNoPhysics = player.noPhysics;
        }
    }

    private ArcherSkills() {
    }

    public static void register(Consumer<Skill> registrar) {
        registrar.accept(new Skill(DASH, RpgClass.ARCHER, 1, 70, ArcherSkills::castDash));
        registrar.accept(new Skill(MARK, RpgClass.ARCHER, 1, MARK_COOLDOWN_TICKS, ArcherSkills::castMark));
        registrar.accept(new Skill(LEAP, RpgClass.ARCHER, 1, ONE_MINUTE_TICKS, ArcherSkills::castLeap));
        registrar.accept(new Skill(ARROW_BARRAGE, RpgClass.ARCHER, 1, 400, ArcherSkills::castArrowBarrage));
    }

    public static boolean hasDashBoost(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(DASH_BOOST_UNTIL_TICK, playerId, gameTime) > 0;
    }

    public static int getDashBoostTicksLeft(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(DASH_BOOST_UNTIL_TICK, playerId, gameTime);
    }

    public static void setDashBoostTicksLeft(UUID playerId, long gameTime, int ticksLeft) {
        SkillRegistry.setUntil(DASH_BOOST_UNTIL_TICK, playerId, gameTime, ticksLeft);
    }

    public static boolean hasMarkIFrame(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(MARK_IFRAME_UNTIL_TICK, playerId, gameTime) > 0;
    }

    public static float getMarkedDamageMultiplier(UUID targetId, UUID attackerId, long gameTime) {
        MarkedInfo info = MARKED_TARGETS.get(targetId);
        if (info == null || gameTime >= info.expiresAtTick()) {
            MARKED_TARGETS.remove(targetId);
            return 1.0f;
        }
        return info.archerId().equals(attackerId) ? info.damageMultiplier() : 1.0f;
    }

    public static void primeBarrageArrow(ServerPlayer player, PlayerRpgData data, AbstractArrow arrow, long gameTime) {
        if (!data.isSkillActive(ARROW_BARRAGE, gameTime)) {
            BARRAGE_POWER_TIER.remove(player.getUUID());
            return;
        }
        data.clearActiveWindow(ARROW_BARRAGE);
        PRIMED_BARRAGE_ARROWS.add(arrow.getUUID());
        BARRAGE_ARROW_POWER_TIER.put(arrow.getUUID(), BARRAGE_POWER_TIER.getOrDefault(player.getUUID(), 0));
        BARRAGE_POWER_TIER.remove(player.getUUID());
        PacketDistributor.sendToPlayer(player, SyncRpgDataPayload.from(data));
    }

    public static boolean tryTriggerBarrageImpact(AbstractArrow arrow, Vec3 impactPos) {
        if (!PRIMED_BARRAGE_ARROWS.remove(arrow.getUUID())) {
            return false;
        }
        if (!(arrow.level() instanceof ServerLevel level) || !(arrow.getOwner() instanceof ServerPlayer archer)) {
            return false;
        }

        int powerTier = BARRAGE_ARROW_POWER_TIER.getOrDefault(arrow.getUUID(), 0);
        BARRAGE_ARROW_POWER_TIER.remove(arrow.getUUID());

        ItemStack templateStack = arrow.getPickupItemStackOrigin().copy();
        if (templateStack.isEmpty()) {
            templateStack = new ItemStack(arrow instanceof SpectralArrow ? Items.SPECTRAL_ARROW : Items.ARROW);
        }
        templateStack.setCount(1);

        ItemStack weaponStack = arrow.getWeaponItem();
        if (weaponStack == null || weaponStack.isEmpty()) {
            ItemStack held = archer.getMainHandItem();
            weaponStack = new ItemStack(held.getItem() instanceof CrossbowItem ? Items.CROSSBOW : Items.BOW);
        } else {
            weaponStack = weaponStack.copy();
            weaponStack.setCount(1);
        }

        int intervalTicks = powerTier > 0 ? 2 : 3;
        double radius = powerTier > 0 ? 3.2 : 2.6;
        double rainBaseDamage = Math.max(1.2, arrow.getBaseDamage() * 0.45);
        long gameTime = level.getGameTime();

        ACTIVE_BARRAGE_ZONES.add(new BarrageRainZone(
                archer.getUUID(),
                level.dimension(),
                impactPos,
                templateStack,
                weaponStack,
                rainBaseDamage,
                arrow.isCritArrow(),
                gameTime + BARRAGE_RAIN_DURATION_TICKS,
                intervalTicks,
                radius
        ));

        level.playSound(null, impactPos.x, impactPos.y, impactPos.z,
                SoundEvents.ARROW_SHOOT, SoundSource.PLAYERS, 1.1f, 0.85f);
        level.sendParticles(ParticleTypes.CLOUD, impactPos.x, impactPos.y + 0.5, impactPos.z,
                16, 1.2, 0.25, 1.2, 0.03);
        return true;
    }

    public static boolean isBarrageArrow(AbstractArrow arrow) {
        return arrow.getTags().contains(BARRAGE_RAIN_ARROW_TAG) || PRIMED_BARRAGE_ARROWS.contains(arrow.getUUID());
    }

    public static boolean shouldCancelBarrageFriendlyHit(AbstractArrow arrow, LivingEntity target) {
        return isBarrageArrow(arrow) && arrow.getOwner() instanceof ServerPlayer archer
                && AllyHelper.isAlliedOrMinion(target, archer);
    }

    public static void tick(ServerPlayer player, PlayerRpgData data, long gameTime) {
        tickMarkSlide(player, gameTime);
        if (!hasDashBoost(player.getUUID(), gameTime)) {
            DASH_BOOST_UNTIL_TICK.remove(player.getUUID());
        }
        if (hasMarkIFrame(player.getUUID(), gameTime)) {
            if (player.level() instanceof ServerLevel level) {
                level.sendParticles(ParticleTypes.CLOUD, player.getX(), player.getY() + 0.15, player.getZ(), 2, 0.15, 0.05, 0.15, 0.01);
            }
        } else {
            MARK_IFRAME_UNTIL_TICK.remove(player.getUUID());
        }

        if (!MARKED_TARGETS.isEmpty() && player.level() instanceof ServerLevel level) {
            for (AbstractArrow arrow : level.getEntitiesOfClass(AbstractArrow.class, player.getBoundingBox().inflate(48.0),
                    a -> a.isAlive() && !a.onGround() && player.equals(a.getOwner()))) {
                LivingEntity nearestMarked = null;
                double bestDistSq = 12.25;
                for (LivingEntity candidate : level.getEntitiesOfClass(LivingEntity.class, arrow.getBoundingBox().inflate(5.5),
                        e -> AllyHelper.isHostileTarget(e, player) && MARKED_TARGETS.containsKey(e.getUUID()))) {
                    MarkedInfo info = MARKED_TARGETS.get(candidate.getUUID());
                    if (info != null && gameTime < info.expiresAtTick() && info.archerId().equals(player.getUUID())) {
                        double dSq = arrow.distanceToSqr(candidate);
                        if (dSq < bestDistSq) {
                            bestDistSq = dSq;
                            nearestMarked = candidate;
                        }
                    }
                }
                if (nearestMarked != null) {
                    Vec3 vel = arrow.getDeltaMovement();
                    double speed = vel.length();
                    if (speed > 0.2) {
                        Vec3 toTarget = nearestMarked.getEyePosition().subtract(arrow.position()).normalize().scale(speed);
                        Vec3 steered = vel.lerp(toTarget, 0.22).normalize().scale(speed);
                        arrow.setDeltaMovement(steered);
                    }
                }
            }
        }

        if (!data.isSkillActive(ARROW_BARRAGE, gameTime)) {
            BARRAGE_POWER_TIER.remove(player.getUUID());
        }

        if (!ACTIVE_BARRAGE_ZONES.isEmpty() && player.level() instanceof ServerLevel level) {
            tickBarrageZones(player, level, gameTime);
        }

        long leapEndTick = data.getActiveWindowEndTick(LEAP);
        if (leapEndTick > 0 && gameTime >= leapEndTick) {
            data.clearActiveWindow(LEAP);
            SkillRegistry.clearRecastDelay(LEAP, player.getUUID());
            data.startCooldown(LEAP, gameTime, ONE_MINUTE_TICKS);
            player.displayClientMessage(Component.literal("Leap window ended - 1m cooldown started."), true);
            PacketDistributor.sendToPlayer(player, SyncRpgDataPayload.from(data));
        }
        long markEndTick = data.getActiveWindowEndTick(MARK);
        if (markEndTick > 0 && gameTime >= markEndTick) data.clearActiveWindow(MARK);
    }

    private static void tickMarkSlide(ServerPlayer player, long gameTime) {
        UUID id = player.getUUID();
        MarkSlideState slide = ACTIVE_MARK_SLIDES.get(id);
        if (slide == null) return;
        if (!slide.dimension.equals(player.level().dimension()) || !player.isAlive()) {
            ACTIVE_MARK_SLIDES.remove(id);
            player.noPhysics = slide.previousNoPhysics;
            return;
        }
        if (gameTime <= slide.startTick) return;

        long remainingTicks = Math.max(1L, slide.endTick - gameTime + 1L);
        double remainingDistance = Math.max(0.0, slide.totalDistance - slide.movedDistance);
        double stepDistance = Math.min(remainingDistance, remainingDistance / remainingTicks);
        if (stepDistance > 1.0E-5 && player.level() instanceof ServerLevel level) {
            double dx = slide.directionX * stepDistance;
            double dz = slide.directionZ * stepDistance;
            int substeps = Math.max(1, (int) Math.ceil(stepDistance / 0.15));
            AABB startBox = player.getBoundingBox();
            boolean clear = true;
            for (int i = 1; i <= substeps; i++) {
                double subX = dx * i / substeps;
                double subZ = dz * i / substeps;
                AABB nextBox = startBox.move(subX, 0.0, subZ);
                if (level.getBlockCollisions(player, nextBox).iterator().hasNext()) {
                    clear = false;
                    break;
                }
            }
            if (clear) {
                player.setPos(player.getX() + dx, slide.startY, player.getZ() + dz);
                slide.movedDistance += stepDistance;
                player.setDeltaMovement(Vec3.ZERO);
                player.fallDistance = 0.0f;
                player.hurtMarked = true;
            } else {
                slide.totalDistance = slide.movedDistance;
                player.setDeltaMovement(Vec3.ZERO);
            }
        }

        if (gameTime >= slide.endTick) {
            ACTIVE_MARK_SLIDES.remove(id);
            player.noPhysics = slide.previousNoPhysics;
            player.setDeltaMovement(Vec3.ZERO);
        }
    }

    private static void tickBarrageZones(ServerPlayer player, ServerLevel level, long gameTime) {
        Iterator<BarrageRainZone> it = ACTIVE_BARRAGE_ZONES.iterator();
        while (it.hasNext()) {
            BarrageRainZone zone = it.next();
            if (!zone.archerId().equals(player.getUUID())) continue;
            if (gameTime > zone.endTick()) {
                it.remove();
                continue;
            }
            if (!zone.dimension().equals(level.dimension())) continue;
            long elapsedTicks = gameTime - (zone.endTick() - BARRAGE_RAIN_DURATION_TICKS);
            if (elapsedTicks <= 0 || elapsedTicks > BARRAGE_RAIN_DURATION_TICKS
                    || elapsedTicks % zone.intervalTicks() != 0) continue;

            int volleyCount = 2;
            for (int i = 0; i < volleyCount; i++) {
                double angle = level.random.nextDouble() * Math.PI * 2.0;
                double dist = Math.sqrt(level.random.nextDouble()) * zone.radius();
                double spawnX = zone.center().x + Math.cos(angle) * dist;
                double spawnZ = zone.center().z + Math.sin(angle) * dist;
                double spawnY = zone.center().y + 11.5 + level.random.nextDouble() * 2.5;

                AbstractArrow rainArrow = createMatchingArrow(level, player, zone.arrowStack(), zone.weaponStack());
                rainArrow.addTag(BARRAGE_RAIN_ARROW_TAG);
                rainArrow.setPos(spawnX, spawnY, spawnZ);
                double vx = (level.random.nextDouble() - 0.5) * 0.14;
                double vz = (level.random.nextDouble() - 0.5) * 0.14;
                rainArrow.shoot(vx, -1.0, vz, 2.35f, 2.5f);
                rainArrow.setBaseDamage(zone.baseDamage());
                rainArrow.setCritArrow(zone.crit());
                rainArrow.pickup = AbstractArrow.Pickup.CREATIVE_ONLY;
                level.addFreshEntity(rainArrow);
            }

            level.sendParticles(ParticleTypes.CLOUD, zone.center().x, zone.center().y + 11.5, zone.center().z,
                    4, zone.radius() * 0.5, 0.2, zone.radius() * 0.5, 0.01);
        }
    }

    private static AbstractArrow createMatchingArrow(ServerLevel level, ServerPlayer shooter, ItemStack stack, ItemStack weaponStack) {
        ItemStack copy = stack.copy();
        ItemStack weapon = (weaponStack != null && !weaponStack.isEmpty()) ? weaponStack.copy() : new ItemStack(Items.BOW);
        if (copy.getItem() instanceof ArrowItem arrowItem) {
            return arrowItem.createArrow(level, copy, shooter, weapon);
        }
        return new Arrow(level, shooter, new ItemStack(Items.ARROW), weapon);
    }

    private static boolean isOnStableGround(ServerPlayer player) {
        return player.onGround()
                && !player.isInWaterOrBubble()
                && !player.isInLava()
                && !player.isFallFlying()
                && !player.isPassenger()
                && !player.onClimbable()
                && !player.getAbilities().flying;
    }

    private static boolean castMark(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (!(player.level() instanceof ServerLevel level)) return false;
        long gameTime = level.getGameTime();

        if (!isOnStableGround(player)) {
            player.displayClientMessage(Component.literal("You must be on stable ground to use Mark!"), true);
            return false;
        }

        double range = 20.0;
        Vec3 eyePos = player.getEyePosition(1.0f);
        Vec3 lookVec = player.getLookAngle();
        Vec3 endPos = eyePos.add(lookVec.scale(range));
        AABB searchBox = player.getBoundingBox().expandTowards(lookVec.scale(range)).inflate(1.5);

        EntityHitResult hit = ProjectileUtil.getEntityHitResult(
                player,
                eyePos,
                endPos,
                searchBox,
                e -> e instanceof LivingEntity le && AllyHelper.isHostileTarget(le, player),
                range * range
        );

        if (hit == null || !(hit.getEntity() instanceof LivingEntity target)) {
            player.displayClientMessage(Component.literal("No enemy in sight to Mark!"), true);
            return false;
        }
        if (level.clip(new ClipContext(eyePos, target.getEyePosition(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player)).getType() == HitResult.Type.BLOCK) {
            player.displayClientMessage(Component.literal("No enemy in sight to Mark!"), true);
            return false;
        }

        Vec3 toTarget = target.position().subtract(player.position());
        Vec3 horizDir = new Vec3(toTarget.x, 0.0, toTarget.z);
        if (horizDir.lengthSqr() < 1.0E-4) horizDir = new Vec3(lookVec.x, 0.0, lookVec.z);
        horizDir = horizDir.normalize();
        double distanceToTarget = horizDir.dot(new Vec3(toTarget.x, 0.0, toTarget.z));
        double targetHalfWidthAlongSlide = (Math.abs(horizDir.x) + Math.abs(horizDir.z)) * target.getBbWidth() * 0.5;
        double slideDistance = Math.min(MARK_SLIDE_MAX_DISTANCE,
                Math.max(2.5, distanceToTarget + targetHalfWidthAlongSlide + 3.75));
        ACTIVE_MARK_SLIDES.put(player.getUUID(), new MarkSlideState(player, horizDir.x, horizDir.z, slideDistance, gameTime));
        player.noPhysics = true;
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0.0f;

        SkillRegistry.setUntil(MARK_IFRAME_UNTIL_TICK, player.getUUID(), gameTime, MARK_IFRAME_TICKS);

        float mult = Math.min(1.40f, 1.20f + (skillLevel - 1) * 0.03f + tier.tierIndex() * 0.03f);
        MARKED_TARGETS.put(target.getUUID(), new MarkedInfo(player.getUUID(), gameTime + MARK_DURATION_TICKS, mult));
        data.startActiveWindow(MARK, gameTime, MARK_DURATION_TICKS);
        target.addEffect(new MobEffectInstance(MobEffects.GLOWING, MARK_DURATION_TICKS, 0, false, true));

        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player,
                new PlaySkillAnimationPayload(player.getId(), MARK_SLIDE_ANIMATION, target.getId()));

        level.playSound(null, player.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.8f, 1.4f);
        level.sendParticles(ParticleTypes.CRIT, target.getX(), target.getY() + target.getBbHeight() * 0.5, target.getZ(), 16, 0.4, 0.4, 0.4, 0.1);
        player.displayClientMessage(
                Component.literal("Marked " + target.getName().getString() + " for 18s! (+" + Math.round((mult - 1.0f) * 100) + "% dmg)"),
                true
        );
        return true;
    }

    private static boolean castArrowBarrage(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (!(player.level() instanceof ServerLevel level)) return false;
        long gameTime = level.getGameTime();

        int powerTier = (tier.tierIndex() >= 2 || skillLevel >= 3) ? 1 : 0;
        BARRAGE_POWER_TIER.put(player.getUUID(), powerTier);
        data.startActiveWindow(ARROW_BARRAGE, gameTime, BARRAGE_WINDOW_TICKS);

        level.playSound(null, player.blockPosition(), SoundEvents.ARROW_SHOOT, SoundSource.PLAYERS, 1.0f, 1.35f);
        level.sendParticles(ParticleTypes.ENCHANTED_HIT, player.getX(), player.getY() + 1.2, player.getZ(), 12, 0.35, 0.35, 0.35, 0.05);
        player.displayClientMessage(
                Component.literal("Arrow Barrage ready! Next bow or crossbow shot calls a 2s sky volley."),
                true
        );
        return true;
    }

    private static boolean castLeap(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (!(player.level() instanceof ServerLevel level)) return false;
        long gameTime = level.getGameTime();

        boolean firstActivation = !data.isSkillActive(LEAP, gameTime);
        int windowDuration = firstActivation
                ? (int) Math.round((TWO_MINUTES_TICKS + (skillLevel - 1) * 40) * Math.sqrt(tier.getPowerMultiplier()))
                : data.getRemainingActiveTicks(LEAP, gameTime);

        if (firstActivation) {
            data.startActiveWindow(LEAP, gameTime, windowDuration);
        }

        int slowFallingAmplifier = Math.min(3, Math.max(0, tier.tierIndex()));
        player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, Math.max(1, windowDuration), slowFallingAmplifier, false, true));

        SkillRegistry.MoveInput input = SkillRegistry.getLastMoveInput(player.getUUID(), 0.0f, 0.0f);
        float yawRad = (float) Math.toRadians(player.getYRot());
        double forwardX = -Math.sin(yawRad);
        double forwardZ = Math.cos(yawRad);
        double rightX = Math.cos(yawRad);
        double rightZ = Math.sin(yawRad);

        double dx = forwardX * input.forward() + rightX * input.strafe();
        double dz = forwardZ * input.forward() + rightZ * input.strafe();
        Vec3 horiz = new Vec3(dx, 0.0, dz);
        if (horiz.lengthSqr() > 1.0E-4) {
            horiz = horiz.normalize().scale(0.55);
        }

        double jumpVelocity = Math.min(1.45, 0.92 + (skillLevel - 1) * 0.02 + tier.tierIndex() * 0.035);
        player.setDeltaMovement(horiz.x, jumpVelocity, horiz.z);
        player.hurtMarked = true;
        player.fallDistance = 0.0f;

        SkillRegistry.setRecastDelay(LEAP, player.getUUID(), gameTime, LEAP_RECAST_DELAY_TICKS);

        level.playSound(null, player.blockPosition(), SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.PLAYERS, 1.0f, 1.1f);
        level.sendParticles(ParticleTypes.CLOUD, player.getX(), player.getY() + 0.3, player.getZ(), 10, 0.3, 0.15, 0.3, 0.04);

        int secsLeft = Math.max(1, data.getRemainingActiveTicks(LEAP, gameTime) / 20);
        int slowFallingLevel = slowFallingAmplifier + 1;
        player.displayClientMessage(
                Component.literal("Leap! Slow Falling " + slowFallingLevel + " (" + secsLeft + "s left)"),
                true
        );
        return true;
    }

    private static boolean castDash(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (!(player.level() instanceof ServerLevel level)) return false;

        SkillRegistry.MoveInput input = SkillRegistry.getLastMoveInput(player.getUUID(), 1.0f, 0.0f);
        float yawRad = (float) Math.toRadians(player.getYRot());
        double forwardX = -Math.sin(yawRad);
        double forwardZ = Math.cos(yawRad);
        double rightX = Math.cos(yawRad);
        double rightZ = Math.sin(yawRad);

        double dx = forwardX * input.forward() + rightX * input.strafe();
        double dz = forwardZ * input.forward() + rightZ * input.strafe();

        Vec3 dir = new Vec3(dx, 0.0, dz);
        if (dir.lengthSqr() < 1.0E-4) {
            Vec3 look = player.getLookAngle();
            dir = new Vec3(look.x, 0.0, look.z);
        }
        if (dir.lengthSqr() > 1.0E-4) {
            dir = dir.normalize();
        }

        boolean midAir = !player.onGround();
        double horizontalSpeed = midAir ? 1.35 : 1.15;
        double verticalBoost = midAir ? Math.max(player.getDeltaMovement().y, 0.12) : 0.18;

        player.setDeltaMovement(dir.x * horizontalSpeed, verticalBoost, dir.z * horizontalSpeed);
        player.hurtMarked = true;
        DASH_BOOST_UNTIL_TICK.put(player.getUUID(), level.getGameTime() + 80);

        if (tier.ordinal() >= SkillTier.EPIC.ordinal()) {
            double rangedBonus = 1.0 + skillLevel * 0.25;
            data.grantTemporaryRangedDamageBonus(rangedBonus, 180, level.getGameTime());
            player.displayClientMessage(
                    Component.literal("Dash! +" + String.format("%.1f", rangedBonus) + " Ranged Dmg (" + tier.getDisplayName() + ")"),
                    true
            );
        }

        level.playSound(null, player.blockPosition(), SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.PLAYERS, 0.9f, 1.35f);
        level.sendParticles(ParticleTypes.CLOUD, player.getX(), player.getY() + 0.5, player.getZ(), 8, 0.2, 0.1, 0.2, 0.05);
        return true;
    }
}
