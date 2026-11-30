package com.tanishk.classesreborn.dev;

import com.tanishk.classesreborn.Config;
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
import net.minecraft.server.MinecraftServer;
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
        return isEnabled() && noCooldowns;
    }

    public static void setNoCooldownsEnabled(boolean enabled) {
        noCooldowns = isEnabled() && enabled;
    }

    private static boolean isEnabled() {
        return Config.ENABLE_DEV_TOOLS.get();
    }

    public static void registerPayloads(PayloadRegistrar registrar) {
        registrar.playToServer(
                ToggleCooldownPayload.TYPE,
                ToggleCooldownPayload.STREAM_CODEC,
                ToggleCooldownPayload::handle
        );
        registrar.playToClient(
                CooldownStatePayload.TYPE,
                CooldownStatePayload.STREAM_CODEC,
                CooldownStatePayload::handle
        );
    }

    public static void addSkillTreeToggleButton(Consumer<Button> widgetAdder, int x, int y) {
        if (!isEnabled()) return;
        Button button = Button.builder(buttonLabel(isNoCooldownsEnabled()), btn -> {
            btn.active = false;
            PacketDistributor.sendToServer(new ToggleCooldownPayload(!noCooldowns));
        })
                .bounds(x, y, 92, 20).build();
        skillTreeButton = button;
        widgetAdder.accept(button);
    }

    private static volatile Button skillTreeButton;

    private static Component buttonLabel(boolean enabled) {
        return Component.literal("No CD: " + (enabled ? "ON" : "OFF"))
                .withStyle(style -> style.withColor(enabled ? 0x55DD55 : 0xAAAAAA));
    }

    private static void applyClientState(boolean enabled) {
        setNoCooldownsEnabled(enabled);
        Button button = skillTreeButton;
        if (button != null) {
            button.setMessage(buttonLabel(enabled));
            button.active = true;
        }
    }

    public static void registerCommand(LiteralArgumentBuilder<CommandSourceStack> rpgRoot) {
        if (!isEnabled()) return;
        var dev = Commands.literal("dev")
                .requires(src -> src.hasPermission(2))
                .then(Commands.literal("nocd")
                        .executes(ctx -> toggle(ctx.getSource(), !noCooldowns))
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(ctx -> toggle(ctx.getSource(), BoolArgumentType.getBool(ctx, "enabled")))))
                .then(Commands.literal("clearcd")
                        .executes(ctx -> clearCooldowns(ctx.getSource())));
        rpgRoot.then(dev);
    }

    private static int toggle(CommandSourceStack source, boolean enabled) {
        setNoCooldownsEnabled(enabled);
        MinecraftServer server = source.getServer();
        if (enabled) for (ServerPlayer player : server.getPlayerList().getPlayers()) clearPlayerCooldowns(player);
        syncStateToAll(server);
        source.sendSuccess(() -> Component.literal("[DEV] No Cooldowns: " + (enabled ? "ON" : "OFF")), true);
        return 1;
    }

    private static int clearCooldowns(CommandSourceStack source) {
        if (source.getEntity() instanceof ServerPlayer player) {
            clearPlayerCooldowns(player);
            source.sendSuccess(() -> Component.literal("[DEV] Cleared your cooldowns and recast delays."), false);
        } else {
            for (ServerPlayer player : source.getServer().getPlayerList().getPlayers()) clearPlayerCooldowns(player);
            source.sendSuccess(() -> Component.literal("[DEV] Cleared cooldowns and recast delays for online players."), true);
        }
        return 1;
    }

    private static void clearPlayerCooldowns(ServerPlayer player) {
        PlayerRpgData data = PlayerRpgData.get(player);
        data.setCooldownEndTicks(Collections.emptyMap());
        data.clearActiveWindows();
        com.tanishk.classesreborn.rpg.skill.SkillRegistry.clearRecastDelays(player.getUUID());
        PacketDistributor.sendToPlayer(player, SyncRpgDataPayload.from(data));
    }

    private static void syncStateToAll(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            PacketDistributor.sendToPlayer(player, new CooldownStatePayload(isNoCooldownsEnabled()));
        }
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
                if (!isEnabled()) {
                    PacketDistributor.sendToPlayer(serverPlayer, new CooldownStatePayload(false));
                    return;
                }
                setNoCooldownsEnabled(payload.noCooldownsEnabled);
                MinecraftServer server = serverPlayer.server;
                if (payload.noCooldownsEnabled) {
                    for (ServerPlayer player : server.getPlayerList().getPlayers()) clearPlayerCooldowns(player);
                }
                syncStateToAll(server);
            });
        }
    }

    public record CooldownStatePayload(boolean noCooldownsEnabled) implements CustomPacketPayload {
        public static final Type<CooldownStatePayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("classesreborn", "dev_cooldown_state"));
        public static final StreamCodec<FriendlyByteBuf, CooldownStatePayload> STREAM_CODEC =
                StreamCodec.of((buf, payload) -> buf.writeBoolean(payload.noCooldownsEnabled),
                        buf -> new CooldownStatePayload(buf.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public static void handle(CooldownStatePayload payload, IPayloadContext context) {
            context.enqueueWork(() -> applyClientState(payload.noCooldownsEnabled));
        }
    }
}
