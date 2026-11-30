package com.tanishk.classesreborn.network;

import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.skill.Skill;
import com.tanishk.classesreborn.rpg.skill.SkillRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record CastSkillPayload(String skillId) implements CustomPacketPayload {
    public static final Type<CastSkillPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("classesreborn", "cast_skill"));

    public static final StreamCodec<FriendlyByteBuf, CastSkillPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, payload) -> buf.writeUtf(payload.skillId),
                    buf -> new CastSkillPayload(buf.readUtf(64))
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(CastSkillPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer serverPlayer)) return;

            PlayerRpgData data = PlayerRpgData.get(serverPlayer);
            if (!data.hasSelectedClass()) return;

            Skill skill = SkillRegistry.get(payload.skillId);
            if (skill == null || skill.getOwnerClass() != data.getSelectedClass()) return;

            if (!data.isSkillUnlocked(skill.getId()) || data.getLevel() < skill.getRequiredLevel()) {
                serverPlayer.sendSystemMessage(Component.literal("Skill not unlocked yet!"));
                return;
            }

            long gameTime = serverPlayer.level().getGameTime();
            long activeEndTick = data.getActiveWindowEndTick(skill.getId());
            if (activeEndTick > 0 && gameTime >= activeEndTick) {
                // Let the authoritative tick finish the expired skill and start
                // its post-duration cooldown before accepting another cast.
                return;
            }
            boolean alreadyActive = data.isSkillActive(skill.getId(), gameTime);
            if (alreadyActive) {
                if (com.tanishk.classesreborn.rpg.classes.swordsman.SwordsmanSkills.SURGE.equals(skill.getId())
                        || com.tanishk.classesreborn.rpg.classes.swordsman.SwordsmanSkills.SUMMON_SWORD.equals(skill.getId())
                        || com.tanishk.classesreborn.rpg.classes.swordsman.SwordsmanSkills.BERSERK.equals(skill.getId())
                        || com.tanishk.classesreborn.rpg.classes.swordsman.SwordsmanSkills.PARRY.equals(skill.getId())
                        || SkillRegistry.ASSASSIN_INVISIBILITY.equals(skill.getId())
                        || SkillRegistry.ASSASSIN_BARRAGE.equals(skill.getId())
                        || SkillRegistry.ARCHER_MARK.equals(skill.getId())
                        || com.tanishk.classesreborn.rpg.classes.tank.TankSkills.SHIELD_BASH.equals(skill.getId())
                        || com.tanishk.classesreborn.rpg.classes.tank.TankSkills.GATHER.equals(skill.getId())
                        || com.tanishk.classesreborn.rpg.classes.tank.TankSkills.MINIONS.equals(skill.getId())) {
                    int remActive = data.getRemainingActiveTicks(skill.getId(), gameTime);
                    serverPlayer.displayClientMessage(
                            Component.literal("Already active (" + String.format("%.1fs", remActive / 20.0f) + " left)"),
                            true
                    );
                    return;
                }
                if (SkillRegistry.isOnRecastDelay(skill.getId(), serverPlayer.getUUID(), gameTime)) {
                    int remDelay = SkillRegistry.getRemainingRecastDelayTicks(skill.getId(), serverPlayer.getUUID(), gameTime);
                    serverPlayer.displayClientMessage(
                            Component.literal("Ready again in " + String.format("%.1fs", remDelay / 20.0f)),
                            true
                    );
                    return;
                }
            } else if (data.isOnCooldown(skill.getId(), gameTime)) {
                int remTicks = data.getRemainingCooldownTicks(skill.getId(), gameTime);
                serverPlayer.sendSystemMessage(
                        Component.literal("Cooldown: " + String.format("%.1fs", remTicks / 20.0f))
                );
                return;
            }

            int skillLevel = Math.max(1, data.getSkillLevel(skill.getId()));
            if (skill.cast(serverPlayer, data, skillLevel)) {
                // Healer Heal starts cooldown only on successful teammate heal;
                // Archer Leap & Swordsman duration skills start cooldown when their active window ends.
                if (!SkillRegistry.HEALER_HEAL.equals(skill.getId())
                        && !SkillRegistry.ARCHER_LEAP.equals(skill.getId())
                        && !com.tanishk.classesreborn.rpg.classes.swordsman.SwordsmanSkills.SURGE.equals(skill.getId())
                        && !com.tanishk.classesreborn.rpg.classes.swordsman.SwordsmanSkills.SUMMON_SWORD.equals(skill.getId())
                        && !com.tanishk.classesreborn.rpg.classes.swordsman.SwordsmanSkills.BERSERK.equals(skill.getId())
                        && !com.tanishk.classesreborn.rpg.classes.swordsman.SwordsmanSkills.PARRY.equals(skill.getId())
                        && !com.tanishk.classesreborn.rpg.classes.tank.TankSkills.SHIELD_BASH.equals(skill.getId())
                        && !com.tanishk.classesreborn.rpg.classes.tank.TankSkills.GATHER.equals(skill.getId())
                        && !com.tanishk.classesreborn.rpg.classes.tank.TankSkills.MINIONS.equals(skill.getId())
                        && !SkillRegistry.HEALER_HEALING_CIRCLE.equals(skill.getId())
                        && !SkillRegistry.HEALER_MENDING.equals(skill.getId())
                        && !SkillRegistry.ASSASSIN_INVISIBILITY.equals(skill.getId())
                        && !SkillRegistry.ASSASSIN_BARRAGE.equals(skill.getId())) {
                    int cdTicks = skill.getCooldownTicksForLevel(skillLevel);
                    if (cdTicks > 0) {
                        data.startCooldown(skill.getId(), gameTime, cdTicks);
                    }
                }
                PacketDistributor.sendToPlayer(serverPlayer, SyncRpgDataPayload.from(data));
            }
        });
    }
}
