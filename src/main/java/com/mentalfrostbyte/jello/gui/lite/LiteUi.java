package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.jello.module.ModuleCategory;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.jspecify.annotations.Nullable;

/**
 * Drawing pieces the Lite ClickGUI's pages share - cards, buttons, badges, section labels, graphs - all in the colours
 * of the current {@link LiteTheme} palette.
 */
final class LiteUi {
    private LiteUi() {}

    /** A rectangle in GUI units. */
    record Rect(int x, int y, int w, int h) {
        boolean contains(double mx, double my) {
            return Lite.inside(mx, my, this.x, this.y, this.w, this.h);
        }

        int right() {
            return this.x + this.w;
        }

        int bottom() {
            return this.y + this.h;
        }

        float cx() {
            return this.x + this.w / 2F;
        }

        float cy() {
            return this.y + this.h / 2F;
        }

        Rect inset(int dx, int dy) {
            return new Rect(this.x + dx, this.y + dy, Math.max(0, this.w - dx * 2), Math.max(0, this.h - dy * 2));
        }

        Rect intersect(Rect o) {
            int x0 = Math.max(this.x, o.x), y0 = Math.max(this.y, o.y);
            int x1 = Math.min(this.right(), o.right()), y1 = Math.min(this.bottom(), o.bottom());
            return new Rect(x0, y0, Math.max(0, x1 - x0), Math.max(0, y1 - y0));
        }

        boolean empty() {
            return this.w <= 0 || this.h <= 0;
        }
    }

    enum Style { PLAIN, PRIMARY, DANGER, TINTED }

    static LiteTheme.Palette p() {
        return LiteTheme.p();
    }

    /** An inset card, like a grouped list's background. */
    static void card(GuiGraphicsExtractor g, Rect r, float radius) {
        if (r.empty()) return;
        LiteGlass.group(g, r.x, r.y, r.w, r.h, radius);
    }

    static void hairline(GuiGraphicsExtractor g, int x0, int x1, float y) {
        float scale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        g.pose().pushMatrix();
        try {
            g.pose().translate(0F, y - 1F / scale);
            g.pose().scale(1F, 1F / scale);
            g.fill(x0, 0, x1, 1, Lite.a(p().separator()));
        } finally {
            g.pose().popMatrix();
        }
    }

    static void vline(GuiGraphicsExtractor g, float x, int y0, int y1) {
        float scale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        g.pose().pushMatrix();
        try {
            g.pose().translate(x - 1F / scale, 0F);
            g.pose().scale(1F / scale, 1F);
            g.fill(0, y0, 1, y1, Lite.a(p().separator()));
        } finally {
            g.pose().popMatrix();
        }
    }

    /** The width {@link #button} needs for {@code label} (and an icon). */
    static int buttonWidth(String label, LiteIcons.@Nullable Icon icon, float size) {
        int w = Math.round(LiteText.width(LiteText.Face.TEXT, label, size)) + 14;
        if (icon != null) w += label.isEmpty() ? 4 : 13;
        return w;
    }

    static void button(GuiGraphicsExtractor g, Rect r, String label, LiteIcons.@Nullable Icon icon, Style style, boolean hover, boolean enabled) {
        LiteTheme.Palette p = p();
        try (var fade = Lite.fade(enabled ? 1F : 0.45F)) {
            int fill, ink;
            switch (style) {
                case PRIMARY -> {
                    fill = hover && enabled ? Lite.mix(p.accent(), 0xFF000000, 0.12F) : p.accent();
                    ink = 0xFFFFFFFF;
                }
                case DANGER -> {
                    fill = hover && enabled ? Lite.withAlpha(Lite.RED, 0.18F) : Lite.withAlpha(Lite.RED, 0.1F);
                    ink = Lite.RED;
                }
                case TINTED -> {
                    fill = p.wash(hover && enabled ? 0.2F : 0.12F);
                    ink = p.accent();
                }
                default -> {
                    fill = hover && enabled ? p.fill2() : p.fill();
                    ink = p.ink();
                }
            }
            float radius = Math.min(7F, r.h / 2F);
            LiteShapes.fill(g, r.x, r.y, r.w, r.h, radius, fill);
            float size = r.h >= 18 ? 7.5F : 7F;
            float textW = LiteText.width(LiteText.Face.TEXT, label, size);
            float iconSize = r.h >= 18 ? 10F : 9F;
            float total = textW + (icon == null ? 0F : iconSize + (label.isEmpty() ? 0F : 4F));
            float x = r.cx() - total / 2F;
            if (icon != null) {
                LiteIcons.centered(g, icon, x + iconSize / 2F, r.cy(), iconSize, ink);
                x += iconSize + 4F;
            }
            if (!label.isEmpty()) LiteText.middle(g, LiteText.Face.TEXT, label, x, r.cy(), size, ink);
        }
    }

