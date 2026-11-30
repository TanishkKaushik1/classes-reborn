package com.tanishk.classesreborn.dev;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.tanishk.classesreborn.network.SyncRpgDataPayload;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Collections;

/**
 * TEMPORARY DEVELOPMENT TOOL — remove this file and its 1-line hooks before public release.
 * Provides `/rpg dev nocd [true|false]` to bypass all skill cooldowns during testing.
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
            if (enabled) {
                PlayerRpgData data = PlayerRpgData.get(player);
                data.setCooldownEndTicks(Collections.emptyMap());
                PacketDistributor.sendToPlayer(player, SyncRpgDataPayload.from(data));
            }
            player.sendSystemMessage(Component.literal("[DEV] No-Cooldown mode: " + (enabled ? "ON" : "OFF")));
        }
        return 1;
    }
}
