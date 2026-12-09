package com.mentalfrostbyte.jello.gui.lite;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.client.renderer.GameRenderer;
import org.junit.jupiter.api.Test;

class LiteBackdropBlurTest {
    @Test void smallRadiiUseTheOriginalDiscreteThreeBoxKernel() {
        for (int radius = 1; radius <= 2; radius++) {
            assertEquals(1, LiteBackdropBlur.divisor(radius));
            float[] weights = LiteBackdropBlur.weights(radius);
            int n = 2 * radius + 1;
            int[] sums = new int[6 * radius + 1];
            for (int a = 0; a < n; a++)
                for (int b = 0; b < n; b++)
                    for (int c = 0; c < n; c++) sums[a + b + c]++;
            for (int i = 0; i <= 3 * radius; i++) assertEquals(sums[3 * radius + i] / (float)(n * n * n), weights[i], 0.000001F);
        }
    }

    @Test void everyMenuRadiusPreservesBrightnessAndBlurWidth() {
        for (int radius = 1; radius <= GameRenderer.MAX_BLUR_RADIUS; radius++) {
            float[] w = LiteBackdropBlur.weights(radius);
            int scale = LiteBackdropBlur.divisor(radius);
            double gain = w[0], variance = 0.0;
            for (int i = 1; i < w.length; i++) {
                assertTrue(w[i - 1] >= w[i] && w[i] >= 0F);
                gain += 2 * w[i];
                variance += 2 * w[i] * i * i;
            }
            assertEquals(1.0, gain, 0.000001);
            double sourceVariance = variance * scale * scale + (scale == 1 ? 0.0 : scale * scale * 0.25);
            assertEquals(Math.sqrt(radius * (radius + 1)), Math.sqrt(sourceVariance), 0.02);
        }
    }
}
