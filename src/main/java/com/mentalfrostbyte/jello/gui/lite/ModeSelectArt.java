package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.FilterBlurMode;
import io.github.humbleui.skija.FilterMipmap;
import io.github.humbleui.skija.FilterMode;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.MaskFilter;
import io.github.humbleui.skija.MipmapMode;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.PaintStrokeCap;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.types.RRect;
import io.github.humbleui.types.Rect;
import java.io.InputStream;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import org.jspecify.annotations.Nullable;

/**
 * The art of the mode selector ({@code ModeSelectScreen}): the dark backdrop, the four glass cards and their labels.
 *
 * <p>Each card's picture (its glass, photo, preview panel, rim and, for the bottom card, the diagonal between
 * SigmaModern and Lite) is painted once by Skia at the device's pixel size and cached until the card changes size, so
 * a frame costs one quad per card. Text goes on top live through {@link LiteText}. Every position is a fraction of the
 * card, so the selector can scale the cards freely.</p>
 */
public final class ModeSelectArt {
    public enum Card { NO_ADDONS, CLASSIC, JELLO, SPLIT }

    /** Where the diagonal between SigmaModern and Lite crosses the top and the bottom edge, as a fraction of the width. */
    public static final float SPLIT_TOP = 0.605F;
    public static final float SPLIT_BOTTOM = 0.5F;

    /** Every card claims the same range: the protocols ViaFabricPlus translates are shared by all the presentations. */
    public static final String VERSIONS = "1.0 - " + SharedConstants.getCurrentVersion().name();

    private static final Identifier NO_ADDONS_IMAGE = Identifier.withDefaultNamespace("textures/gui/sigma/noaddons.png");
    private static final Identifier MODERN_IMAGE = Identifier.withDefaultNamespace("textures/gui/sigma/modern/card.png");
    private static final Identifier LITE_IMAGE = Identifier.withDefaultNamespace("textures/gui/sigma/lite/card.png");

    private static final int WHITE = 0xFFFFFFFF;
    private static final int VERSION_INK = 0xFFA3A4B8;

    private record Key(int w, int h, int density, int radius) {}

    private record Raster(Key key, Identifier id) {}

    private static final Map<Card, Raster> CARDS = new EnumMap<>(Card.class);
    private static final Raster[] HALVES = new Raster[2];

    private ModeSelectArt() {}

    /** The fraction of the width where the diagonal crosses at {@code t} (0 top, 1 bottom) of the card's height. */
    public static float splitAt(float t) {
        return SPLIT_TOP + (SPLIT_BOTTOM - SPLIT_TOP) * Lite.clamp01(t);
    }

    // --- backdrop ---------------------------------------------------------------------------------------

    /** A deep night blue with slow purple and blue glows, the way the design's backdrop reads. */
    public static void background(GuiGraphicsExtractor g, int w, int h, float seconds) {
        g.fill(0, 0, w, h, Lite.a(0xFF07080F));
        float drift = (float) Math.sin(seconds * 0.12F);
        float drift2 = (float) Math.cos(seconds * 0.09F);
        LiteShapes.blob(g, w * (0.02F + 0.02F * drift), h * 0.5F, w * 0.6F, h * 1.15F, 0x6A4A1D96);
        LiteShapes.blob(g, w * (0.93F - 0.02F * drift2), h * 0.1F, w * 0.55F, h * 0.75F, 0x4A1F3A8A);
        LiteShapes.blob(g, w * 0.97F, h * (0.86F + 0.03F * drift), w * 0.45F, h * 0.7F, 0x3A2A1F80);
        LiteShapes.blob(g, w * 0.5F, h * 0.74F, w * 0.75F, h * 0.55F, 0x2E602AC8);
        LiteShapes.blob(g, w * (0.26F + 0.02F * drift2), h * 0.04F, w * 0.5F, h * 0.45F, 0x2420307A);
    }

    // --- cards ------------------------------------------------------------------------------------------

