package com.mentalfrostbyte.jello.notebot;

import com.mentalfrostbyte.jello.music.Track;
import com.mentalfrostbyte.jello.notebot.transcribe.Mp3Samples;
import com.mentalfrostbyte.jello.notebot.transcribe.SongTranscriber;
import com.mentalfrostbyte.jello.notebot.transcribe.SungTiming;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns songs picked in the music player into Notebot scores: fetches the audio into memory, has
 * {@link SongTranscriber} make a score of it - following the song's word-timed lyrics when it has some - and saves only
 * that, as {@code sigma5/notebot/<title> - <artist>.nbs}. One song at a time, on a thread of its own; the interfaces
 * read the {@link Job}s.
 */
public final class SongDownloads implements AutoCloseable {

    /** A track's audio; {@code preview} when only a short clip of a paid song could be had. */
    public record Audio(byte[] bytes, boolean preview) {
    }

    /** Fetches a track's audio. Called on the download thread. */
    @FunctionalInterface
    public interface Source {
        Audio fetch(Track track) throws IOException;
    }

    /** Finds when a track is sung, or null when no lyrics say. Called on the download thread. */
    @FunctionalInterface
    public interface Singing {
        @Nullable SungTiming find(Track track) throws IOException;
    }

    /** Turns fetched audio into samples ({@link Mp3Samples} outside tests). */
    @FunctionalInterface
    public interface Decoding {
        float[] decode(byte[] bytes) throws IOException;
    }

    public enum State {
        QUEUED,
        DOWNLOADING,
        TRANSCRIBING,
        DONE,
        FAILED
    }

    /** One song on its way. Read from the game thread while the download thread moves it along. */
    public static final class Job {
        private final Track track;
        private final boolean accompaniment;
        private volatile State state = State.QUEUED;
        private volatile float progress;
        private volatile @Nullable String songName;
        private volatile @Nullable String problem;
        private volatile boolean preview;
        private volatile SongTranscriber.Guide guide = SongTranscriber.Guide.NONE;
        private volatile long endedAt;

        private Job(final Track track, final boolean accompaniment) {
            this.track = track;
            this.accompaniment = accompaniment;
        }

        public Track track() {
            return this.track;
        }

        public boolean accompaniment() {
            return this.accompaniment;
        }

        public State state() {
            return this.state;
        }

        /** How far the transcription has come, 0 to 1. */
        public float progress() {
            return this.progress;
        }

        /** The saved song's name, once done. */
        public @Nullable String songName() {
            return this.songName;
        }

        public @Nullable String problem() {
            return this.problem;
        }

        public boolean preview() {
            return this.preview;
        }

        /** What became of the song's lyrics in making the score, once done. */
        public SongTranscriber.Guide guide() {
            return this.guide;
        }

        public boolean over() {
            return this.state == State.DONE || this.state == State.FAILED;
        }

        /** {@link System#nanoTime()} when it was done or failed. */
        public long endedAt() {
            return this.endedAt;
        }
    }

    private static final Logger LOGGER = LoggerFactory.getLogger("Sigma/Notebot");
    private static final String PREVIEW_SUFFIX = " [preview]";
    private static final int MAX_NAME = 80;
    private static final int KEPT_JOBS = 20;

    private final Path folder;
    private final Source source;
    private final Singing singing;
    private final Decoding decoding;
    private final Consumer<Job> onEnd;
    private final List<Job> jobs = new CopyOnWriteArrayList<>();
    private final ExecutorService thread = Executors.newSingleThreadExecutor(runnable -> {
        Thread worker = new Thread(runnable, "Sigma notebot download");
        worker.setDaemon(true);
        worker.setPriority(Thread.MIN_PRIORITY);
        return worker;
    });

    public SongDownloads(final Path folder, final Source source, final Singing singing, final Consumer<Job> onEnd) {
        this(folder, source, singing, Mp3Samples::decode, onEnd);
    }

    public SongDownloads(
        final Path folder, final Source source, final Singing singing, final Decoding decoding, final Consumer<Job> onEnd
    ) {
        this.folder = folder;
        this.source = source;
        this.singing = singing;
        this.decoding = decoding;
        this.onEnd = onEnd;
    }

