package com.tanishk.classesreborn.client;

import com.tanishk.classesreborn.network.CastSkillPayload;
import com.tanishk.classesreborn.network.MoveInputPayload;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.RpgClass;
import com.tanishk.classesreborn.rpg.skill.Skill;
import com.tanishk.classesreborn.rpg.skill.SkillRegistry;
import com.tanishk.classesreborn.client.gui.ClassSelectionScreen;
import com.tanishk.classesreborn.client.gui.ClassHubScreen;
import com.tanishk.classesreborn.client.gui.SkillTreeScreen;
import com.tanishk.classesreborn.client.gui.StatScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;

public final class ClientHooks {
    private ClientHooks() {
    }

    public static void openClassSelectionScreen() {
        Minecraft.getInstance().setScreen(new ClassSelectionScreen());
    }

    public static void openClassHubScreen() {
        Minecraft.getInstance().setScreen(new ClassHubScreen());
    }

    public static void openSkillTreeScreen() {
        Minecraft.getInstance().setScreen(new SkillTreeScreen());
    }

    public static void openStatScreen() {
        Minecraft.getInstance().setScreen(new StatScreen());
    }

    public static void castActiveSkillSlot(int slotIndex, String keyLabel) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        PlayerRpgData data = PlayerRpgData.get(mc.player);
        RpgClass rpgClass = data.getSelectedClass();
        if (rpgClass == null) return;

        String skillId = SkillRegistry.getActiveSlotSkillId(data, slotIndex);
        if (skillId == null || skillId.isBlank()) {
            List<Skill> classSkills = SkillRegistry.getForClass(rpgClass);
            int limit = Math.min(PlayerRpgData.MAX_ACTIVE_SLOTS, classSkills.size());
            if (slotIndex < limit) skillId = classSkills.get(slotIndex).getId();
        }

        if (skillId == null || skillId.isBlank()) {
            mc.player.displayClientMessage(
                    Component.literal("No skill assigned to [" + keyLabel + "] (Slot " + (slotIndex + 1) + ")"), true);
            return;
        }

        PacketDistributor.sendToServer(new MoveInputPayload(mc.player.input.forwardImpulse, mc.player.input.leftImpulse));
        PacketDistributor.sendToServer(new CastSkillPayload(skillId));
    }
}
