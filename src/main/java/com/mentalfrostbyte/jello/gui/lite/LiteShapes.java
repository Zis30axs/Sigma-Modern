package com.mentalfrostbyte.jello.gui.lite;

import io.github.humbleui.skija.FilterBlurMode;
import io.github.humbleui.skija.MaskFilter;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PaintMode;
import io.github.humbleui.skija.Path;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.types.RRect;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/**
 * Lite's shape primitives: continuous-corner ("squircle") fills, hairline rims, soft Gaussian shadows and the round
 * glow blobs of the wallpaper.
 *
 * <p>Each shape is a small Skia-painted coverage mask, cached per corner size and device density and drawn as a
 * nine-slice, so a card of any size costs nine textured quads and no per-size texture. A corner whose radius reaches
 * half the shape's height becomes a true capsule end (a semicircle), as iOS draws its capsules; anything smaller uses
 * a superellipse corner whose curvature eases into the straight edge instead of meeting it with a kink.</p>
 */
public final class LiteShapes {
    /** How far a squircle corner reaches along each edge, relative to the radius it should read as. */
    private static final float SQUIRCLE_REACH = 1.28F;
    private static final float SQUIRCLE_EXPONENT = 4.6F;
    private static final int MAX_EXTENT = 40;

    private enum Kind { FILL, RING, SHADOW }

    private record Key(Kind kind, boolean capsule, int extent, int density, int param) {}

    private record Mask(Identifier id, int corner, int size) {}

    private static final Map<Key, Mask> MASKS = new HashMap<>();
    private static Identifier blob;
    private static int blobDensity;

    private LiteShapes() {}

    // --- public drawing --------------------------------------------------------------------------------

    /** A filled rounded shape. {@code radius} ≥ half the short side draws a capsule. */
    public static void fill(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius, int color) {
        color = Lite.a(color);
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        Geometry geo = geometry(w, h, radius);
        if (geo.extent == 0) {
            g.fill(x, y, x + w, y + h, color);
            return;
        }
        Mask mask = mask(new Key(Kind.FILL, geo.capsule, geo.extent, LiteRaster.density(), 0));
        nine(g, mask, x - 1, y - 1, w + 2, h + 2, color);
    }

    /** A circle of diameter {@code size} with its top-left at {@code (x, y)}. */
    public static void circle(GuiGraphicsExtractor g, int x, int y, int size, int color) {
        fill(g, x, y, size, size, size, color);
    }

    /**
     * The shape's outline, {@code devicePixels} wide on screen whatever the GUI scale: one device pixel is the
     * retina hairline iOS draws its separators and glass rims with.
     */
    public static void ring(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius, int devicePixels, int color) {
        color = Lite.a(color);
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        Geometry geo = geometry(w, h, radius);
        if (geo.extent == 0) {
            g.fill(x, y, x + w, y + 1, color);
            g.fill(x, y + h - 1, x + w, y + h, color);
            g.fill(x, y + 1, x + 1, y + h - 1, color);
            g.fill(x + w - 1, y + 1, x + w, y + h - 1, color);
            return;
        }
        Mask mask = mask(new Key(Kind.RING, geo.capsule, geo.extent, LiteRaster.density(), Math.max(1, devicePixels)));
        nine(g, mask, x - 1, y - 1, w + 2, h + 2, color);
    }

    /**
     * A rim lit from above, the way light catches the top edge of a piece of glass: bright along the top, faint down
     * the sides, a little brighter again at the bottom. Drawn as the hairline ring in horizontal bands.
     */
    public static void rim(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius, int top, int side, int bottom) {
        int[] stops = {0, Math.max(1, h / 3), Math.max(2, h * 2 / 3), h};
        int[] colors = {top, side, side, bottom};
        int bands = Math.min(8, Math.max(3, h / 4));
        for (int i = 0; i < bands; i++) {
            int y0 = y + h * i / bands, y1 = y + h * (i + 1) / bands;
            if (y1 <= y0) continue;
            float mid = ((y0 + y1) / 2F - y) / h;
            int color = sample(stops, colors, mid * h);
            g.enableScissor(x - 1, y0, x + w + 1, y1);
            try {
                ring(g, x, y, w, h, radius, 1, color);
            } finally {
                g.disableScissor();
            }
        }
    }

