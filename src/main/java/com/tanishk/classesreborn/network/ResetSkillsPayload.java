package com.tanishk.classesreborn.network;

import com.tanishk.classesreborn.dev.DevCooldownTools;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record ResetSkillsPayload() implements CustomPacketPayload {
    public static final Type<ResetSkillsPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("classesreborn", "reset_skills"));
    public static final StreamCodec<FriendlyByteBuf, ResetSkillsPayload> STREAM_CODEC =
            StreamCodec.unit(new ResetSkillsPayload());

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(ResetSkillsPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            PlayerRpgData data = PlayerRpgData.get(player);
            long now = player.level().getGameTime();
            if (!DevCooldownTools.isNoCooldownsEnabled()) {
                boolean active = data.getAllActiveWindowEndTicks().values().stream().anyMatch(endTick -> endTick > now);
                boolean coolingDown = data.getAllCooldownEndTicks().values().stream().anyMatch(endTick -> endTick > now);
                if (active || coolingDown) {
                    player.displayClientMessage(Component.literal(
                            "You cannot reset skills while a skill is active or on cooldown."), true);
                    return;
                }
            }

            int refunded = data.resetSkills();
            player.displayClientMessage(Component.literal("Skills reset. Refunded " + refunded + " skill point(s)."), true);
            PacketDistributor.sendToPlayer(player, SyncRpgDataPayload.from(data));
        });
    }
}
