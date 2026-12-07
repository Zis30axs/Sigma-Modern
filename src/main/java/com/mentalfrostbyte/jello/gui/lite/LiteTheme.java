package com.mentalfrostbyte.jello.gui.lite;

/**
 * The colours Lite's shared primitives ({@link LiteGlass}, {@link LiteControls}) draw with.
 *
 * <p>Everything outside the ClickGUI keeps {@link #DEFAULT}, which is exactly the original light look (green
 * switches, blue accents), so the main menu is unchanged; the in-game HUD follows the chosen theme ({@link LiteHud}). The ClickGUI builds a palette from the user's
 * appearance settings - Light, Dark or Liquid Glass, an accent colour and a glass opacity - and makes it current only
 * while it draws, through {@link #use}.</p>
 */
public final class LiteTheme {
    /** The ClickGUI's three looks. */
    public enum Theme {
        LIGHT("Light", "浅色主题"),
        DARK("Dark", "深色主题"),
        GLASS("Liquid Glass", "液态玻璃");

        public final String en;
        public final String zh;

        Theme(String en, String zh) {
            this.en = en;
            this.zh = zh;
        }
    }

    /**
     * One look. {@code ink}..{@code ink4} are label inks from primary to faint; {@code sheet} is a window's body,
     * {@code group} an inset card, {@code sidebar} the navigation column; {@code fill}/{@code fill2} are translucent
     * control fills; {@code switchOn} is a switch's track when on and {@code accent} the tint of links, sliders,
     * selections and focus rings. {@code liquid} marks Liquid Glass, whose HUD glass is clearer than Light's.
     */
    public record Palette(boolean dark, int ink, int ink2, int ink3, int ink4, int separator, int sheet, int sheen, int rimTop,
                          int rimSide, int rimBottom, int hairline, int group, int groupRing, int sidebar, int fill, int fill2,
                          int switchOff, int switchOn, int knob, int lens, int trough, int accent, int shadow, int veil, boolean liquid) {
        /** The accent at {@code alpha} (0..1), for selection washes. */
        public int wash(float alpha) {
            return Lite.withAlpha(this.accent, alpha);
        }
    }

    public static final Palette DEFAULT = new Palette(false, Lite.INK, Lite.INK_2, Lite.INK_3, Lite.INK_4, Lite.SEPARATOR,
        0xD9FBFBFD, 0x66FFFFFF, 0xFFFFFFFF, 0x8CFFFFFF, 0xCCFFFFFF, 0x14000000, 0xFFFFFFFF, 0x0F000000, 0x80F7F7FA,
        0x14767680, 0x1F767680, 0xFFE5E5EA, Lite.GREEN, 0xFFFFFFFF, 0xF5FFFFFF, 0xFFE3E3E8, Lite.BLUE, 0x2A1A2033, 0xF4F5F9, false);

    private static Palette current = DEFAULT;

    private LiteTheme() {}

    /** The palette the in-game HUD draws with: the ClickGUI's theme and accent, the glass at full strength. */
    public static Palette hud() {
        LiteGuiSettings s = com.mentalfrostbyte.Client.getInstance().getLiteGuiSettings();
        return build(s.theme, s.accent, 1F);
    }

    public static Palette p() {
        return current;
    }

    /** Makes {@code palette} current until the scope closes. */
    public static Scope use(Palette palette) {
        return new Scope(palette);
    }

    public static final class Scope implements AutoCloseable {
        private final Palette previous;

        private Scope(Palette palette) {
            this.previous = current;
            current = palette;
        }

        @Override
        public void close() {
            current = this.previous;
        }
    }

    /**
     * The palette for {@code theme} with {@code accent} (an RGB colour) and the sheet at {@code opacity} (0..1, how much
     * of what is behind the window shows through: 1 is opaque).
     */
    public static Palette build(Theme theme, int accent, float opacity) {
        accent = 0xFF000000 | accent;
        float o = Lite.clamp01(opacity);
        return switch (theme) {
            case LIGHT -> new Palette(false, Lite.INK, Lite.INK_2, Lite.INK_3, Lite.INK_4, Lite.SEPARATOR,
                Lite.withAlpha(0xFBFBFD, 0.55F + 0.43F * o), 0x66FFFFFF, 0xFFFFFFFF, 0x8CFFFFFF, 0xCCFFFFFF, 0x14000000,
                Lite.withAlpha(0xFFFFFF, 0.72F + 0.28F * o), 0x0F000000, Lite.withAlpha(0xF4F4F8, 0.35F + 0.4F * o),
                0x14767680, 0x1F767680, 0xFFE5E5EA, accent, 0xFFFFFFFF, 0xF5FFFFFF, 0xFFE3E3E8, accent, 0x2A1A2033, 0xF4F5F9, false);
            case DARK -> new Palette(true, 0xFFF5F5F7, 0xFFAEAEB2, 0xFF7C7C82, 0xFF545458, 0x30FFFFFF,
                Lite.withAlpha(0x1C1C21, 0.6F + 0.38F * o), 0x14FFFFFF, 0x40FFFFFF, 0x14FFFFFF, 0x20FFFFFF, 0x50000000,
                Lite.withAlpha(0x2A2A30, 0.75F + 0.25F * o), 0x1AFFFFFF, Lite.withAlpha(0x141418, 0.4F + 0.4F * o),
                0x1FFFFFFF, 0x2EFFFFFF, 0xFF3A3A40, accent, 0xFFFFFFFF, 0xFF4A4A52, 0xFF3A3A40, accent, 0x66000000, 0x0B0B10, false);
            case GLASS -> new Palette(false, 0xFF15171C, 0xFF4E5260, 0xFF7E8394, 0xFFAEB2C0, 0x24FFFFFF,
                Lite.withAlpha(0xF6F8FF, 0.18F + 0.5F * o), 0x8CFFFFFF, 0xFFFFFFFF, 0xB3FFFFFF, 0xE6FFFFFF, 0x1A000000,
                Lite.withAlpha(0xFFFFFF, 0.3F + 0.45F * o), 0x66FFFFFF, Lite.withAlpha(0xFFFFFF, 0.12F + 0.3F * o),
                0x1F4A5468, 0x2E4A5468, 0x66D8DCE6, accent, 0xFFFFFFFF, 0xCCFFFFFF, 0x66D8DCE6, accent, 0x221A2033, 0xE8ECF6, true);
        };
    }
}
