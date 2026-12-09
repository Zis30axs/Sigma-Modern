package com.mentalfrostbyte.jello.util.render;

import net.minecraft.world.phys.Vec3;
import net.minecraft.util.EasingType;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SunShadowMapTest {
    @Test
    void aMovingCameraShiftsTheWorldByWholeShadowTexelsAtAFixedSunAngle() {
        for (int center : new int[] {-29_999_984, 0, 29_999_984}) {
            Vec3 firstCamera = new Vec3(center + 0.3, 76.7, -center + 0.2);
            Vec3 nextCamera = firstCamera.add(4, 4, -8);
            Vec3 worldSample = firstCamera.add(6.75, 1.25, -2.5);
            for (float sunZ : new float[] {0, 0.4F}) {
                var first = new SunShadowMap.Projection(firstCamera, 0.9438F, 0.3305F, sunZ);
                var next = new SunShadowMap.Projection(nextCamera, 0.9438F, 0.3305F, sunZ);
                Vector3f before = project(first, firstCamera, worldSample);
                Vector3f after = project(next, nextCamera, worldSample);
                double texelsU = (after.x - before.x) * 96;
                double texelsV = (after.y - before.y) * 96;
                assertEquals(Math.rint(texelsU), texelsU, 0.00002);
                assertEquals(Math.rint(texelsV), texelsV, 0.00002);
                double depthOffset = (next.x - next.anchorX) * next.sx
                    + (next.y - next.anchorY) * next.sy + (next.z - next.anchorZ) * next.sz;
                assertEquals(0, depthOffset, 1e-8);
            }
        }
    }

    private static Vector3f project(SunShadowMap.Projection p, Vec3 camera, Vec3 sample) {
        Matrix4f m = new Matrix4f();
        p.transform(camera, p.sx, p.sy, p.sz, m);
        return m.transformPosition(new Vector3f((float) (sample.x - camera.x),
            (float) (sample.y - camera.y), (float) (sample.z - camera.z)));
    }

    @Test
    void aFixedCameraTracksTheWorldClockBetweenShadowMapPublications() {
        // The overworld day timeline uses this Bezier from noon to the following noon.
        var day = EasingType.cubicBezier(0.362F, 0.241F, 0.638F, 0.759F);
        Vec3 camera = new Vec3(12, 80, 32);
        double initialAngle = Math.toRadians(360 * day.apply(2000F / 24000));
        var cached = new SunShadowMap.Projection(camera, (float)-Math.sin(initialAngle), (float)Math.cos(initialAngle), 0);
        Vector3f opening = new Vector3f((float)(cached.x - camera.x + 8 * cached.sx),
            (float)(cached.y - camera.y + 8 * cached.sy), (float)(cached.z - camera.z));
        Vector3f fixedReceiver = new Vector3f(opening).sub((float)(24 * cached.sx), (float)(24 * cached.sy), 0);
        Matrix4f m = new Matrix4f();
        float lastU = Float.NaN;
        for (int frame = 0; frame < 180; frame++) {
            int tick = 2000 + frame / 3;
            double a = day.apply(tick / 24000F);
            double b = day.apply((tick + 1) / 24000F);
            double angle = Math.toRadians(360 * (a + (b - a) * (frame % 3) / 3));
            float sx = (float)-Math.sin(angle), sy = (float)Math.cos(angle);
            cached.transform(camera, sx, sy, 0, m);
            Vector3f from = m.transformPosition(new Vector3f(opening));
            Vector3f to = m.transformPosition(new Vector3f(opening).sub(24 * sx, 24 * sy, 0));
            assertEquals(from.x, to.x, 2e-7);
            assertEquals(from.y, to.y, 2e-7);
            float u = m.transformPosition(new Vector3f(fixedReceiver)).x;
            if (frame > 0) assertTrue(Math.abs(u - lastU) > 1e-7, "the receiver must move every frame");
            lastU = u;
        }
    }

    @Test
    void openingDepthRequiresBlockersOnBothSidesOfTheAirColumn() {
        int width = 32, center = 16 * width + 16;
        int[] depths = new int[width * width];
        for (int i = 0; i < depths.length; i++) depths[i] = 10000 + (i % width) * 121 + (i / width) * 87;
        assertEquals(depths[center], SunShadowMap.openingDepth(depths, width, center));
        depths[center - 4] = 1111;
        assertEquals(depths[center], SunShadowMap.openingDepth(depths, width, center));
        depths[center + 4] = 2222;
        assertEquals(2222, SunShadowMap.openingDepth(depths, width, center));
        assertEquals(depths[center + 4], SunShadowMap.openingDepth(depths, width, center + 4));
    }

    @Test
    void grazingRaysAdvanceAcrossSectionBoundariesAtTheWorldBorder() {
        for (int center : new int[] {-29_999_984, 0, 29_999_984}) {
            for (double angle : new double[] {-0.01, -0.001, 0.001, 0.01}) {
                double sx = Math.sin(angle), sy = Math.cos(angle);
                for (int texel = 0; texel < 96; texel++) {
                    double u = (texel + 0.5) * 0.5 - 24;
                    double ox = center + u * sy + 64 * sx;
                    double oy = 128 - u * sx + 64 * sy;
                    for (double t = 0; t < 96;) {
                        int x = SunShadowMap.enteredCell(ox, -sx, t);
                        int y = SunShadowMap.enteredCell(oy, -sy, t);
                        double tx = SunShadowMap.boundary(ox, x, 16, sx > 0 ? -1 : 1, -1 / sx);
                        double ty = SunShadowMap.boundary(oy, y, 16, -1, -1 / sy);
                        double next = Math.min(tx, ty);
                        assertTrue(next > t, "the next section must be strictly ahead of the ray");
                        t = next;
                    }
                }
            }
        }
    }
}
