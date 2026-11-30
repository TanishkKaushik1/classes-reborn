package com.tanishk.classesreborn.rpg.classes.swordsman;

import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.AllyHelper;
import com.tanishk.classesreborn.rpg.RpgClass;
import com.tanishk.classesreborn.rpg.skill.Skill;
import com.tanishk.classesreborn.rpg.skill.SkillRegistry;
import com.tanishk.classesreborn.rpg.skill.SkillTier;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;

public final class SwordsmanSkills {
    public static final String SURGE = "swordsman_surge";
    public static final String PARRY = "swordsman_parry";
    public static final String SUMMON_SWORD = "swordsman_summon_sword";
    public static final String BERSERK = "swordsman_berserk";

    private static final int ONE_MINUTE_TICKS = 1200;
    private static final int NINETY_SECONDS_TICKS = 1800;
    private static final int TWO_MINUTES_TICKS = 2400;
    private static final int THREE_MINUTES_TICKS = 3600;
    private static final int PERFECT_PARRY_TICKS = 4;  // 0.20s perfect deflect window
    private static final int PARRY_WINDOW_TICKS = 10;  // 0.50s total parry window (ticks 4..9 = 20% dmg/kb)
    private static final int PARRY_COOLDOWN_TICKS = SkillRegistry.SWORDSMAN_PARRY_COOLDOWN_TICKS;
    private static final int SUMMON_STRIKE_INTERVAL_TICKS = 25; // 4 swords strike every 1.25s

    private static final Map<UUID, Long> SURGE_UNTIL_TICK = new HashMap<>();
    private static final Map<UUID, Long> PARRY_START_TICK = new HashMap<>();
    private static final Map<UUID, Long> PARRY_UNTIL_TICK = new HashMap<>();
    private static final Map<UUID, Long> CLOSE_PARRY_KNOCKBACK_TICK = new HashMap<>();
    private static final Map<UUID, Long> SUMMON_SWORD_UNTIL_TICK = new HashMap<>();
    private static final Map<UUID, Long> SUMMON_NEXT_STRIKE_TICK = new HashMap<>();
    private static final Map<UUID, Long> BERSERK_UNTIL_TICK = new HashMap<>();
    private static final Map<UUID, Integer> LAST_TARGET_ENTITY_ID = new HashMap<>();
    private static final Map<UUID, List<SwordCompanion>> SUMMONED_SWORDS = new HashMap<>();

    private static final class SwordCompanion {
        final UUID entityId;
        double x, y, z;
        double wx, wy, wz;
        long nextWanderTick;
        long lungeUntilTick;
        double lx, ly, lz;

        SwordCompanion(UUID entityId, double x, double y, double z) {
            this.entityId = entityId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.lx = x;
            this.ly = y;
            this.lz = z;
        }
    }

    private static final Map<UUID, ItemStack> CACHED_SWORD_STACK = new HashMap<>();
    private static final Set<UUID> SKILL_DAMAGE_IN_PROGRESS = new HashSet<>();

    private SwordsmanSkills() {
    }

    public static void register(Consumer<Skill> registrar) {
        // 1) Surge: attack boost (1 min duration, followed by 2 min cooldown)
        registrar.accept(new Skill(SURGE, Component.translatable("skill.classesreborn.swordsman_surge"),
                RpgClass.SWORDSMAN, 1, TWO_MINUTES_TICKS, SwordsmanSkills::castSurge));
        // 2) Parry: a perfect deflect refunds the cooldown; other outcomes wait 5s
        registrar.accept(new Skill(PARRY, Component.translatable("skill.classesreborn.swordsman_parry"),
                RpgClass.SWORDSMAN, 1, PARRY_COOLDOWN_TICKS, SwordsmanSkills::castParry));
        // 3) Summon Sword: 4 spirit swords (1.5 min duration, followed by 2 min cooldown)
        registrar.accept(new Skill(SUMMON_SWORD, Component.translatable("skill.classesreborn.swordsman_summon_sword"),
                RpgClass.SWORDSMAN, 1, TWO_MINUTES_TICKS, SwordsmanSkills::castSummonSword));
        // 4) Berserk: rage mode (1 min duration, followed by 3 min cooldown)
        registrar.accept(new Skill(BERSERK, Component.translatable("skill.classesreborn.swordsman_berserk"),
                RpgClass.SWORDSMAN, 1, THREE_MINUTES_TICKS, SwordsmanSkills::castBerserk));
    }

