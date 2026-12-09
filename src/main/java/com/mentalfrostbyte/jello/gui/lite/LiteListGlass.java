package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.jello.gui.modern.ModernHudBlur;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import org.joml.Matrix3x2fc;
import org.jspecify.annotations.Nullable;

/** A frosted surface and a fine specular edge following the exposed perimeter of Lite's module list. */
final class LiteListGlass {
    private static @Nullable Perimeter lastPerimeter;

    private LiteListGlass() {}

    static void draw(GuiGraphicsExtractor g, LiteListContour contour, float frost, float blur) {
        if (contour.slices().isEmpty() || Lite.groupAlpha() <= 0F) return;
        if (lastPerimeter == null || lastPerimeter.contour != contour) lastPerimeter = new Perimeter(contour);

        float scale = (float)Math.hypot(g.pose().m00(), g.pose().m01()) * Minecraft.getInstance().getWindow().getGuiScale();
        float fringe = Math.min(1F, 0.75F / Math.max(0.001F, scale));
        var surface = new Surface(lastPerimeter, fringe);
        // A miter can extend up to twice the feather width beyond the contour.
        int pad = (int)Math.ceil(2F * fringe);
        var bounds = new ScreenRectangle(-pad, -pad, (int)Math.ceil(contour.width()) + 2 * pad,
                (int)Math.ceil(contour.height()) + 2 * pad);
        if (blur > 0F) g.sigma$blurMask(-pad, -pad, bounds.width(), bounds.height(), Lite.groupAlpha() * blur, surface);

        var palette = LiteTheme.p();
        float opacity = Lite.clamp01(frost);
        int top, bottom;
        if (palette.dark()) {
            top = Lite.withAlpha(0x262630, 0.30F + 0.60F * opacity);
            bottom = Lite.withAlpha(0x1C1C22, 0.30F + 0.60F * opacity);
        } else if (palette.liquid()) {
            top = Lite.withAlpha(0xFFFFFF, 0.78F * opacity);
            bottom = Lite.withAlpha(0xF6F8FF, 0.55F * opacity);
        } else {
            top = Lite.withAlpha(0xFFFFFF, opacity + 0.25F * opacity * (1F - opacity));
            bottom = Lite.withAlpha(0xFCFCFF, opacity);
        }
        int bodyTop = Lite.a(top), bodyBottom = Lite.a(bottom);
        int rimTop = Lite.a(palette.rimTop()), rimSide = Lite.a(palette.rimSide()), rimBottom = Lite.a(palette.rimBottom());
        g.sigma$submitElement((pose, clip) -> {
            var screen = bounds.transformMaxBounds(pose);
            if (clip != null) screen = screen.intersection(clip);
            return screen == null ? null : new Glass(pose, clip, screen, surface, bodyTop, bodyBottom, rimTop, rimSide, rimBottom);
        });
    }

    @FunctionalInterface
    private interface EdgeSink {
        void accept(float x, float y, float coverage, float normalY);
    }

    /** Clockwise outline in GUI coordinates, with outward miter vectors. Shared by the mask, body and rim. */
    private static final class Perimeter {
        final LiteListContour contour;
        final float[] x, y, nx, ny, normalY;
        int count;

