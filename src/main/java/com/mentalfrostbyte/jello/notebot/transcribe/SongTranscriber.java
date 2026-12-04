package com.mentalfrostbyte.jello.notebot.transcribe;

import com.mentalfrostbyte.jello.notebot.NbsSong;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.DoubleConsumer;
import org.jspecify.annotations.Nullable;

/**
 * Makes a note block score out of a recording.
 *
 * <p>It is an approximation, not a transcription anyone checked: the strongest singable pitch is followed through the
 * song (a harmonic sum over a whitened spectrum, joined up with a Viterbi path so it does not jump about) and struck
 * whenever it changes or sounds again. With accompaniment it adds a bass line, folded into one octave, and a kick and
 * a snare where the recording hits. A clear instrumental line comes through well; a dense mix much less so.</p>
 *
 * <p>Given word-timed lyrics ({@link SungTiming}) the melody follows the singing instead: see {@link LyricGuide}.</p>
 *
 * <p>The score has one song tick per game tick, the finest a note block can be played.</p>
 */
public final class SongTranscriber {

    public static final int SAMPLE_RATE = 22_050;
    public static final int TICKS_PER_SECOND = 20;

    /** NBS instrument ids. */
    public static final int HARP = 0;
    public static final int BASS = 1;
    public static final int KICK = 2;
    public static final int SNARE = 3;

    /** The NBS key of a note block's lowest pitch, and the MIDI notes that pitch is on the harp and the bass. */
    private static final int LOWEST_KEY = 33;
    private static final int HARP_LOWEST = 54;
    private static final int HARP_HIGHEST = HARP_LOWEST + 24;
    private static final int BASS_LOWEST = 30;
    /** The bass line is folded into this octave, so it needs few blocks. */
    private static final int BASS_FOLD = 36;
    private static final int DRUM_KEY = 45;

    static final int MELODY_LOW = 55;
    private static final int MELODY_HIGH = 84;
    private static final int BASS_LOW = 28;
    private static final int BASS_HIGH = 52;

    private static final int LONG_WINDOW = 4096;
    private static final int BASS_WINDOW = 8192;
    private static final int SHORT_WINDOW = 1024;

    // The path's costs, in units of the song's loud-frame salience.
    private static final double REST_SCORE = 0.34;
    private static final double CHANGE_COST = 0.16;
    private static final double PER_SEMITONE_COST = 0.018;
    private static final double REST_COST = 0.10;

    /** What became of the lyrics given to {@link #transcribe}. */
    public enum Guide {
        /** None were given. */
        NONE,
        /** The melody follows them. */
        FOLLOWED,
        /** Their times do not fit the recording, so it was transcribed without them. */
        MISFIT
    }

    /** A score, and whether lyrics led to it. */
    public record Score(NbsSong song, Guide guide) {
    }

    private SongTranscriber() {
    }

    /**
     * @param samples       mono, at {@link #SAMPLE_RATE}, -1 to 1
     * @param accompaniment adds bass and drums to the melody
     * @param progress      told how far along the work is, 0 to 1
     * @throws IllegalArgumentException if the recording is shorter than a second or no melody can be made out
     */
    public static NbsSong transcribe(
        final float[] samples, final String name, final boolean accompaniment, final DoubleConsumer progress
    ) {
        return transcribe(samples, name, accompaniment, null, progress).song();
    }

