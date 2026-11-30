package com.tanishk.classesreborn.client.gui;

import com.tanishk.classesreborn.network.AllocateStatPayload;
import com.tanishk.classesreborn.network.ResetStatsPayload;
import com.tanishk.classesreborn.client.ClientHooks;
import com.tanishk.classesreborn.rpg.ClassStatManager;
import com.tanishk.classesreborn.rpg.PlayerRpgData;
import com.tanishk.classesreborn.rpg.RpgClass;
import com.tanishk.classesreborn.rpg.skill.SkillRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Stat screen restyled as a dark carved stone tablet.
 * Fully self-contained drawing (no RpgUi / fire effects, no textures needed).
 */
public class StatScreen extends Screen {
    private static final int PANEL_W = 356;
    private static final int PANEL_H = 292;
    private static final int FRAME = 8;
    private static final int PLANK_H = 22;   // header band height
    private static final int STRIP_H = 22;
    private static final int ROW_H = 24;
    private static final int ROW_GAP = 3;
    private static final int PLUS_SIZE = 16;

    // Stone palette
    private static final int STONE_BASE   = 0xFF2C2C30;
    private static final int STONE_DARK   = 0xFF1E1E22;
    private static final int STONE_DEEP   = 0xFF141417;
    private static final int STONE_LIGHT  = 0xFF52525A;
    private static final int STONE_EDGE   = 0xFF08080A;

    // Text palette (chalky / engraved)
    private static final int COL_ACCENT   = 0xFFD2B15E; // aged gold rune
    private static final int COL_TEXT     = 0xFFD2CCBC; // pale limestone
    private static final int COL_TEXT_DIM = 0xFF7C7A72;
    private static final int COL_GOOD     = 0xFF9CCB7E;
    private static final int COL_ACTIVE   = 0xFFE6C877;

    private static final List<PlayerRpgData.StatType> DISPLAY_ORDER = orderedStatTypes();

    private final List<StatRow> rows = new ArrayList<>();
    private int left, top;
    private int boardX, boardY, boardW, boardH;
    private int lastSnapshot = 0;
    private StatRow hoveredRow = null;

    public StatScreen() {
        super(Component.literal("Character Stats"));
    }

    // ------------------------------------------------------------------
    // Stone drawing helpers
    // ------------------------------------------------------------------

    private static int hash(int x, int y) {
        int h = x * 73856093 ^ y * 19349663;
        h ^= h >>> 13;
        h *= 0x5bd1e995;
        h ^= h >>> 15;
        return h;
    }

    private static int shade(int argb, int d) {
        int r = Math.max(0, Math.min(255, ((argb >> 16) & 0xFF) + d));
        int gr = Math.max(0, Math.min(255, ((argb >> 8) & 0xFF) + d));
        int b = Math.max(0, Math.min(255, (argb & 0xFF) + d));
        return 0xFF000000 | (r << 16) | (gr << 8) | b;
    }

