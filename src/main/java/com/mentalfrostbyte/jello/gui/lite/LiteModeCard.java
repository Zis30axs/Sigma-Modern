package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * The SigmaModern Lite card on the mode selector, right under SigmaModern's: a strip of Lite's own wallpaper with the
 * wordmark and a few of its dock icons, painted live rather than from a bitmap.
 */
public final class LiteModeCard {
    private static final int[][] ICONS = {
        {0xFF63E08C, 0xFF22B551}, {0xFF52AEFF, 0xFF0A6BFF}, {0xFFB9BAC1, 0xFF85868E}, {0xFF8E8BFF, 0xFF5552D9},
    };
    private static final LiteIcons.Icon[] GLYPHS = {
        LiteIcons.Icon.PERSON, LiteIcons.Icon.PEOPLE, LiteIcons.Icon.GEAR, LiteIcons.Icon.GRID,
    };

    private LiteModeCard() {}

    /** {@code hover} is the selector's 0..1 hover animation; {@code current} marks the mode in use. */
    public static void render(GuiGraphicsExtractor g, int x, int y, int w, int h, float hover, boolean current) {
        int lift = Math.round(hover * 3F);
        y -= lift;
        // Square-cornered, like the other cards on the selector.
        float radius = 0F;
        LiteShapes.shadow(g, x, y, w, h, radius, 8F, 4, Lite.withAlpha(0x000000, 0.25F + 0.15F * hover));
        g.enableScissor(x, y, x + w, y + h);
        try {
            g.pose().pushMatrix();
            try {
                g.pose().translate(x, y);
                LiteWallpaper.render(g, w, h, 0F, 0F, 1F);
            } finally {
                g.pose().popMatrix();
            }
        } finally {
            g.disableScissor();
        }
        LiteShapes.ring(g, x, y, w, h, radius, 1, 0x99FFFFFF);
        if (hover > 0.01F) LiteShapes.fill(g, x, y, w, h, radius, Lite.withAlpha(0xFFFFFF, 0.25F * hover));

        float cy = y + h / 2F;
        int mark = Math.max(12, Math.round(h * 0.42F));
        int mx = x + Math.round(h * 0.3F);
        LiteShapes.shadow(g, mx, Math.round(cy - mark / 2F), mark, mark, mark * 0.235F, 2F, 1, 0x30000000);
        LiteShapes.gradient(g, mx, Math.round(cy - mark / 2F), mark, mark, mark * 0.235F, 0xFF3A3A3F, 0xFF161618);
        LiteIcons.centered(g, LiteIcons.Icon.SIGMA, mx + mark / 2F, cy, mark * 0.72F, 0xFFFFFFFF);
        float size = Math.max(9F, h * 0.26F);
        float wordX = mx + mark + size * 0.6F;
        LiteText.middle(g, LiteText.Face.TITLE, Client.NAME, wordX, cy, size, Lite.INK);
        LiteText.middle(g, LiteText.Face.LIGHT, "Lite", wordX + LiteText.width(LiteText.Face.TITLE, Client.NAME, size) + size * 0.3F,
            cy, size, Lite.INK_2);

        int icon = Math.max(9, Math.round(h * 0.34F));
        int gap = Math.max(3, icon / 3);
        int ix = x + w - Math.round(h * 0.3F) - ICONS.length * icon - (ICONS.length - 1) * gap;
        for (int i = 0; i < ICONS.length; i++) {
            int left = ix + i * (icon + gap), top = Math.round(cy - icon / 2F);
            float r = icon * 0.235F;
            LiteShapes.shadow(g, left, top, icon, icon, r, 1.5F, 1, 0x2A000000);
            LiteShapes.gradient(g, left, top, icon, icon, r, ICONS[i][0], ICONS[i][1]);
            LiteIcons.centered(g, GLYPHS[i], left + icon / 2F, cy, icon * 0.56F, 0xFFFFFFFF);
        }
        if (current) {
            LiteShapes.ring(g, x - 1, y - 1, w + 2, h + 2, radius + 1F, 3, Lite.withAlpha(Lite.BLUE, 0.9F));
        }
    }
}
