package com.tanishk.classesreborn.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.tanishk.classesreborn.item.ModItems;
import com.tanishk.classesreborn.network.SyncRpgDataPayload;
import com.tanishk.classesreborn.rpg.ClassStatManager;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.RpgClass;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Arrays;

public class RpgCommands {
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        var rpg = Commands.literal("rpg")
                .then(Commands.literal("info")
                        .executes(ctx -> info(ctx.getSource(), ctx.getSource().getPlayerOrException()))
                        .then(Commands.argument("player", EntityArgument.player())
                                .executes(ctx -> info(ctx.getSource(), EntityArgument.getPlayer(ctx, "player")))))
                .then(Commands.literal("setclass")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("class", StringArgumentType.word())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                        Arrays.stream(RpgClass.values()).map(RpgClass::getId), builder))
                                .executes(ctx -> setClass(ctx.getSource(), StringArgumentType.getString(ctx, "class"),
                                        ctx.getSource().getPlayerOrException()))
                                .then(Commands.argument("player", EntityArgument.player())
                                        .executes(ctx -> setClass(ctx.getSource(), StringArgumentType.getString(ctx, "class"),
                                                EntityArgument.getPlayer(ctx, "player"))))))
                .then(Commands.literal("addxp")
                        .requires(src -> src.hasPermission(2))
                        .then(Commands.argument("amount", IntegerArgumentType.integer(1))
                                .executes(ctx -> addXp(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "amount"),
                                        ctx.getSource().getPlayerOrException()))
                                .then(Commands.argument("player", EntityArgument.player())
                                        .executes(ctx -> addXp(ctx.getSource(), IntegerArgumentType.getInteger(ctx, "amount"),
                                                EntityArgument.getPlayer(ctx, "player"))))))
                .then(Commands.literal("reset")
                        .requires(src -> src.hasPermission(2))
                        .executes(ctx -> reset(ctx.getSource(), ctx.getSource().getPlayerOrException()))
                        .then(Commands.argument("player", EntityArgument.player())
                                .executes(ctx -> reset(ctx.getSource(), EntityArgument.getPlayer(ctx, "player")))));

        com.tanishk.classesreborn.dev.DevCooldownTools.registerCommand(rpg);
        dispatcher.register(rpg);
    }

    private static int info(CommandSourceStack source, ServerPlayer target) {
        PlayerRpgData data = PlayerRpgData.get(target);
        String cls = data.hasSelectedClass() ? data.getSelectedClass().getId() : "none";
        source.sendSuccess(() -> Component.literal(target.getGameProfile().getName() + " — Class: " + cls
                + " | Level: " + data.getLevel() + " | XP: " + data.getXp() + "/" + data.getXpForNextLevel()
                + " | Skill Points: " + data.getSkillPoints()), false);
        return 1;
    }

    private static int setClass(CommandSourceStack source, String id, ServerPlayer target) {
        RpgClass chosen = RpgClass.byId(id);
        if (chosen == null) {
            source.sendFailure(Component.literal("Unknown class: " + id));
            return 0;
        }
        PlayerRpgData data = PlayerRpgData.get(target);
        data.setSelectedClass(chosen);
        ClassStatManager.applyStats(target, data);
        PacketDistributor.sendToPlayer(target, SyncRpgDataPayload.from(data));
        target.sendSystemMessage(Component.literal("Set class to " + chosen.getId()));
        source.sendSuccess(() -> Component.literal("Set " + target.getGameProfile().getName() + "'s class to " + chosen.getId()), true);
        return 1;
    }

    private static int addXp(CommandSourceStack source, int amount, ServerPlayer target) {
        PlayerRpgData data = PlayerRpgData.get(target);
        int gained = data.addXp(amount);
        if (gained > 0) ClassStatManager.applyStats(target, data);
        PacketDistributor.sendToPlayer(target, SyncRpgDataPayload.from(data));
        source.sendSuccess(() -> Component.literal("Added " + amount + " XP to " + target.getGameProfile().getName()
                + " (Level " + data.getLevel() + ")"), true);
        if (source.getEntity() != target) {
            target.sendSystemMessage(Component.literal("Added " + amount + " XP (Level " + data.getLevel() + ")"));
        }
        return 1;
    }

    private static int reset(CommandSourceStack source, ServerPlayer target) {
        PlayerRpgData data = PlayerRpgData.get(target);
        data.copyFrom(new PlayerRpgData());
        ClassStatManager.clearStats(target);
        ItemStack book = new ItemStack(ModItems.CLASS_BOOK.get());
        if (!target.getInventory().add(book)) target.drop(book, false);
        data.setReceivedClassBook(true);
        PacketDistributor.sendToPlayer(target, SyncRpgDataPayload.from(data));
        target.sendSystemMessage(Component.literal("RPG class reset. Use your Class Book!"));
        source.sendSuccess(() -> Component.literal("Reset RPG data for " + target.getGameProfile().getName() + "."), true);
        return 1;
    }
}
