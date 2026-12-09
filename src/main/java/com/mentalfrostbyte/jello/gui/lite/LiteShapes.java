package com.mentalfrostbyte.jello.gui.lite;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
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
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2fc;
import org.jspecify.annotations.Nullable;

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

    private record Mask(Identifier id, int corner, int size, boolean clearCenter) {}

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

    /** Centre-crops the picture to cover the same rounded silhouette as a Lite fill. */
    static void picture(GuiGraphicsExtractor g, Identifier image, int x, int y, int w, int h, float radius,
                        int textureWidth, int textureHeight, int tint) {
        int color = Lite.a(tint);
        if (w <= 0 || h <= 0 || textureWidth <= 0 || textureHeight <= 0 || (color >>> 24) == 0) return;
        float scale = Math.max(w / (float) textureWidth, h / (float) textureHeight);
        float du = 1F / (textureWidth * scale), dv = 1F / (textureHeight * scale);
        float u = (1F - w * du) * 0.5F, v = (1F - h * dv) * 0.5F;
        Geometry geo = geometry(w, h, radius);
        TextureSetup setup = textureSetup(image);
        g.sigma$submitElement((pose, clip) -> {
            ScreenRectangle bounds = clippedBounds(x, y, w, h, pose, clip);
            return bounds == null ? null : new Picture(pose, clip, bounds, setup, x, y, w, h, geo, u, v, du, dv, color);
        });
    }

    private static final int CORNER_STEPS = 24;
    private static final float[] ROUND_CURVE = quarterCurve(1.0);
    private static final float[] SQUIRCLE_CURVE = quarterCurve(2.0 / SQUIRCLE_EXPONENT);

    private static float[] quarterCurve(double power) {
        float[] curve = new float[CORNER_STEPS + 1];
        for (int i = 0; i <= CORNER_STEPS; i++) {
            curve[i] = (float) Math.pow(Math.sin(i * Math.PI / (2 * CORNER_STEPS)), power);
        }
        return curve;
    }

    private record Picture(Matrix3x2fc pose, @Nullable ScreenRectangle scissorArea, ScreenRectangle bounds,
                           TextureSetup textureSetup, int x, int y, int w, int h, Geometry geometry,
                           float u, float v, float du, float dv, int color) implements GuiElementRenderState {
        @Override
        public RenderPipeline pipeline() {
            return RenderPipelines.GUI_TEXTURED;
        }

        @Override
        public void buildVertices(VertexConsumer buffer) {
            int extent = geometry.extent;
            if (extent > 0) {
                float[] curve = geometry.capsule ? ROUND_CURVE : SQUIRCLE_CURVE;
                float inset = extent, depth = 0F;
                for (int i = 1; i <= CORNER_STEPS; i++) {
                    float nextInset = extent * (1F - curve[i]);
                    float nextDepth = extent * (1F - curve[CORNER_STEPS - i]);
                    strip(buffer, inset, depth, nextInset, nextDepth);
                    strip(buffer, nextInset, h - nextDepth, inset, h - depth);
                    inset = nextInset;
                    depth = nextDepth;
                }
            }
            if (h > 2 * extent) strip(buffer, 0, extent, 0, h - extent);
        }

        private void strip(VertexConsumer buffer, float topInset, float top, float bottomInset, float bottom) {
            vertex(buffer, topInset, top);
            vertex(buffer, bottomInset, bottom);
            vertex(buffer, w - bottomInset, bottom);
            vertex(buffer, w - topInset, top);
        }

        private void vertex(VertexConsumer buffer, float dx, float dy) {
            buffer.addVertexWith2DPose(pose, x + dx, y + dy).setUv(u + dx * du, v + dy * dv).setColor(color);
        }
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

    /** A specular outline with the brightest tint at the top and a fainter tint down the sides. */
    public static void rim(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius, int top, int side, int bottom) {
        top = Lite.a(top);
        side = Lite.a(side);
        bottom = Lite.a(bottom);
        if (w <= 0 || h <= 0 || ((top | side | bottom) >>> 24) == 0) return;
        Geometry geo = geometry(w, h, radius);
        if (geo.extent == 0) {
            g.fill(x, y, x + w, y + 1, top);
            if (h > 1) g.fill(x, y + h - 1, x + w, y + h, bottom);
            if (h > 2) {
                g.fill(x, y + 1, x + 1, y + h - 1, side);
                if (w > 1) g.fill(x + w - 1, y + 1, x + w, y + h - 1, side);
            }
            return;
        }
        Mask mask = mask(new Key(Kind.RING, geo.capsule, geo.extent, LiteRaster.density(), 1));
        tintedNine(g, mask, x - 1, y - 1, w + 2, h + 2, top, side, side, bottom);
    }

    /** The tint interpolates on the mask geometry, including its antialiased corners. */
    public static void gradient(GuiGraphicsExtractor g, int x, int y, int w, int h, float radius, int topColor, int bottomColor) {
        int top = Lite.a(topColor), bottom = Lite.a(bottomColor);
        if (w <= 0 || h <= 0 || ((top | bottom) >>> 24) == 0) return;
        Geometry geo = geometry(w, h, radius);
        if (geo.extent == 0) {
            g.fillGradient(x, y, x + w, y + h, top, bottom);
            return;
        }
        Mask mask = mask(new Key(Kind.FILL, geo.capsule, geo.extent, LiteRaster.density(), 0));
        float fraction = mask.corner / (float) (h + 2);
        tintedNine(g, mask, x - 1, y - 1, w + 2, h + 2, top, Lite.mix(top, bottom, fraction),
            Lite.mix(top, bottom, 1F - fraction), bottom);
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
            // A short axis needs the actual silhouette so its two blurred edges can overlap.
            exactShadow(g, x - pad, y - pad + offsetY, w, h, key, pad, corner, color);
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

    private static void exactShadow(GuiGraphicsExtractor g, int x, int y, int w, int h, Key key, int pad, int corner, int color) {
        // Keep the short axis exact. On a long axis only the caps and a flat centre sample are needed.
        int naturalSize = 2 * (corner - pad) + 2;
        int sourceW = Math.min(w, naturalSize), sourceH = Math.min(h, naturalSize);
        ExactKey exact = new ExactKey(sourceW, sourceH, key.capsule, key.extent, key.density, key.param);
        int density = key.density;
        int tw = (sourceW + pad * 2) * density, th = (sourceH + pad * 2) * density;
        Identifier id = EXACT.get(exact);
        if (id == null) {
            id = Identifier.withDefaultNamespace("sigma/lite/shadow/" + (exactSerial++));
            byte[] pixels = LiteRaster.paint(tw, th, canvas -> {
                canvas.scale(density, density);
                try (Paint paint = new Paint().setColor(0xFFFFFFFF).setAntiAlias(true);
                     MaskFilter blur = MaskFilter.makeBlur(FilterBlurMode.NORMAL, key.param);
                     Path path = key.capsule
                         ? Path.makeRRect(RRect.makeXYWH(pad, pad, sourceW, sourceH, Math.min(sourceW, sourceH) / 2F))
                         : Path.makeRRect(RRect.makeXYWH(pad, pad, sourceW, sourceH, key.extent / SQUIRCLE_REACH))) {
                    paint.setMaskFilter(blur);
                    canvas.drawPath(path, paint);
                }
            });
            LiteRaster.uploadMask(id, tw, th, pixels);
            EXACT.put(exact, id);
        }
        if (sourceW == w && sourceH == h) {
            g.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0F, 0F, w + pad * 2, h + pad * 2, tw, th, tw, th, color);
        } else {
            SliceAxis horizontal = new SliceAxis(x, w + pad * 2, sourceW + pad * 2, sourceW == w ? 0 : corner);
            SliceAxis vertical = new SliceAxis(y, h + pad * 2, sourceH + pad * 2, sourceH == h ? 0 : corner);
            submitMask(g, id, horizontal, vertical, false, color, color, color, color);
        }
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
        int corner = pad + e + (mid - 2) / 2;
        boolean clearCenter = key.kind == Kind.RING && transparentCenter(pixels, px, corner * density);
        Mask mask = new Mask(id, corner, size, clearCenter);
        MASKS.put(key, mask);
        return mask;
    }

    /** The center slice and the one-texel border reachable by its bilinear sampler, in source pixels. */
    static boolean transparentCenter(byte[] pixels, int size, int corner) {
        for (int y = corner - 1; y <= size - corner; y++) {
            for (int x = corner - 1; x <= size - corner; x++) {
                if (pixels[(y * size + x) * 4 + 3] != 0) return false;
            }
        }
        return true;
    }

    /** A square of side {@code size} at ({@code o}, {@code o}) with corners of extent {@code e}. */
    private static Path shape(float o, float size, float e, boolean capsule) {
        if (capsule) {
            return Path.makeRRect(RRect.makeXYWH(o, o, size, size, e));
        }
        try (PathBuilder b = new PathBuilder()) {
            float x0 = o, y0 = o, x1 = o + size, y1 = o + size;
            int steps = CORNER_STEPS;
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
        tintedNine(g, mask, x, y, w, h, color, color, color, color);
    }

    private static void tintedNine(GuiGraphicsExtractor g, Mask mask, int x, int y, int w, int h,
                                   int top, int upper, int lower, int bottom) {
        int corner = w < 2 * mask.corner || h < 2 * mask.corner ? 0 : mask.corner;
        submitMask(g, mask.id, new SliceAxis(x, w, mask.size, corner), new SliceAxis(y, h, mask.size, corner),
            corner > 0 && mask.clearCenter, top, upper, lower, bottom);
    }

    /** A zero cap stretches the entire source along this axis. UVs are independent of raster density. */
    private record SliceAxis(int start, int length, int sourceLength, int cap) {
        int position(int edge) {
            return start + switch (edge) {
                case 0 -> 0;
                case 1 -> cap;
                case 2 -> length - cap;
                default -> length;
            };
        }

        float uv(int edge) {
            return switch (edge) {
                case 0 -> 0F;
                case 1 -> cap / (float) sourceLength;
                case 2 -> (sourceLength - cap) / (float) sourceLength;
                default -> 1F;
            };
        }
    }

    private static void submitMask(GuiGraphicsExtractor g, Identifier id, SliceAxis x, SliceAxis y, boolean skipCenter,
                                   int top, int upper, int lower, int bottom) {
        TextureSetup setup = textureSetup(id);
        g.sigma$submitElement((pose, clip) -> {
            ScreenRectangle bounds = clippedBounds(x.start, y.start, x.length, y.length, pose, clip);
            return bounds == null ? null : new SlicedMask(pose, clip, bounds, setup, x, y, skipCenter, top, upper, lower, bottom);
        });
    }

    private static TextureSetup textureSetup(Identifier id) {
        var texture = Minecraft.getInstance().getTextureManager().getTexture(id);
        return TextureSetup.singleTexture(texture.getTextureView(), texture.getSampler());
    }

    private static @Nullable ScreenRectangle clippedBounds(int x, int y, int w, int h, Matrix3x2fc pose,
                                                         @Nullable ScreenRectangle clip) {
        ScreenRectangle bounds = new ScreenRectangle(x, y, w, h).transformMaxBounds(pose);
        return clip == null ? bounds : clip.intersection(bounds);
    }

    /** One GUI element with shared slice edges, so subpixel transforms can't open gaps between rows. */
    private record SlicedMask(Matrix3x2fc pose, @Nullable ScreenRectangle scissorArea, ScreenRectangle bounds,
                              TextureSetup textureSetup, SliceAxis x, SliceAxis y, boolean skipCenter,
                              int top, int upper, int lower, int bottom) implements GuiElementRenderState {
        @Override
        public RenderPipeline pipeline() {
            return RenderPipelines.GUI_TEXTURED;
        }

        private int edgeColor(int edge) {
            return switch (edge) {
                case 0 -> top;
                case 1 -> upper;
                case 2 -> lower;
                default -> bottom;
            };
        }

        @Override
        public void buildVertices(VertexConsumer buffer) {
            for (int row = 0; row < 3; row++) {
                int y0 = y.position(row), y1 = y.position(row + 1);
                if (y1 <= y0) continue;
                float v0 = y.uv(row), v1 = y.uv(row + 1);
                int first = y.cap == 0 ? top : edgeColor(row);
                int last = y.cap == 0 ? bottom : edgeColor(row + 1);
                for (int col = 0; col < 3; col++) {
                    if (skipCenter && row == 1 && col == 1) continue;
                    int x0 = x.position(col), x1 = x.position(col + 1);
                    if (x1 <= x0) continue;
                    float u0 = x.uv(col), u1 = x.uv(col + 1);
                    buffer.addVertexWith2DPose(pose, x0, y0).setUv(u0, v0).setColor(first);
                    buffer.addVertexWith2DPose(pose, x0, y1).setUv(u0, v1).setColor(last);
                    buffer.addVertexWith2DPose(pose, x1, y1).setUv(u1, v1).setColor(last);
                    buffer.addVertexWith2DPose(pose, x1, y0).setUv(u1, v0).setColor(first);
                }
            }
        }
    }

    /** Forgets every cached mask, e.g. after a resource reload dropped the textures. */
    static void clear() {
        for (Mask mask : MASKS.values()) LiteRaster.release(mask.id);
        MASKS.clear();
        for (Identifier id : EXACT.values()) LiteRaster.release(id);
        EXACT.clear();
        if (blob != null) LiteRaster.release(blob);
        blob = null;
    }
}
