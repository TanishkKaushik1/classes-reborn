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
import net.minecraft.util.Mth;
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

public class StatScreen extends Screen {
    private static final int PANEL_W = 356;
    private static final int PANEL_H = 292;
    private static final int FRAME = 8;
    private static final int PLANK_H = 22;
    private static final int STRIP_H = 22;
    private static final int ROW_H = 24;
    private static final int ROW_GAP = 3;
    private static final int PLUS_SIZE = 16;

    private static final int COL_ACCENT   = 0xFFFFD700;
    private static final int COL_TEXT     = 0xFFE0E0E0;
    private static final int COL_TEXT_DIM = 0xFF909090;
    private static final int COL_GOOD     = 0xFF55DD55;
    private static final int COL_ACTIVE   = 0xFFFFAA33;

    private static final List<PlayerRpgData.StatType> DISPLAY_ORDER = orderedStatTypes();

    private final List<StatRow> rows = new ArrayList<>();
    private int left, top;
    private int boardX, boardY, boardW, boardH;
    private int lastSnapshot = 0;

    private float fireIntensity = 0.7f;
    private boolean anyBuffActive = false;

    public StatScreen() {
        super(Component.literal("Character Stats"));
    }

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

        int rowsTop = boardY + 4 + STRIP_H + 6;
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

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        float t = RpgUi.time();

        float target = anyBuffActive ? 1.3f : 0.7f;
        fireIntensity += (target - fireIntensity) * 0.08f;

        RpgUi.drawPanel(g, left, top, PANEL_W, PANEL_H, t, fireIntensity);

        int plankX = left + FRAME, plankY = top + FRAME, plankW = PANEL_W - FRAME * 2;
        RpgUi.drawPlank(g, plankX, plankY, plankW, PLANK_H);
        g.renderItem(new ItemStack(Items.IRON_SWORD), plankX + 6, plankY + 3);
        g.renderItem(new ItemStack(Items.IRON_AXE), plankX + plankW - 22, plankY + 3);
        g.drawCenteredString(this.font, this.title.copy().withStyle(s -> s.withBold(true)),
                left + PANEL_W / 2, plankY + (PLANK_H - 8) / 2, COL_ACCENT);

        RpgUi.drawBoard(g, boardX, boardY, boardW, boardH);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        PlayerRpgData data = PlayerRpgData.get(mc.player);
        RpgClass rpgClass = data.getSelectedClass();

        if (rpgClass == null) {
            g.drawCenteredString(this.font, "No class selected yet. Use your Class Tome!",
                    left + PANEL_W / 2, boardY + boardH / 2 - 4, 0xFFFF7070);
            anyBuffActive = false;
            return;
        }

        renderStatsStrip(g, data, rpgClass);

        boolean anyActive = false;
        StatRow hovered = null;
        for (StatRow row : rows) {
            if (row.renderRow(g, mc, data, mouseX, mouseY)) anyActive = true;
            if (row.isOverRow(mouseX, mouseY)) hovered = row;
        }
        this.anyBuffActive = anyActive;

        if (hovered != null) {
            List<FormattedCharSequence> tip = new ArrayList<>();
            int rgb = colorFor(hovered.type) & 0xFFFFFF;
            tip.add(Component.literal(nameFor(hovered.type))
                    .withStyle(s -> s.withBold(true).withColor(rgb)).getVisualOrderText());
            tip.addAll(this.font.split(Component.literal(descFor(hovered.type, data.getSelectedClass()))
                    .withStyle(s -> s.withColor(0xBBBBBB)), 220));
            g.renderTooltip(this.font, tip, mouseX, mouseY);
        }
    }

    private void renderStatsStrip(GuiGraphics g, PlayerRpgData data, RpgClass rpgClass) {
        int x = boardX + 6;
        int y = boardY + 4;
        int w = boardW - 12;

        g.fill(x, y, x + w, y + STRIP_H, 0xB0300A0A);
        g.fill(x, y + STRIP_H - 1, x + w, y + STRIP_H, 0xFFB02020);
        g.renderOutline(x, y, w, STRIP_H, 0x55FF5533);

        g.drawString(this.font, rpgClass.getDisplayName(), x + 8, y + 7, COL_ACCENT, true);

        int points = data.getStatPoints();
        String pts = "Stat Points: " + points;
        String lvl = "Lv. " + data.getLevel();
        int ptsW = this.font.width(pts);
        g.drawString(this.font, pts, x + w - 8 - ptsW, y + 7, points > 0 ? COL_GOOD : COL_TEXT_DIM, false);
        g.drawString(this.font, lvl, x + w - 8 - ptsW - 14 - this.font.width(lvl), y + 7, COL_TEXT, false);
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
            int color = colorFor(type);
            boolean hover = isOverRow(mx, my);
            String value = valueFor(mc, data, type);
            boolean active = hasActiveTag(value);

            RpgUi.tile(g, RpgUi.TEX_PLANKS, x, y, width, ROW_H);
            g.fill(x, y, x + width, y + ROW_H, 0xA0000000);
            if (hover) g.fill(x, y, x + width, y + ROW_H, 0x22FFFFFF);

            int outline;
            if (active) {
                float pulse = 0.5f + 0.5f * Mth.sin(RpgUi.time() * 6f);
                int a = (int) (140 + 115 * pulse);
                outline = (a << 24) | (COL_ACTIVE & 0x00FFFFFF);
            } else {
                outline = (color & 0x00FFFFFF) | (hover ? 0xFF000000 : 0x99000000);
            }
            g.renderOutline(x, y, width, ROW_H, outline);
            RpgUi.bevel(g, x + 1, y + 1, width - 2, ROW_H - 2, 0x22FFFFFF, 0x66000000);

            g.fill(x + 3, y + 2, x + 23, y + ROW_H - 2, 0xCC000000);
            g.renderOutline(x + 3, y + 2, 20, ROW_H - 4, (color & 0x00FFFFFF) | 0xAA000000);
            g.renderItem(icon, x + 5, y + 4);

            int ty = y + (ROW_H - 8) / 2;
            g.drawString(font, nameFor(type), x + 29, ty, color, true);

            int allocated = data.getStatPointsAllocated(type);
            String pts = "(" + allocated + " pts)";
            int nameW = font.width(nameFor(type));
            g.drawString(font, pts, x + 29 + nameW + 5, ty, allocated > 0 ? COL_TEXT : COL_TEXT_DIM, false);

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
            int bg = !active ? 0xFF2A2A2A : (isHoveredOrFocused() ? 0xFF3C8F3C : 0xFF2E6B2E);
            g.fill(getX(), getY(), getX() + width, getY() + height, bg);
            g.renderOutline(getX(), getY(), width, height, active ? 0x88FFFFFF : 0x33FFFFFF);
            g.drawCenteredString(font, "+", getX() + width / 2, getY() + (height - 8) / 2,
                    active ? 0xFFFFFFFF : COL_TEXT_DIM);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            this.defaultButtonNarrationText(output);
        }
    }
}
