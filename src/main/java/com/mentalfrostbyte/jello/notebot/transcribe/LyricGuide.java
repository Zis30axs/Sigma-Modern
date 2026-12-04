package com.mentalfrostbyte.jello.notebot.transcribe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Follows the singing, where word-timed lyrics say when it is: a note for each sung word, at its time, with the pitch
 * that sounds during the word but not in the unsung moments around it (that much is the accompaniment). Between words
 * nothing is added, and where nobody sings for a while the line heard without lyrics stays.
 *
 * <p>The lyrics carry no pitch: it is still picked out of the mix, only with a much better idea of where to look.</p>
 */
final class LyricGuide {

    private static final int FRAME_MS = 1000 / SongTranscriber.TICKS_PER_SECOND;
    /** This long without a word is an instrumental stretch. */
    private static final int INTERLUDE = 50;
    /** The frames after a word that its voice still rings in. */
    private static final int TAIL = 4;
    /** How far to either side of a word the accompaniment is listened for. */
    private static final int AROUND = 80;
    private static final int ENOUGH_BEHIND = 6;
    /** What counts as the accompaniment's level of a pitch: this far up its unsung frames, so arpeggios count too. */
    private static final double BEHIND_AT = 0.75;
    private static final float BEHIND_WEIGHT = 0.8F;
    private static final double PER_SEMITONE_COST = 0.012;
    /** A word this long may be sung to more than one note, each held at least {@link #TURN} frames. */
    private static final int LONG_WORD = 16;
    private static final int TURN = 6;

    private static final int FEWEST_WORDS = 8;
    /** How far another service's times are moved to fit the audio, and how much better that must fit to be done. */
    private static final int REACH = 12;
    private static final int NUDGE = 6; // when they are already known to be close
    private static final double WORTH_MOVING = 1.01;
    /** How much more often than anywhere else a word must begin on something heard to begin. */
    private static final double ABOVE_CHANCE = 0.12;

    private LyricGuide() {
    }

    /**
     * The frames {@code {from, to}} of each word, or null when this timing cannot be of this recording: too few words
     * land inside it, or (for times with nothing known about them) they begin on onsets no more often than chance would.
     */
    static @Nullable List<int[]> place(final SungTiming timing, final boolean[] onset, final float[][] salience) {
        int frames = salience.length;
        List<SungTiming.Word> words = timing.words().stream()
            .sorted(Comparator.comparingLong(SungTiming.Word::startMs)).toList();
        long outside = words.stream().filter(word -> frame(word.startMs()) >= frames).count();
        if (words.size() - outside < FEWEST_WORDS || outside * 10 > words.size()) {
            return null;
        }
        int shift = 0;
        if (timing.basis() != SungTiming.Basis.SAME) {
            boolean close = timing.basis() == SungTiming.Basis.CLOSE;
            double onsets = 0.0;
            float[][] changing = changing(salience);
            double unmoved = oneNoteAWord(words, changing, 0);
            double best = unmoved;
            for (int away = 0; away <= (close ? NUDGE : REACH); away++) {
                for (int moved : new int[] {-away, away}) {
                    onsets = Math.max(onsets, onOnsets(words, onset, moved));
                    // Where to move them is told better by each word then holding one note than by onsets, which a
                    // steady beat offers at every step.
                    double fit = oneNoteAWord(words, changing, moved);
                    if (fit > best && fit > unmoved * WORTH_MOVING) {
                        best = fit;
                        shift = moved;
                    }
                }
            }
            double anywhere = chance(words, onset);
            // The fewer the words, the further luck alone can carry the best of all those shifts.
            double luck = 3.0 * Math.sqrt(anywhere * (1.0 - anywhere) / words.size());
            if (!close && onsets < anywhere + Math.max(ABOVE_CHANCE, luck)) {
                return null;
            }
        }

        List<int[]> placed = new ArrayList<>();
        for (int i = 0; i < words.size(); i++) {
            int from = frame(words.get(i).startMs()) + shift;
            if (from < 0 || from >= frames - 1) {
                continue;
            }
            int to = Math.min(frames, end(words, i) + shift);
            // Words faster than a note block can be struck share the note already there.
            if (!placed.isEmpty() && from - placed.getLast()[0] < 2) {
                placed.getLast()[1] = Math.max(placed.getLast()[1], to);
                continue;
            }
            placed.add(new int[] {from, to});
        }
        return placed;
    }

    private static int frame(final long ms) {
        return (int) Math.floorDiv(ms + FRAME_MS / 2, FRAME_MS);
    }

