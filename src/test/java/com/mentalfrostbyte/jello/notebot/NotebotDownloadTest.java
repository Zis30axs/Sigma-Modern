package com.mentalfrostbyte.jello.notebot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mentalfrostbyte.jello.music.Track;
import com.mentalfrostbyte.jello.notebot.transcribe.Mp3Samples;
import com.mentalfrostbyte.jello.notebot.transcribe.SongTranscriber;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Making a score of a recording, saving it, and the queue that does both. All audio here is synthesised. */
class NotebotDownloadTest {

    private static final int RATE = SongTranscriber.SAMPLE_RATE;

    @TempDir
    Path directory;

    // ── The transcription ────────────────────────────────────────────────────────

    @Test
    void aPlainMelodyComesBackNoteForNote() {
        // Half a second each, after a second of silence: C4 E4 G4 C5 G4 E4.
        int[] midi = {60, 64, 67, 72, 67, 64};
        float[] samples = new float[RATE * 5];
        for (int i = 0; i < midi.length; i++) {
            tone(samples, 1.0 + i * 0.5, 0.45, midi[i], 0.35F);
        }

        NbsSong song = SongTranscriber.transcribe(samples, "scale", false, value -> {
        });

        List<int[]> notes = flatten(song);
        assertEquals(midi.length, notes.size(), describe(notes));
        for (int i = 0; i < midi.length; i++) {
            assertEquals(SongTranscriber.HARP, notes.get(i)[1], describe(notes));
            assertEquals(midi[i] - 21, notes.get(i)[2], describe(notes)); // NBS key = MIDI - 21
            assertTrue(Math.abs(notes.get(i)[0] - i * 10) <= 3, describe(notes));
        }
        assertEquals(1.0, song.ticksPerGameTick());
    }

    @Test
    void aNoteStruckAgainIsPlayedAgain() {
        float[] samples = new float[RATE * 4];
        for (int i = 0; i < 4; i++) {
            tone(samples, 0.5 + i * 0.6, 0.35, 69, 0.4F);
        }

        List<int[]> notes = flatten(SongTranscriber.transcribe(samples, "repeat", false, value -> {
        }));

        assertEquals(4, notes.size(), describe(notes));
        notes.forEach(note -> assertEquals(69 - 21, note[2], describe(notes)));
    }

    @Test
    void accompanimentAddsALowBassAndDrums() {
        float[] samples = new float[RATE * 9];
        int[] melody = {72, 74, 76, 77, 79, 77, 76, 74, 72, 74, 76, 77};
        for (int i = 0; i < melody.length; i++) {
            tone(samples, 0.5 + i * 0.6, 0.55, melody[i], 0.3F);
            tone(samples, 0.5 + i * 0.6, 0.4, 45, 0.3F); // A2 under every note
            noise(samples, 0.8 + i * 0.6, 0.06, 0.35F); // a hit between the notes
        }

        NbsSong plain = SongTranscriber.transcribe(samples, "plain", false, value -> {
        });
        NbsSong full = SongTranscriber.transcribe(samples, "full", true, value -> {
        });

        assertTrue(flatten(plain).stream().allMatch(note -> note[1] == SongTranscriber.HARP));
        List<int[]> notes = flatten(full);
        List<int[]> bass = notes.stream().filter(note -> note[1] == SongTranscriber.BASS).toList();
        assertTrue(bass.size() >= 6, describe(notes));
        long onA = bass.stream().filter(note -> Math.floorMod(note[2] + 21, 12) == 9).count();
        assertTrue(onA * 3 >= bass.size() * 2, describe(bass));
        assertTrue(notes.stream().filter(note -> note[1] == SongTranscriber.SNARE).count() >= 6, describe(notes));
        // Every note is one a note block can play.
        notes.forEach(note -> assertTrue(note[2] >= 33 && note[2] <= 57, describe(notes)));
    }

    @Test
    void silenceAndScrapsMakeNoSong() {
        assertThrows(IllegalArgumentException.class,
            () -> SongTranscriber.transcribe(new float[RATE * 3], "silence", true, value -> {
            }));
        assertThrows(IllegalArgumentException.class,
            () -> SongTranscriber.transcribe(new float[RATE / 4], "scrap", false, value -> {
            }));
        assertThrows(IOException.class, () -> Mp3Samples.decode(new byte[] {1, 2, 3, 4, 5, 6, 7, 8}));
    }

