package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.jello.module.ModuleCategory;
import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.skija.PaintStrokeJoin;
import io.github.humbleui.skija.Path;
import io.github.humbleui.types.RRect;
import io.github.humbleui.types.Rect;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/**
 * Lite's glyphs, drawn the way SF Symbols are: on a 24-unit grid, a 2-unit round-capped stroke for line glyphs and
 * solid shapes for the filled ones. Each is painted with Skia once per pixel size into a white coverage mask and
 * tinted when drawn, so it is crisp at any GUI scale and costs one quad.
 */
public final class LiteIcons {
    @FunctionalInterface
    private interface Painter {
        void paint(Canvas canvas, Paint stroke, Paint fill, Paint clear);
    }

    public enum Icon {
        // Categories.
        SWORDS((c, s, f, x) -> {
            sword(c, s, false);
            sword(c, s, true);
        }),
        LOCATION((c, s, f, x) -> path(c, f, "M3.5 10.8 L20.5 3.5 L13.2 20.5 L11.3 12.7 Z")),
        PERSON((c, s, f, x) -> {
            c.drawCircle(12F, 7.6F, 4.3F, f);
            path(c, f, "M3.8 21 C3.8 16.4 7.6 13.6 12 13.6 C16.4 13.6 20.2 16.4 20.2 21 Z");
        }),
        CUBE((c, s, f, x) -> {
            path(c, s, "M12 2.8 L20.2 7.2 L20.2 16.8 L12 21.2 L3.8 16.8 L3.8 7.2 Z");
            path(c, s, "M3.8 7.2 L12 11.6 L20.2 7.2 M12 11.6 L12 21.2");
        }),
        GLOBE((c, s, f, x) -> {
            c.drawCircle(12F, 12F, 8.8F, s);
            c.drawOval(Rect.makeXYWH(8F, 3.2F, 8F, 17.6F), s);
            c.drawLine(3.4F, 12F, 20.6F, 12F, s);
        }),
        EYE((c, s, f, x) -> {
            path(c, s, "M2.5 12 C5.2 7 8.4 5.2 12 5.2 C15.6 5.2 18.8 7 21.5 12 C18.8 17 15.6 18.8 12 18.8 C8.4 18.8 5.2 17 2.5 12 Z");
            c.drawCircle(12F, 12F, 3.2F, f);
        }),
        SLIDERS((c, s, f, x) -> {
            c.drawLine(3.5F, 6.5F, 20.5F, 6.5F, s);
            c.drawLine(3.5F, 12F, 20.5F, 12F, s);
            c.drawLine(3.5F, 17.5F, 20.5F, 17.5F, s);
            knob(c, f, x, 15.5F, 6.5F);
            knob(c, f, x, 8.5F, 12F);
            knob(c, f, x, 16.5F, 17.5F);
        }),
        BOLT((c, s, f, x) -> path(c, f, "M13.6 2.2 L4.4 13.6 L11.2 13.6 L10.2 21.8 L19.6 10.2 L12.8 10.2 Z")),
        ELLIPSIS((c, s, f, x) -> {
            c.drawCircle(5.5F, 12F, 2.1F, f);
            c.drawCircle(12F, 12F, 2.1F, f);
            c.drawCircle(18.5F, 12F, 2.1F, f);
        }),

