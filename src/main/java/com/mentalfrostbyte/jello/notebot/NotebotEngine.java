package com.mentalfrostbyte.jello.notebot;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import org.jspecify.annotations.Nullable;

/**
 * One performance: finds out what every note block sounds like, tunes the blocks to the song's notes and then strikes
 * them in time. It decides which blocks to click; clicking them and reporting what is heard is the caller's job, so it
 * runs without a game.
 *
 * <p>The stages follow LiquidBounce's Notebot (GPL-3.0, Copyright (c) 2015 - 2026 CCBlueX). What a block sounds like
 * is only ever taken from the sound the server sends for it.</p>
 */
public final class NotebotEngine {

    public enum Stage {
        TESTING,
        TUNING,
        /** Tuned; waiting for late sounds before the song starts. */
        SETTLING,
        PLAYING,
        FINISHED,
        FAILED
    }

    public enum Failure {
        /** Clicks on a block are not answered with a sound. */
        SILENT,
        /** A block does not reach its pitch however often it is clicked. */
        WILL_NOT_TUNE
    }

    /** A block to click: left to hear it, right ({@code tune}) to raise its pitch by one. */
    public record Click(BlockPos pos, boolean tune) {
    }

    /** How long a click may go unanswered before it is repeated. */
    static final int ANSWER_TICKS = 40;
    /** The unanswered clicks in a row after which a block is given up on. */
    static final int SILENT_LIMIT = 5;
    /** Far more than the 24 clicks tuning can honestly take. */
    static final int TUNE_LIMIT = 100;
    static final int SETTLE_TICKS = 20;

    private static final int UNKNOWN = -1;

    private static final class Block {
        private final BlockPos pos;
        private int pitch = UNKNOWN;
        private boolean waiting;
        private long clickedAt;
        private int unanswered;
        private int tunes;

        private Block(final BlockPos pos) {
            this.pos = pos;
        }
    }

    private final NbsSong song;
    private final boolean pianoOnly;
    private final boolean reuse;
    private final int delay;
    private final Map<NoteKey, Integer> requirements;
    private final Map<BlockPos, Block> blocks = new LinkedHashMap<>();
    private final Map<NoteBlockInstrument, List<Block>> byInstrument = new LinkedHashMap<>();
    private final List<Block> testOrder = new ArrayList<>();
    private Map<NoteKey, List<Block>> assigned = Map.of();

    private Stage stage = Stage.TESTING;
    private @Nullable Failure failure;
    private @Nullable BlockPos failedAt;
    private long now;
    private long nextClickAt;
    private long startAt;
    private int testCursor;
    private double position;
    private int played = -1;

    /**
     * @param found the note blocks within reach, by the instrument they play; instruments the song does not use are
     *     ignored
     * @param delay ticks left out between clicks while testing and tuning
     * @throws IllegalArgumentException if there are fewer blocks of some instrument than the song needs
     */
    public NotebotEngine(
        final NbsSong song,
        final Map<NoteBlockInstrument, List<BlockPos>> found,
        final boolean pianoOnly,
        final boolean reuse,
        final int delay
    ) {
        this.song = song;
        this.pianoOnly = pianoOnly;
        this.reuse = reuse;
        this.delay = Math.max(0, delay);
        this.requirements = NotePlan.requirements(song, pianoOnly, reuse);
        NotePlan.perInstrument(this.requirements).forEach((instrument, needed) -> {
            List<BlockPos> positions = found.getOrDefault(instrument, List.of());
            if (positions.size() < needed) {
                throw new IllegalArgumentException("Not enough " + instrument.getSerializedName() + " blocks: "
                    + positions.size() + " of " + needed);
            }
            List<Block> ofInstrument = new ArrayList<>();
            for (BlockPos pos : positions) {
                Block block = new Block(pos.immutable());
                this.blocks.put(block.pos, block);
                ofInstrument.add(block);
                this.testOrder.add(block);
            }
            this.byInstrument.put(instrument, ofInstrument);
        });
    }

    public NbsSong song() {
        return this.song;
    }

    public Stage stage() {
        return this.stage;
    }

    public @Nullable Failure failure() {
        return this.failure;
    }

    public @Nullable BlockPos failedAt() {
        return this.failedAt;
    }

    /** What a block was last heard to sound like. */
    public void observe(final BlockPos pos, final int pitch) {
        // While playing, the sounds are our own doing and tell nothing new.
        if (this.stage != Stage.TESTING && this.stage != Stage.TUNING && this.stage != Stage.SETTLING) {
            return;
        }
        Block block = this.blocks.get(pos);
        if (block == null || pitch < 0 || pitch >= NoteKey.PITCHES) {
            return;
        }
        block.pitch = pitch;
        block.waiting = false;
        block.unanswered = 0;
    }

    /** Advances one game tick and returns the blocks to click in it. */
    public List<Click> tick() {
        this.now++;
        return switch (this.stage) {
            case TESTING -> test();
            case TUNING -> tune();
            case SETTLING -> settle();
            case PLAYING -> play();
            case FINISHED, FAILED -> List.of();
        };
    }

