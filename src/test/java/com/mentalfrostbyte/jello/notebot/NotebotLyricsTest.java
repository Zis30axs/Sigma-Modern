package com.mentalfrostbyte.jello.notebot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mentalfrostbyte.jello.music.Track;
import com.mentalfrostbyte.jello.music.lyrics.LyricsAgreement;
import com.mentalfrostbyte.jello.music.lyrics.LyricsParser;
import com.mentalfrostbyte.jello.notebot.transcribe.SongTranscriber;
import com.mentalfrostbyte.jello.notebot.transcribe.SungTiming;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Transcribing with word-timed lyrics to go by. All audio and lyrics here are made up. */
class NotebotLyricsTest {

    private static final int RATE = SongTranscriber.SAMPLE_RATE;

    @TempDir
    Path directory;

    @Test
    void wordsSungOnOneHeldPitchEachGetTheirNote() {
        float[] samples = new float[RATE * 6];
        voice(samples, 0.5, 4.8, 69, 0.3F); // one unbroken breath: nothing in the audio says where a word starts
        List<SungTiming.Word> words = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            words.add(new SungTiming.Word(500 + i * 600, 600));
        }

        List<int[]> heard = flatten(transcribe(samples, null).song());
        SongTranscriber.Score guided = transcribe(samples, new SungTiming(SungTiming.Basis.SAME, words));
        List<int[]> sung = flatten(guided.song());

