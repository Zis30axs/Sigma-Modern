package com.mentalfrostbyte.jello.gui.lite;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class LiteMotionTest {

    @Test
    void springOutStartsAtZeroSettlesAtOneAndOvershootsOnlyWhenBouncy() {
        assertEquals(0F, Lite.springOut(0F, 0.2F));
        assertEquals(1F, Lite.springOut(2F, 0.2F));
        float peak = 0F, criticalPeak = 0F;
        for (float t = 0F; t < 1.6F; t += 0.005F) {
            peak = Math.max(peak, Lite.springOut(t, 0.3F));
            criticalPeak = Math.max(criticalPeak, Lite.springOut(t, 0F));
        }
        assertTrue(peak > 1F, "a lively spring overshoots");
        assertTrue(criticalPeak <= 1F + 1e-4F, "a critically damped one does not");
    }

    @Test
    void approachIsFrameRateIndependentAndNeverOvershoots() {
        float oneStep = Lite.approach(0F, 1F, 0.1F, 12F);
        float twoSteps = Lite.approach(Lite.approach(0F, 1F, 0.05F, 12F), 1F, 0.05F, 12F);
        assertEquals(oneStep, twoSteps, 1e-5F);
        float value = 0F;
        for (int i = 0; i < 200; i++) {
            value = Lite.approach(value, 1F, 0.05F, 30F);
            assertTrue(value <= 1F);
        }
        assertEquals(1F, value, 1e-4F);
    }

    @Test
    void springStartsAtItsFirstTargetAndConvergesEvenThroughLongFrames() {
        Lite.Spring spring = new Lite.Spring(380F, 32F);
        assertEquals(5F, spring.update(5F, 0.016F), "the first update places it without gliding");
        for (int i = 0; i < 120; i++) spring.update(40F, i % 10 == 0 ? 0.5F : 0.016F);
        assertEquals(40F, spring.value(), 1e-3F);
        spring.snap(-2F);
        assertEquals(-2F, spring.value());
    }

    @Test
    void fadesNestMultiplyAndRestore() {
        assertEquals(0xFF123456, Lite.a(0xFF123456));
        try (var outer = Lite.fade(0.5F)) {
            assertEquals(0x80, Lite.a(0xFF000000) >>> 24);
            try (var inner = Lite.fade(0.5F)) {
                assertEquals(0.25F, Lite.groupAlpha(), 1e-6F);
                assertEquals(0x00ABCDEF, Lite.a(0xFFABCDEF) & 0x00FFFFFF, "only the alpha changes");
            }
            assertEquals(0.5F, Lite.groupAlpha(), 1e-6F);
        }
        assertEquals(1F, Lite.groupAlpha());
    }

    @Test
    void colourHelpers() {
        assertEquals(0x80FFFFFF, Lite.withAlpha(0x12FFFFFF, 128 / 255F));
        assertEquals(0xFF808080, Lite.mix(0xFF000000, 0xFFFFFFFF, 128 / 255F));
        assertEquals(0x80000000, Lite.alpha(0xFF000000, 128 / 255F));
    }
}