    private List<Click> test() {
        if (this.testOrder.stream().allMatch(block -> block.pitch != UNKNOWN)) {
            this.assigned = NotePlan.assign(this.requirements, this.byInstrument, block -> block.pitch);
            this.stage = Stage.TUNING;
            return tune();
        }
        if (this.now < this.nextClickAt) {
            return List.of();
        }
        int size = this.testOrder.size();
        for (int i = 0; i < size; i++) {
            Block block = this.testOrder.get((this.testCursor + i) % size);
            if (block.pitch != UNKNOWN || stillWaiting(block)) {
                continue;
            }
            if (gaveNoAnswer(block)) {
                return fail(Failure.SILENT, block);
            }
            this.testCursor = (this.testCursor + i + 1) % size;
            return click(block, false);
        }
        return List.of();
    }

    private List<Click> tune() {
        if (tuned()) {
            this.stage = Stage.SETTLING;
            this.startAt = this.now + SETTLE_TICKS;
            return List.of();
        }
        if (this.now < this.nextClickAt) {
            return List.of();
        }
        for (Map.Entry<NoteKey, List<Block>> entry : this.assigned.entrySet()) {
            for (Block block : entry.getValue()) {
                if (block.pitch == entry.getKey().pitch() || stillWaiting(block)) {
                    continue;
                }
                if (gaveNoAnswer(block)) {
                    return fail(Failure.SILENT, block);
                }
                if (++block.tunes > TUNE_LIMIT) {
                    return fail(Failure.WILL_NOT_TUNE, block);
                }
                return click(block, true);
            }
        }
        return List.of();
    }

    private List<Click> settle() {
        if (this.now < this.startAt) {
            return List.of();
        }
        if (!tuned()) {
            this.stage = Stage.TUNING;
            return tune();
        }
        this.stage = Stage.PLAYING;
        return play();
    }

    private List<Click> play() {
        int due = (int) Math.min(Math.floor(this.position + 1.0E-9), this.song.lastTick());
        this.position += this.song.ticksPerGameTick();
        // The server sounds a block at most once a tick, so one click per block and game tick is all that is heard.
        Set<BlockPos> struck = new LinkedHashSet<>();
        while (this.played < due) {
            strike(++this.played, struck);
        }
        if (this.played >= this.song.lastTick()) {
            this.stage = Stage.FINISHED;
        }
        return struck.stream().map(pos -> new Click(pos, false)).toList();
    }

    private void strike(final int songTick, final Set<BlockPos> struck) {
        Map<Block, Boolean> taken = new IdentityHashMap<>();
        for (NbsSong.Note note : this.song.notes().getOrDefault(songTick, List.of())) {
            for (Block block : this.assigned.getOrDefault(NoteKey.of(note, this.pianoOnly), List.of())) {
                if (this.reuse || taken.putIfAbsent(block, true) == null) {
                    struck.add(block.pos);
                    break;
                }
            }
        }
    }

    private boolean tuned() {
        return this.assigned.entrySet().stream().allMatch(entry ->
            entry.getValue().stream().allMatch(block -> block.pitch == entry.getKey().pitch()));
    }

    private boolean stillWaiting(final Block block) {
        return block.waiting && this.now - block.clickedAt < ANSWER_TICKS;
    }

    /** Counts a click that timed out; true once there have been too many in a row. */
    private static boolean gaveNoAnswer(final Block block) {
        return block.waiting && ++block.unanswered >= SILENT_LIMIT;
    }

    private List<Click> click(final Block block, final boolean tune) {
        block.waiting = true;
        block.clickedAt = this.now;
        if (tune) {
            block.pitch = UNKNOWN;
        }
        this.nextClickAt = this.now + 1 + this.delay;
        return List.of(new Click(block.pos, tune));
    }

    private List<Click> fail(final Failure reason, final Block block) {
        this.stage = Stage.FAILED;
        this.failure = reason;
        this.failedAt = block.pos;
        return List.of();
    }

    /** The blocks this performance is using at the moment. */
    public List<BlockPos> blocks() {
        if (this.assigned.isEmpty()) {
            return List.copyOf(this.blocks.keySet());
        }
        return this.assigned.values().stream().flatMap(List::stream).map(block -> block.pos).toList();
    }

    /** How far the current stage has come, out of {@link #total()}. */
    public int progress() {
        return switch (this.stage) {
            case TESTING -> (int) this.testOrder.stream().filter(block -> block.pitch != UNKNOWN).count();
            case TUNING, SETTLING -> this.assigned.entrySet().stream().mapToInt(entry ->
                (int) entry.getValue().stream().filter(block -> block.pitch == entry.getKey().pitch()).count()).sum();
            case PLAYING, FINISHED, FAILED -> this.played + 1;
        };
    }

    public int total() {
        return switch (this.stage) {
            case TESTING -> this.testOrder.size();
            case TUNING, SETTLING -> this.assigned.values().stream().mapToInt(List::size).sum();
            case PLAYING, FINISHED, FAILED -> this.song.lastTick() + 1;
        };
    }
}