        // Interface.
        SEARCH((c, s, f, x) -> {
            c.drawCircle(10.4F, 10.4F, 6.4F, s);
            c.drawLine(15.2F, 15.2F, 20.4F, 20.4F, s);
        }),
        CHEVRON_RIGHT((c, s, f, x) -> path(c, s, "M9 4.8 L16.2 12 L9 19.2")),
        CHEVRON_LEFT((c, s, f, x) -> path(c, s, "M15 4.8 L7.8 12 L15 19.2")),
        CHEVRON_DOWN((c, s, f, x) -> path(c, s, "M4.8 9 L12 16.2 L19.2 9")),
        CHEVRON_UP_DOWN((c, s, f, x) -> path(c, s, "M7.5 9.2 L12 4.7 L16.5 9.2 M7.5 14.8 L12 19.3 L16.5 14.8")),
        CHECK((c, s, f, x) -> path(c, s, "M4.6 12.6 L9.6 17.4 L19.4 6.6")),
        XMARK((c, s, f, x) -> path(c, s, "M6.2 6.2 L17.8 17.8 M17.8 6.2 L6.2 17.8")),
        XMARK_CIRCLE((c, s, f, x) -> {
            c.drawCircle(12F, 12F, 10F, f);
            try (Paint cut = new Paint().setAntiAlias(true).setBlendMode(BlendMode.CLEAR).setMode(PaintMode.STROKE)
                .setStrokeWidth(2.4F).setStrokeCap(PaintStrokeCap.ROUND)) {
                path(c, cut, "M8.4 8.4 L15.6 15.6 M15.6 8.4 L8.4 15.6");
            }
        }),
        RESET((c, s, f, x) -> {
            path(c, s, "M5.6 8.2 A7.6 7.6 0 1 1 4.6 13.6");
            path(c, s, "M5.2 3.6 L5.6 8.2 L10.2 7.6");
        }),
        POWER((c, s, f, x) -> {
            path(c, s, "M7.4 6.4 A7.8 7.8 0 1 0 16.6 6.4");
            c.drawLine(12F, 3F, 12F, 11.2F, s);
        }),
        GEAR((c, s, f, x) -> {
            c.drawCircle(12F, 12F, 7.2F, f);
            for (int i = 0; i < 8; i++) {
                c.save();
                c.translate(12F, 12F);
                c.rotate(i * 45F);
                c.translate(-12F, -12F);
                c.drawRRect(RRect.makeXYWH(10F, 1.6F, 4F, 5F, 1.2F), f);
                c.restore();
            }
            c.drawCircle(12F, 12F, 3.2F, x);
        }),
        PEOPLE((c, s, f, x) -> {
            c.drawCircle(16.4F, 7.4F, 3.3F, f);
            path(c, f, "M11.4 19.6 C11.4 15.6 13.8 13.4 16.6 13.4 C19.4 13.4 21.8 15.6 21.8 19.6 Z");
            // The front figure, cut out from the one behind it.
            try (Paint gap = new Paint().setAntiAlias(true).setBlendMode(BlendMode.CLEAR)) {
                c.drawCircle(9.2F, 8.2F, 5.4F, gap);
                path(c, gap, "M0.6 22.6 C0.6 16.4 4.4 12.4 9.2 12.4 C14 12.4 17.8 16.4 17.8 22.6 Z");
            }
            c.drawCircle(9.2F, 8.2F, 3.9F, f);
            path(c, f, "M2.2 21 C2.2 16.8 5.2 14 9.2 14 C13.2 14 16.2 16.8 16.2 21 Z");
        }),
        PERSON_CIRCLE((c, s, f, x) -> {
            c.drawCircle(12F, 12F, 10F, f);
            c.drawCircle(12F, 9.4F, 3.6F, x);
            path(c, x, "M5.6 19 C6.6 15.8 9 14.4 12 14.4 C15 14.4 17.4 15.8 18.4 19 C16.8 20.6 14.5 21.4 12 21.4 C9.5 21.4 7.2 20.6 5.6 19 Z");
        }),
        GRID((c, s, f, x) -> {
            c.drawRRect(RRect.makeXYWH(3.2F, 3.2F, 7.6F, 7.6F, 2.2F), f);
            c.drawRRect(RRect.makeXYWH(13.2F, 3.2F, 7.6F, 7.6F, 2.2F), f);
            c.drawRRect(RRect.makeXYWH(3.2F, 13.2F, 7.6F, 7.6F, 2.2F), f);
            c.drawRRect(RRect.makeXYWH(13.2F, 13.2F, 7.6F, 7.6F, 2.2F), f);
        }),
        KEYBOARD((c, s, f, x) -> {
            c.drawRRect(RRect.makeXYWH(2.5F, 6F, 19F, 12F, 2.6F), s);
            for (int i = 0; i < 4; i++) {
                c.drawCircle(6.6F + i * 3.6F, 10F, 0.95F, f);
            }
            c.drawLine(8.2F, 14.2F, 15.8F, 14.2F, s);
        }),
        HEART((c, s, f, x) -> path(c, f, "M12 20.6 C12 20.6 3 15 3 8.9 C3 6.1 5.1 4 7.7 4 C9.6 4 11.1 5.1 12 6.7 C12.9 5.1 14.4 4 16.3 4 C18.9 4 21 6.1 21 8.9 C21 15 12 20.6 12 20.6 Z")),
        SIGMA((c, s, f, x) -> {
            try (Paint thick = new Paint().setAntiAlias(true).setColor(0xFFFFFFFF).setMode(PaintMode.STROKE).setStrokeWidth(2.6F)
                .setStrokeCap(PaintStrokeCap.ROUND).setStrokeJoin(PaintStrokeJoin.ROUND)) {
                path(c, thick, "M17.6 4.6 L6.6 4.6 L13 12 L6.6 19.4 L17.6 19.4");
            }
        }),
        PLUS((c, s, f, x) -> path(c, s, "M12 5 L12 19 M5 12 L19 12")),
        CLOCK((c, s, f, x) -> {
            c.drawCircle(12F, 12F, 8.8F, s);
            path(c, s, "M12 7 L12 12 L15.4 14");
        }),
        SHIELD((c, s, f, x) -> path(c, f, "M12 2.6 L19.6 5.6 L19.6 11.2 C19.6 16 16.4 19.6 12 21.4 C7.6 19.6 4.4 16 4.4 11.2 L4.4 5.6 Z")),
        PLAY((c, s, f, x) -> path(c, f, "M8 4.6 L19.4 12 L8 19.4 Z")),
        // The mode selector's social row: simplified marks, solid, with their details cut out.
        YOUTUBE((c, s, f, x) -> {
            c.drawRRect(RRect.makeXYWH(1.6F, 5F, 20.8F, 14F, 4.2F), f);
            path(c, x, "M9.8 8.8 L9.8 15.2 L15.4 12 Z");
        }),
        REDDIT((c, s, f, x) -> {
            c.drawOval(Rect.makeXYWH(3.6F, 8.4F, 16.8F, 11.8F), f);
            c.drawCircle(4.2F, 10.6F, 2.3F, f);
            c.drawCircle(19.8F, 10.6F, 2.3F, f);
            c.drawCircle(18.4F, 4.2F, 1.9F, f);
            try (Paint antenna = new Paint().setAntiAlias(true).setColor(0xFFFFFFFF).setMode(PaintMode.STROKE).setStrokeWidth(1.4F)
                .setStrokeCap(PaintStrokeCap.ROUND).setStrokeJoin(PaintStrokeJoin.ROUND);
                 Paint smile = new Paint().setAntiAlias(true).setBlendMode(BlendMode.CLEAR).setMode(PaintMode.STROKE).setStrokeWidth(1.3F)
                .setStrokeCap(PaintStrokeCap.ROUND)) {
                path(c, antenna, "M12 8.6 L13.4 3.6 L17.2 4.4");
                path(c, smile, "M8.8 16.6 C10.6 18 13.4 18 15.2 16.6");
            }
            c.drawCircle(8.9F, 13.4F, 1.55F, x);
            c.drawCircle(15.1F, 13.4F, 1.55F, x);
        }),
        DISCORD((c, s, f, x) -> {
            path(c, f, "M19.3 5.6 C17.9 4.9 16.4 4.4 14.8 4.2 L14.2 5.4 C12.7 5.2 11.3 5.2 9.8 5.4 L9.2 4.2 "
                + "C7.6 4.4 6.1 4.9 4.7 5.6 C2.2 9.4 1.5 13.1 1.8 16.8 C3.6 18.1 5.4 18.9 7.1 19.4 L8.4 17.4 "
                + "C7.6 17.1 6.9 16.8 6.2 16.3 L6.7 15.9 C10.1 17.5 13.9 17.5 17.3 15.9 L17.8 16.3 "
                + "C17.1 16.8 16.4 17.1 15.6 17.4 L16.9 19.4 C18.6 18.9 20.4 18.1 22.2 16.8 C22.6 12.5 21.5 8.9 19.3 5.6 Z");
            c.drawOval(Rect.makeXYWH(7F, 11.2F, 3.4F, 3.8F), x);
            c.drawOval(Rect.makeXYWH(13.6F, 11.2F, 3.4F, 3.8F), x);
        }),
        // The ClickGUI's navigation and tools.
        HOUSE((c, s, f, x) -> {
            path(c, s, "M3.6 11.2 L12 4 L20.4 11.2");
            path(c, s, "M6 9.4 L6 19.6 L10 19.6 L10 14.6 L14 14.6 L14 19.6 L18 19.6 L18 9.4");
        }),
        LAYERS((c, s, f, x) -> {
            path(c, s, "M12 3.6 L21 8.4 L12 13.2 L3 8.4 Z");
            path(c, s, "M3 12.4 L12 17.2 L21 12.4");
            path(c, s, "M3 16.2 L12 21 L21 16.2");
        }),
        MUSIC((c, s, f, x) -> {
            path(c, s, "M9 17.6 L9 5.6 L19.4 3.6 L19.4 15.6");
            c.drawCircle(6.6F, 17.8F, 2.8F, f);
            c.drawCircle(17F, 15.8F, 2.8F, f);
        }),
        PAUSE((c, s, f, x) -> {
            c.drawRRect(RRect.makeXYWH(6.2F, 4.6F, 4F, 14.8F, 1.2F), f);
            c.drawRRect(RRect.makeXYWH(13.8F, 4.6F, 4F, 14.8F, 1.2F), f);
        }),
        NEXT((c, s, f, x) -> {
            path(c, f, "M4.4 5.6 L12.6 12 L4.4 18.4 Z");
            path(c, f, "M11.6 5.6 L19.8 12 L11.6 18.4 Z");
        }),
        PREVIOUS((c, s, f, x) -> {
            path(c, f, "M19.6 5.6 L11.4 12 L19.6 18.4 Z");
            path(c, f, "M12.4 5.6 L4.2 12 L12.4 18.4 Z");
        }),
        SPEAKER((c, s, f, x) -> {
            path(c, f, "M3.6 9.2 L7.4 9.2 L12.4 5 L12.4 19 L7.4 14.8 L3.6 14.8 Z");
            path(c, s, "M15.6 8.8 C17 10.4 17 13.6 15.6 15.2 M18.4 6.4 C21 9.4 21 14.6 18.4 17.6");
        }),
        FILTER((c, s, f, x) -> path(c, s, "M4 6 L20 6 M7 12 L17 12 M10 18 L14 18")),
        UPLOAD((c, s, f, x) -> {
            path(c, s, "M12 15.2 L12 3.8 M7.6 8.2 L12 3.8 L16.4 8.2");
            path(c, s, "M4.4 14.4 L4.4 19.6 L19.6 19.6 L19.6 14.4");
        }),
        DOWNLOAD((c, s, f, x) -> {
            path(c, s, "M12 3.8 L12 15.2 M7.6 10.8 L12 15.2 L16.4 10.8");
            path(c, s, "M4.4 14.4 L4.4 19.6 L19.6 19.6 L19.6 14.4");
        }),
        PENCIL((c, s, f, x) -> {
            path(c, s, "M15.6 4.4 L19.6 8.4 L8.4 19.6 L4.2 19.8 L4.4 15.6 Z");
            c.drawLine(13.2F, 6.8F, 17.2F, 10.8F, s);
        }),
        COPY((c, s, f, x) -> {
            c.drawRRect(RRect.makeXYWH(8.4F, 8.4F, 11.6F, 11.6F, 2.4F), s);
            path(c, s, "M15.6 5.2 L15.6 4.8 C15.6 4.2 15 3.6 14.4 3.6 L5.2 3.6 C4.4 3.6 3.6 4.4 3.6 5.2 L3.6 14.4 C3.6 15 4.2 15.6 4.8 15.6 L5.2 15.6");
        }),
        TRASH((c, s, f, x) -> {
            path(c, s, "M3.8 6.4 L20.2 6.4 M9.2 6.2 L9.8 3.8 L14.2 3.8 L14.8 6.2");
            path(c, s, "M6 6.6 L7 20.2 L17 20.2 L18 6.6");
            path(c, s, "M10.2 10.4 L10.4 16.4 M13.8 10.4 L13.6 16.4");
        }),
        PULSE((c, s, f, x) -> path(c, s, "M2.6 12.6 L7 12.6 L9.4 6.2 L13.6 18.6 L16.2 10.4 L17.6 12.6 L21.4 12.6")),
        FLAME((c, s, f, x) -> path(c, f, "M12 2.4 C13 6.4 18.6 8.6 18.6 14.4 C18.6 18.4 15.6 21.4 12 21.4 C8.4 21.4 5.4 18.4 5.4 14.6 C5.4 11.4 7.4 9.6 8.6 8.2 C8.8 10.4 9.8 11.6 11 12 C10.2 8.4 11 5.2 12 2.4 Z")),
        TROPHY((c, s, f, x) -> {
            path(c, f, "M6.8 3.6 L17.2 3.6 L17.2 9.6 C17.2 12.6 14.8 15 12 15 C9.2 15 6.8 12.6 6.8 9.6 Z");
            path(c, s, "M6.8 5.4 L3.8 5.4 C3.8 8.6 5 10.2 7.2 10.6 M17.2 5.4 L20.2 5.4 C20.2 8.6 19 10.2 16.8 10.6");
            path(c, s, "M12 15 L12 18.6 M8 20.4 L16 20.4");
        }),
        SKULL((c, s, f, x) -> {
            path(c, f, "M12 2.8 C16.8 2.8 20 6.2 20 10.6 C20 13.2 18.8 15 17 16 L17 19.4 C17 20.2 16.4 20.8 15.6 20.8 L8.4 20.8 C7.6 20.8 7 20.2 7 19.4 L7 16 C5.2 15 4 13.2 4 10.6 C4 6.2 7.2 2.8 12 2.8 Z");
            c.drawCircle(8.8F, 10.8F, 2.2F, x);
            c.drawCircle(15.2F, 10.8F, 2.2F, x);
            c.drawRect(Rect.makeXYWH(10.4F, 17.2F, 1.2F, 3.6F), x);
            c.drawRect(Rect.makeXYWH(12.4F, 17.2F, 1.2F, 3.6F), x);
        }),
        TARGET((c, s, f, x) -> {
            c.drawCircle(12F, 12F, 8.6F, s);
            c.drawCircle(12F, 12F, 4.6F, s);
            c.drawCircle(12F, 12F, 1.6F, f);
        }),
        MONITOR((c, s, f, x) -> {
            c.drawRRect(RRect.makeXYWH(2.8F, 4F, 18.4F, 12.4F, 2.2F), s);
            path(c, s, "M12 16.6 L12 20 M8 20.2 L16 20.2");
        }),
        IMAGE((c, s, f, x) -> {
            c.drawRRect(RRect.makeXYWH(3F, 4.4F, 18F, 15.2F, 2.6F), s);
            c.drawCircle(8.6F, 9.6F, 1.8F, f);
            path(c, s, "M3.6 17.2 L9.4 12.6 L13 15.6 L16 13 L20.6 17");
        }),
        COLUMNS((c, s, f, x) -> {
            c.drawRRect(RRect.makeXYWH(3F, 4F, 18F, 16F, 2.6F), s);
            c.drawLine(12F, 4.6F, 12F, 19.4F, s);
            path(c, s, "M5.8 9 L9.2 9 M5.8 12.6 L9.2 12.6 M14.8 9 L18.2 9 M14.8 15.6 L18.2 15.6");
        }),
        INFO((c, s, f, x) -> {
            c.drawCircle(12F, 12F, 10F, f);
            c.drawCircle(12F, 7.4F, 1.5F, x);
            c.drawRRect(RRect.makeXYWH(10.8F, 10.4F, 2.4F, 7.6F, 1.2F), x);
        }),
        BELL((c, s, f, x) -> {
            path(c, f, "M12 3 C15.6 3 17.8 5.8 17.8 9.4 L17.8 13.6 L19.8 16.8 L4.2 16.8 L6.2 13.6 L6.2 9.4 C6.2 5.8 8.4 3 12 3 Z");
            path(c, s, "M9.8 19.6 C10.4 20.6 11.2 21 12 21 C12.8 21 13.6 20.6 14.2 19.6");
        }),
        PALETTE((c, s, f, x) -> {
            path(c, f, "M12 2.8 C6.8 2.8 2.8 6.8 2.8 11.8 C2.8 16.8 6.8 21.2 11.6 21.2 C13 21.2 13.6 20.4 13.6 19.4 C13.6 18.2 12.8 17.8 12.8 16.6 C12.8 15.6 13.6 14.8 14.8 14.8 L17 14.8 C19.4 14.8 21.2 13 21.2 10.6 C21.2 6.2 17.2 2.8 12 2.8 Z");
            c.drawCircle(7.6F, 11.4F, 1.6F, x);
            c.drawCircle(10.2F, 7.2F, 1.6F, x);
            c.drawCircle(15F, 7.2F, 1.6F, x);
        }),
        CHART((c, s, f, x) -> {
            c.drawRRect(RRect.makeXYWH(4F, 12.4F, 3.6F, 7.6F, 1F), f);
            c.drawRRect(RRect.makeXYWH(10.2F, 7.6F, 3.6F, 12.4F, 1F), f);
            c.drawRRect(RRect.makeXYWH(16.4F, 4F, 3.6F, 16F, 1F), f);
        }),
        LOCK((c, s, f, x) -> {
            path(c, s, "M7.8 10.6 L7.8 7.6 C7.8 5.2 9.6 3.4 12 3.4 C14.4 3.4 16.2 5.2 16.2 7.6 L16.2 10.6");
            c.drawRRect(RRect.makeXYWH(4.8F, 10.2F, 14.4F, 10.6F, 2.6F), f);
        }),
        WRENCH((c, s, f, x) -> path(c, s, "M14.6 4 C12.4 4.6 11.2 6.8 11.8 9 L4.6 16.2 C3.8 17 3.8 18.4 4.6 19.2 C5.4 20 6.8 20 7.6 19.2 L14.8 12 C17 12.6 19.2 11.4 19.8 9.2 L17.2 9.6 L15 8.8 L14.2 6.6 Z")),
        GLOBE_LINES((c, s, f, x) -> {
            c.drawCircle(12F, 12F, 8.8F, s);
            path(c, s, "M3.6 9 L20.4 9 M3.6 15 L20.4 15");
            c.drawOval(Rect.makeXYWH(8F, 3.2F, 8F, 17.6F), s);
        }),
        CLOUD_OFF((c, s, f, x) -> {
            path(c, s, "M7.4 18.4 C4.8 18.4 3 16.6 3 14.2 C3 12 4.6 10.4 6.6 10.2 C7.2 7.2 9.4 5.4 12.2 5.4 C15.4 5.4 17.8 7.8 18 10.8 C19.8 11.2 21 12.6 21 14.6 C21 16.8 19.4 18.4 17.2 18.4 Z");
            c.drawLine(4F, 4F, 20F, 20F, s);
        }),
        SPARKLE((c, s, f, x) -> path(c, f, "M12 2.6 C12.8 8 14.2 10.2 21.4 12 C14.2 13.8 12.8 16 12 21.4 C11.2 16 9.8 13.8 2.6 12 C9.8 10.2 11.2 8 12 2.6 Z")),
        TAG((c, s, f, x) -> {
            path(c, s, "M3.6 4.6 L3.6 11.2 L12.8 20.4 L20.4 12.8 L11.2 3.6 L4.6 3.6 Z");
            c.drawCircle(8F, 8F, 1.4F, f);
        }),
        TEXT((c, s, f, x) -> path(c, s, "M5 6.4 L5 4.4 L19 4.4 L19 6.4 M12 4.6 L12 19.6 M9 19.6 L15 19.6")),
        MOON((c, s, f, x) -> path(c, f, "M14.6 3 C10 3.8 6.6 7.8 6.6 12.6 C6.6 17.6 10.6 21.4 15.6 21.4 C17.6 21.4 19.4 20.8 20.8 19.6 C15.4 19.4 11.4 15.2 11.4 10 C11.4 7.2 12.6 4.8 14.6 3 Z")),
        SUN((c, s, f, x) -> {
            c.drawCircle(12F, 12F, 4.4F, f);
            for (int i = 0; i < 8; i++) {
                double a = Math.toRadians(i * 45);
                c.drawLine(12F + (float) Math.cos(a) * 7.2F, 12F + (float) Math.sin(a) * 7.2F,
                    12F + (float) Math.cos(a) * 9.6F, 12F + (float) Math.sin(a) * 9.6F, s);
            }
        }),
        DROP((c, s, f, x) -> path(c, f, "M12 2.8 C12 2.8 18.8 10.2 18.8 14.6 C18.8 18.4 15.8 21.2 12 21.2 C8.2 21.2 5.2 18.4 5.2 14.6 C5.2 10.2 12 2.8 12 2.8 Z")),
        FOLDER((c, s, f, x) -> path(c, s, "M3.4 6.6 C3.4 5.4 4.2 4.6 5.4 4.6 L9.4 4.6 L11.4 7 L18.6 7 C19.8 7 20.6 7.8 20.6 9 L20.6 17.4 C20.6 18.6 19.8 19.4 18.6 19.4 L5.4 19.4 C4.2 19.4 3.4 18.6 3.4 17.4 Z")),
        HAND((c, s, f, x) -> {
            path(c, s, "M8 12.4 L8 5.6 C8 4.6 8.8 3.8 9.8 3.8 C10.8 3.8 11.6 4.6 11.6 5.6 L11.6 11");
            path(c, s, "M11.6 10.6 L11.6 4.8 C11.6 3.8 12.4 3 13.4 3 C14.4 3 15.2 3.8 15.2 4.8 L15.2 11");
            path(c, s, "M15.2 10.8 L15.2 6.6 C15.2 5.6 16 4.8 17 4.8 C18 4.8 18.8 5.6 18.8 6.6 L18.8 14 C18.8 18.2 15.8 21 12.2 21 C9.6 21 8 19.8 6.6 17.8 L4.2 14 C3.6 13.2 3.8 12 4.8 11.6 C5.6 11.2 6.6 11.6 7.2 12.4 L8 13.6");
        }),
        SHUFFLE((c, s, f, x) -> path(c, s, "M3.6 7 L7.6 7 C11.6 7 12.4 17 16.4 17 L20.4 17 M17.6 14.2 L20.4 17 L17.6 19.8 M3.6 17 L7.6 17 C9 17 10 15.8 10.8 14.4 M13.2 9.6 C14 8.2 15 7 16.4 7 L20.4 7 M17.6 4.2 L20.4 7 L17.6 9.8")),
        LIST((c, s, f, x) -> {
            path(c, s, "M8.8 6.4 L20.4 6.4 M8.8 12 L20.4 12 M8.8 17.6 L20.4 17.6");
            c.drawCircle(4.6F, 6.4F, 1.4F, f);
            c.drawCircle(4.6F, 12F, 1.4F, f);
            c.drawCircle(4.6F, 17.6F, 1.4F, f);
        }),
        // The music player.
        REPEAT((c, s, f, x) -> path(c, s, "M4.4 11 L4.4 9.6 C4.4 8 5.6 6.8 7.2 6.8 L19.4 6.8 M16.6 4 L19.4 6.8 L16.6 9.6 M19.6 13 L19.6 14.4 C19.6 16 18.4 17.2 16.8 17.2 L4.6 17.2 M7.4 20 L4.6 17.2 L7.4 14.4")),
        REPEAT_ONE((c, s, f, x) -> {
            path(c, s, "M4.4 11 L4.4 9.6 C4.4 8 5.6 6.8 7.2 6.8 L19.4 6.8 M16.6 4 L19.4 6.8 L16.6 9.6 M19.6 13 L19.6 14.4 C19.6 16 18.4 17.2 16.8 17.2 L4.6 17.2 M7.4 20 L4.6 17.2 L7.4 14.4");
            path(c, f, "M11 10.4 L12.8 9.4 L13.6 9.4 L13.6 14.6 L12.2 14.6 L12.2 11.2 L11 11.8 Z");
        }),
        HEART_OUTLINE((c, s, f, x) -> path(c, s, "M12 19.8 C12 19.8 3.8 14.8 3.8 9.2 C3.8 6.6 5.7 4.8 8 4.8 C9.7 4.8 11.2 5.8 12 7.3 C12.8 5.8 14.3 4.8 16 4.8 C18.3 4.8 20.2 6.6 20.2 9.2 C20.2 14.8 12 19.8 12 19.8 Z")),
        RADIO((c, s, f, x) -> {
            c.drawCircle(12F, 12F, 2.2F, f);
            path(c, s, "M8.4 8.4 C6.4 10.4 6.4 13.6 8.4 15.6 M15.6 8.4 C17.6 10.4 17.6 13.6 15.6 15.6");
            path(c, s, "M5.4 5.4 C1.8 9 1.8 15 5.4 18.6 M18.6 5.4 C22.2 9 22.2 15 18.6 18.6");
        }),
        PLAYLIST((c, s, f, x) -> {
            path(c, s, "M3.8 6.4 L14.6 6.4 M3.8 11.4 L14.6 11.4 M3.8 16.4 L10.4 16.4");
            path(c, s, "M18.4 17.4 L18.4 8.2 L21 9.2");
            c.drawCircle(16.4F, 17.6F, 2.3F, f);
        }),
        LYRICS((c, s, f, x) -> {
            path(c, s, "M6.4 3.6 L14.2 3.6 L18.6 8 L18.6 19 C18.6 19.8 18 20.4 17.2 20.4 L6.4 20.4 C5.6 20.4 5 19.8 5 19 L5 5 C5 4.2 5.6 3.6 6.4 3.6 Z");
            path(c, s, "M8.6 11.4 L15 11.4 M8.6 15.2 L13.2 15.2");
        }),
        EXPAND((c, s, f, x) -> path(c, s, "M4.4 9 L4.4 4.4 L9 4.4 M15 4.4 L19.6 4.4 L19.6 9 M19.6 15 L19.6 19.6 L15 19.6 M9 19.6 L4.4 19.6 L4.4 15")),
        COLLAPSE((c, s, f, x) -> path(c, s, "M9 4.4 L9 9 L4.4 9 M19.6 9 L15 9 L15 4.4 M15 19.6 L15 15 L19.6 15 M4.4 15 L9 15 L9 19.6")),
        MINUS((c, s, f, x) -> c.drawLine(5F, 12F, 19F, 12F, s)),
        SPEAKER_LOW((c, s, f, x) -> {
            path(c, f, "M3.6 9.2 L7.4 9.2 L12.4 5 L12.4 19 L7.4 14.8 L3.6 14.8 Z");
            path(c, s, "M15.6 8.8 C17 10.4 17 13.6 15.6 15.2");
        }),
        SPEAKER_OFF((c, s, f, x) -> {
            path(c, f, "M3.6 9.2 L7.4 9.2 L12.4 5 L12.4 19 L7.4 14.8 L3.6 14.8 Z");
            path(c, s, "M16 9.4 L21 14.4 M21 9.4 L16 14.4");
        }),
        NETEASE((c, s, f, x) -> {
            c.drawCircle(12F, 12F, 10F, f);
            try (Paint ink = new Paint().setAntiAlias(true).setBlendMode(BlendMode.CLEAR).setMode(PaintMode.STROKE).setStrokeWidth(1.9F)
                .setStrokeCap(PaintStrokeCap.ROUND).setStrokeJoin(PaintStrokeJoin.ROUND)) {
                path(c, ink, "M13.4 6 C10 6.2 7.2 8.8 7.2 12.4 C7.2 15.4 9.4 17.6 12.2 17.6 C14.8 17.6 16.8 15.6 16.8 13.2 C16.8 11.2 15.4 9.6 13.4 9.6 C11.8 9.6 10.6 10.8 10.6 12.4 C10.6 13.4 11.4 14.2 12.4 14.2 C13.4 14.2 14 13.4 13.8 12.4 L12.6 6.6 C12.4 5.6 13.4 4.8 14.6 5.2 C15.4 5.4 16 6 16.2 6.6");
            }
        }),
        SIGN_IN((c, s, f, x) -> {
            path(c, s, "M13.4 4 L18 4 C19.1 4 20 4.9 20 6 L20 18 C20 19.1 19.1 20 18 20 L13.4 20");
            path(c, s, "M3.6 12 L14.4 12 M10.4 8 L14.4 12 L10.4 16");
        }),
        MICROSOFT((c, s, f, x) -> {
            c.drawRect(io.github.humbleui.types.Rect.makeXYWH(3F, 3F, 8.4F, 8.4F), f);
            c.drawRect(io.github.humbleui.types.Rect.makeXYWH(12.6F, 3F, 8.4F, 8.4F), f);
            c.drawRect(io.github.humbleui.types.Rect.makeXYWH(3F, 12.6F, 8.4F, 8.4F), f);
            c.drawRect(io.github.humbleui.types.Rect.makeXYWH(12.6F, 12.6F, 8.4F, 8.4F), f);
        }),
        QQ_LYRICS((c, s, f, x) -> {
            c.drawCircle(12F, 12F, 10F, f);
            try (Paint ink = new Paint().setAntiAlias(true).setBlendMode(BlendMode.CLEAR)) {
                path(c, ink, "M14.6 5.6 L14.6 14.2 C14.6 16 13.2 17.4 11.4 17.4 C9.6 17.4 8.2 16.4 8.2 14.8 C8.2 13.2 9.6 12.2 11.2 12.2 C11.8 12.2 12.4 12.4 12.8 12.6 L12.8 5.6 Z");
                path(c, ink, "M14.6 5.6 C15.6 7.4 17.4 7.8 17.4 10 L16.4 10 C16.4 8.8 15.4 8.4 14.6 8 Z");
            }
        });