    /** The card's picture, painted at the device's pixel size the first time it is drawn at this size. */
    public static void card(GuiGraphicsExtractor g, Card card, int x, int y, int w, int h, float radius) {
        if (w <= 0 || h <= 0) return;
        int density = density();
        Key key = new Key(w, h, density, Math.round(radius * 100F));
        Raster raster = CARDS.get(card);
        if (raster == null || !raster.key.equals(key)) {
            if (raster != null) LiteRaster.release(raster.id);
            Identifier id = Identifier.withDefaultNamespace("sigma/modeselect/" + card.name().toLowerCase(java.util.Locale.ROOT));
            int tw = w * density, th = h * density;
            byte[] pixels = LiteRaster.paint(tw, th, canvas -> {
                canvas.scale(density, density);
                paint(canvas, card, w, h, radius, density);
            });
            LiteRaster.uploadColor(id, tw, th, pixels);
            raster = new Raster(key, id);
            CARDS.put(card, raster);
        }
        int tw = w * density, th = h * density;
        g.blit(RenderPipelines.GUI_TEXTURED, raster.id, x, y, 0F, 0F, w, h, tw, th, tw, th, Lite.a(WHITE));
    }

    /**
     * One half of the bottom card, filled with {@code color}: SigmaModern's ({@code left}) or Lite's. The selector
     * lights the half under the pointer with it.
     */
    public static void half(GuiGraphicsExtractor g, boolean left, int x, int y, int w, int h, float radius, int color) {
        color = Lite.a(color);
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        int density = density();
        Key key = new Key(w, h, density, Math.round(radius * 100F));
        int slot = left ? 0 : 1;
        Raster raster = HALVES[slot];
        if (raster == null || !raster.key.equals(key)) {
            if (raster != null) LiteRaster.release(raster.id);
            Identifier id = Identifier.withDefaultNamespace("sigma/modeselect/half_" + slot);
            int tw = w * density, th = h * density;
            byte[] pixels = LiteRaster.paint(tw, th, canvas -> {
                canvas.scale(density, density);
                clipCard(canvas, w, h, radius);
                clipHalf(canvas, w, h, left);
                try (Paint fill = new Paint().setColor(WHITE).setAntiAlias(true)) {
                    canvas.drawRect(Rect.makeWH(w, h), fill);
                }
            });
            LiteRaster.uploadMask(id, tw, th, pixels);
            raster = new Raster(key, id);
            HALVES[slot] = raster;
        }
        int tw = w * density, th = h * density;
        g.blit(RenderPipelines.GUI_TEXTURED, raster.id, x, y, 0F, 0F, w, h, tw, th, tw, th, color);
    }

    /** The card's text (and, on the bottom card, the Σ mark), drawn over {@link #card}. */
    public static void labels(GuiGraphicsExtractor g, Card card, float x, float y, float w, float h) {
        switch (card) {
            case NO_ADDONS -> {
                float right = x + w * 0.974F;
                LiteText.middleRight(g, LiteText.Face.TEXT, "No Addons", right, y + h * 0.40F, size(h * 0.213F), WHITE);
                LiteText.middleRight(g, LiteText.Face.LIGHT, VERSIONS, right, y + h * 0.705F, size(h * 0.142F), VERSION_INK);
            }
            case CLASSIC -> {
                sideLabel(g, "Classic", x, y, w, h, 0.956F);
                classicPreview(g, x, y, w, h);
            }
            case JELLO -> {
                sideLabel(g, "Jello", x, y, w, h, 0.953F);
                jelloPreview(g, x, y, w, h);
            }
            case SPLIT -> {
                float name = size(h * 0.124F), version = size(h * 0.078F);
                float left = x + w * 0.037F;
                LiteText.middle(g, LiteText.Face.TEXT, "SigmaModern", left, y + h * 0.685F, name, WHITE);
                LiteText.middle(g, LiteText.Face.LIGHT, VERSIONS, left, y + h * 0.858F, version, VERSION_INK);

                float tile = h * 0.226F;
                LiteIcons.centered(g, LiteIcons.Icon.SIGMA, x + w * 0.588F + tile / 2F, y + h * 0.577F + tile / 2F, tile * 0.66F, WHITE);
                float lx = x + w * 0.674F;
                LiteText.middle(g, LiteText.Face.TEXT, Client.NAME, lx, y + h * 0.685F, name, WHITE);
                float lite = lx + LiteText.width(LiteText.Face.TEXT, Client.NAME, name) + name * 0.26F;
                LiteText.middle(g, LiteText.Face.LIGHT, "Lite", lite, y + h * 0.685F, name, 0xFFE9E4F5);
                LiteText.middle(g, LiteText.Face.LIGHT, VERSIONS, lx, y + h * 0.858F, version, VERSION_INK);
            }
        }
    }

