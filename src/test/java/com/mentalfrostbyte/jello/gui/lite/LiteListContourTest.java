package com.mentalfrostbyte.jello.gui.lite;

import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LiteListContourTest {
    @Test
    void alternatingWidthsKeepTheirMidpointsAndMirrorAcrossTheWholeStack() {
        float[] widths = {64, 25, 83, 42}, bottoms = {16, 32, 48, 64};
        var left = LiteListContour.create(widths, bottoms, false, 7);
        var right = LiteListContour.create(widths, bottoms, true, 7);
        assertEquals(83F, left.width());
        assertEquals(64F, left.height());
        for (int i = 0; i < widths.length; i++) assertEquals(widths[i], widthAt(left, bottoms[i] - 8), 1e-4F);
        for (int i = 0; i < left.slices().size(); i++) {
            var a = left.slices().get(i);
            var b = right.slices().get(i);
            assertEquals(a.y(), b.y());
            assertEquals(83F - a.left(), b.right(), 1e-5F);
            assertEquals(83F - a.right(), b.left(), 1e-5F);
            if (a.y() >= 7 && a.y() <= 57) assertEquals(0F, a.left());
        }
    }

    @Test
    void turnsHaveTwoRoundedCornersAndOnlyTheExposedLedgeIsHorizontal() {
        var contour = LiteListContour.create(new float[]{35, 60}, new float[]{16, 32}, false, 6);
        var atJoin = contour.slices().stream().filter(slice -> slice.y() == 16F).toList();
        assertEquals(List.of(new LiteListContour.Slice(16, 0, 41), new LiteListContour.Slice(16, 0, 54)), atJoin);
        assertEquals(35F, widthAt(contour, 10F));
        assertTrue(widthAt(contour, 13F) > 35 && widthAt(contour, 13F) < 37);
        assertTrue(widthAt(contour, 19F) < 60 && widthAt(contour, 19F) > 58);
        assertEquals(60F, widthAt(contour, 22F));
        // Rounding the two turns of the ledge removes and adds equal areas. Only the four outer caps lose area.
        float area = 0F;
        for (int i = 1; i < contour.slices().size(); i++) {
            var a = contour.slices().get(i - 1);
            var b = contour.slices().get(i);
            area += (b.y() - a.y()) * (a.right() - a.left() + b.right() - b.left()) * 0.5F;
        }
        assertEquals((35 + 60) * 16 - (4 - Math.PI) * 36, area, 1.0);
    }

    @Test
    void collapsedRowsDoNotAffectBoundsAndEqualWidthsHaveNoInternalEdges() {
        var a = LiteListContour.create(new float[]{300, 40, 400, 40, 500}, new float[]{0, 15, 15, 30, 30}, false, 4);
        var b = LiteListContour.create(new float[]{40}, new float[]{30}, false, 4);
        assertEquals(40F, a.width());
        assertEquals(b.slices(), a.slices());
        assertTrue(LiteListContour.create(new float[]{15, 40}, new float[]{0, 0}, false, 9).slices().isEmpty());
        assertTrue(LiteListContour.create(new float[0], new float[0], true, 8).slices().isEmpty());
    }

    @Test
    void fractionalWidthsAndVeryShortAnimatedRowsNeverCrossOrLoseTheirMidpoints() {
        var random = new Random(99);
        for (int sample = 0; sample < 100; sample++) {
            float[] widths = new float[9], bottoms = new float[9];
            float y = 0;
            for (int i = 0; i < widths.length; i++) {
                widths[i] = i % 3 == 2 ? widths[i - 1] + 0.002F : 1F + 120F * random.nextFloat();
                y += i % 2 == 0 ? 0.035F : 20F * random.nextFloat() + 0.1F;
                bottoms[i] = y;
            }
            var contour = LiteListContour.create(widths, bottoms, sample % 2 == 0, 20);
            float previousY = 0;
            for (var slice : contour.slices()) {
                assertTrue(slice.y() >= previousY);
                assertTrue(slice.left() >= 0F && slice.left() <= slice.right() && slice.right() <= contour.width());
                previousY = slice.y();
            }
            for (int i = 0; i < widths.length; i++) {
                float middle = ((i > 0 ? bottoms[i - 1] : 0F) + bottoms[i]) * 0.5F;
                assertEquals(widths[i], widthAt(contour, middle), 0.001F);
            }
        }
    }

    @Test
    void cacheReusesOnlyMatchingGeometry() {
        var cache = new LiteListContour.Cache();
        var first = cache.get(new float[]{51, 28}, new float[]{16, 32}, true, 6);
        assertSame(first, cache.get(new float[]{51, 28}, new float[]{16, 32}, true, 6));
        var wider = cache.get(new float[]{52, 28}, new float[]{16, 32}, true, 6);
        assertNotSame(first, wider);
        var shorter = cache.get(new float[]{52, 28}, new float[]{12, 28}, true, 6);
        assertNotSame(wider, shorter);
        var mirrored = cache.get(new float[]{52, 28}, new float[]{12, 28}, false, 6);
        assertNotSame(shorter, mirrored);
        assertNotSame(mirrored, cache.get(new float[]{52, 28}, new float[]{12, 28}, false, 5));
    }

    private static float widthAt(LiteListContour contour, float y) {
        for (int i = 1; i < contour.slices().size(); i++) {
            var a = contour.slices().get(i - 1);
            var b = contour.slices().get(i);
            if (a.y() <= y && y <= b.y() && b.y() > a.y()) {
                float from = a.right() - a.left(), to = b.right() - b.left();
                return from + (to - from) * ((y - a.y()) / (b.y() - a.y()));
            }
        }
        throw new AssertionError("No positive-area interval at Y=" + y);
    }
}
