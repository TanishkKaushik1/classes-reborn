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

import static com.tanishk.classesreborn.client.gui.StoneUi.*;

/** Class hub restyled as a dark carved stone tablet (uses StoneUi). */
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

        drawTablet(graphics, left, top, PANEL_W, PANEL_H);

        // title band
        drawRecess(graphics, left + 8, top + 8, PANEL_W - 16, 20, STONE_DARK, 4);

        // content slab (description + stat lines)
        int slabY = top + 32;
        int slabH = (top + PANEL_H - 36) - slabY;
        drawRecess(graphics, left + 8, slabY, PANEL_W - 16, slabH, STONE_DEEP, 3);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        PlayerRpgData data = PlayerRpgData.get(mc.player);
        RpgClass rpgClass = data.getSelectedClass();
        if (rpgClass == null) return;

        // engraved class name
        String name = rpgClass.getDisplayName().getString();
        int nw = font.width(name);
        int nx = left + PANEL_W / 2 - nw / 2;
        int ny = top + 14;
        Component bold = Component.literal(name).withStyle(style -> style.withBold(true));
        graphics.drawString(font, bold, nx + 1, ny + 1, 0xFF000000, false);
        graphics.drawString(font, bold, nx, ny, COL_ACCENT, false);

        Component description = Component.translatable("class.classesreborn." + rpgClass.getId() + ".desc");
        List<FormattedCharSequence> lines = font.split(description, PANEL_W - 40);
        int textY = top + 40;
        for (FormattedCharSequence line : lines) {
            graphics.drawString(font, line, left + 18, textY, COL_TEXT, false);
            textY += 11;
        }
        textY += 5;
        drawDivider(graphics, left + 30, textY, PANEL_W - 60);
        textY += 9;

        String stats = String.format("Health %+.1f  |  Armor %+.1f  |  Move %+.3f",
                rpgClass.getMaxHealthBonus(), rpgClass.getArmorBonus(), rpgClass.getMovementSpeedBonus());
        graphics.drawString(font, stats, left + 18, textY, mute(0xFF9DD6FF), false);
        textY += 13;
        String combat = String.format("Melee %+.1f  |  Ranged x%.2f  |  Healing x%.2f  |  Aggro x%.2f",
                rpgClass.getAttackDamageBonus(), rpgClass.getRangedDamageMultiplier(),
                rpgClass.getHealingMultiplier(), rpgClass.getAggroMultiplier());
        graphics.drawString(font, combat, left + 18, textY, mute(0xFFFFC477), false);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}