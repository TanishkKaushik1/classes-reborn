package com.tanishk.classesreborn.client.hud;

import com.tanishk.classesreborn.Config;
import com.tanishk.classesreborn.client.ClientSetup;
import com.tanishk.classesreborn.client.gui.RpgUi;
import com.tanishk.classesreborn.rpg.AllyHelper;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.RpgClass;
import com.tanishk.classesreborn.rpg.skill.Skill;
import com.tanishk.classesreborn.rpg.skill.SkillRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class RpgHudOverlay implements LayeredDraw.Layer {
    private static final int MARGIN = 14;
    private static final int FRAME = 3;
    private static final int PAD = 5;
    private static final int PLANK_H = 14;
    private static final int BAR_W = 100;
    private static final int BAR_H = 6;
    private static final int SKILL_W = 184;
    private static final int SKILL_H = 22;
    private static final int PARTY_W = 190;
    private static final int PARTY_ROW_H = 18;

    private static final int COL_ACCENT = 0xFFFFD700;
    private static final int COL_TEXT = 0xFFE0E0E0;
    private static final int COL_TEXT_DIM = 0xFFA0A0A0;

    private final Map<String, Integer> previousCooldownTicks = new HashMap<>();
    private final Map<String, Long> readyFlashUntil = new HashMap<>();
    private final Map<String, Integer> activeWindowMaxTicks = new HashMap<>();
    private UUID lastHudPlayer;
    private float shownFraction;
    private int lastLevel = -1;
    private float levelUpFlare;

    @Override
    public void render(GuiGraphics g, DeltaTracker deltaTracker) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui || mc.getDebugOverlay().showDebugScreen()) return;
        PlayerRpgData data = PlayerRpgData.get(mc.player);
        RpgClass rpgClass = data.getSelectedClass();
        if (rpgClass == null) return;
        if (!mc.player.getUUID().equals(lastHudPlayer)) {
            previousCooldownTicks.clear();
            readyFlashUntil.clear();
            activeWindowMaxTicks.clear();
            lastHudPlayer = mc.player.getUUID();
        }

        Font font = mc.font;
        float dt = deltaTracker.getGameTimeDeltaTicks();
        int level = data.getLevel();
        int xp = data.getXp();
        int needed = data.getXpForNextLevel();
        float target = needed > 0 ? Mth.clamp((float) xp / needed, 0f, 1f) : 1f;
        if (level != lastLevel) {
            if (lastLevel != -1 && level > lastLevel) levelUpFlare = 1f;
            shownFraction = target;
            lastLevel = level;
        } else {
            shownFraction = Mth.lerp(Math.min(1f, 0.15f * dt), shownFraction, target);
        }
        levelUpFlare = Math.max(0f, levelUpFlare - 0.02f * dt);

        String name = rpgClass.getDisplayName().getString();
        String lvl = "Lv." + level;
        String xpText = xp + " / " + needed + " XP";
        int sp = data.getSkillPoints();
        String skillsKey = ClientSetup.OPEN_SKILLS_KEY.getTranslatedKeyMessage().getString();
        String spText = sp > 0 ? "+" + sp + " SP [" + skillsKey + "]" : null;

        int cardInnerW = Math.max(BAR_W, Math.max(font.width(name) + 10 + font.width(lvl),
                spText == null ? 0 : font.width(spText)));
        int cardW = cardInnerW + (FRAME + PAD) * 2;
        int boardH = PAD + BAR_H + 3 + 9 + 4 + (spText != null ? 11 : 0);
        int cardH = FRAME + PLANK_H + 1 + boardH + FRAME;

        List<String> equippedSkills = new ArrayList<>();
        for (int slot = 0; slot < PlayerRpgData.MAX_ACTIVE_SLOTS; slot++) {
            String id = SkillRegistry.getActiveSlotSkillId(data, slot);
            if (id != null && !id.isBlank() && SkillRegistry.get(id) != null) equippedSkills.add(id);
        }
        List<Player> teammates = findNearbyTeammates(mc);
        int skillsH = equippedSkills.size() * SKILL_H;
        int partyH = teammates.isEmpty() ? 0 : 14 + teammates.size() * PARTY_ROW_H;
        int totalH = cardH + 6 + skillsH + (partyH > 0 ? 6 + partyH : 0);
        int totalW = Math.max(cardW, Math.max(equippedSkills.isEmpty() ? 0 : SKILL_W,
                teammates.isEmpty() ? 0 : PARTY_W));
        int screenW = mc.getWindow().getGuiScaledWidth();
        int screenH = mc.getWindow().getGuiScaledHeight();
        Config.HudCorner corner = Config.HUD_CORNER.get();
        boolean rightAligned = corner == Config.HudCorner.TOP_RIGHT;
        int baseX = rightAligned ? screenW - MARGIN - totalW : MARGIN;
        int baseY = corner == Config.HudCorner.BOTTOM_LEFT ? Math.max(MARGIN, screenH - MARGIN - totalH) : MARGIN;
        int x = rightAligned ? baseX + totalW - cardW : baseX;
        float t = RpgUi.time();
        float intensity = 0.35f + (sp > 0 ? 0.2f : 0f) + 0.7f * levelUpFlare;

        drawXpCard(g, font, mc, data, x, baseY, cardW, cardH, boardH, name, lvl, xpText, spText, shownFraction, t, intensity, deltaTracker);
        int nextY = baseY + cardH + 6;
        nextY = renderSkillBars(g, font, mc, data, equippedSkills, baseX, nextY);
        if (!teammates.isEmpty()) renderPartyStrip(g, font, mc, teammates, baseX, nextY + 6);
    }

    private static void drawXpCard(GuiGraphics g, Font font, Minecraft mc, PlayerRpgData data,
                                   int x, int y, int w, int h, int boardH, String name, String lvl,
                                   String xpText, String spText, float fraction, float t, float intensity,
                                   DeltaTracker deltaTracker) {
        RpgUi.drawPanel(g, x, y, w, h, t, intensity);
        int plankX = x + FRAME, plankY = y + FRAME, plankW = w - FRAME * 2;
        RpgUi.drawPlank(g, plankX, plankY, plankW, PLANK_H);
        int textY = plankY + (PLANK_H - 8) / 2;
        g.drawString(font, name, plankX + PAD, textY, COL_ACCENT, true);
        g.drawString(font, lvl, plankX + plankW - PAD - font.width(lvl), textY, COL_TEXT, true);

        int boardX = x + FRAME;
        int boardY = plankY + PLANK_H + 1;
        RpgUi.drawBoard(g, boardX, boardY, w - FRAME * 2, boardH);
        int cx = boardX + PAD;
        int cy = boardY + PAD;
        int barW = w - (FRAME + PAD) * 2;
        g.fill(cx - 1, cy - 1, cx + barW + 1, cy + BAR_H + 1, 0xFF000000);
        g.fill(cx, cy, cx + barW, cy + BAR_H, 0xFF1A0A0A);
        int filled = (int) (barW * fraction);
        if (filled > 0) {
            g.fillGradient(cx, cy, cx + filled, cy + BAR_H, 0xFFFFC830, 0xFFD04010);
            g.fill(cx, cy, cx + filled, cy + 1, 0x66FFFFFF);
            if (filled < barW) {
                int flicker = (int) (160 + 95 * (0.5f + 0.5f * Mth.sin(t * 12f)));
                g.fill(cx + filled - 1, cy, cx + filled, cy + BAR_H, (flicker << 24) | 0xFFEE88);
            }
        }
        for (int i = 1; i <= 3; i++) g.fill(cx + barW * i / 4, cy, cx + barW * i / 4 + 1, cy + BAR_H, 0x66000000);
        cy += BAR_H + 3;
        g.drawString(font, xpText, cx, cy, COL_TEXT_DIM, false);
        cy += 13;
        if (spText != null) {
            float pulse = 0.65f + 0.35f * Mth.sin(
                    (mc.player.tickCount + deltaTracker.getGameTimeDeltaPartialTick(false)) * 0.2f);
            int alpha = (int) (255 * pulse);
            g.drawString(font, spText, cx, cy - 2, (alpha << 24) | 0x55DD55, true);
        }
    }

    private int renderSkillBars(GuiGraphics g, Font font, Minecraft mc, PlayerRpgData data,
                                List<String> equippedSkills, int x, int y) {
        if (mc.level == null) return y;
        long now = mc.level.getGameTime();
        Set<String> currentIds = new HashSet<>(equippedSkills);
        previousCooldownTicks.keySet().retainAll(currentIds);
        activeWindowMaxTicks.keySet().retainAll(currentIds);
        readyFlashUntil.keySet().retainAll(currentIds);
        int row = 0;
        for (int slot = 0; slot < PlayerRpgData.MAX_ACTIVE_SLOTS; slot++) {
            String skillId = SkillRegistry.getActiveSlotSkillId(data, slot);
            Skill skill = skillId == null ? null : SkillRegistry.get(skillId);
            if (skill == null) continue;
            int skillLevel = Math.max(1, data.getSkillLevel(skillId));
            int totalCooldown = skill.getCooldownTicksForLevel(skillLevel);
            int activeTicks = data.getRemainingActiveTicks(skillId, now);
            int remainingCooldown = data.getRemainingCooldownTicks(skillId, now);
            Integer previous = previousCooldownTicks.put(skillId, remainingCooldown);
            if (previous != null && previous > 0 && remainingCooldown == 0 && totalCooldown >= 200) {
                readyFlashUntil.put(skillId, now + 14);
                mc.level.playLocalSound(mc.player.getX(), mc.player.getY(), mc.player.getZ(),
                        SoundEvents.NOTE_BLOCK_CHIME.value(), SoundSource.PLAYERS, 0.45f, 1.7f, false);
            }

            float fill;
            String status;
            int fillColor;
            int labelColor;
            if (activeTicks > 0) {
                int maxTicks = activeWindowMaxTicks.merge(skillId, activeTicks, Math::max);
                fill = Mth.clamp(activeTicks / (float) Math.max(1, maxTicks), 0f, 1f);
                status = "Active " + formatDuration(activeTicks);
                fillColor = 0xFFFFB347;
                labelColor = 0xFFFFD76A;
            } else if (remainingCooldown > 0) {
                activeWindowMaxTicks.remove(skillId);
                fill = Mth.clamp(remainingCooldown / (float) Math.max(1, totalCooldown), 0f, 1f);
                status = formatDuration(remainingCooldown);
                fillColor = 0xFF777783;
                labelColor = 0xFFBBBBBB;
            } else {
                activeWindowMaxTicks.remove(skillId);
                fill = 1f;
                status = "Ready";
                fillColor = 0xFF55DD55;
                labelColor = 0xFFFFD75A;
            }

            int ry = y + row * SKILL_H;
            int flashAlpha = (int) (0x70 * Mth.clamp((readyFlashUntil.getOrDefault(skillId, 0L) - now) / 14f, 0f, 1f));
            g.fill(x, ry, x + SKILL_W, ry + SKILL_H - 2, 0xB8000000 | (flashAlpha > 0 ? 0x00302000 : 0));
            g.renderOutline(x, ry, SKILL_W, SKILL_H - 2,
                    flashAlpha > 0 ? ((flashAlpha << 24) | 0x00FFD23F) : 0x55444444);
            String keyName = "[" + getSlotKeyName(slot) + "] ";
            String label = keyName + skill.getDisplayName().getString();
            int labelLimit = SKILL_W - font.width(status) - 14;
            String clipped = font.plainSubstrByWidth(label, Math.max(20, labelLimit));
            g.drawString(font, clipped, x + 4, ry + 2, labelColor, true);
            g.drawString(font, status, x + SKILL_W - 5 - font.width(status), ry + 2, labelColor, false);
            int barX = x + 4, barY = ry + 12, barW = SKILL_W - 8, barH = 6;
            g.fill(barX, barY, barX + barW, barY + barH, 0xFF222228);
            int fillW = Math.max(0, (int) (barW * fill));
            if (fillW > 0) g.fillGradient(barX, barY, barX + fillW, barY + barH, fillColor, fillColor & 0xFFB0B0B0);
            row++;
        }
        return y + row * SKILL_H;
    }

    private static List<Player> findNearbyTeammates(Minecraft mc) {
        if (mc.level == null || mc.player == null) return List.of();
        List<Player> teammates = new ArrayList<>();
        for (Player other : mc.level.players()) {
            if (other != mc.player && other.isAlive() && mc.player.distanceToSqr(other) <= 24.0 * 24.0
                    && AllyHelper.isTeammate(mc.player, other)) teammates.add(other);
        }
        teammates.sort(Comparator.comparingDouble(other -> mc.player.distanceToSqr(other)));
        return teammates;
    }

    private static void renderPartyStrip(GuiGraphics g, Font font, Minecraft mc, List<Player> teammates, int x, int y) {
        int height = 14 + teammates.size() * PARTY_ROW_H;
        g.fill(x, y, x + PARTY_W, y + height, 0xB9000000);
        g.renderOutline(x, y, PARTY_W, height, 0x669C7430);
        g.drawString(font, "Nearby Party (" + teammates.size() + ")", x + 5, y + 3, 0xFFFFC45C, true);
        for (int i = 0; i < teammates.size(); i++) {
            Player teammate = teammates.get(i);
            int rowY = y + 14 + i * PARTY_ROW_H;
            String name = font.plainSubstrByWidth(teammate.getName().getString(), 68);
            g.drawString(font, name, x + 5, rowY + 4, COL_TEXT, false);
            int hpX = x + 77, hpY = rowY + 6, hpW = 74;
            float hp = teammate.getMaxHealth() > 0 ? Mth.clamp(teammate.getHealth() / teammate.getMaxHealth(), 0f, 1f) : 0f;
            g.fill(hpX, hpY, hpX + hpW, hpY + 5, 0xFF292929);
            int hpFill = (int) (hpW * hp);
            if (hpFill > 0) g.fillGradient(hpX, hpY, hpX + hpFill, hpY + 5, hp > 0.35f ? 0xFF66DD66 : 0xFFE64A4A, 0xFFAA2222);
            if (hasLowDurabilityGear(teammate)) {
                int iconX = x + PARTY_W - 21;
                boolean critical = hasCriticalDurabilityGear(teammate);
                g.fill(iconX - 1, rowY + 1, iconX + 17, rowY + 17, critical ? 0xAA992222 : 0xAA9A6B16);
                g.renderItem(new ItemStack(Items.IRON_CHESTPLATE), iconX, rowY + 1);
            }
        }
    }

    private static boolean hasLowDurabilityGear(Player player) {
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
                EquipmentSlot.FEET, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND}) {
            ItemStack stack = player.getItemBySlot(slot);
            if (isBelowDurabilityThreshold(stack, 0.25f)) return true;
        }
        return false;
    }

    private static boolean hasCriticalDurabilityGear(Player player) {
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
                EquipmentSlot.FEET, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND}) {
            if (isBelowDurabilityThreshold(player.getItemBySlot(slot), 0.10f)) return true;
        }
        return false;
    }

    private static boolean isBelowDurabilityThreshold(ItemStack stack, float threshold) {
        if (!stack.isDamageableItem() || stack.getMaxDamage() <= 0) return false;
        float remaining = (stack.getMaxDamage() - stack.getDamageValue()) / (float) stack.getMaxDamage();
        return remaining < threshold;
    }

    private static String getSlotKeyName(int slot) {
        var key = ClientSetup.getCastSkillKey(slot);
        return key == null ? "?" : key.getTranslatedKeyMessage().getString();
    }

    private static String formatDuration(int ticks) {
        int seconds = Math.max(0, (ticks + 19) / 20);
        int mins = seconds / 60;
        int remainder = seconds % 60;
        return mins > 0 ? mins + ":" + (remainder < 10 ? "0" : "") + remainder : remainder + "s";
    }
}
