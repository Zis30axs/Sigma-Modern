package com.mentalfrostbyte.jello.gui.legacy.hud;

import com.mentalfrostbyte.jello.gui.ArrayListCapsule;
import com.mentalfrostbyte.jello.gui.ModuleStyleFilter;
import com.mentalfrostbyte.jello.gui.legacy.LegacyCanvas;
import com.mentalfrostbyte.jello.gui.legacy.LegacyTexture;
import com.mentalfrostbyte.jello.gui.modern.LegacyFonts.Face;
import com.mentalfrostbyte.jello.module.impl.gui.ModuleArrayList;

/** Jello's white Helvetica Neue Light labels and feathered text shadows on a single glass capsule. */
final class JelloActiveMods {
    private JelloActiveMods() {}

    static void render(LegacyCanvas c, ModuleArrayList list, int top, long now) {
        Face face = Face.JELLO_LIGHT;
        float size = list.getSize().points();
        float rowHeight = c.textHeight(face, size) + 1F;
        var frame = LegacyActiveMods.layout(c, list, ModuleStyleFilter.JELLO, top, rowHeight, now, module -> {
            String text = LegacyHud.label(module.getName(), list.suffixOf(module));
            return new LegacyActiveMods.Label(text, "", c.textWidth(face, size, text), 0F);
        });
        if (frame.alpha() <= 0F) return;
        ArrayListCapsule.fill(c.graphics(), frame.x(), frame.y(), frame.width(), frame.height(), frame.radius(),
                LegacyCanvas.fade(0x883A414A, frame.alpha()), LegacyCanvas.fade(0x9920262D, frame.alpha()));
        ArrayListCapsule.outline(c.graphics(), frame.x(), frame.y(), frame.width(), frame.height(), frame.radius(),
                1F, LegacyCanvas.fade(0x76FFFFFF, frame.alpha()), LegacyCanvas.fade(0x24FFFFFF, frame.alpha()));

        // Submit all text shadows first so a neighbouring row's shadow never dims the white ink.
        for (var row : frame.rows()) {
            float width = row.label().width();
            float shadow = 0.36F * row.alpha() * (float)Math.sqrt(Math.min(1.2F, width / 63F));
            c.image(LegacyTexture.JELLO_SHADOW, frame.textRight() - width * 1.5F - 20F,
                    row.y() - 20F, width * 3F, row.height() + 40F, LegacyCanvas.alpha(0xFFFEFEFE, shadow));
        }
        for (var row : frame.rows()) {
            if (row.alpha() <= 0F || row.height() <= 0F) continue;
            float width = row.label().width();
            float scale = 0.86F + 0.14F * row.alpha();
            c.scissor((int)Math.floor(frame.x()), (int)Math.floor(row.y()), c.width(),
                    (int)Math.ceil(row.y() + row.height()));
            c.push();
            try {
                c.scaleAbout(scale, scale, frame.textRight() - width * 0.5F, row.y() + rowHeight * 0.5F);
                c.text(face, size, row.label().name(), frame.textRight() - width, row.y(),
                        LegacyCanvas.alpha(0xFFFFFFFF, row.alpha() * 0.95F));
            } finally {
                c.pop();
                c.unscissor();
            }
        }
    }
}