    public static boolean hasSurge(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(SURGE_UNTIL_TICK, playerId, gameTime) > 0;
    }

    public static int getSurgeTicksLeft(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(SURGE_UNTIL_TICK, playerId, gameTime);
    }

    public static void setSurgeTicksLeft(UUID playerId, long gameTime, int ticksLeft) {
        SkillRegistry.setUntil(SURGE_UNTIL_TICK, playerId, gameTime, ticksLeft);
    }

    public static boolean isParrying(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(PARRY_UNTIL_TICK, playerId, gameTime) > 0;
    }

    public static boolean hasSummonSword(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(SUMMON_SWORD_UNTIL_TICK, playerId, gameTime) > 0;
    }

    public static boolean isBerserk(UUID playerId, long gameTime) {
        return SkillRegistry.remainingTicks(BERSERK_UNTIL_TICK, playerId, gameTime) > 0;
    }

    public static boolean isSkillDamageInProgress(UUID playerId) {
        return SKILL_DAMAGE_IN_PROGRESS.contains(playerId);
    }

    private static boolean hurtAsSkillDamage(ServerPlayer owner, LivingEntity target, DamageSource source, float amount) {
        UUID ownerId = owner.getUUID();
        SKILL_DAMAGE_IN_PROGRESS.add(ownerId);
        try {
            return target.hurt(source, amount);
        } finally {
            SKILL_DAMAGE_IN_PROGRESS.remove(ownerId);
        }
    }

    public static void tick(ServerPlayer player, PlayerRpgData data, long gameTime) {
        UUID id = player.getUUID();
        boolean synced = false;
        CLOSE_PARRY_KNOCKBACK_TICK.entrySet().removeIf(entry -> gameTime > entry.getValue());
        if (!hasSurge(id, gameTime)) SURGE_UNTIL_TICK.remove(id);
        if (!isParrying(id, gameTime)) {
            if (PARRY_START_TICK.containsKey(id) && !data.isOnCooldown(PARRY, gameTime)) {
                data.startCooldown(PARRY, gameTime, PARRY_COOLDOWN_TICKS);
                synced = true;
            }
            data.clearActiveWindow(PARRY);
            PARRY_UNTIL_TICK.remove(id);
            PARRY_START_TICK.remove(id);
        }
        if (!hasSummonSword(id, gameTime)) {
            SUMMON_SWORD_UNTIL_TICK.remove(id);
            SUMMON_NEXT_STRIKE_TICK.remove(id);
            CACHED_SWORD_STACK.remove(id);
            if (player.level() instanceof ServerLevel level) {
                despawnSummonedSwords(id, level);
            }
        }
        if (!isBerserk(id, gameTime)) BERSERK_UNTIL_TICK.remove(id);

        // Start cooldowns only AFTER each skill's active duration ends
        synced |= checkPostDurationCooldown(player, data, SURGE, gameTime);
        synced |= checkPostDurationCooldown(player, data, SUMMON_SWORD, gameTime);
        synced |= checkPostDurationCooldown(player, data, BERSERK, gameTime);
        if (synced) {
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(
                    player, com.tanishk.classesreborn.network.SyncRpgDataPayload.from(data));
        }

        if (isBerserk(id, gameTime) && gameTime % 6 == 0 && player.level() instanceof ServerLevel level) {
            double angle = (gameTime * 0.45) % (Math.PI * 2.0);
            double px = player.getX() + Math.cos(angle) * 0.65;
            double pz = player.getZ() + Math.sin(angle) * 0.65;
            level.sendParticles(ParticleTypes.FLAME, px, player.getY() + 0.5, pz, 1, 0.05, 0.25, 0.05, 0.02);
            level.sendParticles(ParticleTypes.SMOKE, px, player.getY() + 0.8, pz, 1, 0.05, 0.15, 0.05, 0.01);
        }

        if (hasSurge(id, gameTime) && gameTime % 8 == 0 && player.level() instanceof ServerLevel level) {
            double angle = (gameTime * 0.35) % (Math.PI * 2.0);
            level.sendParticles(ParticleTypes.ENCHANTED_HIT,
                    player.getX() + Math.cos(angle) * 0.55,
                    player.getY() + 1.0,
                    player.getZ() + Math.sin(angle) * 0.55,
                    1, 0.05, 0.1, 0.05, 0.02);
        }

        if (hasSummonSword(id, gameTime) && player.level() instanceof ServerLevel level) {
            tickSummonedSwords(player, data, level, gameTime);
        }
    }

