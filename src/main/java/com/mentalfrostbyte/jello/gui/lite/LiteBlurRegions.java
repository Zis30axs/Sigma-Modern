package com.mentalfrostbyte.jello.gui.lite;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import org.jspecify.annotations.Nullable;

public final class LiteBlurRegions {
    private static final int MAX_REGIONS = 8;

    private LiteBlurRegions() {}

    /** Top-left-origin scissor rectangles in blur-target pixels, including the final linear sampler's one-texel border. */
    public static List<ScreenRectangle> collect(Iterable<ScreenRectangle> bounds, int sourceWidth, int sourceHeight,
                                                int guiScale, int targetWidth, int targetHeight) {
        if (sourceWidth <= 0 || sourceHeight <= 0 || guiScale <= 0 || targetWidth <= 0 || targetHeight <= 0) return List.of();
        var regions = new ArrayList<ScreenRectangle>();
        for (var rect : bounds) {
            var pixels = toPixels(rect, sourceWidth, sourceHeight, guiScale, targetWidth, targetHeight);
            if (pixels == null) continue;
            mergeNearby(regions, pixels);
            if (regions.size() > MAX_REGIONS) mergeCheapestPair(regions);
        }
        return regions;
    }

    private static @Nullable ScreenRectangle toPixels(ScreenRectangle r, int sw, int sh, int scale, int tw, int th) {
        if (r.width() <= 0 || r.height() <= 0) return null;
        long left = Math.max(0L, (long)r.left() * scale);
        long top = Math.max(0L, (long)r.top() * scale);
        long right = Math.min(sw, ((long)r.left() + r.width()) * scale);
        long bottom = Math.min(sh, ((long)r.top() + r.height()) * scale);
        if (left >= right || top >= bottom) return null;

        // Use the physical frame size: an odd-sized window's ceil-rounded GUI viewport is slightly larger.
        int x0 = (int)Math.max(0L, left * tw / sw - 1);
        int y0 = (int)Math.max(0L, top * th / sh - 1);
        int x1 = (int)Math.min(tw, Math.ceilDiv(right * tw, sw) + 1);
        int y1 = (int)Math.min(th, Math.ceilDiv(bottom * th, sh) + 1);
        return new ScreenRectangle(x0, y0, x1 - x0, y1 - y0);
    }

    private static void mergeNearby(List<ScreenRectangle> regions, ScreenRectangle rect) {
        for (int i = 0; i < regions.size();) {
            var other = regions.get(i);
            if (other.encompasses(rect)) return;
            // A little overdraw joins adjacent labels into a single scissor without filling a sparse HUD's interior.
            if (extraPixels(rect, other) <= Math.max(16L, (area(rect) + area(other)) / 5)) {
                rect = union(rect, other);
                regions.remove(i);
                i = 0;
            } else {
                i++;
            }
        }
        regions.add(rect);
    }

    private static void mergeCheapestPair(List<ScreenRectangle> regions) {
        int first = 0, second = 1;
        long cheapest = Long.MAX_VALUE;
        for (int j = 1; j < regions.size(); j++) {
            for (int i = 0; i < j; i++) {
                long cost = extraPixels(regions.get(i), regions.get(j));
                if (cost < cheapest) {
                    cheapest = cost;
                    first = i;
                    second = j;
                }
            }
        }
        var merged = union(regions.remove(second), regions.remove(first));
        mergeNearby(regions, merged);
    }

    private static long extraPixels(ScreenRectangle a, ScreenRectangle b) {
        int width = Math.max(a.right(), b.right()) - Math.min(a.left(), b.left());
        int height = Math.max(a.bottom(), b.bottom()) - Math.min(a.top(), b.top());
        int overlapWidth = Math.max(0, Math.min(a.right(), b.right()) - Math.max(a.left(), b.left()));
        int overlapHeight = Math.max(0, Math.min(a.bottom(), b.bottom()) - Math.max(a.top(), b.top()));
        return (long)width * height - area(a) - area(b) + (long)overlapWidth * overlapHeight;
    }

    private static long area(ScreenRectangle r) {
        return (long)r.width() * r.height();
    }

    private static ScreenRectangle union(ScreenRectangle a, ScreenRectangle b) {
        int x = Math.min(a.left(), b.left()), y = Math.min(a.top(), b.top());
        return new ScreenRectangle(x, y, Math.max(a.right(), b.right()) - x, Math.max(a.bottom(), b.bottom()) - y);
    }
}