    private static void sideLabel(GuiGraphicsExtractor g, String name, float x, float y, float w, float h, float right) {
        float nameSize = size(h * 0.248F);
        float nameRight = x + w * right;
        LiteText.middleRight(g, LiteText.Face.TEXT, name, nameRight, y + h * 0.49F, nameSize, WHITE);
        float versionRight = nameRight - LiteText.width(LiteText.Face.TEXT, name, nameSize) - w * 0.06F;
        LiteText.middleRight(g, LiteText.Face.LIGHT, VERSIONS, versionRight, y + h * 0.49F, size(h * 0.165F), VERSION_INK);
    }

    /** Sigma 5's TabGUI, the way Classic draws it: the name and release over the category list, Combat chosen. */
    private static void classicPreview(GuiGraphicsExtractor g, float x, float y, float w, float h) {
        Panel p = classicPanel(w, h);
        try (LiteText.FamilyScope ignored = LiteText.family(LiteText.Family.CLASSIC)) {
            float headY = y + p.y + p.header / 2F;
            float tx = x + p.x + w * 0.012F;
            float head = size(h * 0.09F);
            LiteText.middle(g, LiteText.Face.TEXT, Client.NAME, tx, headY, head, WHITE);
            float vx = tx + LiteText.width(LiteText.Face.TEXT, Client.NAME, head) + head * 0.1F;
            LiteText.middle(g, LiteText.Face.TEXT, Client.RELEASE_TARGET, vx, headY - h * 0.012F, size(h * 0.07F), 0xFF5BD46A);
            String[] rows = {"Combat", "Player", "Movement", "Render", "World"};
            float row = (p.h - p.header) / rows.length;
            for (int i = 0; i < rows.length; i++) {
                LiteText.middle(g, LiteText.Face.TEXT, rows[i], tx, y + p.y + p.header + row * (i + 0.5F), size(h * 0.068F), WHITE);
            }
        }
    }

    /** Jello's look in miniature: the light wordmark over its pale category list. */
    private static void jelloPreview(GuiGraphicsExtractor g, float x, float y, float w, float h) {
        float tx = x + w * 0.067F;
        LiteText.draw(g, LiteText.Face.LIGHT, Client.NAME, tx, y + h * 0.10F, size(h * 0.16F), WHITE);
        LiteText.draw(g, LiteText.Face.LIGHT, "Jello", tx, y + h * 0.33F, size(h * 0.055F), 0xD9FFFFFF);
        Panel p = jelloPanel(w, h);
        String[] rows = {"Movement", "Player", "Combat"};
        float row = p.h / rows.length;
        for (int i = 0; i < rows.length; i++) {
            LiteText.middle(g, LiteText.Face.TEXT, rows[i], x + p.x + w * 0.02F, y + p.y + row * (i + 0.5F), size(h * 0.075F), WHITE);
        }
    }

    /** The font size whose capitals are {@code cap} tall. */
    private static float size(float cap) {
        return cap / 0.71F;
    }

    private record Panel(float x, float y, float w, float h, float header) {}

    private static Panel classicPanel(float w, float h) {
        float ph = h * 0.835F;
        return new Panel(w * 0.057F, h * 0.083F, w * 0.169F, ph, ph * 0.215F);
    }

    private static Panel jelloPanel(float w, float h) {
        return new Panel(w * 0.051F, h * 0.51F, w * 0.202F, h * 0.44F, 0F);
    }

    // --- painting ---------------------------------------------------------------------------------------

    private static void paint(Canvas c, Card card, float w, float h, float r, int density) {
        c.save();
        clipCard(c, w, h, r);
        switch (card) {
            case NO_ADDONS -> paintNoAddons(c, w, h);
            case CLASSIC -> paintClassic(c, w, h);
            case JELLO -> paintJello(c, w, h);
            case SPLIT -> paintSplit(c, w, h);
        }
        c.restore();
        float hair = 1F / density;
        if (card == Card.SPLIT) {
            rim(c, w, h, r, hair * 1.6F, 0xE6DCD0FF, 0xA6B79EFF);
        } else {
            rim(c, w, h, r, hair * 1.2F, 0x70FFFFFF, 0x24FFFFFF);
        }
    }

    private static void glass(Canvas c, float w, float h) {
        verticalGradient(c, 0, 0, w, h, 0xE8181B2C, 0xE80E101D);
    }

