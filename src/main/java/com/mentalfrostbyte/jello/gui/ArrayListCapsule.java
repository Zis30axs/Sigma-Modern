package com.mentalfrostbyte.jello.gui;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.util.ARGB;
import org.joml.Matrix3x2fc;
import org.jspecify.annotations.Nullable;

/** A continuous, subpixel HUD surface. The caller supplies final ARGB colors, including its group's opacity. */
public final class ArrayListCapsule {
    private static final int CORNER_POINTS = 9;
    private static final int POINTS = 4 * CORNER_POINTS;
    private static final float[] COS = new float[POINTS], SIN = new float[POINTS];
    static {
        for (int i = 0; i < POINTS; i++) {
            double angle = -Math.PI * 0.5 * (1 + i / CORNER_POINTS + (i % CORNER_POINTS) / (double)(CORNER_POINTS - 1));
            COS[i] = (float)Math.cos(angle);
            SIN[i] = (float)Math.sin(angle);
        }
    }

    private ArrayListCapsule() {}

    public static void fill(GuiGraphicsExtractor g, float x, float y, float w, float h, float radius, int top, int bottom) {
        submit(g, x, y, w, h, radius, 0, top, bottom);
    }

    public static void outline(GuiGraphicsExtractor g, float x, float y, float w, float h, float radius,
                               float thickness, int top, int bottom) {
        if (thickness > 0F) submit(g, x, y, w, h, radius, thickness, top, bottom);
    }

    private static void submit(GuiGraphicsExtractor g, float x, float y, float w, float h, float radius,
                               float thickness, int top, int bottom) {
        if (w <= 0F || h <= 0F || ((top | bottom) >>> 24) == 0) return;
        float half = Math.min(w, h) * 0.5F;
        int left = (int)Math.floor(x), upper = (int)Math.floor(y);
        var local = new ScreenRectangle(left, upper, (int)Math.ceil(x + w) - left, (int)Math.ceil(y + h) - upper);
        g.sigma$submitElement((pose, clip) -> {
            var bounds = local.transformMaxBounds(pose);
            if (clip != null) bounds = bounds.intersection(clip);
            if (bounds == null) return null;
            float scale = Math.max((float)Math.hypot(pose.m00(), pose.m01()), (float)Math.hypot(pose.m10(), pose.m11()));
            float fringe = 0.75F / Math.max(0.001F, scale * Minecraft.getInstance().getWindow().getGuiScale());
            return new Mesh(pose, clip, bounds, x, y, w, h, Math.clamp(radius, 0F, half),
                    thickness >= half ? 0F : thickness, Math.min(half, fringe), top, bottom);
        });
    }

    private record Mesh(Matrix3x2fc pose, @Nullable ScreenRectangle scissorArea, ScreenRectangle bounds,
                        float x, float y, float width, float height, float radius, float thickness,
                        float fringe, int top, int bottom) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI; }
        @Override public TextureSetup textureSetup() { return TextureSetup.noTexture(); }

        @Override public void buildVertices(VertexConsumer vertices) {
            float aa = thickness == 0F ? fringe : Math.min(fringe, thickness * 0.5F);
            band(vertices, 0F, aa, false, true);
            if (thickness > 0F) {
                if (thickness > 2F * aa) band(vertices, aa, thickness - aa, true, true);
                band(vertices, thickness - aa, thickness, true, false);
            } else {
                float cx = x + width * 0.5F, cy = y + height * 0.5F;
                for (int i = 0; i < POINTS; i++) {
                    vertex(vertices, cx, cy, true);
                    point(vertices, i, aa, true);
                    point(vertices, (i + 1) % POINTS, aa, true);
                    vertex(vertices, cx, cy, true);
                }
            }
        }

        private void band(VertexConsumer vertices, float outer, float inner, boolean opaqueOuter, boolean opaqueInner) {
            for (int i = 0; i < POINTS; i++) {
                int next = (i + 1) % POINTS;
                point(vertices, i, inner, opaqueInner);
                point(vertices, i, outer, opaqueOuter);
                point(vertices, next, outer, opaqueOuter);
                point(vertices, next, inner, opaqueInner);
            }
        }

        private void point(VertexConsumer vertices, int index, float inset, boolean opaque) {
            int corner = index / CORNER_POINTS;
            float r = Math.max(0F, radius - inset);
            float cx = corner < 2 ? x + inset + r : x + width - inset - r;
            float cy = corner == 0 || corner == 3 ? y + inset + r : y + height - inset - r;
            vertex(vertices, cx + COS[index] * r, cy + SIN[index] * r, opaque);
        }

        private void vertex(VertexConsumer vertices, float px, float py, boolean opaque) {
            int color = top == bottom ? top : ARGB.srgbLerp(Math.clamp((py - y) / height, 0F, 1F), top, bottom);
            vertices.addVertexWith2DPose(pose, px, py).setColor(opaque ? color : color & 0xFFFFFF);
        }
    }
}
