package com.mentalfrostbyte.jello.notebot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;

/**
 * Which note blocks a song needs, and which of the blocks at hand should become which note.
 *
 * <p>After the scanner and tuning stage of LiquidBounce's Notebot (GPL-3.0, Copyright (c) 2015 - 2026 CCBlueX).</p>
 */
public final class NotePlan {

    private NotePlan() {
    }

    /**
     * How many blocks each note of {@code song} needs: one, or - when blocks are not reused - as many as are struck
     * together on its busiest song tick.
     */
    public static Map<NoteKey, Integer> requirements(final NbsSong song, final boolean pianoOnly, final boolean reuse) {
        Map<NoteKey, Integer> needed = new LinkedHashMap<>();
        for (List<NbsSong.Note> struck : song.notes().values()) {
            Map<NoteKey, Integer> together = new LinkedHashMap<>();
            for (NbsSong.Note note : struck) {
                together.merge(NoteKey.of(note, pianoOnly), 1, Integer::sum);
            }
            together.forEach((key, count) -> needed.merge(key, reuse ? 1 : count, Math::max));
        }
        return needed;
    }

    public static Map<NoteBlockInstrument, Integer> perInstrument(final Map<NoteKey, Integer> requirements) {
        Map<NoteBlockInstrument, Integer> totals = new EnumMap<>(NoteBlockInstrument.class);
        requirements.forEach((key, count) -> totals.merge(key.instrument(), count, Integer::sum));
        return totals;
    }

    /**
     * Hands every needed note its blocks. Blocks that already sound right keep their note; each remaining note then
     * takes the block of its instrument that is the fewest clicks away.
     *
     * @param pitch what a block sounds like now
     * @throws IllegalArgumentException if an instrument has fewer blocks than the notes need
     */
    public static <B> Map<NoteKey, List<B>> assign(
        final Map<NoteKey, Integer> requirements,
        final Map<NoteBlockInstrument, ? extends List<B>> blocks,
        final ToIntFunction<B> pitch
    ) {
        Map<NoteBlockInstrument, List<B>> free = new EnumMap<>(NoteBlockInstrument.class);
        blocks.forEach((instrument, list) -> free.put(instrument, new ArrayList<>(list)));

        List<NoteKey> wanted = new ArrayList<>();
        requirements.forEach((key, count) -> {
            for (int i = 0; i < count; i++) {
                wanted.add(key);
            }
        });
        wanted.sort(Comparator.comparing(NoteKey::instrument).thenComparingInt(NoteKey::pitch));

        Map<NoteKey, List<B>> assigned = new LinkedHashMap<>();
        List<NoteKey> unmatched = new ArrayList<>();
        for (NoteKey key : wanted) {
            List<B> candidates = free.getOrDefault(key.instrument(), List.of());
            int exact = -1;
            for (int i = 0; i < candidates.size() && exact < 0; i++) {
                if (pitch.applyAsInt(candidates.get(i)) == key.pitch()) {
                    exact = i;
                }
            }
            if (exact < 0) {
                unmatched.add(key);
            } else {
                assigned.computeIfAbsent(key, ignored -> new ArrayList<>()).add(candidates.remove(exact));
            }
        }
        for (NoteKey key : unmatched) {
            List<B> candidates = free.getOrDefault(key.instrument(), List.of());
            if (candidates.isEmpty()) {
                throw new IllegalArgumentException("Not enough " + key.instrument().getSerializedName() + " blocks");
            }
            int best = 0;
            for (int i = 1; i < candidates.size(); i++) {
                if (NoteKey.clicks(pitch.applyAsInt(candidates.get(i)), key.pitch())
                    < NoteKey.clicks(pitch.applyAsInt(candidates.get(best)), key.pitch())) {
                    best = i;
                }
            }
            assigned.computeIfAbsent(key, ignored -> new ArrayList<>()).add(candidates.remove(best));
        }
        return assigned;
    }
}
