package com.mentalfrostbyte.jello.gui.lite;

import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Lite's controls, drawn to iOS proportions: the green switch, the thin slider with a floating white knob, the
 * segmented control with its sliding white segment, the colour well and the small key chip. They only draw; the
 * screen owns the hit areas and the values.
 */
public final class LiteControls {
    public static final int SWITCH_W = 26;
    public static final int SWITCH_H = 15;

    private LiteControls() {}

    /**
     * A switch. {@code on} is 0..1 so the screen can ease it; {@code press} (0..1) stretches the knob the way iOS does
     * while a finger is on it.
     */
    public static void toggle(GuiGraphicsExtractor g, int x, int y, float on, float press) {
        int w = SWITCH_W, h = SWITCH_H;
        LiteTheme.Palette p = LiteTheme.p();
        int track = Lite.mix(p.switchOff(), p.switchOn(), on);
        LiteShapes.fill(g, x, y, w, h, h, track);
        int knob = h - 3;
        int stretch = Math.round(press * 3F);
        int knobW = knob + stretch;
        float travel = w - 3 - knobW;
        int kx = Math.round(x + 1.5F + travel * on);
        int ky = y + 1;
        LiteShapes.shadow(g, kx, ky + 1, knobW, knob, knob, 1.6F, 0, 0x33000000);
        LiteShapes.fill(g, kx, ky, knobW + 1, knob + 1, knob, p.knob());
    }

    /** A slider over {@code (x, y, w)}: a 3-unit track centred on {@code y}, filled to {@code fraction}. */
    public static void slider(GuiGraphicsExtractor g, int x, int y, int w, float fraction, int ticks, boolean hot) {
        fraction = Lite.clamp01(fraction);
        int trackH = 4;
        int top = y - trackH / 2;
        LiteTheme.Palette p = LiteTheme.p();
        LiteShapes.fill(g, x, top, w, trackH, trackH, p.trough());
        int filled = Math.round(w * fraction);
        if (filled > 0) LiteShapes.fill(g, x, top, Math.max(trackH, filled), trackH, trackH, p.accent());
        if (ticks > 1 && ticks <= 12) {
            for (int i = 1; i < ticks; i++) {
                int tx = x + Math.round(w * i / (float) ticks);
                if (Math.abs(tx - (x + filled)) < 3) continue;
                LiteShapes.fill(g, tx - 1, top + 1, 2, 2, 1, tx < x + filled ? 0x80FFFFFF : 0x40000000);
            }
        }
        int knob = hot ? 13 : 12;
        int kx = x + filled - knob / 2;
        int ky = y - knob / 2;
        LiteShapes.shadow(g, kx, ky, knob, knob, knob, 2.4F, 1, 0x38000000);
        LiteShapes.circle(g, kx, ky, knob, 0xFFFFFFFF);
        LiteShapes.ring(g, kx, ky, knob, knob, knob, 1, 0x14000000);
    }

    /**
     * A segmented control: a grey trough with the chosen segment as a white pill sliding to {@code position} (an
     * animated index), labels centred in their segments.
     */
    public static void segmented(GuiGraphicsExtractor g, int x, int y, int w, int h, List<String> labels, float position,
                                 int hovered) {
        int n = Math.max(1, labels.size());
        LiteTheme.Palette p = LiteTheme.p();
        LiteShapes.fill(g, x, y, w, h, 7F, p.fill2());
        float segW = (w - 4F) / n;
        int pillX = Math.round(x + 2 + segW * position);
        LiteShapes.shadow(g, pillX, y + 2, Math.round(segW), h - 4, 6F, 2F, 1, 0x1F000000);
        LiteShapes.fill(g, pillX, y + 2, Math.round(segW), h - 4, 6F, p.dark() ? 0xFF5A5A62 : 0xFFFFFFFF);
        LiteShapes.ring(g, pillX, y + 2, Math.round(segW), h - 4, 6F, 1, 0x0A000000);
        int selected = Math.round(position);
        for (int i = 0; i < n; i++) {
            float sx = x + 2 + segW * i;
            if (i > 0 && i != selected && i != selected + 1) {
                LiteShapes.fill(g, Math.round(sx), y + 4, 1, h - 8, 0, p.separator());
            }
            String label = LiteText.fit(LiteText.Face.TEXT, labels.get(i), 7F, segW - 6F);
            int color = i == selected || i == hovered ? p.ink() : p.ink2();
            LiteText.middleCentered(g, LiteText.Face.TEXT, label, sx + segW / 2F, y + h / 2F, 7F, color);
        }
    }

    private static net.minecraft.resources.Identifier wheel;
    private static int wheelPx;

    /** The colour well: the colour in a circle inside a thin hue ring, as iOS shows a colour picker's value. */
    public static void colorWell(GuiGraphicsExtractor g, int x, int y, int size, int argb) {
        int px = Math.clamp(size * LiteRaster.density(), 16, 128);
        if (wheel == null || wheelPx != px) {
            if (wheel != null) LiteRaster.release(wheel);
            net.minecraft.resources.Identifier id = net.minecraft.resources.Identifier.withDefaultNamespace("sigma/lite/hue_ring_" + px);
            byte[] pixels = LiteRaster.paint(px, px, canvas -> {
                int[] hues = {0xFFFF3B30, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759, 0xFF32ADE6, 0xFF007AFF, 0xFFAF52DE, 0xFFFF2D55, 0xFFFF3B30};
                try (io.github.humbleui.skija.Shader sweep = io.github.humbleui.skija.Shader.makeSweepGradient(px / 2F, px / 2F, hues);
                     io.github.humbleui.skija.Paint paint = new io.github.humbleui.skija.Paint().setAntiAlias(true).setShader(sweep)) {
                    canvas.drawCircle(px / 2F, px / 2F, px / 2F - 0.5F, paint);
                }
            });
            LiteRaster.uploadColor(id, px, px, pixels);
            wheel = id;
            wheelPx = px;
        }
        g.pose().pushMatrix();
        try {
            g.pose().translate(x, y);
            g.pose().scale(size / (float) px, size / (float) px);
            g.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, wheel, 0, 0, 0F, 0F, px, px, px, px, px, px,
                Lite.a(0xFFFFFFFF));
        } finally {
            g.pose().popMatrix();
        }
        LiteShapes.circle(g, x + 2, y + 2, size - 4, 0xFFFFFFFF);
        LiteShapes.circle(g, x + 3, y + 3, size - 6, argb | 0xFF000000);
    }

    /** A small grey capsule holding a key's name, the way iOS shows a keyboard shortcut. */
    public static int keyChip(GuiGraphicsExtractor g, float right, float centerY, String label, boolean active) {
        float size = 6.5F;
        int w = Math.round(LiteText.width(LiteText.Face.TEXT, label, size)) + 10;
        int h = 12;
        int x = Math.round(right - w), y = Math.round(centerY - h / 2F);
        LiteTheme.Palette p = LiteTheme.p();
        LiteShapes.fill(g, x, y, w, h, 4F, active ? p.wash(0.14F) : p.fill());
        LiteText.middleCentered(g, LiteText.Face.TEXT, label, x + w / 2F, centerY, size, active ? p.accent() : p.ink2());
        return w;
    }
}
