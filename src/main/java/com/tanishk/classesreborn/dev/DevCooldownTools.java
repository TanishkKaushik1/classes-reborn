package com.tanishk.classesreborn.dev;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.tanishk.classesreborn.network.SyncRpgDataPayload;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import net.minecraft.client.gui.components.Button;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.Collections;
import java.util.function.Consumer;

/**
 * TEMPORARY DEVELOPMENT TOOL — remove this file and its 1-line hooks before public release.
 * Provides both an in-game button in the Skill Tree screen (`K`) and `/rpg dev nocd [true|false]`.
 */
public final class DevCooldownTools {
    private static volatile boolean noCooldowns = false;

    private DevCooldownTools() {
    }

    public static boolean isNoCooldownsEnabled() {
        return noCooldowns;
    }

    public static void setNoCooldownsEnabled(boolean enabled) {
        noCooldowns = enabled;
    }

    public static void registerPayloads(PayloadRegistrar registrar) {
        registrar.playToServer(
                ToggleCooldownPayload.TYPE,
                ToggleCooldownPayload.STREAM_CODEC,
                ToggleCooldownPayload::handle
        );
    }

    public static void addSkillTreeToggleButton(Consumer<Button> widgetAdder, int x, int y) {
        widgetAdder.accept(Button.builder(buttonLabel(), btn -> {
            boolean next = !noCooldowns;
            noCooldowns = next;
            btn.setMessage(buttonLabel());
            PacketDistributor.sendToServer(new ToggleCooldownPayload(next));
        }).bounds(x, y, 92, 20).build());
    }

    private static Component buttonLabel() {
        return Component.literal("DEV CD: " + (noCooldowns ? "OFF" : "ON"));
    }

    public static void registerCommand(LiteralArgumentBuilder<CommandSourceStack> rpgRoot) {
        rpgRoot.then(Commands.literal("dev")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("nocd")
                        .executes(ctx -> toggle(ctx.getSource(), !noCooldowns))
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(ctx -> toggle(ctx.getSource(), BoolArgumentType.getBool(ctx, "enabled"))))));
    }

    private static int toggle(CommandSourceStack source, boolean enabled) {
        setNoCooldownsEnabled(enabled);
        if (source.getEntity() instanceof ServerPlayer player) {
            applyToggleForPlayer(player, enabled);
        }
        return 1;
    }

    private static void applyToggleForPlayer(ServerPlayer player, boolean enabled) {
        if (enabled) {
            PlayerRpgData data = PlayerRpgData.get(player);
            data.setCooldownEndTicks(Collections.emptyMap());
            PacketDistributor.sendToPlayer(player, SyncRpgDataPayload.from(data));
        }
        player.sendSystemMessage(Component.literal("[DEV] Cooldowns: " + (enabled ? "OFF (No Cooldown)" : "ON (Normal)")));
    }

    public record ToggleCooldownPayload(boolean noCooldownsEnabled) implements CustomPacketPayload {
        public static final Type<ToggleCooldownPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("classesreborn", "dev_toggle_cooldown"));

        public static final StreamCodec<FriendlyByteBuf, ToggleCooldownPayload> STREAM_CODEC =
                StreamCodec.of(
                        (buf, p) -> buf.writeBoolean(p.noCooldownsEnabled),
                        buf -> new ToggleCooldownPayload(buf.readBoolean())
                );

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(ToggleCooldownPayload payload, IPayloadContext context) {
            context.enqueueWork(() -> {
                if (!(context.player() instanceof ServerPlayer serverPlayer)) return;
                setNoCooldownsEnabled(payload.noCooldownsEnabled);
                applyToggleForPlayer(serverPlayer, payload.noCooldownsEnabled);
            });
        }
    }
}