    /**
     * As {@link #transcribe(float[], String, boolean, DoubleConsumer)}, following the singing where {@code lyrics} say
     * when it is.
     */
    public static Score transcribe(
        final float[] samples, final String name, final boolean accompaniment, final @Nullable SungTiming lyrics,
        final DoubleConsumer progress
    ) {
        int frames = (int) ((long) samples.length * TICKS_PER_SECOND / SAMPLE_RATE);
        if (frames < TICKS_PER_SECOND) {
            throw new IllegalArgumentException("The recording is shorter than a second");
        }
        Onsets onsets = onsets(samples, frames);
        progress.accept(0.15);

        float[][] melody = salience(samples, frames, LONG_WINDOW, MELODY_LOW, MELODY_HIGH, 8,
            value -> progress.accept(0.15 + 0.5 * value));
        boolean[] quiet = quiet(samples, frames);
        int[] path = follow(melody, quiet);
        List<int[]> struck = strikes(path, melody, onsets.tonal);
        Guide guide = Guide.NONE;
        if (lyrics != null) {
            guide = Guide.MISFIT;
            List<int[]> words = LyricGuide.place(lyrics, onsets.tonal, melody);
            if (words != null) {
                List<int[]> sung = LyricGuide.sing(words, melody, quiet);
                if (!sung.isEmpty()) {
                    struck = LyricGuide.withInterludes(sung, words, struck, frames);
                    guide = Guide.FOLLOWED;
                }
            }
        }
        if (struck.isEmpty()) {
            throw new IllegalArgumentException("No melody could be made out");
        }
        fitToHarp(struck);
        progress.accept(0.7);

        Map<Integer, List<NbsSong.Note>> notes = new TreeMap<>();
        for (int[] note : struck) {
            add(notes, note[0], HARP, note[1] - HARP_LOWEST + LOWEST_KEY);
        }
        if (accompaniment) {
            float[][] bass = salience(samples, frames, BASS_WINDOW, BASS_LOW, BASS_HIGH, 6,
                value -> progress.accept(0.7 + 0.25 * value));
            addBass(notes, bass, quiet, onsets.low);
            addDrums(notes, onsets, quiet);
        }

        // The song starts with its first note rather than with the recording's lead-in.
        int first = notes.keySet().iterator().next();
        Map<Integer, List<NbsSong.Note>> shifted = new TreeMap<>();
        int last = 0;
        for (Map.Entry<Integer, List<NbsSong.Note>> entry : notes.entrySet()) {
            last = entry.getKey() - first;
            shifted.put(last, entry.getValue());
        }
        progress.accept(1.0);
        return new Score(new NbsSong(name, TICKS_PER_SECOND / 20.0, last, Collections.unmodifiableMap(shifted)), guide);
    }

    private static void add(final Map<Integer, List<NbsSong.Note>> notes, final int tick, final int instrument, final int key) {
        List<NbsSong.Note> at = notes.computeIfAbsent(tick, ignored -> new ArrayList<>());
        NbsSong.Note note = new NbsSong.Note(instrument, key);
        if (!at.contains(note)) {
            at.add(note);
        }
    }

    // ── Spectra ──────────────────────────────────────────────────────────────────

    /** The magnitudes of the window of {@code re.length} samples centred on {@code frame}. */
    private static void spectrum(
        final float[] samples, final int frame, final float[] window, final float[] re, final float[] im, final float[] out
    ) {
        int size = re.length;
        int start = (int) ((long) frame * SAMPLE_RATE / TICKS_PER_SECOND) - size / 2;
        for (int i = 0; i < size; i++) {
            int at = start + i;
            re[i] = at >= 0 && at < samples.length ? samples[at] * window[i] : 0.0F;
            im[i] = 0.0F;
        }
        Fft.transform(re, im);
        for (int k = 0; k < out.length; k++) {
            out[k] = (float) Math.sqrt(re[k] * re[k] + im[k] * im[k]) * (2.0F / size);
        }
    }

