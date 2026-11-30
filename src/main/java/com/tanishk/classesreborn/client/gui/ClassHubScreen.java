package com.tanishk.classesreborn.client.gui;

import com.tanishk.classesreborn.client.ClientHooks;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.RpgClass;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;

public class ClassHubScreen extends Screen {
    private static final int PANEL_W = 340;
    private static final int PANEL_H = 196;
    private int left;
    private int top;

    public ClassHubScreen() {
        super(Component.translatable("gui.classesreborn.class_hub.title"));
    }

    @Override
    protected void init() {
        left = (width - PANEL_W) / 2;
        top = (height - PANEL_H) / 2;
        int buttonY = top + PANEL_H - 30;
        this.addRenderableWidget(Button.builder(Component.translatable("gui.classesreborn.tabs.stats"), b -> ClientHooks.openStatScreen())
                .bounds(left + 18, buttonY, 92, 20).build());
        this.addRenderableWidget(Button.builder(Component.translatable("gui.classesreborn.class_hub.skills"), b -> ClientHooks.openSkillTreeScreen())
                .bounds(left + 124, buttonY, 92, 20).build());
        this.addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> this.onClose())
                .bounds(left + PANEL_W - 110, buttonY, 92, 20).build());
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(left - 1, top - 1, left + PANEL_W + 1, top + PANEL_H + 1, 0xFFB09040);
        graphics.fill(left, top, left + PANEL_W, top + PANEL_H, 0xE6101018);
        graphics.renderOutline(left, top, PANEL_W, PANEL_H, 0xFFFFD700);
        graphics.fill(left + 1, top + 1, left + PANEL_W - 1, top + 25, 0xFF292332);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        PlayerRpgData data = PlayerRpgData.get(mc.player);
        RpgClass rpgClass = data.getSelectedClass();
        if (rpgClass == null) return;

        graphics.drawCenteredString(font, rpgClass.getDisplayName().copy().withStyle(style -> style.withBold(true)),
                left + PANEL_W / 2, top + 9, 0xFFFFD34E);
        Component description = Component.translatable("class.classesreborn." + rpgClass.getId() + ".desc");
        List<FormattedCharSequence> lines = font.split(description, PANEL_W - 32);
        int textY = top + 36;
        for (FormattedCharSequence line : lines) {
            graphics.drawString(font, line, left + 16, textY, 0xFFE0E0E0, false);
            textY += 11;
        }
        textY += 9;
        String stats = String.format("Health %+.1f  |  Armor %+.1f  |  Move %+.3f",
                rpgClass.getMaxHealthBonus(), rpgClass.getArmorBonus(), rpgClass.getMovementSpeedBonus());
        graphics.drawString(font, stats, left + 16, textY, 0xFF9DD6FF, false);
        textY += 13;
        String combat = String.format("Melee %+.1f  |  Ranged x%.2f  |  Healing x%.2f  |  Aggro x%.2f",
                rpgClass.getAttackDamageBonus(), rpgClass.getRangedDamageMultiplier(),
                rpgClass.getHealingMultiplier(), rpgClass.getAggroMultiplier());
        graphics.drawString(font, combat, left + 16, textY, 0xFFFFC477, false);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