    private static int mute(int argb) {
        // pull saturated stat colours toward stone grey so nothing glows
        int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
        int gray = 150;
        r = (r * 6 + gray * 4) / 10;
        g = (g * 6 + gray * 4) / 10;
        b = (b * 6 + gray * 4) / 10;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Mottled stone: blocks of slightly varied grey plus sparse chips. Stable per position. */
    private static void drawStone(GuiGraphics g, int x, int y, int w, int h, int base, int variance) {
        final int cell = 6;
        for (int cy = 0; cy < h; cy += cell) {
            for (int cx = 0; cx < w; cx += cell) {
                int hv = hash(cx, cy);
                int d = (hv & 0xFF) % (variance * 2 + 1) - variance;
                int x0 = x + cx, y0 = y + cy;
                g.fill(x0, y0, Math.min(x0 + cell, x + w), Math.min(y0 + cell, y + h), shade(base, d));
                // sparse chip / grain
                int sv = (hv >>> 8) & 0xFF;
                if (sv < 90) {
                    int px = x0 + (sv % cell), py = y0 + ((sv / 7) % cell);
                    if (px < x + w && py < y + h) {
                        g.fill(px, py, px + 1, py + 1, shade(base, (sv & 1) == 0 ? variance + 6 : -variance - 6));
                    }
                }
            }
        }
    }

    private static void drawCrack(GuiGraphics g, int x, int y, int[] steps, int color) {
        // steps: pairs of (dx, dy) lengths, drawn as a jagged 1px line
        int cx = x, cy = y;
        for (int i = 0; i + 1 < steps.length; i += 2) {
            int dx = steps[i], dy = steps[i + 1];
            g.fill(Math.min(cx, cx + dx), Math.min(cy, cy + dy),
                    Math.max(cx, cx + dx) + 1, Math.max(cy, cy + dy) + 1, color);
            cx += dx;
            cy += dy;
        }
    }

    private static void drawRivet(GuiGraphics g, int x, int y) {
        g.fill(x, y, x + 7, y + 7, STONE_EDGE);
        g.fill(x + 1, y + 1, x + 6, y + 6, 0xFF3A3A40);
        g.fill(x + 1, y + 1, x + 5, y + 2, 0xFF6A6A72);
        g.fill(x + 1, y + 1, x + 2, y + 5, 0xFF6A6A72);
        g.fill(x + 4, y + 4, x + 6, y + 6, 0xFF222226);
    }

    private static void drawTablet(GuiGraphics g, int x, int y, int w, int h) {
        // outer shadow + body
        g.fill(x - 2, y - 2, x + w + 2, y + h + 2, 0x66000000);
        g.fill(x, y, x + w, y + h, STONE_EDGE);
        drawStone(g, x + 1, y + 1, w - 2, h - 2, STONE_BASE, 7);

        // chiseled outer bevel
        g.fill(x + 1, y + 1, x + w - 1, y + 2, STONE_LIGHT);
        g.fill(x + 1, y + 1, x + 2, y + h - 1, STONE_LIGHT);
        g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, STONE_DEEP);
        g.fill(x + w - 2, y + 1, x + w - 1, y + h - 1, STONE_DEEP);

        // inner carved groove
        int gi = 4;
        g.renderOutline(x + gi, y + gi, w - gi * 2, h - gi * 2, STONE_EDGE);
        g.renderOutline(x + gi + 1, y + gi + 1, w - gi * 2 - 2, h - gi * 2 - 2, 0x553A3A42);

        // hairline cracks
        int crack = 0x55000000;
        drawCrack(g, x + 40, y + 2, new int[]{0, 6, 5, 0, 0, 7, -3, 0, 0, 5}, crack);
        drawCrack(g, x + w - 70, y + h - 2, new int[]{0, -5, -4, 0, 0, -8, 3, 0, 0, -4}, crack);
        drawCrack(g, x + 2, y + h - 90, new int[]{5, 0, 0, 3, 6, 0}, crack);

        // corner rivets
        drawRivet(g, x + 7, y + 7);
        drawRivet(g, x + w - 14, y + 7);
        drawRivet(g, x + 7, y + h - 14);
        drawRivet(g, x + w - 14, y + h - 14);
    }

    /** A slab pressed into the stone (dark top/left, lit bottom/right). */
    private static void drawRecess(GuiGraphics g, int x, int y, int w, int h, int base, int variance) {
        drawStone(g, x, y, w, h, base, variance);
        g.fill(x, y, x + w, y + 1, STONE_EDGE);
        g.fill(x, y, x + 1, y + h, STONE_EDGE);
        g.fill(x, y + h - 1, x + w, y + h, 0xFF45454C);
        g.fill(x + w - 1, y, x + w, y + h, 0xFF45454C);
        // soft inner shadow
        g.fill(x + 1, y + 1, x + w - 1, y + 3, 0x44000000);
        g.fill(x + 1, y + 1, x + 3, y + h - 1, 0x33000000);
    }

