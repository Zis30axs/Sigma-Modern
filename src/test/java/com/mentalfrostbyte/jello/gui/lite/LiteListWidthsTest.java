package com.mentalfrostbyte.jello.gui.lite;

import static org.junit.jupiter.api.Assertions.*;

import com.mentalfrostbyte.jello.gui.ArrayListMotion;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.Test;

class LiteListWidthsTest {
    @Test
    void threeSimultaneousInsertionsGrowOutOfTheVisibleFortyPixelJoin() {
        var motion = new ArrayListMotion<Integer>();
        var order = Comparator.<Integer>naturalOrder();
        motion.update(List.of(0, 4), order, 0L, true);
        var active = List.of(0, 1, 2, 3, 4);
        motion.update(active, order, 0L, true);
        var rows = motion.update(active, order, 4_000_000L, true);
        float[] widths = {40, 140, 180, 150, 40};
        assertEquals(1F, LiteListWidths.animate(widths, rows, 16));
        float[] bottoms = new float[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            bottoms[i] = (row.offset() + row.height()) * 16F;
        }
        assertTrue(rows.get(2).height() * 16F < 0.03F);
        for (boolean right : List.of(false, true)) {
            var contour = LiteListContour.create(widths, bottoms, right, 8F);
            assertTrue(contour.width() >= 40F && contour.width() < 41F);
        }
    }

    @Test
    void singleInsertionUsesTheNarrowerJoinAndEndsUseTheirOnlyNeighbour() {
        float[] middle = {60, 180, 40};
        LiteListWidths.animate(middle, rows(1, 0.25F, 1), 16);
        assertArrayEquals(new float[]{60, 75, 40}, middle);
        float[] first = {180, 40};
        LiteListWidths.animate(first, rows(0.25F, 1), 16);
        assertArrayEquals(new float[]{75, 40}, first);
        float[] last = {40, 180};
        LiteListWidths.animate(last, rows(1, 0.25F), 16);
        assertArrayEquals(new float[]{40, 75}, last);
    }

    @Test
    void settlingOneNeighbourDoesNotSnapTheNextRowsWidth() {
        float[] before = {40, 180, 130, 200};
        float[] settled = before.clone();
        LiteListWidths.animate(before, rows(1, 0.9999F, 0.5F, 1), 16);
        LiteListWidths.animate(settled, rows(1, 1, 0.5F, 1), 16);
        assertEquals(settled[2], before[2], 0.01F);
    }

    @Test
    void anEntireListAppearingTogetherDoesNotTurnItsGlassOpaque() {
        float[] widths = new float[60], alphas = new float[60];
        Arrays.fill(widths, 180F);
        assertEquals(0F, LiteListWidths.animate(widths, rows(alphas), 16F));
        for (float width : widths) assertEquals(16F, width);
        Arrays.fill(widths, 180F);
        Arrays.fill(alphas, 0.02F);
        assertEquals(0.02F, LiteListWidths.animate(widths, rows(alphas), 16F));
    }

    private static List<ArrayListMotion.Row<Integer>> rows(float... alphas) {
        var rows = new ArrayList<ArrayListMotion.Row<Integer>>();
        for (float alpha : alphas) rows.add(new ArrayListMotion.Row<>(rows.size(), 0F, alpha, alpha));
        return rows;
    }
}