        private final Painter painter;

        Icon(Painter painter) {
            this.painter = painter;
        }
    }

    private record Key(Icon icon, int px) {}

    private static final Map<Key, Identifier> CACHE = new HashMap<>();

    private LiteIcons() {}

    /** The glyph Lite gives a module category. */
    public static Icon of(ModuleCategory category) {
        return switch (category) {
            case COMBAT -> Icon.SWORDS;
            case MOVEMENT -> Icon.LOCATION;
            case PLAYER -> Icon.PERSON;
            case ITEM -> Icon.CUBE;
            case WORLD -> Icon.GLOBE;
            case RENDER -> Icon.EYE;
            case INTERFACE -> Icon.SLIDERS;
            case EXPLOIT -> Icon.BOLT;
            case MISC -> Icon.ELLIPSIS;
        };
    }

    /** Draws {@code icon} in a {@code size}-unit square at {@code (x, y)}, tinted {@code color}. */
    public static void draw(GuiGraphicsExtractor g, Icon icon, float x, float y, float size, int color) {
        color = Lite.a(color);
        if ((color >>> 24) == 0 || size <= 0F) return;
        float poseScale = (float) Math.sqrt(Math.abs(g.pose().m00() * g.pose().m11() - g.pose().m01() * g.pose().m10()));
        int px = Math.clamp(Math.round(size * poseScale * LiteRaster.density()), 8, 256);
        Identifier id = CACHE.computeIfAbsent(new Key(icon, px), key -> rasterize(key.icon, key.px));
        g.pose().pushMatrix();
        try {
            g.pose().translate(x, y);
            g.pose().scale(size / px, size / px);
            g.blit(RenderPipelines.GUI_TEXTURED, id, 0, 0, 0F, 0F, px, px, px, px, px, px, color);
        } finally {
            g.pose().popMatrix();
        }
    }

