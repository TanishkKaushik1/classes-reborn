package com.tanishk.classesreborn.client.gui;

import com.tanishk.classesreborn.network.SelectClassPayload;
import com.tanishk.classesreborn.rpg.RpgClass;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.List;

import static com.tanishk.classesreborn.client.gui.StoneUi.*;

/** Class selection restyled as a dark carved stone tablet (uses StoneUi). */
public class ClassSelectionScreen extends Screen {
    // ---- Layout ----
    private static final int PANEL_W = 340;
    private static final int PANEL_H = 210;
    private static final int PAD = 10;
    private static final int LIST_W = 100;
    private static final int ENTRY_H = 24;
    private static final int ENTRY_GAP = 4;

    // ---- Stat bar scaling (tweak to match your balance) ----
    private static final double MAX_HP_BONUS = 20.0;
    private static final double MAX_ARMOR_BONUS = 10.0;
    private static final double MAX_AGGRO = 3.0;

    private RpgClass selected = RpgClass.TANK;
    private int left, top;

    public ClassSelectionScreen() {
        super(Component.translatable("gui.classesreborn.select_class.title"));
    }

    @Override
    protected void init() {
        this.left = (this.width - PANEL_W) / 2;
        this.top = (this.height - PANEL_H) / 2;

        RpgClass[] classes = RpgClass.values();
        int listX = left + PAD;
        int listY = top + 34;
        for (int i = 0; i < classes.length; i++) {
            RpgClass c = classes[i];
            this.addRenderableWidget(new ClassEntry(
                    listX, listY + i * (ENTRY_H + ENTRY_GAP), LIST_W, ENTRY_H, c));
        }

        int btnY = top + PANEL_H - PAD - 20;
        int infoX = left + PAD + LIST_W + PAD;
        int infoW = PANEL_W - (infoX - left) - PAD;
        int half = (infoW - 6) / 2;

        this.addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> this.onClose())
                .bounds(infoX, btnY, half, 20).build());
        this.addRenderableWidget(Button.builder(
                        Component.translatable("gui.classesreborn.select_class.confirm"),
                        b -> confirm())
                .bounds(infoX + half + 6, btnY, half, 20).build());
    }

    private void confirm() {
        PacketDistributor.sendToServer(new SelectClassPayload(this.selected.getId()));
        this.onClose();
    }

    // Drawn inside renderBackground so the blur only happens once per frame (required in 1.21+).
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);

        drawTablet(g, left, top, PANEL_W, PANEL_H);

        // Title band
        drawRecess(g, left + 8, top + 8, PANEL_W - 16, 20, STONE_DARK, 4);

        // Info section
        int infoX = left + PAD + LIST_W + PAD;
        int infoW = PANEL_W - (infoX - left) - PAD;
        drawRecess(g, infoX, top + 34, infoW, (top + PANEL_H - PAD - 26) - (top + 34), STONE_DEEP, 3);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick); // background + widgets

        String title = this.title.getString();
        int tw = this.font.width(title);
        int tx = left + PANEL_W / 2 - tw / 2;
        int ty = top + 14;
        g.drawString(this.font, title, tx + 1, ty + 1, 0xFF000000, false);
        g.drawString(this.font, Component.literal(title).withStyle(s -> s.withBold(true)),
                tx, ty, COL_ACCENT, false);

        renderInfo(g);
    }

    private void renderInfo(GuiGraphics g) {
        int infoX = left + PAD + LIST_W + PAD;
        int infoW = PANEL_W - (infoX - left) - PAD;
        int x = infoX + 8;
        int innerW = infoW - 16;
        int y = top + 42;

        // Class name
        String name = Component.translatable("class.classesreborn." + selected.getId()).getString();
        g.drawString(this.font, Component.literal(name).withStyle(s -> s.withBold(true)),
                x + 1, y + 1, 0xAA000000, false);
        g.drawString(this.font, Component.literal(name).withStyle(s -> s.withBold(true)),
                x, y, COL_ACCENT, false);
        y += 14;

        drawDivider(g, x, y + 2, innerW);
        y += 10;

        // Wrapped description
        Component desc = Component.translatable("class.classesreborn." + selected.getId() + ".desc");
        List<FormattedCharSequence> lines = this.font.split(desc, innerW);
        for (FormattedCharSequence line : lines) {
            g.drawString(this.font, line, x, y, COL_TEXT, false);
            y += 10;
        }
        y += 8;

        // Stat bars (colors muted so they sit in the stone)
        y = drawStat(g, x, y, innerW, "Max HP", formatSigned(selected.getMaxHealthBonus()),
                selected.getMaxHealthBonus() / MAX_HP_BONUS, 0xFF55DD55);
        y = drawStat(g, x, y, innerW, "Armor", formatSigned(selected.getArmorBonus()),
                selected.getArmorBonus() / MAX_ARMOR_BONUS, 0xFF55AAFF);
        drawStat(g, x, y, innerW, "Aggro", String.format("%.2fx", selected.getAggroMultiplier()),
                selected.getAggroMultiplier() / MAX_AGGRO, 0xFFFF9944);
    }

    private int drawStat(GuiGraphics g, int x, int y, int w, String label, String value,
                         double fraction, int color) {
        int c = mute(color);
        g.drawString(this.font, label, x, y, COL_TEXT_DIM, false);
        g.drawString(this.font, value, x + w - this.font.width(value), y, c, false);
        y += 10;

        // carved groove
        g.fill(x, y, x + w, y + 6, STONE_EDGE);
        g.fill(x + 1, y + 1, x + w - 1, y + 5, 0xFF0E0E10);
        int filled = (int) ((w - 2) * Mth.clamp(fraction, 0.0, 1.0));
        g.fill(x + 1, y + 1, x + 1 + filled, y + 5, c);
        g.fill(x + 1, y + 1, x + 1 + filled, y + 2, shade(c, 40));
        return y + 12;
    }

    private static String formatSigned(double val) {
        return (val >= 0 ? "+" : "") + String.format("%.1f", val);
    }

    // ---- Keyboard support: up/down to browse, Enter to confirm ----
    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        RpgClass[] all = RpgClass.values();
        if (key == GLFW.GLFW_KEY_DOWN || key == GLFW.GLFW_KEY_UP) {
            int dir = key == GLFW.GLFW_KEY_DOWN ? 1 : -1;
            this.selected = all[Math.floorMod(this.selected.ordinal() + dir, all.length)];
            return true;
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            confirm();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ---- Custom list entry widget ----
    private class ClassEntry extends AbstractButton {
        private final RpgClass rpgClass;

        ClassEntry(int x, int y, int w, int h, RpgClass rpgClass) {
            super(x, y, w, h, rpgClass.getDisplayName());
            this.rpgClass = rpgClass;
        }

        @Override
        public void onPress() {
            ClassSelectionScreen.this.selected = this.rpgClass;
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            boolean isSelected = ClassSelectionScreen.this.selected == this.rpgClass;
            boolean hot = isHoveredOrFocused();
            int x = getX(), y = getY();

            if (isSelected) {
                // pressed-in slab with a gold rune strip
                drawRecess(g, x, y, width, height, 0xFF26262B, 3);
                g.fill(x + 1, y + 1, x + 4, y + height - 1, COL_ACCENT);
                g.renderOutline(x, y, width, height, 0x99B8983F);
            } else {
                drawRaised(g, x, y, width, height, hot ? 0xFF3C3C43 : 0xFF303036, true);
            }

            int textColor = isSelected ? COL_ACCENT : (hot ? 0xFFF0EADA : COL_TEXT);
            String label = getMessage().getString();
            int ty = y + (height - 8) / 2;
            g.drawString(font, label, x + 11, ty + 1, 0xAA000000, false);
            g.drawString(font, label, x + 11, ty, textColor, false);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            this.defaultButtonNarrationText(output);
        }
    }
}