    private static void paintNoAddons(Canvas c, float w, float h) {
        glass(c, w, h);
        // The picture's own left part, before the words the old bitmap carries; it fades out by itself.
        float iw = h * 250F / 93F;
        image(c, NO_ADDONS_IMAGE, Rect.makeLTRB(0, 0, 250, 93), Rect.makeWH(iw, h));
        try (Shader shader = Shader.makeLinearGradient(iw * 0.5F, 0, iw, 0, new int[]{0x00131626, 0xF2131626});
             Paint paint = new Paint().setShader(shader)) {
            c.drawRect(Rect.makeLTRB(iw * 0.5F, 0, w, h), paint);
        }
    }

    private static void paintClassic(Canvas c, float w, float h) {
        glass(c, w, h);
        try (Shader shader = Shader.makeLinearGradient(0, 0, w, 0,
                new int[]{0xE08E2BC4, 0x9E7A2BB8, 0x334A2A90, 0x004A2A90});
             Paint paint = new Paint().setShader(shader)) {
            c.drawRect(Rect.makeWH(w, h), paint);
        }
        Panel p = classicPanel(w, h);
        fill(c, p.x, p.y, p.w, p.h, 0xEB1C1230);
        fill(c, p.x, p.y, p.w, p.header, 0xF5120C20);
        float row = (p.h - p.header) / 5F;
        fill(c, p.x, p.y + p.header, p.w, row, 0xFF2E50C8);
    }

    private static void paintJello(Canvas c, float w, float h) {
        glass(c, w, h);
        try (Shader shader = Shader.makeLinearGradient(0, 0, w * 0.6F, h, new int[]{0x1FFFFFFF, 0x00FFFFFF});
             Paint paint = new Paint().setShader(shader)) {
            c.drawRect(Rect.makeWH(w, h), paint);
        }
        Panel p = jelloPanel(w, h);
        float row = p.h / 3F;
        fill(c, p.x, p.y, p.w, row, 0xE65B5E6A);
        fill(c, p.x, p.y + row, p.w, row * 2F, 0xD93A3D48);
        fill(c, p.x, p.y + row - h * 0.004F, p.w, h * 0.008F, 0x33FFFFFF);
    }

    private static void paintSplit(Canvas c, float w, float h) {
        try (Paint base = new Paint().setColor(0xFF0B0D1A)) {
            c.drawRect(Rect.makeWH(w, h), base);
        }
        // SigmaModern: its own ice-Σ picture, centred in the part left of the diagonal.
        c.save();
        clipHalf(c, w, h, true);
        cover(c, MODERN_IMAGE, 0, 0, w * 0.72F, h, 0.5F);
        verticalGradient(c, 0, h * 0.42F, w, h, 0x00060812, 0xC0060812);
        c.restore();
        // Lite: the cherry-blossom lake, the tree and the cottage kept on the right.
        c.save();
        clipHalf(c, w, h, false);
        cover(c, LITE_IMAGE, w * 0.40F, 0, w, h, 0.62F);
        verticalGradient(c, 0, h * 0.42F, w, h, 0x0026143F, 0xA626143F);
        c.restore();

        // The diagonal: a soft violet glow with a bright hairline in it, brightest at the bottom.
        float x0 = w * SPLIT_TOP, x1 = w * SPLIT_BOTTOM;
        try (Paint glow = new Paint().setAntiAlias(true).setColor(0xB39A7CFF).setMode(PaintMode.STROKE)
                .setStrokeWidth(h * 0.035F).setStrokeCap(PaintStrokeCap.BUTT);
             MaskFilter blur = MaskFilter.makeBlur(FilterBlurMode.NORMAL, h * 0.02F)) {
            glow.setMaskFilter(blur);
            c.drawLine(x0, -h * 0.05F, x1, h * 1.05F, glow);
        }
        try (Shader shader = Shader.makeLinearGradient(x0, 0, x1, h, new int[]{0x99FFFFFF, 0xFFF4EEFF});
             Paint line = new Paint().setAntiAlias(true).setShader(shader).setMode(PaintMode.STROKE)
                 .setStrokeWidth(Math.max(0.5F, h * 0.006F))) {
            c.drawLine(x0, -h * 0.05F, x1, h * 1.05F, line);
        }

        // Lite's Σ tile; the mark itself is drawn live over it.
        float tile = h * 0.226F, tx = w * 0.588F, ty = h * 0.577F;
        RRect rr = RRect.makeXYWH(tx, ty, tile, tile, tile * 0.22F);
        try (Paint fill = new Paint().setAntiAlias(true).setColor(0xB3121220);
             Paint ring = new Paint().setAntiAlias(true).setColor(0xF2FFFFFF).setMode(PaintMode.STROKE).setStrokeWidth(tile * 0.045F)) {
            c.drawRRect(rr, fill);
            c.drawRRect(rr, ring);
        }
    }