    /**
     * A vertical gradient filling the rounded shape, corners included. The straight middle takes a real gradient;
     * the corner rows are drawn in bands clipped from the shape.
     */
    public static void gradient(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius, int topColor, int bottomColor) {
        if (w <= 0 || h <= 0) return;
        Geometry geo = geometry(w, h, radius);
        int r = geo.extent;
        if (r == 0 || h <= 2 * r) {
            int bands = Math.max(2, Math.min(12, h / 3));
            for (int i = 0; i < bands; i++) {
                int y0 = y + h * i / bands, y1 = y + h * (i + 1) / bands;
                if (y1 <= y0) continue;
                g.enableScissor(x - 1, y0, x + w + 1, y1);
                try {
                    fill(g, x, y, w, h, radius, Lite.mix(topColor, bottomColor, ((y0 + y1) / 2F - y) / h));
                } finally {
                    g.disableScissor();
                }
            }
            return;
        }
        int bodyTop = y + r, bodyBottom = y + h - r;
        g.fillGradient(x, bodyTop, x + w, bodyBottom,
            Lite.a(Lite.mix(topColor, bottomColor, r / (float) h)), Lite.a(Lite.mix(topColor, bottomColor, (h - r) / (float) h)));
        int bands = Math.max(1, Math.min(4, r / 2));
        for (int i = 0; i < bands; i++) {
            int a0 = y + r * i / bands, a1 = y + r * (i + 1) / bands;
            int b0 = bodyBottom + r * i / bands, b1 = bodyBottom + r * (i + 1) / bands;
            band(g, x, y, w, h, radius, a0, a1, Lite.mix(topColor, bottomColor, ((a0 + a1) / 2F - y) / h));
            band(g, x, y, w, h, radius, b0, b1, Lite.mix(topColor, bottomColor, ((b0 + b1) / 2F - y) / h));
        }
    }

    private static void band(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius, int y0, int y1, int color) {
        if (y1 <= y0) return;
        g.enableScissor(x - 1, y0, x + w + 1, y1);
        try {
            fill(g, x, y, w, h, radius, color);
        } finally {
            g.disableScissor();
        }
    }

    /**
     * A soft, Gaussian drop shadow under a rounded shape: {@code blur} is the standard deviation in GUI units, and the
     * shadow is moved down by {@code offsetY}. Big and faint is the Lite look - light from above, nothing heavy.
     */
    public static void shadow(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius, float blur, int offsetY, int color) {
        color = Lite.a(color);
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        Geometry geo = geometry(w, h, radius);
        int sigma = Math.max(1, Math.round(blur));
        int pad = shadowPad(sigma);
        Key key = new Key(Kind.SHADOW, geo.capsule, Math.max(1, geo.extent), LiteRaster.density(), sigma);
        int corner = pad + key.extent + (middle(key) - 2) / 2;
        if (w + pad * 2 < corner * 2 || h + pad * 2 < corner * 2) {
            // Too small for the blur's nine-slice: paint this exact size instead (a pill, a chip, an icon).
            exactShadow(g, x - pad, y - pad + offsetY, w, h, key, pad, color);
            return;
        }
        nine(g, mask(key), x - pad, y - pad + offsetY, w + pad * 2, h + pad * 2, color);
    }

    private record ExactKey(int w, int h, boolean capsule, int extent, int density, int sigma) {}