    private static boolean checkPostDurationCooldown(ServerPlayer player, PlayerRpgData data, String skillId, long gameTime) {
        long endTick = data.getActiveWindowEndTick(skillId);
        if (endTick > 0 && gameTime >= endTick) {
            data.clearActiveWindow(skillId);
            Skill skill = SkillRegistry.get(skillId);
            int cdTicks = skill != null ? skill.getCooldownTicksForLevel(data.getSkillLevel(skillId)) : TWO_MINUTES_TICKS;
            if (cdTicks > 0) {
                data.startCooldown(skillId, gameTime, cdTicks);
            }
            return true;
        }
        return false;
    }

    /** Called from RpgCombatEvents when a player deals direct melee damage. */
    public static void onPlayerMeleeAttack(ServerPlayer attacker, PlayerRpgData data, LivingIncomingDamageEvent event) {
        if (data.getSelectedClass() != RpgClass.SWORDSMAN) return;

        long gameTime = attacker.level().getGameTime();
        LAST_TARGET_ENTITY_ID.put(attacker.getUUID(), event.getEntity().getId());

        float amount = event.getAmount();
        if (attacker.getMainHandItem().is(ItemTags.SWORDS)) {
            float baseSwordBonus = 1.0f + Math.min(4.0f, (data.getLevel() - 1) * 0.2f);
            float surgeBonus = hasSurge(attacker.getUUID(), gameTime)
                    ? getSurgeBonus(data)
                    : 0.0f;
            amount += baseSwordBonus + surgeBonus;
        }

        // Berserk: +50% melee damage dealt (1.5x) for fair balance
        if (isBerserk(attacker.getUUID(), gameTime)) {
            amount *= 1.50f;
        }

        event.setAmount(amount);
    }

    /** Called from RpgCombatEvents when a player is about to take damage (handles Parry + Guardian Sword 20% parry). */
    public static void onPlayerIncomingDamage(ServerPlayer defender, PlayerRpgData data, LivingIncomingDamageEvent event) {
        if (data.getSelectedClass() != RpgClass.SWORDSMAN) return;
        if (!(defender.level() instanceof ServerLevel level)) return;

        long gameTime = level.getGameTime();
        UUID id = defender.getUUID();

        // 1) Active Sekiro-style manual Parry
        if (isParrying(id, gameTime)) {
            long startTick = PARRY_START_TICK.getOrDefault(id, gameTime);
            long elapsed = Math.max(0L, gameTime - startTick);
            PARRY_UNTIL_TICK.remove(id);
            PARRY_START_TICK.remove(id);
            data.clearActiveWindow(PARRY);

            boolean perfect = elapsed < PERFECT_PARRY_TICKS;
            if (!perfect) CLOSE_PARRY_KNOCKBACK_TICK.put(id, gameTime);
            performParryDeflect(defender, data, level, event, perfect, false);
            if (perfect) data.clearCooldown(PARRY);
            else data.startCooldown(PARRY, gameTime, PARRY_COOLDOWN_TICKS);
            net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(
                    defender, com.tanishk.classesreborn.network.SyncRpgDataPayload.from(data));
            return;
        }

        // 2) Summon Sword: the 2 guardian swords have a 20% chance to parry incoming hits
        if (hasSummonSword(id, gameTime) && level.random.nextFloat() < 0.20f) {
            performParryDeflect(defender, data, level, event, true, true);
        }
    }