    public Path folder() {
        return this.folder;
    }

    /** The jobs of this session, oldest first. */
    public List<Job> jobs() {
        return List.copyOf(this.jobs);
    }

    public @Nullable Job latest() {
        Job active = null;
        Job ended = null;
        for (Job job : this.jobs) {
            if (!job.over()) {
                if (active == null) {
                    active = job; // the one being worked on, not the last one queued
                }
            } else if (ended == null || job.endedAt - ended.endedAt >= 0) {
                ended = job;
            }
        }
        return active != null ? active : ended;
    }

    /** Whether a score of {@code track} is already in the folder. */
    public boolean has(final Track track) {
        String name = fileName(track);
        return SongLibrary.find(this.folder, name) != null || SongLibrary.find(this.folder, name + PREVIEW_SUFFIX) != null;
    }

    /** Queues {@code track}; a song already on its way is not queued twice. */
    public synchronized Job request(final Track track, final boolean accompaniment) {
        for (Job job : this.jobs) {
            if (!job.over() && job.track.id().equals(track.id())) {
                return job;
            }
        }
        Job job = new Job(track, accompaniment);
        this.jobs.add(job);
        while (this.jobs.size() > KEPT_JOBS && this.jobs.getFirst().over()) {
            this.jobs.removeFirst();
        }
        this.thread.execute(() -> run(job));
        return job;
    }

    private void run(final Job job) {
        try {
            job.state = State.DOWNLOADING;
            Audio audio = this.source.fetch(job.track);
            job.preview = audio.preview();
            // A preview is a clip from somewhere in the song: the lyrics' times do not say where.
            SungTiming lyrics = audio.preview() ? null : sung(job.track);
            job.state = State.TRANSCRIBING;
            float[] samples = this.decoding.decode(audio.bytes());
            String name = fileName(job.track) + (audio.preview() ? PREVIEW_SUFFIX : "");
            SongTranscriber.Score score = SongTranscriber.transcribe(
                samples, name, job.accompaniment, lyrics, value -> job.progress = (float) value);
            Files.createDirectories(this.folder);
            NbsWriter.write(score.song(), this.folder.resolve(name + ".nbs"));
            job.guide = score.guide();
            job.songName = name;
            end(job, State.DONE);
        } catch (final IOException | RuntimeException failure) {
            LOGGER.warn("Notebot: could not make a score of '{}'", job.track.title(), failure);
            job.problem = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            end(job, State.FAILED);
        }
    }

    /** The lyrics are a help, not a need: without them the song is still transcribed. */
    private @Nullable SungTiming sung(final Track track) {
        try {
            return this.singing.find(track);
        } catch (final IOException | RuntimeException failure) {
            LOGGER.info("Notebot: no lyrics for '{}' ({})", track.title(), failure.getMessage());
            return null;
        }
    }

    private void end(final Job job, final State state) {
        job.endedAt = System.nanoTime();
        job.state = state;
        this.onEnd.accept(job);
    }

    /** {@code <title> - <artist>} with whatever a file name cannot hold taken out. */
    public static String fileName(final Track track) {
        String wanted = track.artist().isBlank() ? track.title() : track.title() + " - " + track.artist();
        String clean = wanted.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", " ").replaceAll("\\s+", " ").strip();
        if (clean.codePointCount(0, clean.length()) > MAX_NAME) {
            clean = clean.substring(0, clean.offsetByCodePoints(0, MAX_NAME)).strip();
        }
        // No leading or trailing dots: Windows drops them, and ".." means somewhere else.
        clean = clean.replaceAll("^[. ]+|[. ]+$", "");
        String stem = clean.contains(".") ? clean.substring(0, clean.indexOf('.')) : clean;
        if (stem.toLowerCase(Locale.ROOT).matches("con|prn|aux|nul|com[0-9]|lpt[0-9]")) {
            clean = "_" + clean;
        }
        return clean.isEmpty() ? "song " + Integer.toHexString(track.id().hashCode()) : clean;
    }

    @Override
    public void close() {
        this.thread.shutdownNow();
    }
}
