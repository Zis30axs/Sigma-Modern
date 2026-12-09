package com.mentalfrostbyte.jello.gui.lite;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import org.junit.jupiter.api.Test;

class LiteBlurRegionsTest {
    @Test
    void oddPhysicalWindowRoundsOutwardsAndPadsByOneTargetTexel() {
        var regions = LiteBlurRegions.collect(List.of(new ScreenRectangle(123, 42, 7, 7)), 1281, 721, 2, 641, 361);
        assertEquals(List.of(new ScreenRectangle(122, 41, 10, 10)), regions);
        var edges = LiteBlurRegions.collect(List.of(new ScreenRectangle(-4, 358, 12, 30)), 1281, 721, 2, 641, 361);
        assertEquals(List.of(new ScreenRectangle(0, 357, 10, 4)), edges);
    }

    @Test
    void emptyAndOffscreenInputsDoNotAllocateAVisibleScissor() {
        var bounds = List.of(new ScreenRectangle(-5, 4, 5, 40), new ScreenRectangle(0, -1, 10, 1),
                new ScreenRectangle(51, 0, 8, 8), new ScreenRectangle(4, 4, 0, 2));
        assertTrue(LiteBlurRegions.collect(bounds, 101, 101, 2, 51, 51).isEmpty());
        assertTrue(LiteBlurRegions.collect(List.of(), 101, 101, 2, 51, 51).isEmpty());
        assertTrue(LiteBlurRegions.collect(bounds, 101, 101, 0, 51, 51).isEmpty());
        assertTrue(LiteBlurRegions.collect(bounds, 0, 101, 2, 51, 51).isEmpty());
        assertTrue(LiteBlurRegions.collect(bounds, 101, 101, 2, 0, 51).isEmpty());
    }

    @Test
    void adjacentAndOverlappingRowsMergeWhileThreeDistantCornersStaySeparate() {
        var bounds = List.of(new ScreenRectangle(100, 30, 40, 10), new ScreenRectangle(10, 150, 10, 10),
                new ScreenRectangle(100, 44, 40, 10), new ScreenRectangle(100, 36, 40, 6),
                new ScreenRectangle(200, 150, 10, 10));
        var regions = LiteBlurRegions.collect(bounds, 240, 180, 1, 240, 180);
        assertEquals(3, regions.size());
        assertTrue(regions.contains(new ScreenRectangle(99, 29, 42, 26)));
        assertTrue(regions.contains(new ScreenRectangle(9, 149, 12, 12)));
        assertTrue(regions.contains(new ScreenRectangle(199, 149, 12, 12)));
    }

    @Test
    void fragmentationStaysWithinDrawBudgetAndCoversEveryRequiredTexel() {
        var bounds = new ArrayList<ScreenRectangle>();
        var random = new Random(5389L);
        for (int i = 0; i < 240; i++) {
            bounds.add(new ScreenRectangle(random.nextInt(640) - 30, random.nextInt(380) - 20,
                    random.nextInt(25) + 1, random.nextInt(16) + 1));
        }
        var regions = LiteBlurRegions.collect(bounds, 1157, 697, 2, 413, 209);
        assertTrue(regions.size() <= 8);
        for (var r : regions) {
            assertTrue(r.width() > 0 && r.height() > 0);
            assertTrue(r.left() >= 0 && r.top() >= 0 && r.right() <= 413 && r.bottom() <= 209);
        }
        for (var b : bounds) {
            if (b.right() <= 0 || b.bottom() <= 0 || b.left() * 2 >= 1157 || b.top() * 2 >= 697) continue;
            int x0 = Math.max(0, (int)Math.floor(b.left() * 2.0 * 413 / 1157) - 1);
            int y0 = Math.max(0, (int)Math.floor(b.top() * 2.0 * 209 / 697) - 1);
            int x1 = Math.min(413, (int)Math.ceil(b.right() * 2.0 * 413 / 1157) + 1);
            int y1 = Math.min(209, (int)Math.ceil(b.bottom() * 2.0 * 209 / 697) + 1);
            var required = new ScreenRectangle(x0, y0, x1 - x0, y1 - y0);
            assertTrue(regions.stream().anyMatch(r -> r.encompasses(required)));
        }
    }

    @Test
    void coordinatesOutsideIntAdditionRangeClipSafely() {
        int max = Integer.MAX_VALUE;
        var regions = LiteBlurRegions.collect(List.of(new ScreenRectangle(3, 4, max, max)), 80, 40, 2, 40, 20);
        assertEquals(List.of(new ScreenRectangle(2, 3, 38, 17)), regions);
    }
}
