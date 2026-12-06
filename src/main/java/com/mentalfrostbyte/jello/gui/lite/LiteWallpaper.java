package com.mentalfrostbyte.jello.gui.lite;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Lite's wallpaper: a near-white field with a few large pastel glows drifting through it very slowly, like the mesh
 * gradients of a system wallpaper. It is all soft blobs ({@link LiteShapes#blob}) over a faint vertical gradient, so
 * it costs a handful of quads, needs no painting when the window is resized, and always stays light enough for dark
 * text to sit on it.
 */
public final class LiteWallpaper {
    /** Relative centre, relative size, colour and drift (periods in seconds, amplitudes relative to the screen). */
    private record Glow(float x, float y, float size, int color, float periodX, float periodY, float ampX, float ampY, float phase) {}

    private static final Glow[] GLOWS = {
        new Glow(0.16F, 0.20F, 0.95F, 0xFF9CCBFF, 47F, 39F, 0.08F, 0.07F, 0.0F),
        new Glow(0.86F, 0.16F, 0.80F, 0xFFC9B8FF, 53F, 44F, 0.07F, 0.09F, 1.7F),
        new Glow(0.78F, 0.88F, 0.95F, 0xFFFFCDB5, 41F, 57F, 0.09F, 0.06F, 3.1F),
        new Glow(0.10F, 0.92F, 0.75F, 0xFFAEEBD8, 59F, 36F, 0.06F, 0.08F, 4.4F),
        new Glow(0.50F, 0.55F, 0.60F, 0xFFFFC4DE, 37F, 49F, 0.12F, 0.07F, 2.2F),
    };

    private static final long START = System.nanoTime();

    private LiteWallpaper() {}

    /**
     * Paints the wallpaper over the whole screen. {@code px}/{@code py} (-1..1) shift the glows for a little
     * parallax; {@code strength} (0..1) fades the colour in from plain paper.
     */
    public static void render(GuiGraphicsExtractor g, int width, int height, float px, float py, float strength) {
        g.fillGradient(0, 0, width, height, Lite.a(0xFFF8F9FC), Lite.a(0xFFEEF1F7));
        float t = Lite.since(START);
        float span = Math.max(width, height);
        try (var fade = Lite.fade(strength)) {
            for (int i = 0; i < GLOWS.length; i++) {
                Glow glow = GLOWS[i];
                float depth = 0.4F + 0.15F * i;
                float cx = width * (glow.x + glow.ampX * (float) Math.sin(t * 2 * Math.PI / glow.periodX + glow.phase)) - px * 14F * depth;
                float cy = height * (glow.y + glow.ampY * (float) Math.cos(t * 2 * Math.PI / glow.periodY + glow.phase)) - py * 10F * depth;
                float size = span * glow.size;
                LiteShapes.blob(g, cx, cy, size, size * 0.86F, Lite.withAlpha(glow.color, 0.78F));
            }
            // A light veil keeps everything pastel and evens out where two glows overlap.
            g.fill(0, 0, width, height, Lite.a(0x2EFFFFFF));
        }
    }
}