    private static float[] hann(final int size) {
        float[] window = new float[size];
        for (int i = 0; i < size; i++) {
            window[i] = (float) (0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / (size - 1)));
        }
        return window;
    }

    /**
     * How strongly each MIDI note from {@code low} to {@code high} sounds in every frame: the sum of the peaks at its
     * harmonics, after the broad floor of the spectrum (drums, noise) has been taken away.
     */
    private static float[][] salience(
        final float[] samples, final int frames, final int size, final int low, final int high, final int harmonics,
        final DoubleConsumer progress
    ) {
        float[] window = hann(size);
        float[] re = new float[size];
        float[] im = new float[size];
        int bins = size / 2;
        float[] magnitude = new float[bins];
        float[] peaks = new float[bins];
        double[] running = new double[bins + 1];
        double binHz = (double) SAMPLE_RATE / size;
        int radius = 24;

        int candidates = high - low + 1;
        int[][] from = new int[candidates][harmonics];
        int[][] to = new int[candidates][harmonics];
        for (int c = 0; c < candidates; c++) {
            double fundamental = 440.0 * Math.pow(2.0, (low + c - 69) / 12.0);
            for (int h = 0; h < harmonics; h++) {
                double at = fundamental * (h + 1) / binHz;
                int lo = (int) Math.round(at * Math.pow(2.0, -0.35 / 12.0));
                int hi = (int) Math.round(at * Math.pow(2.0, 0.35 / 12.0));
                from[c][h] = Math.min(lo, bins);
                to[c][h] = Math.min(hi, bins - 1);
            }
        }

        float[][] salience = new float[frames][candidates];
        for (int t = 0; t < frames; t++) {
            spectrum(samples, t, window, re, im, magnitude);
            for (int k = 0; k < bins; k++) {
                magnitude[k] = (float) Math.sqrt(magnitude[k]);
                running[k + 1] = running[k] + magnitude[k];
            }
            for (int k = 0; k < bins; k++) {
                int a = Math.max(0, k - radius);
                int b = Math.min(bins, k + radius + 1);
                peaks[k] = (float) Math.max(0.0, magnitude[k] - (running[b] - running[a]) / (b - a));
            }
            for (int c = 0; c < candidates; c++) {
                float sum = 0.0F;
                float weight = 1.0F;
                float fundamental = 0.0F;
                for (int h = 0; h < harmonics; h++) {
                    float peak = 0.0F;
                    for (int k = from[c][h]; k <= to[c][h]; k++) {
                        peak = Math.max(peak, peaks[k]);
                    }
                    if (h == 0) {
                        fundamental = peak;
                    }
                    sum += weight * peak;
                    weight *= 0.78F;
                }
                // A note with nothing at its own frequency is usually the octave below a real one.
                salience[t][c] = fundamental > 0.0F ? sum : sum * 0.4F;
            }
            if ((t & 127) == 0) {
                progress.accept((double) t / frames);
            }
        }
        return salience;
    }

    /** The frames too quiet to hold a note. */
    private static boolean[] quiet(final float[] samples, final int frames) {
        float[] loudness = new float[frames];
        int width = SAMPLE_RATE / TICKS_PER_SECOND;
        for (int t = 0; t < frames; t++) {
            double sum = 0.0;
            int start = (int) ((long) t * SAMPLE_RATE / TICKS_PER_SECOND);
            for (int i = start; i < Math.min(samples.length, start + width); i++) {
                sum += samples[i] * samples[i];
            }
            loudness[t] = (float) Math.sqrt(sum / width);
        }
        float loud = percentile(loudness, 0.9);
        boolean[] quiet = new boolean[frames];
        for (int t = 0; t < frames; t++) {
            quiet[t] = loudness[t] <= Math.max(0.002F, loud * 0.07F);
        }
        return quiet;
    }

    static float percentile(final float[] values, final double at) {
        float[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[(int) Math.min(sorted.length - 1, Math.round(at * (sorted.length - 1)))];
    }

    static float loudSalience(final float[][] salience) {
        float[] best = new float[salience.length];
        for (int t = 0; t < salience.length; t++) {
            for (float value : salience[t]) {
                best[t] = Math.max(best[t], value);
            }
        }
        return Math.max(1.0E-6F, percentile(best, 0.9));
    }

    // ── Melody ───────────────────────────────────────────────────────────────────

    /** The most plausible melody: a MIDI note per frame, or -1 for a rest. */
    static int[] follow(final float[][] salience, final boolean[] quiet) {
        int frames = salience.length;
        int pitches = salience[0].length;
        int rest = pitches;
        float reference = loudSalience(salience);
        double[] score = new double[pitches + 1];
        double[] next = new double[pitches + 1];
        byte[][] back = new byte[frames][pitches + 1];
        for (int t = 0; t < frames; t++) {
            int bestPitch = 0;
            for (int p = 1; p < pitches; p++) {
                if (score[p] > score[bestPitch]) {
                    bestPitch = p;
                }
            }
            for (int s = 0; s <= pitches; s++) {
                double gained;
                if (s == rest) {
                    gained = quiet[t] ? 1.0 : REST_SCORE;
                } else {
                    int midi = MELODY_LOW + s;
                    double register = midi < 60 || midi > 79 ? 0.92 : 1.0; // where tunes usually are
                    gained = quiet[t] ? 0.0 : Math.min(1.5, salience[t][s] / reference) * register;
                }
                double from = score[s];
                int source = s;
                if (s == rest) {
                    if (score[bestPitch] - REST_COST > from) {
                        from = score[bestPitch] - REST_COST;
                        source = bestPitch;
                    }
                } else {
                    for (int p = 0; p < pitches; p++) {
                        double moved = score[p] - CHANGE_COST - PER_SEMITONE_COST * Math.min(12, Math.abs(p - s));
                        if (p != s && moved > from) {
                            from = moved;
                            source = p;
                        }
                    }
                    if (score[rest] - REST_COST > from) {
                        from = score[rest] - REST_COST;
                        source = rest;
                    }
                }
                next[s] = from + gained;
                back[t][s] = (byte) source;
            }
            double[] swap = score;
            score = next;
            next = swap;
        }
        int state = 0;
        for (int s = 1; s <= pitches; s++) {
            if (score[s] > score[state]) {
                state = s;
            }
        }
        int[] path = new int[frames];
        for (int t = frames - 1; t >= 0; t--) {
            path[t] = state == rest ? -1 : MELODY_LOW + state;
            state = back[t][state];
        }
        // A note heard for a single frame is a flicker between two others.
        for (int t = 1; t + 1 < frames; t++) {
            if (path[t] >= 0 && path[t - 1] != path[t] && path[t + 1] != path[t]) {
                path[t] = path[t - 1];
            }
        }
        return path;
    }

    /** Where the melody is struck, as {tick, MIDI note}: each new note, and a held pitch that sounds again. */
    private static List<int[]> strikes(final int[] path, final float[][] salience, final boolean[] onset) {
        List<int[]> notes = new ArrayList<>();
        int last = -100;
        for (int t = 0; t < path.length; t++) {
            if (path[t] < 0) {
                continue;
            }
            boolean changed = t == 0 || path[t - 1] != path[t];
            // A hit under a held note is not the note again: its own pitch has to come up with it.
            boolean again = !changed && onset[t] && t - last >= 3
                && salience[Math.min(path.length - 1, t + 2)][path[t] - MELODY_LOW]
                    > 1.15F * salience[Math.max(0, t - 2)][path[t] - MELODY_LOW];
            if (!changed && !again) {
                continue;
            }
            // The long window smears a change over a few frames; the short one says when it was hit.
            int at = t;
            if (changed) {
                for (int off = 0; off <= 2; off++) {
                    if (t - off >= 0 && onset[t - off]) {
                        at = t - off;
                        break;
                    }
                    if (t + off < onset.length && onset[t + off]) {
                        at = t + off;
                        break;
                    }
                }
            }
            if (at - last >= 2) {
                notes.add(new int[] {at, path[t]});
                last = at;
            }
        }
        return notes;
    }

    /** Moves the melody by whole octaves into the harp's two, then tidies stray notes into the song's key. */
    private static void fitToHarp(final List<int[]> notes) {
        int bestShift = 0;
        int bestInside = -1;
        for (int shift : new int[] {0, -12, 12, -24, 24}) {
            int inside = 0;
            for (int[] note : notes) {
                if (note[1] + shift >= HARP_LOWEST && note[1] + shift <= HARP_HIGHEST) {
                    inside++;
                }
            }
            if (inside > bestInside) {
                bestInside = inside;
                bestShift = shift;
            }
        }
        int[] heard = new int[12];
        for (int[] note : notes) {
            note[1] += bestShift;
            while (note[1] < HARP_LOWEST) {
                note[1] += 12;
            }
            while (note[1] > HARP_HIGHEST) {
                note[1] -= 12;
            }
            heard[note[1] % 12]++;
        }
        int key = 0;
        int covered = -1;
        for (int root = 0; root < 12; root++) {
            int sum = 0;
            for (int step : new int[] {0, 2, 4, 5, 7, 9, 11}) {
                sum += heard[(root + step) % 12];
            }
            if (sum > covered) {
                covered = sum;
                key = root;
            }
        }
        boolean[] scale = new boolean[12];
        for (int step : new int[] {0, 2, 4, 5, 7, 9, 11}) {
            scale[(key + step) % 12] = true;
        }
        // Only notes that hardly ever occur are taken for mistakes; a song's own accidentals are left alone.
        for (int[] note : notes) {
            int pitchClass = note[1] % 12;
            if (!scale[pitchClass] && heard[pitchClass] < notes.size() * 0.04) {
                note[1] += note[1] > HARP_LOWEST ? -1 : 1;
            }
        }
    }

    // ── Accompaniment ────────────────────────────────────────────────────────────

    private static void addBass(
        final Map<Integer, List<NbsSong.Note>> notes, final float[][] salience, final boolean[] quiet, final boolean[] onset
    ) {
        float reference = loudSalience(salience);
        int last = -100;
        for (int t = 0; t < salience.length; t++) {
            if (!onset[t] || t - last < 4) {
                continue;
            }
            // Read a little after the hit, where the long window holds mostly the new note.
            int read = Math.min(salience.length - 1, t + 3);
            if (quiet[read]) {
                continue;
            }
            int best = 0;
            for (int c = 1; c < salience[read].length; c++) {
                if (salience[read][c] > salience[read][best]) {
                    best = c;
                }
            }
            if (salience[read][best] < reference * 0.4F) {
                continue;
            }
            int midi = BASS_FOLD + Math.floorMod(BASS_LOW + best - BASS_FOLD, 12);
            add(notes, t, BASS, midi - BASS_LOWEST + LOWEST_KEY);
            last = t;
        }
    }

    private static void addDrums(
        final Map<Integer, List<NbsSong.Note>> notes, final Onsets onsets, final boolean[] quiet
    ) {
        int lastKick = -100;
        int lastSnare = -100;
        for (int t = 0; t < quiet.length; t++) {
            if (quiet[t]) {
                continue;
            }
            if (onsets.noise[t] && t - lastSnare >= 4) {
                add(notes, t, SNARE, DRUM_KEY);
                lastSnare = t;
            } else if (onsets.kick[t] && t - lastKick >= 4) {
                add(notes, t, KICK, DRUM_KEY);
                lastKick = t;
            }
        }
    }

    // ── Onsets ───────────────────────────────────────────────────────────────────

    /** The frames where something is hit: in the melody's range, down low, in the kick's band, and as noise. */
    private record Onsets(boolean[] tonal, boolean[] low, boolean[] kick, boolean[] noise) {
    }

    private static Onsets onsets(final float[] samples, final int frames) {
        float[] window = hann(SHORT_WINDOW);
        float[] re = new float[SHORT_WINDOW];
        float[] im = new float[SHORT_WINDOW];
        int bins = SHORT_WINDOW / 2;
        float[] now = new float[bins];
        float[] before = new float[bins];
        float[] tonal = new float[frames];
        float[] low = new float[frames];
        float[] kick = new float[frames];
        float[] high = new float[frames];
        float[] flatness = new float[frames];
        for (int t = 0; t < frames; t++) {
            spectrum(samples, t, window, re, im, now);
            for (int k = 0; k < bins; k++) {
                now[k] = (float) Math.sqrt(now[k]);
            }
            tonal[t] = rise(now, before, bin(180), bin(4000));
            low[t] = rise(now, before, bin(35), bin(220));
            kick[t] = rise(now, before, bin(35), bin(110));
            high[t] = rise(now, before, bin(2000), bin(9000));
            double logs = 0.0;
            double sum = 0.0;
            for (int k = bin(2000); k <= bin(9000); k++) {
                double power = (double) now[k] * now[k] + 1.0E-9;
                logs += Math.log(power);
                sum += power;
            }
            int count = bin(9000) - bin(2000) + 1;
            flatness[t] = (float) (Math.exp(logs / count) / (sum / count));
            float[] swap = before;
            before = now;
            now = swap;
        }
        boolean[] noise = peaks(high, 2.0F);
        for (int t = 0; t < frames; t++) {
            // Noise, and mostly up high: the attack of a note spills a little up there too, but far more below.
            noise[t] &= flatness[t] > 0.2F && high[t] > 0.5F * tonal[t];
        }
        return new Onsets(peaks(tonal, 1.5F), peaks(low, 1.7F), peaks(kick, 2.2F), noise);
    }

    private static int bin(final int hz) {
        return Math.max(1, Math.min(SHORT_WINDOW / 2 - 1, Math.round(hz * (float) SHORT_WINDOW / SAMPLE_RATE)));
    }

    private static float rise(final float[] now, final float[] before, final int from, final int to) {
        float sum = 0.0F;
        for (int k = from; k <= to; k++) {
            sum += Math.max(0.0F, now[k] - before[k]);
        }
        return sum;
    }

    /** The local maxima of {@code flux} that stand {@code ratio} above their surroundings and are not mere ripples. */
    private static boolean[] peaks(final float[] flux, final float ratio) {
        // The size of a real hit, even in a song that has few of them.
        float strong = percentile(flux, 0.99);
        boolean[] found = new boolean[flux.length];
        for (int t = 0; t < flux.length; t++) {
            double sum = 0.0;
            int from = Math.max(0, t - 12);
            int to = Math.min(flux.length - 1, t + 12);
            for (int i = from; i <= to; i++) {
                sum += flux[i];
            }
            boolean top = true;
            for (int i = Math.max(0, t - 2); i <= Math.min(flux.length - 1, t + 2); i++) {
                top &= flux[t] >= flux[i];
            }
            found[t] = top && flux[t] > ratio * (float) (sum / (to - from + 1)) && flux[t] > Math.max(0.5F, strong * 0.25F);
        }
        return found;
    }
}
