package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.jello.gui.ArrayListMotion;
import java.util.List;

final class LiteListWidths {
    private LiteListWidths() {}

    /** Ease measured widths out of the visible joins. Returns the opacity of the shared glass. */
    static <T> float animate(float[] widths, List<ArrayListMotion.Row<T>> rows, float rowHeight) {
        float glassAlpha = 0F;
        boolean settled = true;
        for (var row : rows) {
            glassAlpha = Math.max(glassAlpha, row.alpha());
            if (row.alpha() < 1F) settled = false;
        }
        if (settled) return glassAlpha;

        // A fully visible neighbour supplies its own width. A partially visible one lets the next
        // neighbour contribute through it, so a group of entering rows cannot prop each other open.
        float[] leftWidth = new float[widths.length];
        float[] leftCover = new float[widths.length];
        float width = 0F, cover = 0F;
        for (int i = 0; i < widths.length; i++) {
            leftWidth[i] = width;
            leftCover[i] = cover;
            float alpha = rows.get(i).alpha();
            width = widths[i] * alpha + width * (1F - alpha);
            cover = alpha + cover * (1F - alpha);
        }

        float rightWidth = 0F, rightCover = 0F;
        for (int i = widths.length - 1; i >= 0; i--) {
            float target = widths[i];
            float alpha = rows.get(i).alpha();
            if (alpha < 1F) {
                // Both sides visible: meet at the narrower edge. One side: inherit its edge.
                // Neither: start about a row high. Widths above are premultiplied by coverage.
                float join = Math.min(leftWidth[i] * rightCover, rightWidth * leftCover[i])
                        + leftWidth[i] * (1F - rightCover) + rightWidth * (1F - leftCover[i])
                        + Math.min(rowHeight, target) * (1F - leftCover[i]) * (1F - rightCover);
                widths[i] = join + (target - join) * alpha;
            }
            rightWidth = target * alpha + rightWidth * (1F - alpha);
            rightCover = alpha + rightCover * (1F - alpha);
        }
        return glassAlpha;
    }
}