    /** The frame word {@code i} is over by: when it says, but not past the next word, and two frames at the least. */
    private static int end(final List<SungTiming.Word> words, final int i) {
        SungTiming.Word word = words.get(i);
        int end = frame(word.startMs() + word.durationMs());
        if (i + 1 < words.size()) {
            end = Math.min(end, frame(words.get(i + 1).startMs()));
        }
        return Math.max(end, frame(word.startMs()) + 2);
    }

    /** What of each pitch stands above its own level of the seconds around: notes coming and going, not what holds. */
    private static float[][] changing(final float[][] salience) {
        int frames = salience.length;
        float[][] above = new float[frames][salience[0].length];
        for (int p = 0; p < salience[0].length; p++) {
            double[] running = new double[frames + 1];
            for (int t = 0; t < frames; t++) {
                running[t + 1] = running[t] + salience[t][p];
            }
            for (int t = 0; t < frames; t++) {
                int from = Math.max(0, t - AROUND / 2);
                int to = Math.min(frames, t + AROUND / 2 + 1);
                above[t][p] = (float) Math.max(0.0, salience[t][p] - (running[to] - running[from]) / (to - from));
            }
        }
        return above;
    }

    /**
     * The strength of the strongest pitch across each word, on average, with the times moved by {@code shift} frames:
     * highest when each stretch holds one note rather than the end of one and the start of the next.
     */
    private static double oneNoteAWord(final List<SungTiming.Word> words, final float[][] salience, final int shift) {
        double sum = 0.0;
        for (int i = 0; i < words.size(); i++) {
            int from = frame(words.get(i).startMs()) + shift;
            int to = end(words, i) + shift;
            if (from < 0 || to > salience.length) {
                continue;
            }
            double strongest = 0.0;
            for (int p = 0; p < salience[0].length; p++) {
                double held = 0.0;
                for (int t = from; t < to; t++) {
                    held += salience[t][p];
                }
                strongest = Math.max(strongest, held / (to - from));
            }
            sum += strongest;
        }
        return sum / words.size();
    }

    /** The share of words that begin within a frame of an onset, with their times moved by {@code shift} frames. */
    private static double onOnsets(final List<SungTiming.Word> words, final boolean[] onset, final int shift) {
        int on = 0;
        for (SungTiming.Word word : words) {
            if (near(onset, frame(word.startMs()) + shift)) {
                on++;
            }
        }
        return (double) on / words.size();
    }

    /** The share of all frames, across the sung part of the song, that are within a frame of an onset. */
    private static double chance(final List<SungTiming.Word> words, final boolean[] onset) {
        int from = Math.max(0, frame(words.getFirst().startMs()));
        int to = Math.min(onset.length, frame(words.getLast().startMs()) + 1);
        int on = 0;
        for (int t = from; t < to; t++) {
            if (near(onset, t)) {
                on++;
            }
        }
        return to > from ? (double) on / (to - from) : 1.0;
    }

    private static boolean near(final boolean[] onset, final int at) {
        for (int t = Math.max(0, at - 1); t <= Math.min(onset.length - 1, at + 1); t++) {
            if (onset[t]) {
                return true;
            }
        }
        return false;
    }

