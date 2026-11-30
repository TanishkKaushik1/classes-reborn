package com.tanishk.classesreborn.network;

import com.tanishk.classesreborn.client.ClientAnimationHandler;
import com.tanishk.classesreborn.client.ClientSkillTurnHandler;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.minecraft.client.Minecraft;

/** Server -> client: play a player animation (by name in player_animations/*.json) on an entity. */
public record PlaySkillAnimationPayload(int entityId, String animation, int targetEntityId) implements CustomPacketPayload {
    public static final Type<PlaySkillAnimationPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("classesreborn", "play_skill_animation"));

    public static final StreamCodec<FriendlyByteBuf, PlaySkillAnimationPayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, p) -> {
                        buf.writeVarInt(p.entityId);
                        buf.writeUtf(p.animation);
                        buf.writeVarInt(p.targetEntityId);
                    },
                    buf -> new PlaySkillAnimationPayload(buf.readVarInt(), buf.readUtf(64), buf.readVarInt())
            );

    public PlaySkillAnimationPayload(int entityId, String animation) {
        this(entityId, animation, -1);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(PlaySkillAnimationPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            ClientAnimationHandler.play(payload.entityId(), payload.animation());
            Minecraft mc = Minecraft.getInstance();
            if (payload.targetEntityId() >= 0 && mc.player != null && mc.player.getId() == payload.entityId()) {
                // Waits through the slide and turns smoothly as the player gets up
                ClientSkillTurnHandler.startSmoothTurn(payload.targetEntityId(), 650L, 220L);
            }
        });
    }
}