    public static void onKnockback(LivingKnockBackEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer defender)) return;
        long gameTime = defender.level().getGameTime();
        if (!Objects.equals(CLOSE_PARRY_KNOCKBACK_TICK.get(defender.getUUID()), gameTime)) return;
        event.setRatioX(event.getRatioX() * 0.20);
        event.setRatioZ(event.getRatioZ() * 0.20);
    }

    private static float getSurgeBonus(PlayerRpgData data) {
        int skillLevel = Math.max(1, data.getSkillLevel(SURGE));
        SkillTier tier = SkillTier.fromSkillLevel(skillLevel);
        return (float) (2.5 + Math.min(3.5, (skillLevel - 1) * 0.25) * Math.min(1.5, tier.getPowerMultiplier()));
    }

    private static void performParryDeflect(
            ServerPlayer defender,
            PlayerRpgData data,
            ServerLevel level,
            LivingIncomingDamageEvent event,
            boolean perfect,
            boolean fromGuardianSword
    ) {
        if (!perfect) {
            // Close parry: no damage deflected, only reduces incoming damage & knockback to 20%
            event.setAmount(event.getAmount() * 0.20f);
            level.playSound(null, defender.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 0.85f, 0.9f);
            return;
        }

        // Perfect parry: 100% damage & knockback deflected
        event.setCanceled(true);

        long gameTime = level.getGameTime();
        level.playSound(null, defender.blockPosition(), SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 1.0f, 1.65f);
        level.playSound(null, defender.blockPosition(), SoundEvents.ANVIL_PLACE, SoundSource.PLAYERS, 0.85f, 1.95f);

        if (event.getSource().getEntity() instanceof LivingEntity attacker && attacker.isAlive() && attacker != defender) {
            spawnParryStar(level, defender, attacker);

            Vec3 push = attacker.position().subtract(defender.position());
            Vec3 horiz = new Vec3(push.x, 0.0, push.z);
            if (horiz.lengthSqr() > 1.0E-4) {
                horiz = horiz.normalize().scale(0.65);
                attacker.push(horiz.x, 0.22, horiz.z);
            }

            int parryLvl = Math.max(1, data.getSkillLevel(PARRY));
            float counterDamage = 3.0f + Math.min(4.0f, (parryLvl - 1) * 0.35f);
            if (isBerserk(defender.getUUID(), gameTime)) {
                counterDamage *= 1.50f;
            }
            hurtAsSkillDamage(defender, attacker, defender.damageSources().playerAttack(defender), counterDamage);
        }
    }

    /** Spawns a white 4-pointed Sekiro-style star in front of the parried mob. */
    private static void spawnParryStar(ServerLevel level, ServerPlayer defender, LivingEntity attacker) {
        Vec3 mobPos = attacker.position().add(0.0, attacker.getBbHeight() * 0.6, 0.0);
        Vec3 toDefender = defender.getEyePosition().subtract(mobPos);
        Vec3 forward = toDefender.lengthSqr() > 1.0E-4 ? toDefender.normalize() : new Vec3(0, 0, 1);
        Vec3 center = mobPos.add(forward.scale(0.65));

        Vec3 right = forward.cross(new Vec3(0, 1, 0));
        if (right.lengthSqr() < 1.0E-4) right = new Vec3(1, 0, 0);
        right = right.normalize();
        Vec3 up = right.cross(forward).normalize();

        // 4-pointed star rays (up, down, left, right)
        for (int step = 0; step <= 4; step++) {
            double dist = step * 0.18;
            level.sendParticles(ParticleTypes.END_ROD, center.x + right.x * dist, center.y + right.y * dist, center.z + right.z * dist, 1, 0, 0, 0, 0);
            level.sendParticles(ParticleTypes.END_ROD, center.x - right.x * dist, center.y - right.y * dist, center.z - right.z * dist, 1, 0, 0, 0, 0);
            level.sendParticles(ParticleTypes.END_ROD, center.x + up.x * dist, center.y + up.y * dist, center.z + up.z * dist, 1, 0, 0, 0, 0);
            level.sendParticles(ParticleTypes.END_ROD, center.x - up.x * dist, center.y - up.y * dist, center.z - up.z * dist, 1, 0, 0, 0, 0);
        }
    }

    private static void tickSummonedSwords(ServerPlayer player, PlayerRpgData data, ServerLevel level, long gameTime) {
        UUID playerId = player.getUUID();
        ItemStack cached = CACHED_SWORD_STACK.get(playerId);
        boolean needVisualRefresh = (cached == null) || (gameTime % 10 == 0);
        ItemStack summonedSwordStack = cached;
        boolean visualChanged = false;
        if (needVisualRefresh) {
            ItemStack latest = createTierSummonedSwordStack(player, data);
            if (cached == null || !ItemStack.matches(cached, latest)) {
                summonedSwordStack = latest;
                CACHED_SWORD_STACK.put(playerId, latest);
                visualChanged = true;
            }
        }
        ensureSummonedSwordsSpawned(player, level, summonedSwordStack, visualChanged);

        List<SwordCompanion> companions = SUMMONED_SWORDS.get(playerId);
        if (companions == null || companions.isEmpty()) return;

        // Primitive trig avoids per-tick Vec3 allocations for 4 companion swords
        double yawRad = Math.toRadians(player.getYRot());
        double fx = -Math.sin(yawRad);
        double fz = Math.cos(yawRad);
        double rx = Math.cos(yawRad);
        double rz = Math.sin(yawRad);
        double px = player.getX();
        double py = player.getY();
        double pz = player.getZ();

        for (int i = 0; i < companions.size(); i++) {
            SwordCompanion comp = companions.get(i);
            Entity e = level.getEntity(comp.entityId);
            if (!(e instanceof Display.ItemDisplay display) || !display.isAlive()) continue;

            if (gameTime >= comp.nextWanderTick) {
                comp.nextWanderTick = gameTime + 35 + level.random.nextInt(45);
                comp.wx = (level.random.nextDouble() - 0.5) * 2.4;
                comp.wy = (level.random.nextDouble() - 0.5) * 0.9;
                comp.wz = (level.random.nextDouble() - 0.5) * 2.4;
            }

            double tx, ty, tz;
            boolean lunging = gameTime < comp.lungeUntilTick;
            if (lunging) {
                tx = comp.lx;
                ty = comp.ly;
                tz = comp.lz;
            } else {
                double fScale = (i < 2) ? -1.2 : -0.3;
                double rScale = switch (i & 3) {
                    case 0 -> -1.3;
                    case 1 -> 1.3;
                    case 2 -> -2.1;
                    default -> 2.1;
                };
                double yOff = (i < 2 ? 1.45 : 1.85) + Math.sin((gameTime + i * 17) * 0.09) * 0.14;
                tx = px + fx * fScale + rx * rScale + comp.wx;
                ty = py + yOff + comp.wy;
                tz = pz + fz * fScale + rz * rScale + comp.wz;
            }

            double dx = tx - comp.x;
            double dy = ty - comp.y;
            double dz = tz - comp.z;
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq > 256.0) {
                comp.x = tx;
                comp.y = ty;
                comp.z = tz;
            } else {
                double lerp = lunging ? 0.45 : 0.12;
                comp.x += dx * lerp;
                comp.y += dy * lerp;
                comp.z += dz * lerp;
            }

            display.setPos(comp.x, comp.y, comp.z);

            if (distSq > 1.0E-4) {
                display.setYRot((float) Math.toDegrees(Math.atan2(-dx, dz)));
                display.setXRot(-25.0f);
            } else {
                display.setYRot(player.getYRot());
                display.setXRot(-20.0f);
            }

            if (gameTime % 6 == (i & 3)) {
                level.sendParticles(ParticleTypes.END_ROD, comp.x, comp.y, comp.z, 1, 0.03, 0.03, 0.03, 0.0);
            }
        }

        long nextStrikeTick = SUMMON_NEXT_STRIKE_TICK.getOrDefault(playerId, gameTime + SUMMON_STRIKE_INTERVAL_TICKS);
        if (gameTime < nextStrikeTick) return;
        SUMMON_NEXT_STRIKE_TICK.put(playerId, gameTime + SUMMON_STRIKE_INTERVAL_TICKS);

        boolean berserk = isBerserk(playerId, gameTime);
        int fireAspectLevel = 0;
        if (summonedSwordStack.isEnchanted()) {
            var fireAspect = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).get(Enchantments.FIRE_ASPECT);
            if (fireAspect.isPresent()) {
                fireAspectLevel = EnchantmentHelper.getItemEnchantmentLevel(fireAspect.get(), summonedSwordStack);
            }
        }

        // 2 swords attack whatever the player is currently targeting
        LivingEntity primaryTarget = findPrimaryTarget(player, level);
        if (primaryTarget != null) {
            for (int i = 0; i < 2 && i < companions.size(); i++) {
                strikeWithSpiritSword(player, level, primaryTarget, summonedSwordStack, berserk, fireAspectLevel, companions.get(i), gameTime);
            }
        }

        // Other 2 swords attack nearby hostile mobs
        AABB box = player.getBoundingBox().inflate(8.0);
        List<LivingEntity> nearbyEnemies = level.getEntitiesOfClass(
                LivingEntity.class,
                box,
                e -> AllyHelper.isHostileTarget(e, player) && e.distanceToSqr(player) <= 64.0
        );
        if (!nearbyEnemies.isEmpty()) {
            for (int i = 0; i < 2 && (i + 2) < companions.size(); i++) {
                LivingEntity enemy = nearbyEnemies.get(i % nearbyEnemies.size());
                strikeWithSpiritSword(player, level, enemy, summonedSwordStack, berserk, fireAspectLevel, companions.get(i + 2), gameTime);
            }
        }
    }

    private static void strikeWithSpiritSword(
            ServerPlayer owner,
            ServerLevel level,
            LivingEntity target,
            ItemStack swordStack,
            boolean berserk,
            int fireAspectLevel,
            SwordCompanion companion,
            long gameTime
    ) {
        if (!AllyHelper.isHostileTarget(target, owner)) return;
        double tx = target.getX();
        double ty = target.getY() + target.getBbHeight() * 0.6;
        double tz = target.getZ();
        for (int step = 1; step <= 4; step++) {
            double t = step * 0.25;
            level.sendParticles(ParticleTypes.ENCHANTED_HIT,
                    companion.x + (tx - companion.x) * t,
                    companion.y + (ty - companion.y) * t,
                    companion.z + (tz - companion.z) * t,
                    1, 0, 0, 0, 0);
        }
        companion.lx = tx;
        companion.ly = ty + 0.3;
        companion.lz = tz;
        companion.lungeUntilTick = gameTime + 6;

        DamageSource source = owner.damageSources().playerAttack(owner);
        float baseDamage = (float) getSwordAttackDamage(swordStack);
        float enchantedDamage = EnchantmentHelper.modifyDamage(level, swordStack, target, source, baseDamage);
        float finalDamage = enchantedDamage * 0.60f;
        if (berserk) {
            finalDamage *= 1.35f;
        }

        target.invulnerableTime = 0;
        hurtAsSkillDamage(owner, target, source, finalDamage);
        if (fireAspectLevel > 0) {
            target.igniteForSeconds(fireAspectLevel * 4.0f);
        }

        level.sendParticles(ParticleTypes.SWEEP_ATTACK, tx, ty, tz, 1, 0.2, 0.2, 0.2, 0.0);
    }

    private static @Nullable LivingEntity findPrimaryTarget(ServerPlayer player, ServerLevel level) {
        Integer entityId = LAST_TARGET_ENTITY_ID.get(player.getUUID());
        if (entityId != null && level.getEntity(entityId) instanceof LivingEntity tracked
                && AllyHelper.isHostileTarget(tracked, player) && tracked.distanceToSqr(player) <= 144.0) {
            return tracked;
        }

        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        AABB search = player.getBoundingBox().expandTowards(look.scale(12.0)).inflate(1.5);
        LivingEntity best = null;
        double bestDot = 0.90;
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, search,
                ent -> AllyHelper.isHostileTarget(ent, player))) {
            Vec3 to = e.getEyePosition().subtract(eye).normalize();
            double dot = look.dot(to);
            if (dot > bestDot) {
                bestDot = dot;
                best = e;
            }
        }
        return best;
    }

    private static void ensureSummonedSwordsSpawned(
            ServerPlayer player,
            ServerLevel level,
            ItemStack swordVisual,
            boolean visualChanged
    ) {
        List<SwordCompanion> existing = SUMMONED_SWORDS.get(player.getUUID());
        if (existing != null && existing.size() == 4) {
            boolean allAlive = true;
            for (SwordCompanion comp : existing) {
                Entity e = level.getEntity(comp.entityId);
                if (e instanceof Display.ItemDisplay display && display.isAlive()) {
                    if (visualChanged) {
                        display.getSlot(0).set(swordVisual.copy());
                    }
                } else {
                    allAlive = false;
                    break;
                }
            }
            if (allAlive) return;
        }

        despawnSummonedSwords(player.getUUID(), level);
        List<SwordCompanion> spawned = new ArrayList<>(4);
        for (int i = 0; i < 4; i++) {
            Display.ItemDisplay display = EntityType.ITEM_DISPLAY.create(level);
            if (display != null) {
                double sx = player.getX() + (level.random.nextDouble() - 0.5) * 2.5;
                double sy = player.getY() + 1.3 + level.random.nextDouble() * 0.5;
                double sz = player.getZ() + (level.random.nextDouble() - 0.5) * 2.5;
                display.getSlot(0).set(swordVisual.copy());
                display.setPos(sx, sy, sz);
                level.addFreshEntity(display);
                spawned.add(new SwordCompanion(display.getUUID(), sx, sy, sz));
            }
        }
        SUMMONED_SWORDS.put(player.getUUID(), spawned);
    }

    private static ItemStack createTierSummonedSwordStack(ServerPlayer player, PlayerRpgData data) {
        int skillLevel = Math.max(1, data.getSkillLevel(SUMMON_SWORD));
        SkillTier tier = SkillTier.fromSkillLevel(skillLevel);
        Item swordItem = switch (tier) {
            case COMMON -> Items.WOODEN_SWORD;
            case UNCOMMON -> Items.STONE_SWORD;
            case RARE -> Items.IRON_SWORD;
            case EPIC -> Items.DIAMOND_SWORD;
            case LEGENDARY, MYTHIC -> Items.NETHERITE_SWORD;
        };

        ItemStack result = new ItemStack(swordItem);
        ItemStack held = player.getMainHandItem();
        if (!held.is(ItemTags.SWORDS) && player.getOffhandItem().is(ItemTags.SWORDS)) {
            held = player.getOffhandItem();
        }
        if (held.is(ItemTags.SWORDS)) {
            ItemEnchantments enchants = held.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
            if (!enchants.isEmpty()) {
                result.set(DataComponents.ENCHANTMENTS, enchants);
            }
        }
        return result;
    }

    private static void despawnSummonedSwords(UUID playerId, ServerLevel level) {
        List<SwordCompanion> companions = SUMMONED_SWORDS.remove(playerId);
        if (companions == null) return;
        for (SwordCompanion comp : companions) {
            Entity e = level.getEntity(comp.entityId);
            if (e != null) {
                e.discard();
            }
        }
    }

    private static ItemStack getBestSwordStack(ServerPlayer player) {
        ItemStack bestStack = new ItemStack(Items.IRON_SWORD);
        double bestDmg = -1.0;
        for (ItemStack stack : player.getInventory().items) {
            double dmg = getSwordAttackDamage(stack);
            if (dmg > bestDmg) {
                bestDmg = dmg;
                bestStack = stack;
            }
        }
        double offDmg = getSwordAttackDamage(player.getOffhandItem());
        if (offDmg > bestDmg) {
            bestStack = player.getOffhandItem();
        }
        return bestStack.isEmpty() ? new ItemStack(Items.IRON_SWORD) : bestStack;
    }

    private static double getBestSwordAttackDamage(ServerPlayer player) {
        double best = 4.0; // fallback if no sword is carried
        for (ItemStack stack : player.getInventory().items) {
            best = Math.max(best, getSwordAttackDamage(stack));
        }
        best = Math.max(best, getSwordAttackDamage(player.getOffhandItem()));
        return best;
    }

    private static double getSwordAttackDamage(ItemStack stack) {
        if (stack.isEmpty() || !stack.is(ItemTags.SWORDS)) return 0.0;
        final double[] total = {1.0}; // base player fist damage
        stack.forEachModifier(EquipmentSlotGroup.MAINHAND, (attr, mod) -> {
            if (attr.is(Attributes.ATTACK_DAMAGE) && mod.operation() == AttributeModifier.Operation.ADD_VALUE) {
                total[0] += mod.amount();
            }
        });
        return total[0];
    }

    private static boolean castSurge(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (!(player.level() instanceof ServerLevel level)) return false;
        long gameTime = level.getGameTime();

        SURGE_UNTIL_TICK.put(player.getUUID(), gameTime + ONE_MINUTE_TICKS);
        data.startActiveWindow(SURGE, gameTime, ONE_MINUTE_TICKS);
        level.playSound(null, player.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 1.0f, 1.15f);
        level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8f, 1.4f);

        for (int i = 0; i < 12; i++) {
            double angle = (Math.PI * 2.0 * i) / 12.0;
            double rx = Math.cos(angle) * 1.4;
            double rz = Math.sin(angle) * 1.4;
            level.sendParticles(ParticleTypes.CRIT, player.getX() + rx, player.getY() + 1.0, player.getZ() + rz, 1, 0.05, 0.1, 0.05, 0.12);
            if (i % 3 == 0) {
                level.sendParticles(ParticleTypes.SWEEP_ATTACK, player.getX() + rx, player.getY() + 1.0, player.getZ() + rz, 1, 0, 0, 0, 0);
            }
        }
        level.sendParticles(ParticleTypes.END_ROD, player.getX(), player.getY() + 1.2, player.getZ(), 10, 0.35, 0.5, 0.35, 0.06);
        player.displayClientMessage(
                Component.literal("Surge active for 1m! (" + tier.getDisplayName() + " Lv." + skillLevel + ")"),
                true
        );
        return true;
    }

    private static boolean castParry(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (!(player.level() instanceof ServerLevel level)) return false;
        long gameTime = level.getGameTime();

        // Prevent spamming from resetting an active parry window
        if (isParrying(player.getUUID(), gameTime)) {
            return false;
        }

        PARRY_START_TICK.put(player.getUUID(), gameTime);
        PARRY_UNTIL_TICK.put(player.getUUID(), gameTime + PARRY_WINDOW_TICKS);
        data.startActiveWindow(PARRY, gameTime, PARRY_WINDOW_TICKS);
        player.swing(InteractionHand.MAIN_HAND, true);
        Vec3 guardPos = player.getEyePosition().add(player.getLookAngle().normalize().scale(0.9));
        level.sendParticles(ParticleTypes.CRIT, guardPos.x, guardPos.y - 0.2, guardPos.z, 4, 0.15, 0.15, 0.15, 0.02);
        level.playSound(null, player.blockPosition(), SoundEvents.TRIDENT_THROW.value(), SoundSource.PLAYERS, 0.6f, 1.7f);
        return true;
    }

    private static boolean castSummonSword(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (!(player.level() instanceof ServerLevel level)) return false;
        long gameTime = level.getGameTime();

        SUMMON_SWORD_UNTIL_TICK.put(player.getUUID(), gameTime + NINETY_SECONDS_TICKS);
        SUMMON_NEXT_STRIKE_TICK.put(player.getUUID(), gameTime + SUMMON_STRIKE_INTERVAL_TICKS);
        data.startActiveWindow(SUMMON_SWORD, gameTime, NINETY_SECONDS_TICKS);
        level.playSound(null, player.blockPosition(), SoundEvents.ENCHANTMENT_TABLE_USE, SoundSource.PLAYERS, 1.0f, 1.25f);
        for (int i = 0; i < 4; i++) {
            double angle = i * (Math.PI / 2.0);
            double px = player.getX() + Math.cos(angle) * 1.45;
            double pz = player.getZ() + Math.sin(angle) * 1.45;
            level.sendParticles(ParticleTypes.END_ROD, px, player.getY() + 1.2, pz, 4, 0.1, 0.2, 0.1, 0.03);
            level.sendParticles(ParticleTypes.ENCHANTED_HIT, px, player.getY() + 1.2, pz, 6, 0.15, 0.15, 0.15, 0.05);
        }
        player.displayClientMessage(
                Component.literal("4 Spirit Swords summoned for 1.5m! (" + tier.getDisplayName() + " Lv." + skillLevel + ")"),
                true
        );
        return true;
    }

    private static boolean castBerserk(ServerPlayer player, PlayerRpgData data, int skillLevel, SkillTier tier) {
        if (!(player.level() instanceof ServerLevel level)) return false;
        long gameTime = level.getGameTime();

        BERSERK_UNTIL_TICK.put(player.getUUID(), gameTime + ONE_MINUTE_TICKS);
        data.startActiveWindow(BERSERK, gameTime, ONE_MINUTE_TICKS);

        int absorptionAmp = 1; // Absorption II (+8 HP) for fair survivability
        player.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, ONE_MINUTE_TICKS, absorptionAmp, false, true));

        level.playSound(null, player.blockPosition(), SoundEvents.ENDER_DRAGON_GROWL, SoundSource.PLAYERS, 0.9f, 1.1f);
        for (int i = 0; i < 16; i++) {
            double angle = (Math.PI * 2.0 * i) / 16.0;
            level.sendParticles(ParticleTypes.FLAME,
                    player.getX() + Math.cos(angle) * 1.1,
                    player.getY() + 0.6,
                    player.getZ() + Math.sin(angle) * 1.1,
                    2, 0.1, 0.3, 0.1, 0.06);
        }
        level.sendParticles(ParticleTypes.LAVA, player.getX(), player.getY() + 1.0, player.getZ(), 10, 0.4, 0.4, 0.4, 0.05);
        player.displayClientMessage(
                Component.literal("BERSERK! +50% Damage & Absorption II for 1m!"),
                true
        );
        return true;
    }
}