    /** A thin engraved divider with a diamond in the middle. */
    private static void drawDivider(GuiGraphics g, int x, int y, int w) {
        int cx = x + w / 2;
        g.fill(x, y, cx - 6, y + 1, STONE_EDGE);
        g.fill(x, y + 1, cx - 6, y + 2, 0xFF4A4A52);
        g.fill(cx + 6, y, x + w, y + 1, STONE_EDGE);
        g.fill(cx + 6, y + 1, x + w, y + 2, 0xFF4A4A52);
        g.fill(cx - 1, y - 2, cx + 2, y + 4, COL_ACCENT);
        g.fill(cx - 3, y, cx + 4, y + 2, COL_ACCENT);
        g.fill(cx - 1, y - 1, cx + 1, y + 1, 0xFF6B5A2A);
    }

    /** Text that looks chiselled: dark offset below, light edge above. */
    private void drawEngraved(GuiGraphics g, String text, int x, int y, int color) {
        g.drawString(this.font, text, x, y + 1, 0xAA000000, false);
        g.drawString(this.font, text, x, y, color, false);
    }

    // ------------------------------------------------------------------
    // Original logic
    // ------------------------------------------------------------------

    private static List<PlayerRpgData.StatType> orderedStatTypes() {
        List<PlayerRpgData.StatType> ordered = new ArrayList<>(List.of(PlayerRpgData.StatType.values()));
        ordered.sort(Comparator.comparingInt(StatScreen::displayRank));
        return List.copyOf(ordered);
    }

    private static int displayRank(PlayerRpgData.StatType t) {
        return switch (t.name()) {
            case "VITALITY"     -> 0;
            case "GUARD"        -> 1;
            case "MIGHT"        -> 2;
            case "PRECISION"    -> 3;
            case "ATTACK_SPEED" -> 4;
            case "AGILITY"      -> 5;
            case "PRESENCE"     -> 6;
            case "SPIRIT"       -> 7;
            default             -> 99;
        };
    }

