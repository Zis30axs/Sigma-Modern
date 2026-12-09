package com.mentalfrostbyte.jello.gui.lite;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Horizontal cross sections of a joined stack of rows, in local HUD coordinates. */
public final class LiteListContour {
    /** Consecutive slices bound one trapezoid. Two at the same Y describe an exposed horizontal ledge. */
    public record Slice(float y, float left, float right) {}

    private static final int ARC_STEPS = 8;
    private static final float[] SIN = new float[ARC_STEPS + 1];
    static {
        for (int i = 0; i <= ARC_STEPS; i++) SIN[i] = (float)Math.sin(i * Math.PI / (2 * ARC_STEPS));
    }

    private final float width, height;
    private final List<Slice> slices;

    private LiteListContour(float width, float height, List<Slice> slices) {
        this.width = width;
        this.height = height;
        this.slices = List.copyOf(slices);
    }

    public float width() { return width; }
    public float height() { return height; }
    public List<Slice> slices() { return slices; }

    /**
     * Each row extends from the preceding bottom (initially zero) to its supplied bottom.
     * A row with no height contributes neither an outline nor a width. Rows may have fractional dimensions.
     */
    public static LiteListContour create(float[] widths, float[] bottoms, boolean rightAligned, float radius) {
        if (widths.length != bottoms.length || !Float.isFinite(radius) || radius < 0F)
            throw new IllegalArgumentException("Expected matching row arrays and a finite nonnegative radius");
        float width = 0F, height = 0F;
        int first = -1;
        for (int i = 0; i < widths.length; i++) {
            if (!Float.isFinite(widths[i]) || widths[i] < 0F || !Float.isFinite(bottoms[i]) || bottoms[i] < height)
                throw new IllegalArgumentException("Expected finite nonnegative widths and nondecreasing row bottoms");
            if (bottoms[i] > height) {
                if (first == -1) first = i;
                width = Math.max(width, widths[i]);
            }
            height = bottoms[i];
        }
        if (first == -1 || width == 0F) return new LiteListContour(width, height, List.of());

        Builder shape = new Builder(width, rightAligned);
        int row = first;
        float rowTop = 0F;
        shape.cap(widths[row], 0F, Math.min(radius, Math.min(widths[row], bottoms[row]) * 0.5F), true);
        for (int next = first + 1; next < widths.length; next++) {
            if (bottoms[next] == bottoms[row]) continue;
            float boundary = bottoms[row];
            float before = widths[row], after = widths[next];
            if (before != after) {
                // The two arcs share the available horizontal ledge. Their vertical extents never cross
                // either row's midpoint, even if multiple neighbours are opening or closing at once.
                float r = Math.min(radius, Math.abs(after - before) * 0.5F);
                float exit = Math.min(r, (boundary - rowTop) * 0.5F);
                float enter = Math.min(r, (bottoms[next] - boundary) * 0.5F);
                shape.join(boundary, before, after, exit, enter);
            }
            rowTop = boundary;
            row = next;
        }
        shape.cap(widths[row], height, Math.min(radius, Math.min(widths[row], height - rowTop) * 0.5F), false);
        return new LiteListContour(width, height, shape.slices);
    }

    /** The HUD supplies fresh arrays and leaves them unchanged after the call. Keep only the latest layout. */
    public static final class Cache {
        private float[] widths, bottoms;
        private boolean rightAligned;
        private float radius;
        private LiteListContour contour;

        public LiteListContour get(float[] widths, float[] bottoms, boolean rightAligned, float radius) {
            if (contour != null && this.rightAligned == rightAligned && this.radius == radius
                    && Arrays.equals(this.widths, widths) && Arrays.equals(this.bottoms, bottoms)) return contour;
            contour = create(widths, bottoms, rightAligned, radius);
            this.widths = widths;
            this.bottoms = bottoms;
            this.rightAligned = rightAligned;
            this.radius = radius;
            return contour;
        }
    }

    private static final class Builder {
        private final float width;
        private final boolean rightAligned;
        private final List<Slice> slices = new ArrayList<>();

        Builder(float width, boolean rightAligned) {
            this.width = width;
            this.rightAligned = rightAligned;
        }

        private void cap(float span, float endY, float r, boolean top) {
            for (int i = 0; i <= ARC_STEPS; i++) {
                int angle = top ? i : ARC_STEPS - i;
                float inset = r * (1F - SIN[angle]);
                float distance = r * (1F - SIN[ARC_STEPS - angle]);
                slice(top ? endY + distance : endY - distance, inset, span - inset);
            }
        }

        private void join(float y, float before, float after, float exit, float enter) {
            float direction = Math.signum(after - before);
            // Vertical tangent to horizontal tangent, then horizontal back to vertical at the new width.
            for (int i = 0; i <= ARC_STEPS; i++) {
                slice(y - exit * (1F - SIN[i]), 0F, before + direction * exit * (1F - SIN[ARC_STEPS - i]));
            }
            for (int i = 0; i <= ARC_STEPS; i++) {
                slice(y + enter * (1F - SIN[ARC_STEPS - i]), 0F, after - direction * enter * (1F - SIN[i]));
            }
        }

        /** near/far are distances from the aligned side. Mirror them once for a right-anchored HUD. */
        private void slice(float y, float near, float far) {
            float left = rightAligned ? width - far : near;
            float right = rightAligned ? width - near : far;
            if (!slices.isEmpty()) {
                Slice last = slices.getLast();
                // Two half-height arcs meet at the same midpoint, approached from opposite ends.
                // Opposite float rounding there must not turn a subpixel strip backwards.
                y = Math.max(last.y, y);
                if (last.y == y && last.left == left && last.right == right) return;
            }
            slices.add(new Slice(y, left, right));
        }
    }
}
