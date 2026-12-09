package com.mentalfrostbyte.jello.util.render;

import net.minecraft.world.phys.Vec3;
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
        p.transform(camera, m);
        return m.transformPosition(new Vector3f((float) (sample.x - camera.x),
            (float) (sample.y - camera.y), (float) (sample.z - camera.z)));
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