        Perimeter(LiteListContour contour) {
            this.contour = contour;
            var slices = contour.slices();
            int capacity = slices.size() * 2;
            x = new float[capacity];
            y = new float[capacity];
            nx = new float[capacity];
            ny = new float[capacity];
            normalY = new float[capacity];
            for (var slice : slices) append(slice.right(), slice.y());
            for (int i = slices.size() - 1; i >= 0; i--) {
                var slice = slices.get(i);
                append(slice.left(), slice.y());
            }
            if (count > 1 && x[count - 1] == x[0] && y[count - 1] == y[0]) count--;
            for (int i = 0; i < count; i++) {
                int prev = i == 0 ? count - 1 : i - 1, next = i + 1 == count ? 0 : i + 1;
                float ax = x[i] - x[prev], ay = y[i] - y[prev];
                float bx = x[next] - x[i], by = y[next] - y[i];
                float a = (float)Math.hypot(ax, ay), b = (float)Math.hypot(bx, by);
                if (a == 0F || b == 0F) continue;
                ax /= a; ay /= a; bx /= b; by /= b;
                // The intersecting parallel edges share one vertex at a corner. Limit very acute joins.
                float denominator = Math.max(0.5F, 1F + ax * bx + ay * by);
                nx[i] = (ay + by) / denominator;
                ny[i] = -(ax + bx) / denominator;
                float length = (float)Math.hypot(nx[i], ny[i]);
                normalY[i] = length == 0F ? 0F : ny[i] / length;
            }
        }

        private void append(float px, float py) {
            int last = count - 1;
            if (count > 0 && px == x[last] && py == y[last]) return;
            // Every curved step produces matching samples on the straight spine. Keep just its endpoints.
            if (count > 1 && px == x[last] && px == x[last - 1] && (py - y[last]) * (y[last] - y[last - 1]) > 0F) {
                y[last] = py;
                return;
            }
            x[count] = px;
            y[count++] = py;
        }

        void band(EdgeSink sink, float inner, float outer, float innerAlpha, float outerAlpha) {
            for (int i = 0; i < count; i++) {
                int next = i + 1 == count ? 0 : i + 1;
                vertex(sink, i, inner, innerAlpha);
                vertex(sink, next, inner, innerAlpha);
                vertex(sink, next, outer, outerAlpha);
                vertex(sink, i, outer, outerAlpha);
            }
        }

        private void vertex(EdgeSink sink, int i, float distance, float coverage) {
            sink.accept(x[i] + nx[i] * distance, y[i] + ny[i] * distance, coverage, normalY[i]);
        }
    }

    private record Surface(Perimeter edge, float fringe) implements ModernHudBlur.Mask {
        @Override
        public void vertices(ModernHudBlur.MaskVertexSink sink) {
            List<LiteListContour.Slice> slices = edge.contour.slices();
            for (int i = 1; i < slices.size(); i++) {
                var a = slices.get(i - 1);
                var b = slices.get(i);
                if (a.y() == b.y()) continue;
                sink.accept(a.left(), a.y(), 1F);
                sink.accept(b.left(), b.y(), 1F);
                sink.accept(b.right(), b.y(), 1F);
                sink.accept(a.right(), a.y(), 1F);
            }
            edge.band((x, y, coverage, normalY) -> sink.accept(x, y, coverage), 0F, fringe, 1F, 0F);
        }
    }

    private record Glass(Matrix3x2fc pose, @Nullable ScreenRectangle scissorArea, ScreenRectangle bounds, Surface surface,
                         int top, int bottom, int rimTop, int rimSide, int rimBottom) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI; }
        @Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }

        @Override
        public void buildVertices(VertexConsumer vertices) {
            float h = surface.edge.contour.height();
            surface.vertices((x, y, coverage) -> {
                int tint = Lite.mix(top, bottom, y / h);
                vertices.addVertexWith2DPose(pose, x, y).setColor(Lite.alpha(tint, coverage));
            });
            // Only the exterior path gets a rim. Horizontal shelves between unequal rows are part of that path.
            float inset = Math.min(Math.min(h, surface.edge.contour.width()) * 0.25F, Math.max(0.8F, surface.fringe));
            EdgeSink highlight = (x, y, coverage, normalY) -> {
                int rim = Lite.mix(rimSide, normalY < 0F ? rimTop : rimBottom, Math.abs(normalY));
                vertices.addVertexWith2DPose(pose, x, y).setColor(Lite.alpha(rim, coverage));
            };
            surface.edge.band(highlight, -inset, 0F, 0F, 1F);
            surface.edge.band(highlight, 0F, surface.fringe, 1F, 0F);
        }
    }
}
