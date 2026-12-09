package com.mentalfrostbyte.jello.gui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.Test;

class ArrayListMotionTest {
    private static final Comparator<String> BY_NAME = Comparator.naturalOrder();
    private static final long MS = 1_000_000L;

    @Test
    void firstFrameDisabledAnimationsAndResumedDrawingSnapToTheListedRows() {
        var motion = new ArrayListMotion<String>();
        var initial = motion.update(List.of("A", "C"), BY_NAME, 0L, true);
        assertEquals(1F, initial.get(1).offset());
        assertEquals(1F, initial.get(1).height());
        assertSame(initial, motion.update(List.of("A", "C"), BY_NAME, 10 * MS, true));
        assertEquals(0F, motion.update(List.of("A", "B", "C"), BY_NAME, 20 * MS, true).get(1).height());
        assertEquals(1F, motion.update(List.of("A", "B", "C"), BY_NAME, 21 * MS, false).get(1).height());
        motion.update(List.of("B"), BY_NAME, 22 * MS, true);
        assertEquals(List.of(new ArrayListMotion.Row<>("B", 0F, 1F, 1F)), motion.update(List.of("B"), BY_NAME, 300 * MS, true));
        motion.clear();
        assertEquals(1F, motion.update(List.of("C"), BY_NAME, 301 * MS, true).getFirst().height());
    }

    @Test
    void insertedRowExpandsInPlaceWithOneBounceAndPushesItsNeighbour() {
        var motion = new ArrayListMotion<String>();
        motion.update(List.of("A", "C"), BY_NAME, 0L, true);
        var active = List.of("A", "B", "C");
        float max = 0F;
        boolean settledBack = false;
        for (int time = 0; time <= 400; time += 5) {
            var rows = motion.update(active, BY_NAME, time * MS, true);
            var b = rows.get(1);
            assertEquals(1F, b.offset());
            assertEquals(1F + b.height(), rows.get(2).offset(), 0.00001F);
            assertTrue(b.alpha() >= 0F && b.alpha() <= 1F);
            if (b.height() < max) settledBack = true;
            if (settledBack) assertTrue(b.height() >= 1F && b.height() <= max);
            max = Math.max(max, b.height());
        }
        assertTrue(max > 1.15F && settledBack);
        assertEquals(1F, motion.update(active, BY_NAME, 401 * MS, true).get(1).height());
    }

    @Test
    void exitAndRapidReversalRemainContinuousAtDifferentFrameRates() {
        var at30 = new ArrayListMotion<String>();
        var at240 = new ArrayListMotion<String>();
        var shown = List.of("A");
        var hidden = List.<String>of();
        for (var motion : List.of(at30, at240)) {
            motion.update(hidden, BY_NAME, 0L, true);
            motion.update(shown, BY_NAME, 0L, true);
        }
        for (int t = 4; t < 100; t += 4) at240.update(shown, BY_NAME, t * MS, true);
        for (int t = 33; t < 100; t += 33) at30.update(shown, BY_NAME, t * MS, true);
        for (var motion : List.of(at30, at240)) {
            float before = motion.update(shown, BY_NAME, 100 * MS, true).getFirst().height();
            assertEquals(before, motion.update(hidden, BY_NAME, 100 * MS, true).getFirst().height());
        }
        for (int t = 104; t < 180; t += 4) at240.update(hidden, BY_NAME, t * MS, true);
        var mid = at30.update(hidden, BY_NAME, 180 * MS, true);
        assertEquals(mid, at240.update(hidden, BY_NAME, 180 * MS, true));
        assertEquals(mid, at30.update(shown, BY_NAME, 180 * MS, true));
        assertEquals(mid, at240.update(shown, BY_NAME, 180 * MS, true));
        for (int t = 184; t < 270; t += 4) at240.update(shown, BY_NAME, t * MS, true);
        assertEquals(at30.update(shown, BY_NAME, 270 * MS, true), at240.update(shown, BY_NAME, 270 * MS, true));
        at30.update(hidden, BY_NAME, 270 * MS, true);
        assertTrue(at30.update(hidden, BY_NAME, 501 * MS, true).isEmpty());
    }

    @Test
    void simultaneousChangesKeepAllVisibleRowsSorted() {
        var motion = new ArrayListMotion<String>();
        motion.update(List.of("A", "B", "C", "D"), BY_NAME, 0L, true);
        var replacement = List.of("A", "D", "E");
        var rows = motion.update(replacement, BY_NAME, MS, true);
        assertEquals(List.of("A", "B", "C", "D", "E"), rows.stream().map(ArrayListMotion.Row::entry).toList());
        assertEquals(3F, rows.get(3).offset());
        rows = motion.update(replacement, BY_NAME, 151 * MS, true);
        assertTrue(rows.get(3).offset() > 1F && rows.get(3).offset() < 3F);
        assertEquals(replacement, motion.update(replacement, BY_NAME, 301 * MS, true).stream().map(ArrayListMotion.Row::entry).toList());
    }

    @Test
    void eachReplacementSortsBothSidesOfTheSwappedRowUntilExitFinishes() {
        for (String leaving : List.of("B", "C")) {
            String entering = leaving.equals("B") ? "C" : "B";
            var motion = new ArrayListMotion<String>();
            motion.update(List.of("A", leaving, "D"), BY_NAME, 0L, true);
            var active = List.of("A", entering, "D");
            for (int millis : List.of(1, 81, 181)) {
                var rows = motion.update(active, BY_NAME, millis * MS, true);
                assertEquals(List.of("A", "B", "C", "D"), rows.stream().map(ArrayListMotion.Row::entry).toList());
            }
            var settled = motion.update(active, BY_NAME, 361 * MS, true);
            assertEquals(active, settled.stream().map(ArrayListMotion.Row::entry).toList());
        }
    }

    @Test
    void sortChangeAlsoReordersDepartingRowsWhenActiveMembershipStaysTheSame() {
        var motion = new ArrayListMotion<String>();
        motion.update(List.of("A", "B", "C"), BY_NAME, 0L, true);
        motion.update(List.of("B"), BY_NAME, MS, true);
        var descending = motion.update(List.of("B"), BY_NAME.reversed(), 21 * MS, true);
        assertEquals(List.of("C", "B", "A"), descending.stream().map(ArrayListMotion.Row::entry).toList());
    }

    @Test
    void equalObjectsWithDistinctIdentitiesNeverShareATrack() {
        String first = new String("same"), second = new String("same");
        var motion = new ArrayListMotion<String>();
        motion.update(List.of(first), BY_NAME, 0L, true);
        var rows = motion.update(List.of(second), BY_NAME, MS, true);
        assertEquals(2, rows.size());
        assertSame(second, rows.get(0).entry());
        assertEquals(0F, rows.get(0).height());
        assertSame(first, rows.get(1).entry());
        assertEquals(1F, rows.get(1).height());
    }
}