    // --- Skia helpers -----------------------------------------------------------------------------------

    private static void clipCard(Canvas c, float w, float h, float r) {
        try (Path clip = Path.makeRRect(RRect.makeXYWH(0, 0, w, h, r))) {
            c.clipPath(clip, true);
        }
    }

    private static void clipHalf(Canvas c, float w, float h, boolean left) {
        float x0 = w * SPLIT_TOP, x1 = w * SPLIT_BOTTOM;
        try (PathBuilder builder = new PathBuilder()) {
            if (left) {
                builder.moveTo(0, 0).lineTo(x0, 0).lineTo(x1, h).lineTo(0, h).closePath();
            } else {
                builder.moveTo(x0, 0).lineTo(w, 0).lineTo(w, h).lineTo(x1, h).closePath();
            }
            try (Path clip = builder.detach()) {
                c.clipPath(clip, true);
            }
        }
    }

    private static void rim(Canvas c, float w, float h, float r, float width, int top, int bottom) {
        float inset = width / 2F;
        try (Shader shader = Shader.makeLinearGradient(0, 0, 0, h, new int[]{top, bottom});
             Paint paint = new Paint().setAntiAlias(true).setShader(shader).setMode(PaintMode.STROKE).setStrokeWidth(width)) {
            c.drawRRect(RRect.makeXYWH(inset, inset, w - width, h - width, Math.max(0F, r - inset)), paint);
        }
    }

    private static void fill(Canvas c, float x, float y, float w, float h, int color) {
        try (Paint paint = new Paint().setAntiAlias(true).setColor(color)) {
            c.drawRect(Rect.makeXYWH(x, y, w, h), paint);
        }
    }

    private static void verticalGradient(Canvas c, float x0, float y0, float x1, float y1, int top, int bottom) {
        try (Shader shader = Shader.makeLinearGradient(0, y0, 0, y1, new int[]{top, bottom});
             Paint paint = new Paint().setShader(shader)) {
            c.drawRect(Rect.makeLTRB(x0, y0, x1, y1), paint);
        }
    }

    /**
     * Draws the picture to fill the box from ({@code left}, {@code top}) to ({@code right}, {@code bottom}), cropped to
     * its aspect; {@code focusX} picks which part of a wide picture stays.
     */
    private static void cover(Canvas c, Identifier texture, float left, float top, float right, float bottom, float focusX) {
        try (Image image = load(texture)) {
            if (image == null) return;
            float iw = image.getWidth(), ih = image.getHeight();
            float dw = right - left, dh = bottom - top;
            float scale = Math.max(dw / iw, dh / ih);
            float sw = dw / scale, sh = dh / scale;
            float sx = (iw - sw) * focusX, sy = (ih - sh) / 2F;
            draw(c, image, Rect.makeXYWH(sx, sy, sw, sh), Rect.makeLTRB(left, top, right, bottom));
        }
    }

    private static void image(Canvas c, Identifier texture, Rect src, Rect dst) {
        try (Image image = load(texture)) {
            if (image != null) draw(c, image, src, dst);
        }
    }

    private static void draw(Canvas c, Image image, Rect src, Rect dst) {
        SamplingMode sampling = new FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR);
        try (Paint paint = new Paint().setAntiAlias(true)) {
            c.drawImageRect(image, src, dst, sampling, paint, true);
        }
    }

    private static @Nullable Image load(Identifier texture) {
        Optional<Resource> resource = Minecraft.getInstance().getResourceManager().getResource(texture);
        if (resource.isEmpty()) return null;
        try (InputStream in = resource.get().open()) {
            return Image.makeFromEncoded(in.readAllBytes());
        } catch (Exception e) {
            return null;
        }
    }

    /** One raster pixel per device pixel: the cards are pictures, and a pixel-exact blit keeps them sharp. */
    private static int density() {
        return Math.clamp(Minecraft.getInstance().getWindow().getGuiScale(), 1, 6);
    }
}
