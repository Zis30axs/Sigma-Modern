package com.mentalfrostbyte.jello.gui.lite;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Lite's light glass, after iOS 26: a frosted white body over whatever was blurred behind it, a specular rim that is
 * brightest along the top edge, a faint dark hairline that keeps the edge readable on white, and a big soft shadow.
 *
 * <p>Screens blur the frame behind them before drawing these ({@code blurBeforeThisStratum}); the HUD has no such
 * pass, so {@link #hud} samples the blurred world inside its own silhouette instead.</p>
 */
public final class LiteGlass {
    private LiteGlass() {}

    /** A floating sheet: the ClickGUI window, a popover. */
    public static void sheet(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius) {
        sheet(g, x, y, w, h, radius, true, "", 1F);
    }

    static void sheet(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius,
                      boolean decorated, String picture, float opacity) {
        LiteTheme.Palette p = LiteTheme.p();
        if (decorated) {
            LiteShapes.shadow(g, x, y, w, h, radius, 22F, 14, p.shadow());
            LiteShapes.shadow(g, x, y, w, h, radius, 3F, 1, 0x14000000);
        }
        if (!LiteBackdrop.draw(g, picture, x, y, w, h, radius, opacity)) {
            LiteShapes.fill(g, x, y, w, h, radius, p.sheet());
        }
        if (decorated) {
            sheen(g, x, y, w, h, radius, p.sheen());
            edge(g, x, y, w, h, radius);
        }
    }

    /** A smaller floating control: a dock, a tab bar, a capsule button. */
    public static void bar(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius) {
        LiteShapes.shadow(g, x, y, w, h, radius, 10F, 6, 0x261A2033);
        LiteShapes.shadow(g, x, y, w, h, radius, 2F, 1, 0x10000000);
        LiteTheme.Palette p = LiteTheme.p();
        LiteShapes.fill(g, x, y, w, h, radius, p.dark() ? 0xD92C2C33 : 0xC7FFFFFF);
        sheen(g, x, y, w, h, radius, p.dark() ? p.sheen() : 0x73FFFFFF);
        edge(g, x, y, w, h, radius);
    }

    /**
     * The bright, nearly solid drop of glass that marks a selection inside a bar - the "lens" iOS 26 slides under the
     * chosen tab.
     */
    public static void lens(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius, int tint) {
        LiteShapes.shadow(g, x, y, w, h, radius, 3F, 1, 0x1F000000);
        LiteTheme.Palette p = LiteTheme.p();
        LiteShapes.fill(g, x, y, w, h, radius, p.lens());
        if ((tint >>> 24) != 0) LiteShapes.fill(g, x, y, w, h, radius, tint);
        LiteShapes.rim(g, x, y, w, h, radius, p.rimTop(), p.rimSide(), p.rimBottom());
    }

    /**
     * HUD glass in the current palette's look: the blurred world sampled inside the shape, a frost of {@code frost} (0..1) over it, and the
     * rim. {@code blur} 0 skips the sampled blur (a plain tint), for a module that turned it off.
     */
    public static void hud(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius, float frost, float blur) {
        if (blur > 0F) g.sigma$blurRounded(x, y, w, h, Math.round(Math.min(radius, Math.min(w, h) / 2F)), blur * Lite.groupAlpha());
        LiteTheme.Palette p = LiteTheme.p();
        if (p.dark()) {
            // Smoked glass: a dark body that still lets the blurred world through, a faint white rim.
            LiteShapes.shadow(g, x, y, w, h, radius, 6F, 3, Lite.withAlpha(0x000000, 0.3F * Lite.clamp01(frost * 1.4F)));
            LiteShapes.fill(g, x, y, w, h, radius, Lite.withAlpha(0x1C1C22, 0.3F + 0.6F * frost));
            sheen(g, x, y, w, h, radius, Lite.withAlpha(0xFFFFFF, 0.1F * frost));
            LiteShapes.rim(g, x, y, w, h, radius, Lite.withAlpha(0xFFFFFF, 0.3F), Lite.withAlpha(0xFFFFFF, 0.1F),
                Lite.withAlpha(0xFFFFFF, 0.16F));
        } else if (p.liquid()) {
            // Liquid Glass: clearer than Light, with a brighter sheen and rim.
            LiteShapes.shadow(g, x, y, w, h, radius, 6F, 3, Lite.withAlpha(0x10182A, 0.12F * Lite.clamp01(frost * 1.4F)));
            LiteShapes.fill(g, x, y, w, h, radius, Lite.withAlpha(0xF6F8FF, 0.55F * frost));
            sheen(g, x, y, w, h, radius, Lite.withAlpha(0xFFFFFF, 0.5F * frost));
            LiteShapes.rim(g, x, y, w, h, radius, 0xFFFFFFFF, Lite.withAlpha(0xFFFFFF, 0.55F), Lite.withAlpha(0xFFFFFF, 0.8F));
        } else {
            LiteShapes.shadow(g, x, y, w, h, radius, 6F, 3, Lite.withAlpha(0x10182A, 0.14F * Lite.clamp01(frost * 1.4F)));
            LiteShapes.fill(g, x, y, w, h, radius, Lite.withAlpha(0xFFFFFF, frost));
            sheen(g, x, y, w, h, radius, Lite.withAlpha(0xFFFFFF, 0.35F * frost));
            LiteShapes.rim(g, x, y, w, h, radius, Lite.withAlpha(0xFFFFFF, 0.95F), Lite.withAlpha(0xFFFFFF, 0.35F),
                Lite.withAlpha(0xFFFFFF, 0.6F));
        }
    }

    /** The white sheen over the top of a pane, fading out by its middle. */
    public static void sheen(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius, int color) {
        int sheen = Math.max(2, Math.min(h / 2, 40));
        g.enableScissor(x, y, x + w, y + sheen);
        try {
            LiteShapes.gradient(g, x, y, w, sheen * 2, radius, color, color & 0x00FFFFFF);
        } finally {
            g.disableScissor();
        }
    }

    /** Specular rim plus the faint outer hairline. */
    public static void edge(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius) {
        LiteTheme.Palette p = LiteTheme.p();
        LiteShapes.ring(g, x - 1, y - 1, w + 2, h + 2, radius + 1F, 1, p.hairline());
        LiteShapes.rim(g, x, y, w, h, radius, p.rimTop(), p.rimSide(), p.rimBottom());
    }

    /** An inset grouped list's card: plain white with a hairline, as the Settings app lays its groups. */
    public static void group(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius) {
        LiteTheme.Palette p = LiteTheme.p();
        LiteShapes.shadow(g, x, y, w, h, radius, 4F, 1, p.dark() ? 0x26000000 : 0x0C000000);
        LiteShapes.fill(g, x, y, w, h, radius, p.group());
        LiteShapes.ring(g, x, y, w, h, radius, 1, p.groupRing());
    }
}
