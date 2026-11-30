package com.tanishk.classesreborn.client.gui;

import com.tanishk.classesreborn.network.CastSkillPayload;
import com.tanishk.classesreborn.client.ClientHooks;
import com.tanishk.classesreborn.client.ClientSetup;
import com.tanishk.classesreborn.network.EquipSkillSlotPayload;
import com.tanishk.classesreborn.network.ResetSkillsPayload;
import com.tanishk.classesreborn.network.UnlockSkillPayload;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.RpgClass;
import com.tanishk.classesreborn.rpg.skill.Skill;
import com.tanishk.classesreborn.rpg.skill.SkillRegistry;
import com.tanishk.classesreborn.rpg.skill.SkillTier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

import static com.tanishk.classesreborn.client.gui.StoneUi.*;

/** Skill tree restyled as a dark carved stone tablet (uses StoneUi). */
public class SkillTreeScreen extends Screen {
    // ---- Layout ----
    private static final int PANEL_W = 320;
    private static final int PANEL_H = 244;
    private static final int FRAME = 8;
    private static final int PLANK_H = 22;
    private static final int ROW_H = 44;
    private static final int ROW_GAP = 4;
    private static final int PILL_W = 54;
    private static final int PILL_H = 16;
    private static final int PLUS_SIZE = 16;

    /** UI guard only: keep in sync with the server-side max skill level. */
    private static final int MAX_SKILL_LEVEL = 30;

    private static final int COL_UNLOCKED = COL_GOOD;
    private static final int COL_AVAILABLE = COL_ACCENT;
    private static final int COL_LOCKED = 0xFF66645E;

    private final List<SkillRow> rows = new ArrayList<>();
    private int left, top;
    private int boardX, boardY, boardW, boardH;
    private int viewTop, viewBottom;
    private double scroll = 0;
    private int lastSnapshot = 0;

    public SkillTreeScreen() {
        super(Component.translatable("gui.classesreborn.skills.title"));
    }