    private static final int EXACT_LIMIT = 64;
    private static final Map<ExactKey, Identifier> EXACT = new java.util.LinkedHashMap<>(32, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<ExactKey, Identifier> eldest) {
            if (size() <= EXACT_LIMIT) return false;
            LiteRaster.release(eldest.getValue());
            return true;
        }
    };
    private static int exactSerial;

    private static void exactShadow(GuiGraphicsExtractor g, int x, int y, int w, int h, Key key, int pad, int color) {
        ExactKey exact = new ExactKey(w, h, key.capsule, key.extent, key.density, key.param);
        int density = key.density;
        int tw = (w + pad * 2) * density, th = (h + pad * 2) * density;
        Identifier id = EXACT.get(exact);
        if (id == null) {
            id = Identifier.withDefaultNamespace("sigma/lite/shadow/" + (exactSerial++));
            byte[] pixels = LiteRaster.paint(tw, th, canvas -> {
                canvas.scale(density, density);
                try (Paint paint = new Paint().setColor(0xFFFFFFFF).setAntiAlias(true);
                     MaskFilter blur = MaskFilter.makeBlur(FilterBlurMode.NORMAL, key.param);
                     Path path = key.capsule
                         ? Path.makeRRect(RRect.makeXYWH(pad, pad, w, h, Math.min(w, h) / 2F))
                         : Path.makeRRect(RRect.makeXYWH(pad, pad, w, h, key.extent / SQUIRCLE_REACH))) {
                    paint.setMaskFilter(blur);
                    canvas.drawPath(path, paint);
                }
            });
            LiteRaster.uploadMask(id, tw, th, pixels);
            EXACT.put(exact, id);
        }
        g.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0F, 0F, w + pad * 2, h + pad * 2, tw, th, tw, th, color);
    }

    /**
     * A round glow: full {@code color} at the centre fading smoothly to nothing at the edge of a {@code w}×{@code h}
     * ellipse. The wallpaper is made of these.
     */
    public static void blob(GuiGraphicsExtractor g, float cx, float cy, float w, float h, int color) {
        color = Lite.a(color);
        if ((color >>> 24) == 0 || w <= 0 || h <= 0) return;
        int density = LiteRaster.density();
        if (blob == null || blobDensity != density) {
            int size = 256;
            Identifier id = Identifier.withDefaultNamespace("sigma/lite/blob");
            byte[] px = LiteRaster.paint(size, size, canvas -> {
                int[] colors = new int[9];
                float[] stops = new float[9];
                for (int i = 0; i < colors.length; i++) {
                    float t = i / (float) (colors.length - 1);
                    // A smoothstep falloff: no visible rim where the blob ends.
                    float falloff = 1F - t * t * (3F - 2F * t);
                    colors[i] = Math.round(255 * falloff) << 24 | 0xFFFFFF;
                    stops[i] = t;
                }
                try (Shader shader = Shader.makeRadialGradient(new io.github.humbleui.types.Point(size / 2F, size / 2F), size / 2F, colors, stops);
                     Paint paint = new Paint().setShader(shader).setAntiAlias(true)) {
                    canvas.drawRect(io.github.humbleui.types.Rect.makeWH(size, size), paint);
                }
            });
            LiteRaster.uploadMask(id, size, size, px);
            blob = id;
            blobDensity = density;
        }
        g.pose().pushMatrix();
        try {
            g.pose().translate(cx - w / 2F, cy - h / 2F);
            g.pose().scale(w / 256F, h / 256F);
            g.blit(RenderPipelines.GUI_TEXTURED, blob, 0, 0, 0F, 0F, 256, 256, 256, 256, 256, 256, color);
        } finally {
            g.pose().popMatrix();
        }
    }

    // --- geometry & masks ------------------------------------------------------------------------------

    private record Geometry(boolean capsule, int extent) {}

    private static Geometry geometry(int w, int h, float radius) {
        int half = Math.min(w, h) / 2;
        if (radius <= 0.5F || half <= 0) return new Geometry(false, 0);
        if (radius >= half || radius * SQUIRCLE_REACH >= half) {
            return new Geometry(true, Math.min(MAX_EXTENT, half));
        }
        return new Geometry(false, Math.min(MAX_EXTENT, Math.max(1, Math.round(radius * SQUIRCLE_REACH))));
    }

    private static int shadowPad(int sigma) {
        return sigma * 3 + 1;
    }

    /** Straight edge between the two corners in a mask: 2 units, or wide enough that a blur's corners don't reach it. */
    private static int middle(Key key) {
        return key.kind == Kind.SHADOW ? 2 + key.param * 6 : 2;
    }

    private static int pad(Key key) {
        return key.kind == Kind.SHADOW ? shadowPad(key.param) : 1;
    }

    private static Mask mask(Key key) {
        Mask cached = MASKS.get(key);
        if (cached != null) return cached;
        int pad = pad(key), mid = middle(key), e = key.extent;
        int size = 2 * (pad + e) + mid;
        int density = key.density;
        int px = size * density;
        Identifier id = Identifier.withDefaultNamespace("sigma/lite/shape/" + key.kind.name().toLowerCase(java.util.Locale.ROOT)
            + "_" + (key.capsule ? "c" : "s") + e + "_" + density + "_" + key.param);
        byte[] pixels = LiteRaster.paint(px, px, canvas -> {
            canvas.scale(density, density);
            float inner = size - 2F * pad;
            try (Paint paint = new Paint().setColor(0xFFFFFFFF).setAntiAlias(true)) {
                if (key.kind == Kind.RING) {
                    float stroke = key.param / (float) density;
                    paint.setMode(PaintMode.STROKE).setStrokeWidth(stroke);
                    try (Path path = shape(pad + stroke / 2F, inner - stroke, e - stroke / 2F, key.capsule)) {
                        canvas.drawPath(path, paint);
                    }
                } else {
                    try (MaskFilter blur = key.kind == Kind.SHADOW ? MaskFilter.makeBlur(FilterBlurMode.NORMAL, key.param) : null;
                         Path path = shape(pad, inner, e, key.capsule)) {
                        if (blur != null) paint.setMaskFilter(blur);
                        canvas.drawPath(path, paint);
                    }
                }
            }
        });
        LiteRaster.uploadMask(id, px, px, pixels);
        Mask mask = new Mask(id, pad + e + (mid - 2) / 2, size);
        MASKS.put(key, mask);
        return mask;
    }

    /** A square of side {@code size} at ({@code o}, {@code o}) with corners of extent {@code e}. */
    private static Path shape(float o, float size, float e, boolean capsule) {
        if (capsule) {
            return Path.makeRRect(RRect.makeXYWH(o, o, size, size, e));
        }
        try (PathBuilder b = new PathBuilder()) {
            float x0 = o, y0 = o, x1 = o + size, y1 = o + size;
            int steps = 24;
            // Top-left corner, then clockwise.
            corner(b, x0 + e, y0 + e, e, Math.PI, steps, true);
            corner(b, x1 - e, y0 + e, e, Math.PI * 1.5, steps, false);
            corner(b, x1 - e, y1 - e, e, 0, steps, false);
            corner(b, x0 + e, y1 - e, e, Math.PI * 0.5, steps, false);
            b.closePath();
            return b.detach();
        }
    }

    /** A superellipse quadrant around {@code (cx, cy)} starting at angle {@code from}, a quarter turn clockwise. */
    private static void corner(PathBuilder b, float cx, float cy, float e, double from, int steps, boolean first) {
        double p = 2.0 / SQUIRCLE_EXPONENT;
        for (int i = 0; i <= steps; i++) {
            double t = from + Math.PI / 2 * i / steps;
            double c = Math.cos(t), s = Math.sin(t);
            float px = cx + (float) (e * Math.signum(c) * Math.pow(Math.abs(c), p));
            float py = cy + (float) (e * Math.signum(s) * Math.pow(Math.abs(s), p));
            if (first && i == 0) b.moveTo(px, py);
            else b.lineTo(px, py);
        }
    }

    /** Draws {@code mask} stretched over {@code (x, y, w, h)}, corners kept at their natural size. */
    private static void nine(GuiGraphicsExtractor g, Mask mask, int x, int y, int w, int h, int color) {
        int density = LiteRaster.density();
        int c = mask.corner, size = mask.size;
        if (w < 2 * c || h < 2 * c) {
            // Too small for its corners (a heavy blur under a tiny chip): squeeze the whole mask.
            int tex = size * density;
            g.blit(RenderPipelines.GUI_TEXTURED, mask.id, x, y, 0F, 0F, w, h, tex, tex, tex, tex, color);
            return;
        }
        int[] source = {0, c, size - c, size};
        int[] xs = {x, x + c, x + w - c, x + w};
        int[] ys = {y, y + c, y + h - c, y + h};
        int tex = size * density;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                int dw = xs[col + 1] - xs[col], dh = ys[row + 1] - ys[row];
                if (dw <= 0 || dh <= 0) continue;
                g.blit(RenderPipelines.GUI_TEXTURED, mask.id, xs[col], ys[row], source[col] * density, source[row] * density,
                    dw, dh, (source[col + 1] - source[col]) * density, (source[row + 1] - source[row]) * density, tex, tex, color);
            }
        }
    }

    private static int sample(int[] stops, int[] colors, float at) {
        for (int i = 1; i < stops.length; i++) {
            if (at <= stops[i]) {
                float span = Math.max(1, stops[i] - stops[i - 1]);
                return Lite.mix(colors[i - 1], colors[i], (at - stops[i - 1]) / span);
            }
        }
        return colors[colors.length - 1];
    }

    /** Forgets every cached mask, e.g. after a resource reload dropped the textures. */
    static void clear() {
        for (Mask mask : MASKS.values()) LiteRaster.release(mask.id);
        MASKS.clear();
        if (blob != null) LiteRaster.release(blob);
        blob = null;
    }
}