    /** {@link #draw} centred on {@code (cx, cy)}. */
    public static void centered(GuiGraphicsExtractor g, Icon icon, float cx, float cy, float size, int color) {
        draw(g, icon, cx - size / 2F, cy - size / 2F, size, color);
    }

    private static Identifier rasterize(Icon icon, int px) {
        Identifier id = Identifier.withDefaultNamespace("sigma/lite/icon/" + icon.name().toLowerCase(java.util.Locale.ROOT) + "_" + px);
        byte[] pixels = LiteRaster.paint(px, px, canvas -> {
            canvas.scale(px / 24F, px / 24F);
            try (Paint stroke = new Paint().setAntiAlias(true).setColor(0xFFFFFFFF).setMode(PaintMode.STROKE).setStrokeWidth(2F)
                     .setStrokeCap(PaintStrokeCap.ROUND).setStrokeJoin(PaintStrokeJoin.ROUND);
                 Paint fill = new Paint().setAntiAlias(true).setColor(0xFFFFFFFF);
                 Paint clear = new Paint().setAntiAlias(true).setBlendMode(BlendMode.CLEAR)) {
                icon.painter.paint(canvas, stroke, fill, clear);
            }
        });
        LiteRaster.uploadMask(id, px, px, pixels);
        return id;
    }

    private static void path(Canvas canvas, Paint paint, String svg) {
        try (Path path = Path.makeFromSVGString(svg)) {
            canvas.drawPath(path, paint);
        }
    }

    private static void sword(Canvas c, Paint stroke, boolean mirror) {
        c.save();
        if (mirror) {
            c.translate(24F, 0F);
            c.scale(-1F, 1F);
        }
        path(c, stroke, "M7.6 16.4 L19.6 4.4 L19.6 8 M19.6 4.4 L16 4.4");
        c.drawLine(4.6F, 13.4F, 10.6F, 19.4F, stroke);
        c.drawLine(7.6F, 16.4F, 3.8F, 20.2F, stroke);
        c.restore();
    }

    private static void knob(Canvas c, Paint fill, Paint clear, float x, float y) {
        c.drawCircle(x, y, 3.4F, clear);
        c.drawCircle(x, y, 2.4F, fill);
    }
}