    @Test
    void aWrittenSongReadsBackTheSame() throws IOException {
        NbsSong song = new NbsSong("round", 1.0, 40, Map.of(
            0, List.of(new NbsSong.Note(0, 45), new NbsSong.Note(1, 33), new NbsSong.Note(2, 45)),
            3, List.of(new NbsSong.Note(15, 57)),
            40, List.of(new NbsSong.Note(19, 40))));

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        NbsWriter.write(song, bytes);
        NbsSong read = NbsSong.read(new ByteArrayInputStream(bytes.toByteArray()), "round");

        assertEquals(song, read);
    }

    // ── The downloads ────────────────────────────────────────────────────────────

    @Test
    void aDownloadSavesOnlyTheScoreAndIsNotQueuedTwice() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch ended = new CountDownLatch(1);
        float[] samples = new float[RATE * 3];
        tone(samples, 0.5, 0.5, 67, 0.4F);
        Track track = track("netease:1", "Song: A/B?", "Someone");
        try (SongDownloads downloads = new SongDownloads(directory.resolve("notebot"), wanted -> {
            await(release);
            return new SongDownloads.Audio(new byte[] {1}, false);
        }, wanted -> null, bytes -> samples, job -> ended.countDown())) {
            SongDownloads.Job job = downloads.request(track, false);
            assertSame(job, downloads.request(track, true));
            assertFalse(downloads.has(track));
            release.countDown();
            assertTrue(ended.await(30, TimeUnit.SECONDS));

            assertEquals(SongDownloads.State.DONE, job.state(), String.valueOf(job.problem()));
            assertEquals("Song A B - Someone", job.songName());
            assertTrue(downloads.has(track));
            assertSame(job, downloads.latest());
            Path saved = SongLibrary.find(downloads.folder(), job.songName());
            assertNotNull(saved);
            assertEquals(1, NbsSong.read(saved).noteCount());
            try (var files = Files.list(downloads.folder())) {
                assertEquals(List.of(saved), files.toList()); // no audio, no partial file
            }
        }
    }

    @Test
    void aPreviewIsMarkedAndAFailureSaysWhy() throws Exception {
        CountDownLatch ended = new CountDownLatch(2);
        float[] samples = new float[RATE * 3];
        tone(samples, 0.5, 0.5, 67, 0.4F);
        try (SongDownloads downloads = new SongDownloads(directory.resolve("notebot"), wanted -> {
            if (wanted.id().endsWith("2")) {
                throw new IOException("unavailable");
            }
            return new SongDownloads.Audio(new byte[] {1}, true);
        }, wanted -> {
            throw new AssertionError("a preview's lyrics would not line up: they are not asked for");
        }, bytes -> samples, job -> ended.countDown())) {
            Track paid = track("netease:1", "Paid", "");
            SongDownloads.Job preview = downloads.request(paid, false);
            SongDownloads.Job failed = downloads.request(track("netease:2", "Gone", ""), false);
            assertTrue(ended.await(30, TimeUnit.SECONDS));

            assertTrue(preview.preview());
            assertEquals("Paid [preview]", preview.songName());
            assertTrue(downloads.has(paid));
            assertEquals(SongDownloads.State.FAILED, failed.state());
            assertEquals("unavailable", failed.problem());
        }
    }

    @Test
    void fileNamesStayInsideTheFolder() {
        assertEquals("a b c", SongDownloads.fileName(track("netease:3", "../a\\b/c..", "")).strip());
        assertEquals("_CON", SongDownloads.fileName(track("netease:4", "CON", "")));
        assertTrue(SongDownloads.fileName(track("netease:5", "?*|", "")).startsWith("song "));
        assertEquals(80, SongDownloads.fileName(track("netease:6", "歌".repeat(200), "")).length());
    }

    // ── Helpers ──────────────────────────────────────────────────────────────────

    private static Track track(final String id, final String title, final String artist) {
        return new Track(id, title, artist, "", "", 1000L, null);
    }

    private static void await(final CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** A tone with a few harmonics and a quick attack, like something plucked or blown. */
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

    private static void noise(final float[] samples, final double at, final double seconds, final float volume) {
        Random random = new Random((long) (at * 1000));
        int start = (int) (at * RATE);
        float previous = 0.0F;
        for (int i = 0; i < seconds * RATE && start + i < samples.length; i++) {
            float white = random.nextFloat() * 2.0F - 1.0F;
            samples[start + i] += volume * (white - previous) * 0.5F * (float) Math.exp(-40.0 * i / RATE);
            previous = white;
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