    @Override
    protected void init() {
        this.rows.clear();
        this.left = (this.width - PANEL_W) / 2;
        this.top = (this.height - PANEL_H) / 2;

        this.boardX = left + FRAME;
        this.boardY = top + FRAME + PLANK_H + 2;
        this.boardW = PANEL_W - FRAME * 2;
        this.boardH = (top + PANEL_H - FRAME - 28) - boardY;
        this.viewTop = boardY + 26;
        this.viewBottom = boardY + boardH - 4;

        Button resetSkillsButton = this.addRenderableWidget(Button.builder(Component.literal("Reset Skills"), b ->
                        PacketDistributor.sendToServer(new ResetSkillsPayload()))
                .bounds(left + 8, top + PANEL_H - FRAME - 24, 92, 20).build());
        this.addRenderableWidget(Button.builder(Component.translatable("gui.classesreborn.tabs.stats"), b -> ClientHooks.openStatScreen())
                .bounds(left + FRAME + 4, top + FRAME + 2, 54, 18).build());
        this.addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> this.onClose())
                .bounds(left + PANEL_W / 2 - 50, top + PANEL_H - FRAME - 24, 100, 20).build());
        com.tanishk.classesreborn.dev.DevCooldownTools.addSkillTreeToggleButton(
                this::addRenderableWidget, left + PANEL_W - FRAME - 96, top + PANEL_H - FRAME - 24);

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null)
            return;
        PlayerRpgData data = PlayerRpgData.get(mc.player);
        resetSkillsButton.active = !data.getAllSkillLevels().isEmpty();
        RpgClass rpgClass = data.getSelectedClass();
        if (rpgClass == null)
            return;

        this.lastSnapshot = snapshot(data, rpgClass);

        int rowW = boardW - 12 - 8;
        int i = 0;
        for (Skill skill : SkillRegistry.getForClass(rpgClass)) {
            boolean unlocked = data.isSkillUnlocked(skill.getId());
            int level = unlocked ? Math.max(1, data.getSkillLevel(skill.getId())) : 0;
            boolean canUnlock = !unlocked && data.canUnlockSkill(skill.getId(), skill.getRequiredLevel());
            boolean canUpgrade = unlocked && data.getSkillPoints() > 0 && level < MAX_SKILL_LEVEL;

            SkillRow row = new SkillRow(boardX + 6, rowW, i++, skill, level, unlocked, canUnlock, canUpgrade);
            this.rows.add(row);
            this.addWidget(row); // events only; rendered manually inside a scissor
        }
        clampScroll();
    }

    private static int snapshot(PlayerRpgData data, RpgClass rpgClass) {
        int h = data.getLevel() * 31 + data.getSkillPoints();
        for (Skill s : SkillRegistry.getForClass(rpgClass)) {
            h = h * 31 + (data.isSkillUnlocked(s.getId()) ? 1 : 0);
            h = h * 31 + data.getSkillLevel(s.getId());
        }
        for (int slot = 0; slot < PlayerRpgData.MAX_ACTIVE_SLOTS; slot++) {
            String eq = SkillRegistry.getActiveSlotSkillId(data, slot);
            h = h * 31 + (eq == null ? 0 : eq.hashCode());
        }
        return h;
    }

    @Override
    public void tick() {
        super.tick();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null)
            return;
        PlayerRpgData data = PlayerRpgData.get(mc.player);
        RpgClass rpgClass = data.getSelectedClass();
        if (rpgClass != null && snapshot(data, rpgClass) != lastSnapshot) {
            this.rebuildWidgets();
        }
    }

    // ---- Scrolling ----
    private int contentHeight() {
        return rows.isEmpty() ? 0 : rows.size() * (ROW_H + ROW_GAP) - ROW_GAP;
    }

    private int maxScroll() {
        return Math.max(0, contentHeight() - (viewBottom - viewTop));
    }

    private void clampScroll() {
        this.scroll = Mth.clamp(scroll, 0, maxScroll());
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        if (maxScroll() > 0) {
            this.scroll -= scrollY * 14;
            clampScroll();
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    // ---- Rendering ----
    @Override
    public void renderBackground(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(gg, mouseX, mouseY, partialTick);

        drawTablet(gg, left, top, PANEL_W, PANEL_H);

        // header band
        int hx = left + FRAME, hy = top + FRAME, hw = PANEL_W - FRAME * 2;
        drawRecess(gg, hx, hy, hw, PLANK_H, STONE_DARK, 4);

        String title = this.title.getString();
        int tw = this.font.width(title);
        int tx = left + PANEL_W / 2 - tw / 2;
        int ty = hy + (PLANK_H - 8) / 2;
        gg.drawString(this.font, title, tx + 1, ty + 1, 0xFF000000, false);
        gg.drawString(this.font, Component.literal(title).withStyle(s -> s.withBold(true)),
                tx, ty, COL_ACCENT, false);

        // board
        drawRecess(gg, boardX, boardY, boardW, boardH, STONE_DEEP, 3);
    }

    @Override
    public void render(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
        super.render(gg, mouseX, mouseY, partialTick);

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null)
            return;
        PlayerRpgData data = PlayerRpgData.get(mc.player);
        RpgClass rpgClass = data.getSelectedClass();

        if (rpgClass == null) {
            gg.drawCenteredString(this.font, "No class selected yet. Use your Class Book!",
                    left + PANEL_W / 2, boardY + boardH / 2 - 4, 0xFFC27070);
            return;
        }

        renderStatsStrip(gg, data, rpgClass);

        gg.enableScissor(boardX + 2, viewTop, boardX + boardW - 2, viewBottom);
        for (SkillRow row : rows) {
            row.setY(viewTop + (int) (row.index * (ROW_H + ROW_GAP) - scroll));
            if (row.getY() + ROW_H >= viewTop && row.getY() <= viewBottom) {
                row.render(gg, mouseX, mouseY, partialTick);
            }
        }
        gg.disableScissor();

        renderScrollbar(gg);

        for (SkillRow row : rows) {
            if (row.isMouseOver(mouseX, mouseY)) {
                gg.renderComponentTooltip(this.font, tooltipFor(row), mouseX, mouseY);
                break;
            }
        }
    }

    private List<Component> tooltipFor(SkillRow row) {
        List<Component> tip = new ArrayList<>();
        SkillTier tier = row.tier;
        int rgb = tier.getColor() & 0xFFFFFF;

        tip.add(row.skill.getDisplayName().copy().withStyle(s -> s.withBold(true)));
        String skillDescriptionKey = "skill.classesreborn." + row.skill.getId() + ".desc";
        if (net.minecraft.client.resources.language.I18n.exists(skillDescriptionKey)) {
            tip.add(Component.translatable(skillDescriptionKey));
        }
        Minecraft tooltipMc = Minecraft.getInstance();
        if (tooltipMc.player != null) {
            int unbound = row.unboundSlot(PlayerRpgData.get(tooltipMc.player));
            if (unbound >= 0) tip.add(Component.literal("[Unbound] Equipped in slot " + (unbound + 1))
                    .withStyle(s -> s.withColor(0xFF6655)));
        }
        if (!row.unlocked) {
            tip.add(Component.literal("Locked - requires Lv. " + row.skill.getRequiredLevel())
                    .withStyle(s -> s.withColor(COL_LOCKED & 0xFFFFFF)));
            tip.add(Component.literal("Starts at tier: " + tier.getDisplayName())
                    .withStyle(s -> s.withColor(rgb)));
            return tip;
        }
        tip.add(Component.literal("Tier: " + tier.getDisplayName()).withStyle(s -> s.withColor(rgb)));
        tip.add(Component.literal("Skill Level: " + row.level));
        tip.add(Component.literal(String.format("Power: x%.2f", tier.getPowerMultiplier())));
        Minecraft mc = Minecraft.getInstance();
        PlayerRpgData data = mc.player == null ? null : PlayerRpgData.get(mc.player);
        String currentScaling = scalingPreview(row.skill.getId(), row.level, tier, data);
        if (!currentScaling.isEmpty()) tip.add(Component.literal("Current effect: " + currentScaling));
        int nextLevel = Math.min(MAX_SKILL_LEVEL, row.level + 1);
        SkillTier nextTier = SkillTier.fromSkillLevel(nextLevel);
        boolean tierUp = nextTier != tier;
        tip.add(Component.literal(String.format("Next: Lv. %d %s (x%.2f)%s", nextLevel,
                        nextTier.getDisplayName(), nextTier.getPowerMultiplier(), tierUp ? " — TIER UP" : ""))
                .withStyle(s -> s.withColor(nextTier.getColor() & 0xFFFFFF)));
        String nextScaling = scalingPreview(row.skill.getId(), nextLevel, nextTier, data);
        if (!nextScaling.isEmpty()) tip.add(Component.literal("Next effect: " + nextScaling));
        if (com.tanishk.classesreborn.rpg.classes.swordsman.SwordsmanSkills.PARRY.equals(row.skill.getId())) {
            tip.add(Component.literal("Cooldown: 2s if the window expires unused or a Close Parry occurs; Perfect Parry resets instantly."));
        } else {
            tip.add(Component.literal("Cooldown: " + formatDuration(row.skill.getCooldownTicksForLevel(row.level))));
        }

        if (row.level >= MAX_SKILL_LEVEL) {
            tip.add(Component.literal("Maximum tier reached").withStyle(s -> s.withColor(COL_AVAILABLE & 0xFFFFFF)));
        }
        return tip;
    }

    private static String scalingPreview(String skillId, int level, SkillTier tier, PlayerRpgData data) {
        int tierIndex = tier.tierIndex();
        if (skillId.equals(com.tanishk.classesreborn.rpg.classes.healer.HealerSkills.HEALING_CIRCLE))
            return String.format("%.1f-block radius", 4.5 + tierIndex * 0.5);
        if (skillId.equals(com.tanishk.classesreborn.rpg.classes.healer.HealerSkills.COOLDOWN_REDUCTION))
            return String.format("%.0f%% reduction, %d-block radius", 20 + tierIndex * 4.0, 8 + tierIndex);
        if (skillId.equals(com.tanishk.classesreborn.rpg.classes.healer.HealerSkills.MENDING))
            return String.format("%.0f%% gear repair, %d-block radius", 15 + tierIndex * 5.0, 8 + tierIndex);
        if (skillId.equals(com.tanishk.classesreborn.rpg.classes.archer.ArcherSkills.MARK))
            return String.format("+%d%% marked damage", Math.min(40, 20 + (level - 1) * 3 + tierIndex * 3));
        if (skillId.equals(com.tanishk.classesreborn.rpg.classes.tank.TankSkills.GATHER))
            return String.format("%.1f-block pull radius", 10 + tierIndex * 1.5);
        if (skillId.equals(com.tanishk.classesreborn.rpg.classes.tank.TankSkills.MINIONS))
            return String.format("%d shadow soldier(s)", 1 + tierIndex);
        if (skillId.equals(com.tanishk.classesreborn.rpg.classes.tank.TankSkills.SHIELD_BASH))
            return String.format("%.1f-block stun radius", 2 + tierIndex * 0.5);
        if (skillId.equals(com.tanishk.classesreborn.rpg.classes.swordsman.SwordsmanSkills.PARRY))
            return String.format("%.1f counter damage", 3 + Math.min(4, (level - 1) * 0.35));
        if (skillId.equals(com.tanishk.classesreborn.rpg.classes.assassin.AssassinSkills.BARRAGE)) {
            int slashes = 5 + (tierIndex + 1) / 2;
            if (data != null && com.tanishk.classesreborn.rpg.ClassStatManager.getEffectiveAttackSpeedBonus(data) >= 0.50) slashes++;
            return slashes + " slashes at 35% weapon damage each";
        }
        return "";
    }

    private static String formatDuration(int ticks) {
        int totalSeconds = Math.max(0, (ticks + 19) / 20);
        int minutes = totalSeconds / 60;
        int seconds = totalSeconds % 60;
        return minutes > 0 ? minutes + ":" + (seconds < 10 ? "0" : "") + seconds : seconds + "s";
    }

    private void renderStatsStrip(GuiGraphics gg, PlayerRpgData data, RpgClass rpgClass) {
        int x = boardX + 6;
        int y = boardY + 4;
        int w = boardW - 12;
        drawRecess(gg, x, y, w, 18, STONE_DARK, 4);

        drawEngraved(gg, this.font, rpgClass.getDisplayName().getString(), x + 8, y + 5, COL_ACCENT);

        String lvl = "Lv. " + data.getLevel();
        String sp = "SP: " + data.getSkillPoints();
        int spColor = data.getSkillPoints() > 0 ? COL_UNLOCKED : COL_TEXT_DIM;
        int spW = this.font.width(sp);
        drawEngraved(gg, this.font, sp, x + w - 8 - spW, y + 5, spColor);
        drawEngraved(gg, this.font, lvl, x + w - 8 - spW - 14 - this.font.width(lvl), y + 5, COL_TEXT);
    }

    private void renderScrollbar(GuiGraphics gg) {
        int max = maxScroll();
        if (max <= 0)
            return;
        int trackX = boardX + boardW - 8;
        int trackH = viewBottom - viewTop;
        gg.fill(trackX - 1, viewTop, trackX + 4, viewBottom, STONE_EDGE);
        gg.fill(trackX, viewTop, trackX + 3, viewBottom, 0xFF0E0E10);

        int thumbH = Math.max(14, (int) ((float) trackH * trackH / contentHeight()));
        int thumbY = viewTop + (int) ((trackH - thumbH) * (scroll / max));
        drawRaised(gg, trackX - 1, thumbY, 5, thumbH, 0xFF4A4A52, true);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ---- Skill slab widget ----
    private class SkillRow extends AbstractButton {
        final int index;
        final Skill skill;
        final int level;
        final SkillTier tier;
        final boolean unlocked, canUnlock, canUpgrade;

        SkillRow(int x, int w, int index, Skill skill, int level,
                 boolean unlocked, boolean canUnlock, boolean canUpgrade) {
            super(x, 0, w, ROW_H, skill.getDisplayName());
            this.index = index;
            this.skill = skill;
            this.level = level;
            this.tier = SkillTier.fromSkillLevel(Math.max(1, level));
            this.unlocked = unlocked;
            this.canUnlock = canUnlock;
            this.canUpgrade = canUpgrade;
            this.active = unlocked || canUnlock;
        }

        private boolean inViewport(double my) {
            return my >= viewTop && my < viewBottom;
        }

        private int pillX() {
            return getX() + width - PILL_W - 8;
        }

        private int plusX() {
            return pillX() - PLUS_SIZE - 4;
        }

        private int plusY() {
            return getY() + (height - PLUS_SIZE) / 2;
        }

        private int slotBtnX(int slot) {
            return plusX() - (PlayerRpgData.MAX_ACTIVE_SLOTS - slot) * 16 - 4;
        }

        private int slotBtnY() {
            return getY() + (height - 14) / 2;
        }

        private int unboundSlot(PlayerRpgData data) {
            for (int slot = 0; slot < PlayerRpgData.MAX_ACTIVE_SLOTS; slot++) {
                if (!skill.getId().equals(data.getSkillInSlot(slot))) continue;
                var key = ClientSetup.getCastSkillKey(slot);
                if (key != null && key.isUnbound()) return slot;
            }
            return -1;
        }

        private int hitSlotBtn(double mx, double my) {
            if (!unlocked)
                return -1;
            int sy = slotBtnY();
            if (my < sy || my >= sy + 14)
                return -1;
            for (int slot = 0; slot < PlayerRpgData.MAX_ACTIVE_SLOTS; slot++) {
                int sx = slotBtnX(slot);
                if (mx >= sx && mx < sx + 14)
                    return slot;
            }
            return -1;
        }

        private boolean overPlus(double mx, double my) {
            return unlocked && mx >= plusX() && mx < plusX() + PLUS_SIZE
                    && my >= plusY() && my < plusY() + PLUS_SIZE;
        }

        @Override
        public boolean isMouseOver(double mx, double my) {
            return super.isMouseOver(mx, my) && inViewport(my);
        }

        @Override
        protected boolean clicked(double mx, double my) {
            return super.clicked(mx, my) && inViewport(my);
        }

        @Override
        public boolean mouseClicked(double mx, double my, int button) {
            if (button == 0 && inViewport(my)) {
                int slot = hitSlotBtn(mx, my);
                if (slot >= 0) {
                    this.playDownSound(Minecraft.getInstance().getSoundManager());
                    PacketDistributor.sendToServer(new EquipSkillSlotPayload(slot, skill.getId()));
                    return true;
                }
                if (overPlus(mx, my)) {
                    if (canUpgrade) {
                        this.playDownSound(Minecraft.getInstance().getSoundManager());
                        PacketDistributor.sendToServer(new UnlockSkillPayload(skill.getId(), Screen.hasShiftDown() ? 5 : 1));
                    }
                    return true;
                }
            }
            return super.mouseClicked(mx, my, button);
        }

        @Override
        public void onPress() {
            if (unlocked) {
                PacketDistributor.sendToServer(new CastSkillPayload(skill.getId()));
                SkillTreeScreen.this.onClose();
            } else if (canUnlock) {
                PacketDistributor.sendToServer(new UnlockSkillPayload(skill.getId()));
            }
        }

        @Override
        protected void renderWidget(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY();
            Minecraft mc = Minecraft.getInstance();
            PlayerRpgData data = mc.player != null ? PlayerRpgData.get(mc.player) : null;
            boolean hover = this.active && this.isHovered() && inViewport(mouseY);
            int tierColor = unlocked ? tier.getColor() : (canUnlock ? COL_AVAILABLE : COL_LOCKED);

            // carved stone slab
            int slabBase = (unlocked || canUnlock) ? (hover ? 0xFF2A2A2F : STONE_DARK) : 0xFF18181B;
            drawRecess(gg, x, y, width, height, slabBase, 3);

            // tier rune strip along the left edge (muted, no glow)
            if (unlocked || canUnlock) {
                gg.fill(x + 1, y + 1, x + 4, y + height - 1, mute(tierColor));
                gg.fill(x + 1, y + 1, x + 2, y + height - 1, tierColor);
            }

            drawSmallRivet(gg, x + 7, y + 4);
            drawSmallRivet(gg, x + width - 10, y + 4);

            // Name
            int nameColor = this.active ? COL_TEXT : COL_TEXT_DIM;
            String nm = getMessage().getString();
            gg.drawString(font, nm, x + 15, y + 7, 0xAA000000, false);
            gg.drawString(font, nm, x + 15, y + 6, nameColor, false);

            // Subline
            if (unlocked) {
                String sub = String.format("%s  Lv.%d  x%.2f", tier.getDisplayName(), level, tier.getPowerMultiplier());
                gg.drawString(font, sub, x + 15, y + 18, tier.getColor(), false);

                // progress through current tier, as a carved groove
                float progress = tier == SkillTier.MYTHIC ? 1f : ((level - 1) % 5 + 1) / 5f;
                int barW = 90;
                gg.fill(x + 14, y + 37, x + 15 + barW, y + 42, STONE_EDGE);
                gg.fill(x + 15, y + 38, x + 14 + barW, y + 41, 0xFF0E0E10);
                int fillW = (int) ((barW - 1) * progress);
                gg.fill(x + 15, y + 38, x + 15 + fillW, y + 41, mute(tier.getColor()));
                gg.fill(x + 15, y + 38, x + 15 + fillW, y + 39, tier.getColor());
                if (data != null) {
                    int unbound = unboundSlot(data);
                    if (unbound >= 0) gg.drawString(font, "[Unbound] Slot " + (unbound + 1),
                            x + 15, y + 28, 0xFFC86555, false);
                }
            } else if (canUnlock) {
                gg.drawString(font, "Ready to unlock (1 SP)", x + 15, y + 18, COL_AVAILABLE, false);
            } else {
                int requiredLevel = skill.getRequiredLevel() + (data == null ? 0 : data.getUnlockedSkillCount());
                gg.drawString(font, "Requires Lv. " + requiredLevel, x + 15, y + 18, COL_LOCKED, false);
            }

            // Active slot buttons
            if (unlocked) {
                String[] slotLabels = {"G", "R", "C", "H"};
                int sy = slotBtnY();
                for (int slot = 0; slot < PlayerRpgData.MAX_ACTIVE_SLOTS; slot++) {
                    int sx = slotBtnX(slot);
                    boolean equipped = data != null && skill.getId().equals(SkillRegistry.getActiveSlotSkillId(data, slot));
                    boolean slotHover = inViewport(mouseY) && mouseX >= sx && mouseX < sx + 14 && mouseY >= sy && mouseY < sy + 14;
                    if (equipped) {
                        // pressed-in, gold-engraved
                        drawRecess(gg, sx, sy, 14, 14, 0xFF1A1A1D, 2);
                        gg.renderOutline(sx, sy, 14, 14, 0xAAB8983F);
                    } else {
                        drawRaised(gg, sx, sy, 14, 14, slotHover ? 0xFF4A4A52 : 0xFF38383E, true);
                    }
                    gg.drawCenteredString(font, slotLabels[slot], sx + 7, sy + 3,
                            equipped ? COL_ACCENT : COL_TEXT);
                }
            }

            // Upgrade "+" / MAX
            if (unlocked) {
                if (level >= MAX_SKILL_LEVEL) {
                    String max = "MAX";
                    gg.drawString(font, max, plusX() + PLUS_SIZE - font.width(max), plusY() + 4, COL_AVAILABLE, false);
                } else {
                    boolean plusHover = canUpgrade && mouseX >= plusX() && mouseX < plusX() + PLUS_SIZE
                            && mouseY >= plusY() && mouseY < plusY() + PLUS_SIZE && inViewport(mouseY);
                    int face = !canUpgrade ? 0xFF222225 : (plusHover ? 0xFF4A4A52 : 0xFF38383E);
                    drawRaised(gg, plusX(), plusY(), PLUS_SIZE, PLUS_SIZE, face, canUpgrade);
                    int pc = !canUpgrade ? 0xFF55534E : (plusHover ? 0xFFF0D98A : COL_ACCENT);
                    int cx = plusX() + PLUS_SIZE / 2, cy = plusY() + PLUS_SIZE / 2;
                    gg.fill(cx - 3, cy, cx + 4, cy + 1, pc);
                    gg.fill(cx, cy - 3, cx + 1, cy + 4, pc);
                }
            }

            // Action pill
            String label = unlocked ? "Cast" : (canUnlock ? "Unlock" : "Locked");
            int pillY = y + (height - PILL_H) / 2;
            int pillFace = unlocked ? (hover ? 0xFF4C6246 : 0xFF3A4A36)
                    : canUnlock ? (hover ? 0xFF77622B : 0xFF5C4C22)
                    : 0xFF222225;
            drawRaised(gg, pillX(), pillY, PILL_W, PILL_H, pillFace, this.active);
            gg.drawCenteredString(font, label, pillX() + PILL_W / 2, pillY + 4,
                    this.active ? COL_TEXT : COL_TEXT_DIM);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            this.defaultButtonNarrationText(output);
        }
    }
}