    /** A small capsule with text, ending at {@code right}; returns its width. */
    static int badgeRight(GuiGraphicsExtractor g, float right, float cy, String text, int color, float size) {
        int w = Math.round(LiteText.width(LiteText.Face.TEXT, text, size)) + 8;
        int h = Math.round(size + 4);
        int x = Math.round(right - w);
        LiteShapes.fill(g, x, Math.round(cy - h / 2F), w, h, h / 2F, Lite.withAlpha(color, 0.14F));
        LiteText.middleCentered(g, LiteText.Face.TEXT, text, x + w / 2F, cy, size, color);
        return w;
    }

    /** {@link #badgeRight}, starting at {@code x}. */
    static int badge(GuiGraphicsExtractor g, float x, float cy, String text, int color, float size) {
        int w = Math.round(LiteText.width(LiteText.Face.TEXT, text, size)) + 8;
        return badgeRight(g, x + w, cy, text, color, size);
    }

    /** A grouped list's caption: small capitals in the secondary ink. */
    static void caption(GuiGraphicsExtractor g, String text, float x, float y) {
        LiteText.middle(g, LiteText.Face.TEXT, text.toUpperCase(Locale.ROOT), x, y, 6.5F, p().ink3());
    }

    /** A coloured rounded tile with a white glyph, as the Settings app marks its rows. */
    static void tile(GuiGraphicsExtractor g, LiteIcons.Icon icon, int x, int y, int size, int color) {
        LiteShapes.gradient(g, x, y, size, size, size * 0.27F, Lite.mix(color, 0xFFFFFFFF, 0.16F), color);
        LiteIcons.centered(g, icon, x + size / 2F, y + size / 2F, size * 0.6F, 0xFFFFFFFF);
    }

    static void categoryTile(GuiGraphicsExtractor g, ModuleCategory category, int x, int y, int size) {
        tile(g, LiteIcons.of(category), x, y, size, Lite.categoryColor(category));
    }

    /** A line graph of {@code values} scaled to {@code max}, with a soft fill under it. */
    static void graph(GuiGraphicsExtractor g, Rect r, float[] values, float max, int color) {
        if (values.length < 2 || max <= 0F || r.empty()) return;
        int n = values.length;
        float step = r.w / (float) (n - 1);
        int baseline = r.bottom();
        int under = Lite.withAlpha(color, 0.16F);
        for (int i = 0; i < n - 1; i++) {
            float x0 = r.x + i * step, x1 = r.x + (i + 1) * step;
            float y0 = baseline - Lite.clamp01(values[i] / max) * r.h;
            float y1 = baseline - Lite.clamp01(values[i + 1] / max) * r.h;
            int left = Math.round(x0), right = Math.max(left + 1, Math.round(x1));
            int top = Math.round(Math.min(y0, y1));
            g.fill(left, top, right, baseline, Lite.a(under));
            segment(g, x0, y0, x1, y1, color);
        }
    }

    private static void segment(GuiGraphicsExtractor g, float x0, float y0, float x1, float y1, int color) {
        float dx = x1 - x0, dy = y1 - y0;
        float length = (float) Math.sqrt(dx * dx + dy * dy);
        if (length < 0.01F) return;
        g.pose().pushMatrix();
        try {
            g.pose().translate(x0, y0);
            g.pose().rotate((float) Math.atan2(dy, dx));
            LiteShapes.fill(g, 0, -1, Math.max(1, Math.round(length + 0.5F)), 2, 1F, color);
        } finally {
            g.pose().popMatrix();
        }
    }

    /** A thin capsule bar filled to {@code fraction}. */
    static void bar(GuiGraphicsExtractor g, int x, int y, int w, int h, float fraction, int color) {
        LiteShapes.fill(g, x, y, w, h, h / 2F, p().trough());
        int filled = Math.round(w * Lite.clamp01(fraction));
        if (filled > 0) LiteShapes.fill(g, x, y, Math.max(h, filled), h, h / 2F, color);
    }

    /** "1h 23m" for a number of game ticks. */
    static String duration(long ticks) {
        long seconds = ticks / 20L;
        return durationSeconds(seconds);
    }

    static String durationSeconds(long seconds) {
        long hours = seconds / 3600L, minutes = seconds / 60L % 60L;
        if (hours > 0) return Lite.chinese() ? hours + " 小时 " + minutes + " 分" : hours + "h " + minutes + "m";
        if (minutes > 0) return Lite.chinese() ? minutes + " 分钟" : minutes + "m";
        return Lite.chinese() ? seconds + " 秒" : seconds + "s";
    }

    /** "2026-12-07 14:05" for a time in milliseconds. */
    static String date(long millis) {
        if (millis <= 0L) return "—";
        java.time.LocalDateTime t = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), java.time.ZoneId.systemDefault());
        return String.format(Locale.ROOT, "%d-%02d-%02d %02d:%02d", t.getYear(), t.getMonthValue(), t.getDayOfMonth(), t.getHour(), t.getMinute());
    }

    static String bytes(long size) {
        if (size < 1024L) return size + " B";
        if (size < 1024L * 1024L) return String.format(Locale.ROOT, "%.1f KB", size / 1024F);
        return String.format(Locale.ROOT, "%.1f MB", size / (1024F * 1024F));
    }
}
