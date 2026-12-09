package com.mentalfrostbyte.jello.gui.legacy.hud;

import com.mentalfrostbyte.jello.gui.ArrayListCapsule;
import com.mentalfrostbyte.jello.gui.ModuleStyleFilter;
import com.mentalfrostbyte.jello.gui.legacy.LegacyCanvas;
import com.mentalfrostbyte.jello.gui.modern.LegacyFonts.Face;
import com.mentalfrostbyte.jello.module.impl.gui.ModuleArrayList;
import com.mentalfrostbyte.jello.module.impl.gui.ModuleArrayList.Outline;
import com.mentalfrostbyte.jello.module.impl.gui.ModuleArrayList.Transition;
import java.awt.Color;

/** Classic's dark capsule, cycling rainbow edge and SF UI Display Bold labels with grey modes. */
final class ClassicActiveMods {
    private static final Face FACE = Face.CLASSIC_BOLD;
    private static final float NAME_SIZE = 18F;
    private static final float MODE_SIZE = 16F;
    private static final float HUE_STEP = 5F / 255F;

    private ClassicActiveMods() {}

    static void render(LegacyCanvas c, ModuleArrayList list, int top, long now) {
        float rowHeight = Math.round(c.textHeight(FACE, NAME_SIZE)) - 2F;
        var frame = LegacyActiveMods.layout(c, list, ModuleStyleFilter.CLASSIC, top, rowHeight, now, module -> {
            String mode = ModuleArrayList.modeOf(module);
            String suffix = mode == null ? "" : " " + mode;
            float modeWidth = c.textWidth(FACE, MODE_SIZE, suffix);
            float width = c.textWidth(FACE, NAME_SIZE, module.getName()) + modeWidth;
            return new LegacyActiveMods.Label(module.getName(), suffix, width, modeWidth);
        });
        if (frame.alpha() <= 0F) return;
        int glass = LegacyCanvas.fade(0x96000000, frame.alpha());
        ArrayListCapsule.fill(c.graphics(), frame.x(), frame.y(), frame.width(), frame.height(), frame.radius(), glass, glass);
        float hue = (now / 1_000_000L % 2000L) / 2000F;
        drawOutline(c, list.getOutline(), frame, hue);

        boolean slide = list.isAnimated() && list.getTransition() != Transition.SMOOTH;
        for (var row : frame.rows()) {
            if (row.alpha() <= 0F || row.height() <= 0F) continue;
            var label = row.label();
            float right = frame.textRight() + (slide ? (frame.width() + 3F) * (1F - row.alpha()) : 0F);
            c.scissor((int)Math.floor(frame.x()), (int)Math.floor(row.y()),
                    (int)Math.ceil(frame.x() + frame.width()), (int)Math.ceil(row.y() + row.height()));
            try {
                c.text(FACE, NAME_SIZE, label.name(), right - label.width(), row.y(),
                        LegacyCanvas.fade(Color.HSBtoRGB(hue, 1F, 1F), row.alpha()));
                if (!label.mode().isEmpty()) {
                    c.text(FACE, MODE_SIZE, label.mode(), right - label.modeWidth(), row.y() + 1.6F,
                            LegacyCanvas.fade(0xFFA0A0A0, row.alpha()));
                }
            } finally {
                c.unscissor();
            }
            hue += HUE_STEP;
        }
    }

    private static void drawOutline(LegacyCanvas c, Outline outline, LegacyActiveMods.Frame frame, float hue) {
        if (outline == Outline.NONE) return;
        boolean side = outline != Outline.ALL;
        if (side) {
            float left = frame.x(), right = left + frame.width();
            if (outline == Outline.LEFT) right = left + frame.radius();
            else left = right - frame.radius();
            c.scissor((int)Math.floor(left), (int)Math.floor(frame.y()),
                    (int)Math.ceil(right), (int)Math.ceil(frame.y() + frame.height()));
        }
        try {
            int first = LegacyCanvas.fade(Color.HSBtoRGB(hue, 1F, 1F), frame.alpha());
            float lastHue = hue + (frame.rows().size() - 1) * HUE_STEP;
            int last = LegacyCanvas.fade(Color.HSBtoRGB(lastHue, 1F, 1F), frame.alpha());
            ArrayListCapsule.outline(c.graphics(), frame.x(), frame.y(), frame.width(), frame.height(),
                    frame.radius(), side ? 3F : 2F, first, last);
        } finally {
            if (side) c.unscissor();
        }
    }
}