        assertTrue(heard.size() <= 3, describe(heard));
        assertEquals(SongTranscriber.Guide.FOLLOWED, guided.guide());
        assertEquals(8, sung.size(), describe(sung));
        for (int i = 0; i < 8; i++) {
            assertEquals(i * 12, sung.get(i)[0], describe(sung));
            assertEquals(69 - 21, sung.get(i)[2], describe(sung));
        }
    }

    @Test
    void aLongWordGetsEveryNoteItIsSungToAndNoMore() {
        float[] samples = new float[RATE * 14];
        List<SungTiming.Word> words = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            double at = 0.5 + i * 1.5;
            voice(samples, at, 1.3, 69, 0.3F);
            words.add(new SungTiming.Word(Math.round(at * 1000), 1300));
        }
        // One more word, carried from G up to B.
        voice(samples, 12.5, 0.6, 67, 0.3F);
        voice(samples, 13.1, 0.6, 71, 0.3F);
        words.add(new SungTiming.Word(12_500, 1200));

        List<int[]> notes = flatten(transcribe(samples, new SungTiming(SungTiming.Basis.SAME, words)).song());

        assertEquals(10, notes.size(), describe(notes));
        for (int i = 0; i < 8; i++) {
            assertEquals(69 - 21, notes.get(i)[2], describe(notes));
        }
        assertEquals(67 - 21, notes.get(8)[2], describe(notes));
        assertEquals(71 - 21, notes.get(9)[2], describe(notes));
        assertTrue(Math.abs(notes.get(9)[0] - notes.get(8)[0] - 12) <= 2, describe(notes));
    }

    @Test
    void aVoiceUnderALouderChordIsStillTheTune() {
        // Three lines of four words, a second apart, over a chord that never stops and is louder than the voice. The
        // tune keeps off the chord's C, E and G, so a note on one of those is the chord's.
        int[] tune = {74, 77, 69, 71, 74, 69, 77, 71, 74, 69, 77, 71};
        float[] samples = new float[RATE * 14];
        for (int midi : new int[] {60, 64, 67}) {
            held(samples, 0.0, 14.0, midi, 0.2F);
        }
        List<SungTiming.Word> words = new ArrayList<>();
        for (int i = 0; i < tune.length; i++) {
            double at = 1.0 + i * 0.5 + i / 4 * 1.2;
            voice(samples, at, 0.45, tune[i], 0.17F);
            words.add(new SungTiming.Word(Math.round(at * 1000), 480));
        }

        List<int[]> sung = flatten(transcribe(samples, new SungTiming(SungTiming.Basis.SAME, words)).song());
        List<int[]> heard = flatten(transcribe(samples, null).song());

        int right = 0;
        for (int i = 0; i < tune.length; i++) {
            // The score starts with the first word, a second into the recording.
            long tick = Math.round(words.get(i).startMs() / 50.0) - 20;
            int pitch = tune[i];
            if (sung.stream().anyMatch(note -> note[0] == tick && Math.floorMod(note[2] + 21 - pitch, 12) == 0)) {
                right++;
            }
        }
        long ofTheTune = heard.stream().filter(note -> List.of(2, 5, 9, 11).contains(Math.floorMod(note[2] + 21, 12))).count();
        assertTrue(ofTheTune * 2 < heard.size(), "without lyrics the chord wins: " + describe(heard));
        assertTrue(right >= 10, right + " of " + tune.length + " in " + describe(sung));
    }

    @Test
    void aLongStretchWithoutWordsKeepsTheInstruments() {
        float[] samples = new float[RATE * 14];
        List<SungTiming.Word> words = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            voice(samples, 0.2 + i * 0.5, 0.45, 67 + i % 3, 0.3F);
            words.add(new SungTiming.Word(200 + i * 500, 480));
        }
        int[] solo = {72, 76, 77, 76, 72, 74};
        for (int i = 0; i < solo.length; i++) {
            tone(samples, 7.0 + i * 0.6, 0.5, solo[i], 0.35F);
        }

        List<int[]> notes = flatten(transcribe(samples, new SungTiming(SungTiming.Basis.SAME, words)).song());

        assertEquals(8, notes.stream().filter(note -> note[0] < 80).count(), describe(notes));
        List<int[]> after = notes.stream().filter(note -> note[0] >= 80).toList();
        assertEquals(solo.length, after.size(), describe(notes));
        for (int i = 0; i < solo.length; i++) {
            assertEquals(solo[i] - 21, after.get(i)[2], describe(notes));
        }
    }

    @Test
    void anotherCopysTimesAreMovedOntoTheAudio() {
        float[] samples = new float[RATE * 12];
        List<SungTiming.Word> late = new ArrayList<>();
        double[] at = {0.5, 1.0, 1.7, 2.1, 2.9, 3.6, 4.0, 4.8, 5.3, 6.2, 6.6, 7.5, 8.1, 8.5, 9.4, 10.0};
        for (int i = 0; i < at.length; i++) {
            tone(samples, at[i], 0.35, 65 + i * 5 % 12, 0.4F);
            late.add(new SungTiming.Word(Math.round(at[i] * 1000) + 350, 350));
        }

        SongTranscriber.Score score = transcribe(samples, new SungTiming(SungTiming.Basis.UNKNOWN, late));
        List<int[]> notes = flatten(score.song());

        assertEquals(SongTranscriber.Guide.FOLLOWED, score.guide());
        assertEquals(at.length, notes.size(), describe(notes));
        for (int i = 0; i < at.length; i++) {
            assertTrue(Math.abs(notes.get(i)[0] - Math.round((at[i] - at[0]) * 20)) <= 1, describe(notes));
            assertEquals(65 + i * 5 % 12 - 21, notes.get(i)[2], describe(notes));
        }
    }

    @Test
    void aSteadyBeatDoesNotHideHowFarOffTheTimesAre() {
        // A note every quarter second: moved by any whole number of them, every word still begins on an onset.
        int[] scale = {60, 62, 64, 65, 67, 69, 71, 72};
        float[] samples = new float[RATE * 11];
        int[] tune = new int[32];
        List<SungTiming.Word> late = new ArrayList<>();
        for (int i = 0; i < tune.length; i++) {
            tune[i] = scale[(i * 3 + i / 8) % scale.length];
            tone(samples, 1.0 + i * 0.25, 0.24, tune[i], 0.4F);
            late.add(new SungTiming.Word(1000 + i * 250 + 300, 250));
        }

        List<int[]> notes = flatten(transcribe(samples, new SungTiming(SungTiming.Basis.UNKNOWN, late)).song());

        assertEquals(tune.length, notes.size(), describe(notes));
        for (int i = 0; i < tune.length; i++) {
            assertEquals(tune[i] - 21, notes.get(i)[2], describe(notes));
        }
    }

    @Test
    void timesThatDoNotFitAreLeftAlone() {
        float[] samples = new float[RATE * 30];
        for (int i = 0; i < 40; i++) {
            tone(samples, 0.5 + i * 0.7, 0.4, 65 + i * 7 % 12, 0.4F);
        }
        Random random = new Random(7);
        List<SungTiming.Word> unrelated = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            unrelated.add(new SungTiming.Word(500 + i * 700 + random.nextInt(700), 300));
        }

        SongTranscriber.Score score = transcribe(samples, new SungTiming(SungTiming.Basis.UNKNOWN, unrelated));

        assertEquals(SongTranscriber.Guide.MISFIT, score.guide());
        assertEquals(transcribe(samples, null).song(), score.song());
        // Nor are the times of a song much longer than the recording.
        List<SungTiming.Word> beyond = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            beyond.add(new SungTiming.Word(500 + i * 2000, 300));
        }
        assertEquals(SongTranscriber.Guide.MISFIT, transcribe(samples, new SungTiming(SungTiming.Basis.SAME, beyond)).guide());
    }

    @Test
    void onlyWhatIsSungIsTimed() {
        // QQ Music names the song without NetEase's "(Remix)".
        Track track = new Track("netease:1", "Blue(Remix)", "Someone", "", "", 60_000L, null);
        String qrc = """
            [0,500]Blue - Someone(0,500)
            [500,500]词：(500,200)某人(700,300)
            [2000,900]Oh (2000,300), (2300,100)blue(2400,500)
            [3000,600]男：(3000,200)天(3200,400)
            """;

        SungTiming timing = LyricTimings.of(LyricsParser.qrc(qrc), track, SungTiming.Basis.UNKNOWN);

        assertEquals(List.of(2000L, 2400L, 3000L, 3200L), timing.words().stream().map(SungTiming.Word::startMs).toList());
        assertNull(LyricTimings.of(LyricsParser.lrc("[00:01.00]only line times"), track, SungTiming.Basis.SAME));
    }

    @Test
    void timesAlreadyKnownToBeCloseAreNudgedNotJudged() {
        float[] samples = new float[RATE * 12];
        List<SungTiming.Word> close = new ArrayList<>();
        double[] at = {0.5, 1.0, 1.7, 2.1, 2.9, 3.6, 4.0, 4.8, 5.3, 6.2, 6.6, 7.5, 8.1, 8.5, 9.4, 10.0};
        for (int i = 0; i < at.length; i++) {
            tone(samples, at[i], 0.35, 65 + i * 5 % 12, 0.4F);
            close.add(new SungTiming.Word(Math.round(at[i] * 1000) + 200, 350));
        }

        SongTranscriber.Score score = transcribe(samples, new SungTiming(SungTiming.Basis.CLOSE, close));
        List<int[]> notes = flatten(score.song());

        assertEquals(SongTranscriber.Guide.FOLLOWED, score.guide());
        assertEquals(at.length, notes.size(), describe(notes));
        for (int i = 0; i < at.length; i++) {
            assertEquals(65 + i * 5 % 12 - 21, notes.get(i)[2], describe(notes));
        }
    }

    @Test
    void lyricsThatKeepTimeWithNetEasesLinesAreTakenAndMoved() {
        StringBuilder lrc = new StringBuilder();
        StringBuilder qrc = new StringBuilder();
        StringBuilder other = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            int at = 10_000 + i * 4000;
            lrc.append(String.format("[00:%02d.00]line number %d%n", at / 1000, i));
            // The other copy runs 300 ms early; the third kind of lyrics keeps no steady difference at all.
            qrc.append(String.format("[%d,900]line number %d(%d,900)%n", at - 300, i, at - 300));
            other.append(String.format("[%d,900]line number %d(%d,900)%n", at - i * 1500, i, at - i * 1500));
        }

        LyricsAgreement.Result agreed = LyricsAgreement.compare(LyricsParser.lrc(lrc.toString()), LyricsParser.qrc(qrc.toString()));

        assertTrue(agreed.agrees());
        assertEquals(300L, agreed.offsetMs());
        assertEquals(10_000L, LyricsAgreement.moved(LyricsParser.qrc(qrc.toString()), agreed.offsetMs()).lines().getFirst().words().getFirst().startMs());
        assertFalse(LyricsAgreement.compare(LyricsParser.lrc(lrc.toString()), LyricsParser.qrc(other.toString())).agrees());
        assertNull(LyricsAgreement.compare(LyricsParser.lrc("[00:01.00]nothing in common"), LyricsParser.qrc(qrc.toString())));
    }

    @Test
    void aDownloadFollowsTheLyricsAndManagesWithoutThem() throws Exception {
        CountDownLatch ended = new CountDownLatch(2);
        float[] samples = new float[RATE * 6];
        voice(samples, 0.5, 4.8, 69, 0.3F);
        List<SungTiming.Word> words = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            words.add(new SungTiming.Word(500 + i * 600, 600));
        }
        try (SongDownloads downloads = new SongDownloads(directory.resolve("notebot"),
            wanted -> new SongDownloads.Audio(new byte[] {1}, false),
            wanted -> {
                if (wanted.id().endsWith("2")) {
                    throw new IOException("lyrics are down");
                }
                return new SungTiming(SungTiming.Basis.SAME, words);
            },
            bytes -> samples, job -> ended.countDown())) {
            SongDownloads.Job timed = downloads.request(new Track("netease:1", "Timed", "", "", "", 6000L, null), false);
            SongDownloads.Job bare = downloads.request(new Track("netease:2", "Bare", "", "", "", 6000L, null), false);
            assertTrue(ended.await(60, TimeUnit.SECONDS));

            assertEquals(SongDownloads.State.DONE, timed.state(), String.valueOf(timed.problem()));
            assertEquals(SongTranscriber.Guide.FOLLOWED, timed.guide());
            assertEquals(8, NbsSong.read(SongLibrary.find(downloads.folder(), "Timed")).noteCount());
            assertEquals(SongDownloads.State.DONE, bare.state(), String.valueOf(bare.problem()));
            assertEquals(SongTranscriber.Guide.NONE, bare.guide());
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────────

    private static SongTranscriber.Score transcribe(final float[] samples, final SungTiming lyrics) {
        return SongTranscriber.transcribe(samples, "test", false, lyrics, value -> {
        });
    }

    /** A sung note: soft attack, steady, with vibrato. */
    private static void voice(final float[] samples, final double at, final double seconds, final int midi, final float volume) {
        double hz = 440.0 * Math.pow(2.0, (midi - 69) / 12.0);
        int start = (int) (at * RATE);
        int length = (int) (seconds * RATE);
        double phase = 0.0;
        for (int i = 0; i < length && start + i < samples.length; i++) {
            double t = (double) i / RATE;
            phase += 2 * Math.PI * hz * Math.pow(2.0, 0.2 * Math.sin(2 * Math.PI * 5.5 * t) / 12.0) / RATE;
            double envelope = Math.min(1.0, t / 0.03) * Math.min(1.0, (seconds - t) / 0.04);
            double wave = Math.sin(phase) + 0.6 * Math.sin(2 * phase) + 0.35 * Math.sin(3 * phase) + 0.2 * Math.sin(4 * phase);
            samples[start + i] += (float) (volume * envelope * wave / 2.15);
        }
    }

    /** A note that just goes on, like a pad. */
    private static void held(final float[] samples, final double at, final double seconds, final int midi, final float volume) {
        double hz = 440.0 * Math.pow(2.0, (midi - 69) / 12.0);
        int start = (int) (at * RATE);
        for (int i = 0; i < seconds * RATE && start + i < samples.length; i++) {
            double t = (double) i / RATE;
            double wave = Math.sin(2 * Math.PI * hz * t) + 0.5 * Math.sin(4 * Math.PI * hz * t)
                + 0.3 * Math.sin(6 * Math.PI * hz * t);
            samples[start + i] += (float) (volume * Math.min(1.0, t / 0.02) * wave / 1.8);
        }
    }

    /** A plucked note. */
    private static void tone(final float[] samples, final double at, final double seconds, final int midi, final float volume) {
        double hz = 440.0 * Math.pow(2.0, (midi - 69) / 12.0);
        int start = (int) (at * RATE);
        int length = (int) (seconds * RATE);
        for (int i = 0; i < length && start + i < samples.length; i++) {
            double t = (double) i / RATE;
            double envelope = Math.min(1.0, t / 0.008) * Math.exp(-2.5 * t) * Math.min(1.0, (seconds - t) / 0.02);
            double wave = Math.sin(2 * Math.PI * hz * t) + 0.5 * Math.sin(4 * Math.PI * hz * t)
                + 0.3 * Math.sin(6 * Math.PI * hz * t) + 0.15 * Math.sin(8 * Math.PI * hz * t);
            samples[start + i] += (float) (volume * envelope * wave / 1.95);
        }
    }

    /** {tick, instrument, key} in order. */
    private static List<int[]> flatten(final NbsSong song) {
        List<int[]> notes = new ArrayList<>();
        song.notes().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
            entry.getValue().forEach(note -> notes.add(new int[] {entry.getKey(), note.instrument(), note.key()})));
        return notes;
    }

    private static String describe(final List<int[]> notes) {
        StringBuilder out = new StringBuilder("notes (tick/instrument/key):");
        notes.forEach(note -> out.append(' ').append(note[0]).append('/').append(note[1]).append('/').append(note[2]));
        return out.toString();
    }
}
