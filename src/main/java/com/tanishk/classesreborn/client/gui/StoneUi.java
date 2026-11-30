package com.tanishk.classesreborn.client.gui;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** Shared dark-stone-tablet drawing helpers (no textures, no animation). */
public final class StoneUi {
    private StoneUi() {}

    public static final int STONE_BASE  = 0xFF2C2C30;
    public static final int STONE_DARK  = 0xFF1E1E22;
    public static final int STONE_DEEP  = 0xFF141417;
    public static final int STONE_LIGHT = 0xFF52525A;
    public static final int STONE_EDGE  = 0xFF08080A;

    public static final int COL_ACCENT   = 0xFFD2B15E;
    public static final int COL_TEXT     = 0xFFD2CCBC;
    public static final int COL_TEXT_DIM = 0xFF7C7A72;
    public static final int COL_GOOD     = 0xFF9CCB7E;
    public static final int COL_ACTIVE   = 0xFFE6C877;

    public static int hash(int x, int y) {
        int h = x * 73856093 ^ y * 19349663;
        h ^= h >>> 13;
        h *= 0x5bd1e995;
        h ^= h >>> 15;
        return h;
    }

    public static int shade(int argb, int d) {
        int r = Math.max(0, Math.min(255, ((argb >> 16) & 0xFF) + d));
        int g = Math.max(0, Math.min(255, ((argb >> 8) & 0xFF) + d));
        int b = Math.max(0, Math.min(255, (argb & 0xFF) + d));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Pull a saturated colour toward stone grey so nothing glows. */
    public static int mute(int argb) {
        int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
        r = (r * 6 + 150 * 4) / 10;
        g = (g * 6 + 150 * 4) / 10;
        b = (b * 6 + 150 * 4) / 10;
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    public static void drawStone(GuiGraphics g, int x, int y, int w, int h, int base, int variance) {
        final int cell = 6;
        for (int cy = 0; cy < h; cy += cell) {
            for (int cx = 0; cx < w; cx += cell) {
                int hv = hash(cx, cy);
                int d = (hv & 0xFF) % (variance * 2 + 1) - variance;
                int x0 = x + cx, y0 = y + cy;
                g.fill(x0, y0, Math.min(x0 + cell, x + w), Math.min(y0 + cell, y + h), shade(base, d));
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

    public static void drawCrack(GuiGraphics g, int x, int y, int[] steps, int color) {
        int cx = x, cy = y;
        for (int i = 0; i + 1 < steps.length; i += 2) {
            int dx = steps[i], dy = steps[i + 1];
            g.fill(Math.min(cx, cx + dx), Math.min(cy, cy + dy),
                    Math.max(cx, cx + dx) + 1, Math.max(cy, cy + dy) + 1, color);
            cx += dx;
            cy += dy;
        }
    }

    public static void drawRivet(GuiGraphics g, int x, int y) {
        g.fill(x, y, x + 7, y + 7, STONE_EDGE);
        g.fill(x + 1, y + 1, x + 6, y + 6, 0xFF3A3A40);
        g.fill(x + 1, y + 1, x + 5, y + 2, 0xFF6A6A72);
        g.fill(x + 1, y + 1, x + 2, y + 5, 0xFF6A6A72);
        g.fill(x + 4, y + 4, x + 6, y + 6, 0xFF222226);
    }

    public static void drawSmallRivet(GuiGraphics g, int x, int y) {
        g.fill(x, y, x + 4, y + 4, STONE_EDGE);
        g.fill(x + 1, y + 1, x + 3, y + 3, 0xFF4A4A52);
        g.fill(x + 1, y + 1, x + 2, y + 2, 0xFF7A7A82);
    }

    public static void drawTablet(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x - 2, y - 2, x + w + 2, y + h + 2, 0x66000000);
        g.fill(x, y, x + w, y + h, STONE_EDGE);
        drawStone(g, x + 1, y + 1, w - 2, h - 2, STONE_BASE, 7);

        g.fill(x + 1, y + 1, x + w - 1, y + 2, STONE_LIGHT);
        g.fill(x + 1, y + 1, x + 2, y + h - 1, STONE_LIGHT);
        g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, STONE_DEEP);
        g.fill(x + w - 2, y + 1, x + w - 1, y + h - 1, STONE_DEEP);

        int gi = 4;
        g.renderOutline(x + gi, y + gi, w - gi * 2, h - gi * 2, STONE_EDGE);
        g.renderOutline(x + gi + 1, y + gi + 1, w - gi * 2 - 2, h - gi * 2 - 2, 0x553A3A42);

        int crack = 0x55000000;
        drawCrack(g, x + 40, y + 2, new int[]{0, 6, 5, 0, 0, 7, -3, 0, 0, 5}, crack);
        drawCrack(g, x + w - 70, y + h - 2, new int[]{0, -5, -4, 0, 0, -8, 3, 0, 0, -4}, crack);
        drawCrack(g, x + 2, y + h - 90, new int[]{5, 0, 0, 3, 6, 0}, crack);

        drawRivet(g, x + 7, y + 7);
        drawRivet(g, x + w - 14, y + 7);
        drawRivet(g, x + 7, y + h - 14);
        drawRivet(g, x + w - 14, y + h - 14);
    }

    /** Slab pressed into the stone. */
    public static void drawRecess(GuiGraphics g, int x, int y, int w, int h, int base, int variance) {
        drawStone(g, x, y, w, h, base, variance);
        g.fill(x, y, x + w, y + 1, STONE_EDGE);
        g.fill(x, y, x + 1, y + h, STONE_EDGE);
        g.fill(x, y + h - 1, x + w, y + h, 0xFF45454C);
        g.fill(x + w - 1, y, x + w, y + h, 0xFF45454C);
        g.fill(x + 1, y + 1, x + w - 1, y + 3, 0x44000000);
        g.fill(x + 1, y + 1, x + 3, y + h - 1, 0x33000000);
    }

    /** Raised stone button face. */
    public static void drawRaised(GuiGraphics g, int x, int y, int w, int h, int face, boolean lit) {
        g.fill(x, y, x + w, y + h, STONE_EDGE);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, face);
        if (lit) {
            g.fill(x + 1, y + 1, x + w - 1, y + 2, 0xFF6A6A72);
            g.fill(x + 1, y + 1, x + 2, y + h - 1, 0xFF6A6A72);
            g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, 0xFF1A1A1D);
            g.fill(x + w - 2, y + 1, x + w - 1, y + h - 1, 0xFF1A1A1D);
        }
    }

    public static void drawDivider(GuiGraphics g, int x, int y, int w) {
        int cx = x + w / 2;
        g.fill(x, y, cx - 6, y + 1, STONE_EDGE);
        g.fill(x, y + 1, cx - 6, y + 2, 0xFF4A4A52);
        g.fill(cx + 6, y, x + w, y + 1, STONE_EDGE);
        g.fill(cx + 6, y + 1, x + w, y + 2, 0xFF4A4A52);
        g.fill(cx - 1, y - 2, cx + 2, y + 4, COL_ACCENT);
        g.fill(cx - 3, y, cx + 4, y + 2, COL_ACCENT);
        g.fill(cx - 1, y - 1, cx + 1, y + 1, 0xFF6B5A2A);
    }

    public static void drawEngraved(GuiGraphics g, Font font, String text, int x, int y, int color) {
        g.drawString(font, text, x, y + 1, 0xAA000000, false);
        g.drawString(font, text, x, y, color, false);
    }
}
