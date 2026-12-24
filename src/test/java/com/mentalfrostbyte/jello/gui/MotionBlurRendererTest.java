package com.mentalfrostbyte.jello.gui;

import static org.junit.jupiter.api.Assertions.*;

import com.mentalfrostbyte.jello.gui.MotionBlurRenderer.Frame;
import net.minecraft.client.CameraType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class MotionBlurRendererTest {
    private static Frame frame(Matrix4f matrix, Vec3 position, long time) {
        return new Frame(matrix, position, null, CameraType.FIRST_PERSON, 1280, 720, false, time);
    }

    @Test
    void reprojectsRotationAndCameraTranslationInAllDepthConventions() {
        for (boolean forward : new boolean[]{true, false}) {
            for (boolean zeroToOne : new boolean[]{true, false}) {
                Matrix4f projection = new Matrix4f().perspective(1.2F, 16F / 9F,
                        forward ? 0.05F : 512F, forward ? 512F : 0.05F, zeroToOne);
                Vec3 eye = new Vec3(25_000_000, 64, -25_000_000);
                Frame last = frame(new Matrix4f(projection).rotateY(0.11F), eye, 0);
                Frame current = frame(new Matrix4f(projection).rotateX(-0.05F), eye.add(0.25, 0, 0), 16_000_000L);
                Vector3f point = new Vector3f(1F, 0.5F, -5F);
                Vector3f ndc = current.worldToClip().transformProject(new Vector3f(point));
                if (!zeroToOne) ndc.z = ndc.z * 0.5F + 0.5F;
                Vector3f expected = last.worldToClip().transformProject(point.add(0.25F, 0F, 0F));
                Vector3f actual = current.previousClip(last, zeroToOne).transformProject(ndc);
                assertEquals(expected.x, actual.x, 0.00001F);
                assertEquals(expected.y, actual.y, 0.00001F);
            }
        }
    }

    @Test
    void rejectsDiscontinuousFrames() {
        Matrix4f m = new Matrix4f();
        Frame first = frame(m, Vec3.ZERO, 0);
        assertTrue(frame(m, Vec3.ZERO, 16_000_000L).follows(first));
        assertFalse(first.follows(first));
        assertFalse(frame(m, Vec3.ZERO, 250_000_001L).follows(first));
        assertFalse(frame(m, new Vec3(17, 0, 0), 1).follows(first));
        assertFalse(new Frame(m, Vec3.ZERO, null, CameraType.FIRST_PERSON, 640, 360, false, 1).follows(first));
        assertFalse(new Frame(m, Vec3.ZERO, null, CameraType.THIRD_PERSON_BACK, 1280, 720, false, 1).follows(first));
        assertFalse(new Frame(m, Vec3.ZERO, null, CameraType.FIRST_PERSON, 1280, 720, true, 1).follows(first));
    }
}