    /** The sung line as {tick, MIDI note}. */
    static List<int[]> sing(final List<int[]> words, final float[][] salience, final boolean[] quiet) {
        int frames = salience.length;
        int pitches = salience[0].length;
        boolean[] voiced = new boolean[frames];
        for (int[] word : words) {
            Arrays.fill(voiced, word[0], Math.min(frames, word[1] + TAIL), true);
        }
        float reference = SongTranscriber.loudSalience(salience);

        // For each word that can be heard, what sounds in it beyond what also sounds around it.
        List<int[]> heard = new ArrayList<>();
        List<float[][]> own = new ArrayList<>();
        for (int[] word : words) {
            if (allQuiet(quiet, word[0], word[1])) {
                continue;
            }
            float[] behind = behind(salience, voiced, quiet, word[0], word[1]);
            float[][] left = new float[word[1] - word[0]][pitches];
            for (int t = word[0]; t < word[1]; t++) {
                for (int p = 0; p < pitches; p++) {
                    left[t - word[0]][p] = Math.max(0.0F, salience[t][p] - BEHIND_WEIGHT * behind[p]);
                }
            }
            heard.add(word);
            own.add(left);
        }
        if (heard.isEmpty()) {
            return List.of();
        }

        // One pitch a word, joined up so the line does not leap between octaves for nothing.
        double[] score = new double[pitches];
        int[][] back = new int[heard.size()][pitches];
        for (int i = 0; i < heard.size(); i++) {
            float[][] left = own.get(i);
            int skip = left.length >= 4 ? 1 : 0; // the consonant it begins with has no pitch
            double[] next = new double[pitches];
            for (int p = 0; p < pitches; p++) {
                double sum = 0.0;
                for (int t = skip; t < left.length; t++) {
                    sum += Math.min(1.5F, left[t][p] / reference);
                }
                int midi = SongTranscriber.MELODY_LOW + p;
                double gained = sum / (left.length - skip) * (midi < 60 || midi > 79 ? 0.92 : 1.0);
                double from = i == 0 ? 0.0 : -Double.MAX_VALUE;
                for (int q = 0; i > 0 && q < pitches; q++) {
                    double moved = score[q] - PER_SEMITONE_COST * Math.min(12, Math.abs(p - q));
                    if (moved > from) {
                        from = moved;
                        back[i][p] = q;
                    }
                }
                next[p] = from + gained;
            }
            score = next;
        }
        int state = 0;
        for (int p = 1; p < pitches; p++) {
            if (score[p] > score[state]) {
                state = p;
            }
        }
        int[] chosen = new int[heard.size()];
        for (int i = heard.size() - 1; i >= 0; i--) {
            chosen[i] = state;
            state = back[i][state];
        }

        List<int[]> notes = new ArrayList<>();
        for (int i = 0; i < heard.size(); i++) {
            int[] word = heard.get(i);
            int midi = SongTranscriber.MELODY_LOW + chosen[i];
            notes.add(new int[] {word[0], midi});
            if (word[1] - word[0] >= LONG_WORD) {
                turns(notes, own.get(i), word[0], midi);
            }
        }
        return notes;
    }

    /** The further notes of a long word: where the pitch moves and stays. */
    private static void turns(final List<int[]> notes, final float[][] left, final int start, final int first) {
        int[] path = SongTranscriber.follow(left, new boolean[left.length]);
        int sung = first;
        int t = TURN;
        while (t < path.length) {
            int end = t;
            while (end < path.length && path[end] == path[t]) {
                end++;
            }
            // The same note an octave off is the pick of harmonics wavering, not the singer moving.
            if (path[t] >= 0 && Math.floorMod(path[t] - sung, 12) != 0 && end - t >= TURN) {
                sung = path[t];
                notes.add(new int[] {start + t, sung});
            }
            t = end;
        }
    }

    private static boolean allQuiet(final boolean[] quiet, final int from, final int to) {
        for (int t = from; t < to; t++) {
            if (!quiet[t]) {
                return false;
            }
        }
        return true;
    }

    /** The level of every pitch in the unsung frames around a word; nothing when there are too few to tell. */
    private static float[] behind(
        final float[][] salience, final boolean[] voiced, final boolean[] quiet, final int from, final int to
    ) {
        List<float[]> unsung = new ArrayList<>();
        for (int t = Math.max(0, from - AROUND); t < Math.min(salience.length, to + AROUND); t++) {
            if (!voiced[t] && !quiet[t]) {
                unsung.add(salience[t]);
            }
        }
        float[] level = new float[salience[0].length];
        if (unsung.size() < ENOUGH_BEHIND) {
            return level;
        }
        float[] values = new float[unsung.size()];
        for (int p = 0; p < level.length; p++) {
            for (int i = 0; i < values.length; i++) {
                values[i] = unsung.get(i)[p];
            }
            level[p] = SongTranscriber.percentile(values, BEHIND_AT);
        }
        return level;
    }

    /** {@code sung} with the notes of {@code played} put back wherever nobody sings for a while. */
    static List<int[]> withInterludes(
        final List<int[]> sung, final List<int[]> words, final List<int[]> played, final int frames
    ) {
        List<int[]> merged = new ArrayList<>(sung);
        int free = 0; // where the last word has rung out
        for (int i = 0; i <= words.size(); i++) {
            int next = i < words.size() ? words.get(i)[0] : frames;
            if (next - free >= INTERLUDE) {
                for (int[] note : played) {
                    if (note[0] >= free && note[0] < next - 1) {
                        merged.add(new int[] {note[0], note[1]});
                    }
                }
            }
            if (i < words.size()) {
                free = words.get(i)[1] + TAIL;
            }
        }
        merged.sort(Comparator.comparingInt(note -> note[0]));
        return merged;
    }
}
