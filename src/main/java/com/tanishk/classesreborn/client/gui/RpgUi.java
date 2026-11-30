package com.tanishk.classesreborn.client.gui;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/**
 * Shared drawing helpers for the dark stone tablet look.
 * Same public API as before, so every screen that calls RpgUi is re-skinned at once.
 * The actual stone drawing lives in {@link StoneUi}.
 */
public final class RpgUi {
    private RpgUi() {}

    // Kept so existing code that references these still compiles.
    public static final ResourceLocation TEX_STONE  = ResourceLocation.withDefaultNamespace("textures/block/stone_bricks.png");
    public static final ResourceLocation TEX_BOARD  = ResourceLocation.withDefaultNamespace("textures/block/polished_deepslate.png");
    public static final ResourceLocation TEX_PLANKS = ResourceLocation.withDefaultNamespace("textures/block/dark_oak_planks.png");

    /** Seconds, wrapping every 100s. No longer drives any animation, kept for compatibility. */
    public static float time() {
        return (Util.getMillis() % 100_000L) / 1000f;
    }

    // ---- Basic helpers ----
    /** Tiles a 16x16 texture over a rectangle, trimming edge tiles (no scissor needed). */
    public static void tile(GuiGraphics gg, ResourceLocation tex, int x, int y, int w, int h) {
        for (int ty = y; ty < y + h; ty += 16) {
            int ch = Math.min(16, y + h - ty);
            for (int tx = x; tx < x + w; tx += 16) {
                int cw = Math.min(16, x + w - tx);
                gg.blit(tex, tx, ty, 0f, 0f, cw, ch, 16, 16);
            }
        }
    }

    public static void bevel(GuiGraphics gg, int x, int y, int w, int h, int light, int dark) {
        gg.fill(x, y, x + w, y + 1, light);
        gg.fill(x, y, x + 1, y + h, light);
        gg.fill(x, y + h - 1, x + w, y + h, dark);
        gg.fill(x + w - 1, y, x + w, y + h, dark);
    }

    /** Was a nail; now a small stone rivet. */
    public static void nail(GuiGraphics gg, int nx, int ny) {
        StoneUi.drawSmallRivet(gg, nx, ny);
    }

    // ---- Composite pieces ----
    /** Stone tablet frame. fireIntensity and t are ignored (kept so old calls still compile). */
    public static void drawPanel(GuiGraphics gg, int x, int y, int w, int h, float t, float fireIntensity) {
        StoneUi.drawTablet(gg, x, y, w, h);
    }

    /** Carved header band (was the wooden plank). */
    public static void drawPlank(GuiGraphics gg, int x, int y, int w, int h) {
        StoneUi.drawRecess(gg, x, y, w, h, StoneUi.STONE_DARK, 4);
    }

    /** Sunken dark board (content area). */
    public static void drawBoard(GuiGraphics gg, int x, int y, int w, int h) {
        StoneUi.drawRecess(gg, x, y, w, h, StoneUi.STONE_DEEP, 3);
    }

    /** Fire has been removed from the UI. Kept as a no-op so old callers compile. */
    @Deprecated
    public static void drawFire(GuiGraphics gg, int x, int y, int w, int h, float t, float intensity) {
        // intentionally empty
    }
}