    @Override
    protected void init() {
        this.rows.clear();
        this.left = (this.width - PANEL_W) / 2;
        this.top = Math.max(18, (this.height - PANEL_H) / 2);

        this.boardX = left + FRAME;
        this.boardY = top + FRAME + PLANK_H + 2;
        this.boardW = PANEL_W - FRAME * 2;
        this.boardH = (top + PANEL_H - FRAME - 28) - boardY;

        int footerY = top + PANEL_H - FRAME - 24;
        this.addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> this.onClose())
                .bounds(left + PANEL_W / 2 + 6, footerY, 96, 20).build());
        this.addRenderableWidget(Button.builder(Component.translatable("gui.classesreborn.tabs.skills"), b -> ClientHooks.openSkillTreeScreen())
                .bounds(left + FRAME + 4, top + FRAME + 2, 58, 18).build());

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        PlayerRpgData data = PlayerRpgData.get(mc.player);

        int totalAllocated = 0;
        if (data.hasSelectedClass()) {
            for (PlayerRpgData.StatType t : PlayerRpgData.StatType.values()) {
                totalAllocated += data.getStatPointsAllocated(t);
            }
        }

        Button resetBtn = this.addRenderableWidget(Button.builder(
                Component.literal("Reset Stats"),
                b -> PacketDistributor.sendToServer(new ResetStatsPayload())
        ).bounds(left + PANEL_W / 2 - 102, footerY, 96, 20).build());
        resetBtn.active = data.hasSelectedClass() && totalAllocated > 0;

        if (!data.hasSelectedClass()) return;

        this.lastSnapshot = snapshot(mc, data);

        int rowsTop = boardY + 4 + STRIP_H + 10;
        int rowW = boardW - 12;
        List<PlayerRpgData.StatType> classStats = DISPLAY_ORDER.stream()
                .filter(stat -> ClassStatManager.supportsStat(data.getSelectedClass(), stat)).toList();
        for (int i = 0; i < classStats.size(); i++) {
            PlayerRpgData.StatType stat = classStats.get(i);
            int y = rowsTop + i * (ROW_H + ROW_GAP);
            StatRow row = new StatRow(boardX + 6, y, rowW, stat);
            rows.add(row);
            this.addRenderableWidget(new PlusButton(row.getX() + row.getWidth() - PLUS_SIZE - 4,
                    y + (ROW_H - PLUS_SIZE) / 2, stat, data.getStatPoints() > 0));
        }
    }

    private static int snapshot(Minecraft mc, PlayerRpgData data) {
        int h = data.getStatPoints() * 31 + data.getLevel();
        for (PlayerRpgData.StatType t : PlayerRpgData.StatType.values()) {
            h = h * 31 + data.getStatPointsAllocated(t);
        }
        if (mc.player != null && mc.level != null) {
            long gameTime = mc.level.getGameTime();
            var id = mc.player.getUUID();
            SkillRegistry.ActiveBuffSnapshot buffs = SkillRegistry.getBuffSnapshot(id, gameTime);
            boolean stealth = buffs.stealthTicksLeft() > 0 || mc.player.hasEffect(MobEffects.INVISIBILITY);
            ItemStack held = mc.player.getMainHandItem();
            boolean holdingSword = held.is(ItemTags.SWORDS);
            boolean holdingRanged = held.getItem() instanceof BowItem || held.getItem() instanceof CrossbowItem;

            int hpRounded = (int) Math.round(mc.player.getAttributeValue(Attributes.MAX_HEALTH) * 10);
            int atkRounded = (int) Math.round(mc.player.getAttributeValue(Attributes.ATTACK_DAMAGE) * 10);
            int spdRounded = (int) Math.round(mc.player.getAttributeValue(Attributes.MOVEMENT_SPEED) * 1000);
            int atkSpdRounded = (int) Math.round(mc.player.getAttributeValue(Attributes.ATTACK_SPEED) * 100);

            h = h * 31 + hpRounded + atkRounded + spdRounded + atkSpdRounded + buffs.totalHash();
            h = h * 31 + (stealth ? 1 : 0) + (holdingSword ? 2 : 0) + (holdingRanged ? 4 : 0);
        }
        return h;
    }

    @Override
    public void tick() {
        super.tick();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        PlayerRpgData data = PlayerRpgData.get(mc.player);
        if (data.hasSelectedClass() && snapshot(mc, data) != lastSnapshot) {
            this.rebuildWidgets();
        }
    }

    private static double computeLiveSwordDamage(PlayerRpgData data, double baseMelee, boolean surgeActive) {
        double dmg = baseMelee + 1.0 + Math.min(4.0, (data.getLevel() - 1) * 0.2);
        if (surgeActive) {
            int skillLevel = Math.max(1, data.getSkillLevel(com.tanishk.classesreborn.rpg.classes.swordsman.SwordsmanSkills.SURGE));
            var tier = com.tanishk.classesreborn.rpg.skill.SkillTier.fromSkillLevel(skillLevel);
            dmg += 2.5 + Math.min(3.5, (skillLevel - 1) * 0.25) * Math.min(1.5, tier.getPowerMultiplier());
        }
        return Math.min(38.0, dmg);
    }

    private static int colorFor(PlayerRpgData.StatType t) {
        return switch (t.name()) {
            case "VITALITY"     -> 0xFFFF5555;
            case "GUARD"        -> 0xFF55AAFF;
            case "MIGHT"        -> 0xFFFF9944;
            case "PRECISION"    -> 0xFFDDDD55;
            case "ATTACK_SPEED" -> 0xFFFFBB44;
            case "AGILITY"      -> 0xFF55EEDD;
            case "PRESENCE"     -> 0xFFCC77FF;
            case "SPIRIT"       -> 0xFF66FFCC;
            default             -> 0xFFAAAAAA;
        };
    }

    private static ItemStack iconFor(PlayerRpgData.StatType t) {
        return new ItemStack(switch (t.name()) {
            case "VITALITY"     -> Items.GOLDEN_APPLE;
            case "GUARD"        -> Items.SHIELD;
            case "MIGHT"        -> Items.IRON_SWORD;
            case "PRECISION"    -> Items.BOW;
            case "ATTACK_SPEED" -> Items.BLAZE_POWDER;
            case "AGILITY"      -> Items.LEATHER_BOOTS;
            case "PRESENCE"     -> Items.GOLDEN_HELMET;
            case "SPIRIT"       -> Items.AMETHYST_SHARD;
            default             -> Items.PAPER;
        });
    }

    private static String nameFor(PlayerRpgData.StatType t) {
        return switch (t.name()) {
            case "ATTACK_SPEED" -> "Attack Speed";
            case "SPIRIT" -> "Spirit";
            default -> {
                String n = t.name();
                yield n.charAt(0) + n.substring(1).toLowerCase();
            }
        };
    }

    private static String descFor(PlayerRpgData.StatType t, RpgClass rpgClass) {
        return switch (t.name()) {
            case "VITALITY"     -> "Raises maximum health (Archer +0.5 HP, Assassin +0.75 HP, Tank/Healer/Swordsman +1.0 HP per point).";
            case "GUARD"        -> "Adds Armor and Toughness (Archer +0.35/+0.10; Assassin +0.35/+0.05; Tank/Healer/Swordsman +0.75/+0.25 per point).";
            case "MIGHT"        -> switch (rpgClass) {
                case ASSASSIN -> "Adds melee damage: +0.45 per point through 25 points, then +0.18. Daggers gain proficiency; rear attacks can Backstab.";
                case ARCHER -> "Adds melee damage: +0.20 per point through 25 points, then +0.08, capped at +8. Archer Precision separately boosts ranged damage.";
                case TANK -> "Adds melee damage: +0.50 per point through 25 points, then +0.20, capped at +22. Hammer and claymore proficiency add weapon damage.";
                case SWORDSMAN -> "Adds melee damage: +0.50 per point through 25 points, then +0.20, capped at +22. Sword mastery adds damage as you level.";
                default -> "Adds melee damage: +0.50 per point through 25 points, then +0.20, capped at +22.";
            };
            case "PRECISION"    -> "Archer only: increases ranged projectile damage by +4% per point through 25 points, then +1.5% per point, up to a 3.0x total multiplier. Applies to bows, crossbows, and ranged attacks.";
            case "ATTACK_SPEED" -> rpgClass == RpgClass.ASSASSIN
                    ? "Assassin gains +0.05 per point through 20 points, then +0.02, capped at +1.10; daggers add +0.15 while held. Other classes cap at +0.55. Archer gains faster draw at +0.25."
                    : rpgClass == RpgClass.ARCHER
                    ? "Archer gains +0.035 attack speed per point through 15 points, then +0.012, capped at +0.55. At +0.25, bow and crossbow draw gains one extra tick per tick."
                    : "Swordsman gains +0.035 attack speed per point through 15 points, then +0.012, capped at +0.55.";
            case "AGILITY"      -> rpgClass == RpgClass.ASSASSIN
                    ? "Raises Assassin movement speed by +0.007 per point, capped at +0.11 bonus speed."
                    : rpgClass == RpgClass.ARCHER
                    ? "Raises Archer movement speed by +0.006 per point, capped at +0.08 bonus speed."
                    : "Raises Swordsman movement speed by +0.004 per point, capped at +0.08 bonus speed.";
            case "PRESENCE"     -> rpgClass == RpgClass.TANK
                    ? "Increases Tank mob aggro by 4% per point, with a 0.1x minimum multiplier."
                    : "Reduces mob aggro by 3% per point, up to 45% reduction from base aggro, with a 0.25x minimum multiplier.";
            case "SPIRIT"       -> "Increases Healer outgoing healing by 4% per point up to 25 points, then 1.5% per point, with a 3.0x total multiplier cap.";
            default             -> "";
        };
    }

    private String valueFor(Minecraft mc, PlayerRpgData data, PlayerRpgData.StatType t) {
        RpgClass rpgClass = data.getSelectedClass();
        long gameTime = mc.level != null ? mc.level.getGameTime() : 0L;
        var uuid = mc.player.getUUID();

        SkillRegistry.ActiveBuffSnapshot buffs = SkillRegistry.getBuffSnapshot(uuid, gameTime);
        boolean tauntActive = buffs.tauntTicksLeft() > 0;
        boolean stealthActive = buffs.stealthTicksLeft() > 0 || mc.player.hasEffect(MobEffects.INVISIBILITY);
        boolean surgeActive = buffs.quickslashSurgeTicksLeft() > 0;
        boolean dashActive = buffs.archerBoostTicksLeft() > 0;
        ItemStack held = mc.player.getMainHandItem();
        Item heldItem = held.getItem();
        boolean holdingRanged = heldItem instanceof BowItem || heldItem instanceof CrossbowItem;

        double maxHp = mc.player.getAttributeValue(Attributes.MAX_HEALTH);
        double armor = mc.player.getAttributeValue(Attributes.ARMOR);
        double toughness = mc.player.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        double baseMelee = mc.player.getAttributeValue(Attributes.ATTACK_DAMAGE);
        double moveSpeed = mc.player.getAttributeValue(Attributes.MOVEMENT_SPEED);
        double attackSpeed = mc.player.getAttributeValue(Attributes.ATTACK_SPEED);

        return switch (t.name()) {
            case "VITALITY" -> {
                String tag = (rpgClass == RpgClass.TANK && tauntActive) ? " [ROAR]" : "";
                yield "HP " + fmt(maxHp, 1) + tag;
            }
            case "GUARD" -> "Armor " + fmt(armor, 1) + " / Tough " + fmt(toughness, 1);
            case "MIGHT" -> {
                if (rpgClass == RpgClass.SWORDSMAN) {
                    double swordDmg = computeLiveSwordDamage(data, baseMelee, surgeActive);
                    String tag = surgeActive ? " [SURGE]" : (held.is(ItemTags.SWORDS) ? " [SWORD]" : "");
                    yield "Base " + fmt(baseMelee, 1) + " | Sword " + fmt(swordDmg, 1) + tag;
                }
                yield "Melee " + fmt(baseMelee, 1);
            }
            case "PRECISION" -> {
                double mult = ClassStatManager.getEffectiveRangedMultiplier(data);
                String tag = (rpgClass == RpgClass.ARCHER && holdingRanged) ? " [RANGED]" : "";
                yield "Ranged " + String.format("%.2fx", mult) + tag;
            }
            case "ATTACK_SPEED" -> {
                int extraDraw = ClassStatManager.getExtraBowDrawTicksPerTick(mc.player, data);
                String tag = (holdingRanged && extraDraw > 0)
                        ? " [+" + extraDraw + " RANGED]"
                        : "";
                yield "Atk Spd " + fmt(attackSpeed, 2) + tag;
            }
            case "AGILITY" -> {
                String tag = (rpgClass == RpgClass.ARCHER && dashActive) ? " [DASH]" : "";
                yield "Speed " + fmt(moveSpeed, 3) + tag;
            }
            case "PRESENCE" -> {
                double mult = ClassStatManager.getEffectiveAggroMultiplier(data);
                String tag = (rpgClass == RpgClass.TANK && tauntActive) ? " [TAUNT]"
                        : (rpgClass == RpgClass.ASSASSIN && stealthActive) ? " [STEALTH]" : "";
                yield "Aggro " + String.format("%.2fx", mult) + tag;
            }
            case "SPIRIT" -> "Healing " + String.format("%.2fx", ClassStatManager.getEffectiveHealingMultiplier(data));
            default -> "";
        };
    }

    private static boolean hasActiveTag(String value) {
        return value.contains("[SURGE]") || value.contains("[TAUNT]")
                || value.contains("[STEALTH]") || value.contains("[DASH]")
                || value.contains("[ROAR]") || value.contains("[CASTING]");
    }

    private static String fmt(double v, int decimals) {
        return String.format("%." + decimals + "f", v);
    }

    // ------------------------------------------------------------------
    // Rendering
    // ------------------------------------------------------------------

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);

        drawTablet(g, left, top, PANEL_W, PANEL_H);

        // header band: carved lintel
        int hx = left + FRAME, hy = top + FRAME, hw = PANEL_W - FRAME * 2;
        drawRecess(g, hx, hy, hw, PLANK_H, STONE_DARK, 4);
        g.renderItem(new ItemStack(Items.IRON_SWORD), hx + 6 + 60, hy + 3);
        g.renderItem(new ItemStack(Items.IRON_AXE), hx + hw - 22, hy + 3);

        String title = this.title.getString();
        int tw = this.font.width(title);
        int tx = left + PANEL_W / 2 - tw / 2;
        int ty = hy + (PLANK_H - 8) / 2;
        g.drawString(this.font, title, tx + 1, ty + 1, 0xFF000000, false);
        g.drawString(this.font, Component.literal(title).withStyle(s -> s.withBold(true)),
                tx, ty, COL_ACCENT, false);

        // main board: deeper recess
        drawRecess(g, boardX, boardY, boardW, boardH, STONE_DEEP, 3);

        // Strip + rows are drawn HERE (before widgets) so the "+" buttons render on top of them.
        hoveredRow = null;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        PlayerRpgData data = PlayerRpgData.get(mc.player);
        RpgClass rpgClass = data.getSelectedClass();
        if (rpgClass == null) return;

        renderStatsStrip(g, data, rpgClass);
        for (StatRow row : rows) {
            row.renderRow(g, mc, data, mouseX, mouseY);
            if (row.isOverRow(mouseX, mouseY)) hoveredRow = row;
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick); // background (strip + rows) then widgets

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        PlayerRpgData data = PlayerRpgData.get(mc.player);
        RpgClass rpgClass = data.getSelectedClass();

        if (rpgClass == null) {
            g.drawCenteredString(this.font, "No class selected yet. Use your Class Tome!",
                    left + PANEL_W / 2, boardY + boardH / 2 - 4, 0xFFC27070);
            return;
        }

        StatRow hovered = this.hoveredRow;
        if (hovered != null) {
            List<FormattedCharSequence> tip = new ArrayList<>();
            int rgb = mute(colorFor(hovered.type)) & 0xFFFFFF;
            tip.add(Component.literal(nameFor(hovered.type))
                    .withStyle(s -> s.withBold(true).withColor(rgb)).getVisualOrderText());
            tip.addAll(this.font.split(Component.literal(descFor(hovered.type, data.getSelectedClass()))
                    .withStyle(s -> s.withColor(0xBBB6A6)), 220));
            g.renderTooltip(this.font, tip, mouseX, mouseY);
        }
    }

    private void renderStatsStrip(GuiGraphics g, PlayerRpgData data, RpgClass rpgClass) {
        int x = boardX + 6;
        int y = boardY + 4;
        int w = boardW - 12;

        drawRecess(g, x, y, w, STRIP_H, STONE_DARK, 4);

        drawEngraved(g, rpgClass.getDisplayName().getString(), x + 8, y + 7, COL_ACCENT);

        int points = data.getStatPoints();
        String pts = "Stat Points: " + points;
        String lvl = "Lv. " + data.getLevel();
        int ptsW = this.font.width(pts);
        drawEngraved(g, pts, x + w - 8 - ptsW, y + 7, points > 0 ? COL_GOOD : COL_TEXT_DIM);
        drawEngraved(g, lvl, x + w - 8 - ptsW - 14 - this.font.width(lvl), y + 7, COL_TEXT);

        drawDivider(g, x + 20, y + STRIP_H + 4, w - 40);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private class StatRow {
        final int x, y, width;
        final PlayerRpgData.StatType type;
        final ItemStack icon;

        StatRow(int x, int y, int width, PlayerRpgData.StatType type) {
            this.x = x;
            this.y = y;
            this.width = width;
            this.type = type;
            this.icon = iconFor(type);
        }

        int getX() { return x; }
        int getWidth() { return width; }

        boolean isOverRow(int mx, int my) {
            return mx >= x && mx < x + width - PLUS_SIZE - 8 && my >= y && my < y + ROW_H;
        }

        boolean renderRow(GuiGraphics g, Minecraft mc, PlayerRpgData data, int mx, int my) {
            int color = mute(colorFor(type));
            boolean hover = isOverRow(mx, my);
            String value = valueFor(mc, data, type);
            boolean active = hasActiveTag(value);

            // carved stone slab
            drawRecess(g, x, y, width, ROW_H, hover ? 0xFF2A2A2F : STONE_DARK, 3);

            // active buff: thin gold rune-line along the left edge, no glow
            if (active) {
                g.fill(x + 1, y + 1, x + 3, y + ROW_H - 1, COL_ACTIVE);
                g.renderOutline(x, y, width, ROW_H, 0x99B8983F);
            }

            // icon socket
            g.fill(x + 4, y + 2, x + 24, y + ROW_H - 2, STONE_EDGE);
            g.fill(x + 5, y + 3, x + 23, y + ROW_H - 3, 0xFF121214);
            g.fill(x + 5, y + ROW_H - 4, x + 23, y + ROW_H - 3, 0xFF3C3C44);
            g.renderItem(icon, x + 6, y + 4);

            int ty = y + (ROW_H - 8) / 2;
            String name = nameFor(type);
            g.drawString(font, name, x + 30, ty + 1, 0xAA000000, false);
            g.drawString(font, name, x + 30, ty, color, false);

            int allocated = data.getStatPointsAllocated(type);
            String pts = "(" + allocated + " pts)";
            int nameW = font.width(name);
            g.drawString(font, pts, x + 30 + nameW + 5, ty, allocated > 0 ? COL_TEXT : COL_TEXT_DIM, false);

            int valueRight = x + width - PLUS_SIZE - 12;
            g.drawString(font, value, valueRight - font.width(value), ty, active ? COL_ACTIVE : COL_TEXT, false);
            return active;
        }
    }

    private class PlusButton extends AbstractButton {
        private final PlayerRpgData.StatType type;

        PlusButton(int x, int y, PlayerRpgData.StatType type, boolean enabled) {
            super(x, y, PLUS_SIZE, PLUS_SIZE, Component.literal("+"));
            this.type = type;
            this.active = enabled;
        }

        @Override
        public void onPress() {
            PacketDistributor.sendToServer(new AllocateStatPayload(type.getId(), Screen.hasShiftDown() ? 5 : 1));
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY();
            boolean hot = active && isHoveredOrFocused();
            int face = !active ? 0xFF222225 : (hot ? 0xFF4A4A52 : 0xFF38383E);

            // raised stone button
            g.fill(x, y, x + width, y + height, STONE_EDGE);
            g.fill(x + 1, y + 1, x + width - 1, y + height - 1, face);
            if (active) {
                g.fill(x + 1, y + 1, x + width - 1, y + 2, 0xFF6A6A72);
                g.fill(x + 1, y + 1, x + 2, y + height - 1, 0xFF6A6A72);
                g.fill(x + 1, y + height - 2, x + width - 1, y + height - 1, 0xFF1A1A1D);
                g.fill(x + width - 2, y + 1, x + width - 1, y + height - 1, 0xFF1A1A1D);
            }
            int plus = !active ? 0xFF55534E : (hot ? 0xFFF0D98A : COL_ACCENT);
            int cx = x + width / 2, cy = y + height / 2;
            g.fill(cx - 3, cy, cx + 4, cy + 1, plus);   // horizontal bar
            g.fill(cx, cy - 3, cx + 1, cy + 4, plus);   // vertical bar
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            this.defaultButtonNarrationText(output);
        }
    }
}