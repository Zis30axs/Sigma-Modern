package com.mentalfrostbyte.jello.notebot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mentalfrostbyte.jello.command.CommandContext;
import com.mentalfrostbyte.jello.command.CommandManager;
import com.mentalfrostbyte.jello.module.ModuleManager;
import com.mentalfrostbyte.jello.module.impl.gui.NotebotMenu;
import com.mentalfrostbyte.jello.module.impl.misc.Notebot;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NotebotTest {

    private static final int HARP = 0;
    private static final int BASS = 1;

    @BeforeAll
    static void initVersion() {
        SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    // ── The song file ────────────────────────────────────────────────────────────

    @Test
    void readsBothTheClassicAndTheCurrentFormat() throws IOException {
        for (int version : new int[]{0, 3, 4, 5}) {
            NbsSong song = read(nbs(version, 1000,
                note(0, HARP, 38), note(0, BASS, 33), note(3, HARP, 45), note(300, HARP, 57)));
            assertEquals(0.5, song.ticksPerGameTick(), 1.0E-9, "version " + version);
            assertEquals(300, song.lastTick(), "version " + version);
            assertEquals(4, song.noteCount(), "version " + version);
            assertEquals(List.of(new NbsSong.Note(HARP, 38), new NbsSong.Note(BASS, 33)), song.notes().get(0));
            assertEquals(List.of(new NbsSong.Note(HARP, 45)), song.notes().get(3));
        }
    }

    @Test
    void ownSoundsBecomeCustomAndSilentNotesAreDropped() throws IOException {
        // The classic format has 10 vanilla instruments, so id 12 there is one of the song's own sounds.
        assertEquals(NbsSong.CUSTOM_INSTRUMENT, read(nbs(0, 1000, note(0, 12, 40))).notes().get(0).getFirst().instrument());
        assertEquals(12, read(nbs(5, 1000, note(0, 12, 40))).notes().get(0).getFirst().instrument());

        NbsSong quiet = read(nbs(5, 1000, note(0, HARP, 40), new int[]{7, HARP, 40, 0}));
        assertEquals(1, quiet.noteCount());
        assertEquals(0, quiet.lastTick());
    }

    @Test
    void rejectsFilesThatAreNotPlayableSongs() {
        assertThrows(IOException.class, () -> read(new byte[]{1, 2, 3}));
        assertThrows(IOException.class, () -> read(nbs(5, 0, note(0, HARP, 40))));
        assertThrows(IOException.class, () -> read(nbs(5, 1000)));
        byte[] whole = nbs(5, 1000, note(0, HARP, 40), note(1, HARP, 41));
        assertThrows(IOException.class, () -> read(java.util.Arrays.copyOf(whole, whole.length - 5)));
    }

    // ── Planning ─────────────────────────────────────────────────────────────────

    @Test
    void notesMapOntoTheTwoOctavesOfANoteBlock() {
        assertEquals(new NoteKey(NoteBlockInstrument.HARP, 0), NoteKey.of(new NbsSong.Note(HARP, 10), false));
        assertEquals(new NoteKey(NoteBlockInstrument.BASS, 24), NoteKey.of(new NbsSong.Note(BASS, 80), false));
        assertEquals(new NoteKey(NoteBlockInstrument.HARP, 12), NoteKey.of(new NbsSong.Note(BASS, 45), true));
        assertEquals(NoteBlockInstrument.PLING, NoteKey.instrumentFor(15));
        assertEquals(NoteBlockInstrument.HARP, NoteKey.instrumentFor(NbsSong.CUSTOM_INSTRUMENT));

        assertEquals(0, NoteKey.clicks(5, 5));
        assertEquals(1, NoteKey.clicks(24, 0));
        assertEquals(24, NoteKey.clicks(1, 0));
    }

    @Test
    void notesStruckTogetherNeedTheirOwnBlocksOnlyWithoutReuse() throws IOException {
        NbsSong song = read(nbs(5, 1000, note(0, HARP, 40), note(0, HARP, 40), note(1, HARP, 40), note(1, BASS, 40)));
        NoteKey harp = new NoteKey(NoteBlockInstrument.HARP, 7);
        NoteKey bass = new NoteKey(NoteBlockInstrument.BASS, 7);
        assertEquals(Map.of(harp, 1, bass, 1), NotePlan.requirements(song, false, true));
        assertEquals(Map.of(harp, 2, bass, 1), NotePlan.requirements(song, false, false));
        assertEquals(Map.of(harp, 3), NotePlan.requirements(read(nbs(5, 1000,
            note(0, HARP, 40), note(0, HARP, 40), note(0, BASS, 40))), true, false));
    }

    @Test
    void blocksThatAlreadySoundRightKeepTheirNote() {
        NoteKey low = new NoteKey(NoteBlockInstrument.HARP, 5);
        NoteKey middle = new NoteKey(NoteBlockInstrument.HARP, 12);
        NoteKey high = new NoteKey(NoteBlockInstrument.HARP, 24);
        Map<NoteKey, Integer> needed = new LinkedHashMap<>();
        needed.put(low, 1);
        needed.put(middle, 1);
        needed.put(high, 1);
        List<Integer> pitches = List.of(0, 12, 20, 7);

        Map<NoteKey, List<Integer>> assigned = NotePlan.assign(
            needed, Map.of(NoteBlockInstrument.HARP, pitches), Integer::intValue);

        assertEquals(List.of(12), assigned.get(middle));
        assertEquals(List.of(0), assigned.get(low));
        assertEquals(List.of(20), assigned.get(high));
        assertThrows(IllegalArgumentException.class, () -> NotePlan.assign(
            needed, Map.of(NoteBlockInstrument.HARP, List.of(1, 2)), Integer::intValue));
    }

    // ── A whole performance ──────────────────────────────────────────────────────

    @Test
    void listensTunesAndPlaysInTimeWithASlowServer() throws IOException {
        Blocks world = new Blocks(3);
        BlockPos a = world.add(0, 0);
        BlockPos b = world.add(1, 12);
        BlockPos c = world.add(2, 20);
        BlockPos spare = world.add(3, 7);
        BlockPos bass = world.add(4, 3);
        NbsSong song = read(nbs(5, 1000,
            note(0, HARP, 38), note(1, HARP, 45), note(1, BASS, 33), note(2, HARP, 38), note(4, HARP, 57)));
        NotebotEngine engine = new NotebotEngine(song, Map.of(
            NoteBlockInstrument.HARP, List.of(a, b, c, spare), NoteBlockInstrument.BASS, List.of(bass)), false, true, 0);

        world.run(engine, 400);

        assertEquals(NotebotEngine.Stage.FINISHED, engine.stage());
        assertEquals(5, world.pitch(a));
        assertEquals(12, world.pitch(b));
        assertEquals(24, world.pitch(c));
        assertEquals(7, world.pitch(spare), "a block the song does not need is left alone");
        assertEquals(0, world.pitch(bass));
        assertEquals(5 + 4 + 22, world.rightClicks, "not one click more than the pitches are apart");
        // Ten song ticks a second is one every other game tick; the first note must not be skipped.
        assertEquals(List.of(0L, 2L, 4L, 8L), List.copyOf(world.played.keySet()));
        assertEquals(Set.of(a), world.played.get(0L));
        assertEquals(Set.of(b, bass), world.played.get(2L));
        assertEquals(Set.of(a), world.played.get(4L));
        assertEquals(Set.of(c), world.played.get(8L));
    }

    @Test
    void aFastSongStrikesSeveralSongTicksInOneGameTick() throws IOException {
        Blocks world = new Blocks(1);
        BlockPos a = world.add(0, 5);
        BlockPos b = world.add(1, 12);
        NbsSong song = read(nbs(5, 4000, note(0, HARP, 38), note(1, HARP, 45), note(2, HARP, 38), note(3, HARP, 45)));
        NotebotEngine engine = new NotebotEngine(song, Map.of(NoteBlockInstrument.HARP, List.of(a, b)), false, true, 0);

        world.run(engine, 200);

        assertEquals(NotebotEngine.Stage.FINISHED, engine.stage());
        assertEquals(List.of(0L, 1L, 2L), List.copyOf(world.played.keySet()));
        assertEquals(Set.of(a), world.played.get(0L));
        assertEquals(Set.of(b, a), world.played.get(1L));
        assertEquals(Set.of(b), world.played.get(2L));
    }

    @Test
    void givesUpOnABlockThatMakesNoSound() throws IOException {
        Blocks world = new Blocks(1);
        BlockPos mute = world.add(0, 5);
        world.mute = mute;
        NotebotEngine engine = new NotebotEngine(read(nbs(5, 1000, note(0, HARP, 38))),
            Map.of(NoteBlockInstrument.HARP, List.of(mute)), false, true, 0);

        world.run(engine, 1_000);

        assertEquals(NotebotEngine.Stage.FAILED, engine.stage());
        assertEquals(NotebotEngine.Failure.SILENT, engine.failure());
        assertEquals(mute, engine.failedAt());
        assertEquals(NotebotEngine.SILENT_LIMIT, world.leftClicks);
    }

    @Test
    void givesUpOnABlockThatWillNotChange() throws IOException {
        Blocks world = new Blocks(1);
        BlockPos stuck = world.add(0, 3);
        world.ignoresTuning = true;
        NotebotEngine engine = new NotebotEngine(read(nbs(5, 1000, note(0, HARP, 38))),
            Map.of(NoteBlockInstrument.HARP, List.of(stuck)), false, true, 0);

        world.run(engine, 2_000);

        assertEquals(NotebotEngine.Failure.WILL_NOT_TUNE, engine.failure());
        assertEquals(NotebotEngine.TUNE_LIMIT, world.rightClicks);
    }

    @Test
    void aBlockChangedBeforeTheSongStartsIsTunedAgain() throws IOException {
        Blocks world = new Blocks(1);
        BlockPos block = world.add(0, 4);
        NotebotEngine engine = new NotebotEngine(read(nbs(5, 1000, note(0, HARP, 38))),
            Map.of(NoteBlockInstrument.HARP, List.of(block)), false, true, 0);
        while (engine.stage() != NotebotEngine.Stage.SETTLING) {
            world.step(engine);
        }

        world.pitches.put(block, 9); // somebody else clicked it
        engine.observe(block, 9);
        world.run(engine, 1_000);

        assertEquals(NotebotEngine.Stage.FINISHED, engine.stage());
        assertEquals(5, world.pitch(block));
    }

    @Test
    void theDelaySpacesTheClicksAndTooFewBlocksAreRefused() throws IOException {
        Blocks world = new Blocks(1);
        BlockPos block = world.add(0, 0);
        NbsSong song = read(nbs(5, 1000, note(0, HARP, 38)));
        world.run(new NotebotEngine(song, Map.of(NoteBlockInstrument.HARP, List.of(block)), false, true, 4), 1_000);
        for (int i = 1; i < world.clickTicks.size() - 1; i++) {
            assertTrue(world.clickTicks.get(i) - world.clickTicks.get(i - 1) >= 5, world.clickTicks.toString());
        }

        assertThrows(IllegalArgumentException.class, () -> new NotebotEngine(song, Map.of(), false, true, 0));
    }

    // ── Songs on disk and the command ────────────────────────────────────────────

    @Test
    void onlySongsInTheFolderCanBeNamed(@TempDir final Path directory) throws IOException {
        Path folder = Files.createDirectories(directory.resolve("notebot"));
        Files.write(directory.resolve("outside.nbs"), new byte[0]);
        Path song = Files.write(folder.resolve("My Song.nbs"), nbs(5, 1000, note(0, HARP, 40)));
        Files.write(folder.resolve("readme.txt"), new byte[0]);

        assertEquals(List.of("My Song"), SongLibrary.names(folder));
        assertEquals(song, SongLibrary.find(folder, "my song"));
        assertEquals(song, SongLibrary.find(folder, "My Song.NBS"));
        assertNull(SongLibrary.find(folder, "../outside"));
        assertNull(SongLibrary.find(folder, "readme.txt"));
        assertEquals("My Song", NbsSong.read(song).name());
        assertTrue(SongLibrary.names(directory.resolve("missing")).isEmpty());
    }

    @Test
    void theCommandPicksASongAndStartsAndStopsTheModule(@TempDir final Path directory) throws IOException {
        CommandManager commands = new CommandManager();
        commands.registerDefaults();
        ModuleManager modules = new ModuleManager();
        Notebot notebot = new Notebot();
        modules.register(notebot);
        List<String> output = new ArrayList<>();
        int[] saves = {0};
        CommandContext ctx = new CommandContext(
            modules, commands, directory.resolve("profiles"), output::add, () -> saves[0]++);

        NotebotMenu menu = new NotebotMenu();
        modules.register(menu);
        try {
            commands.interceptChat(".notebot", ctx);
            assertTrue(menu.isEnabled()); // the screen opens on the next tick
        } finally {
            menu.setEnabled(false);
        }
        commands.interceptChat(".notebot list", ctx);
        assertTrue(output.getLast().contains("No songs yet"));
        assertTrue(Files.isDirectory(directory.resolve("notebot")));

        Files.write(directory.resolve("notebot").resolve("My Song.nbs"), nbs(5, 1000, note(0, HARP, 40)));
        commands.interceptChat(".notebot play nothing", ctx);
        assertTrue(output.getLast().contains("No song called"));
        assertFalse(notebot.isEnabled());
        assertEquals(List.of("My Song"), commands.complete(".notebot play my", ctx));

        try {
            commands.interceptChat(".notebot play my song", ctx);
            assertTrue(notebot.isEnabled());
            assertEquals("My Song", notebot.selectedSong());
            assertEquals(1, saves[0]);

            commands.interceptChat(".notebot stop", ctx);
            assertFalse(notebot.isEnabled());
            commands.interceptChat(".notebot stop", ctx);
            assertTrue(output.getLast().contains("not running"));
        } finally {
            notebot.setEnabled(false);
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────────────

    /** Note blocks as the server runs them: a left click sounds one, a right click raises it, the sound comes later. */
    private static final class Blocks {
        private record Sound(long due, BlockPos pos, int pitch) {
        }

        private final int latency;
        private final Map<BlockPos, Integer> pitches = new LinkedHashMap<>();
        private final List<Sound> inFlight = new ArrayList<>();
        /** What was struck during the song, by game tick counted from its first note. */
        private final Map<Long, Set<BlockPos>> played = new LinkedHashMap<>();
        private final List<Long> clickTicks = new ArrayList<>();
        private BlockPos mute;
        private boolean ignoresTuning;
        private int leftClicks;
        private int rightClicks;
        private long now;
        private long songStart = -1;

        private Blocks(final int latency) {
            this.latency = latency;
        }

        private BlockPos add(final int x, final int pitch) {
            BlockPos pos = new BlockPos(x - 2, 64, -7);
            this.pitches.put(pos, pitch);
            return pos;
        }

        private int pitch(final BlockPos pos) {
            return this.pitches.get(pos);
        }

        private void step(final NotebotEngine engine) {
            this.now++;
            this.inFlight.removeIf(sound -> {
                if (sound.due() > this.now) {
                    return false;
                }
                engine.observe(sound.pos(), sound.pitch());
                return true;
            });
            List<NotebotEngine.Click> clicks = engine.tick();
            boolean inSong = engine.stage() == NotebotEngine.Stage.PLAYING || engine.stage() == NotebotEngine.Stage.FINISHED;
            if (inSong && this.songStart < 0) {
                this.songStart = this.now;
            }
            for (NotebotEngine.Click click : clicks) {
                this.clickTicks.add(this.now);
                if (click.tune()) {
                    this.rightClicks++;
                    if (!this.ignoresTuning) {
                        this.pitches.merge(click.pos(), 1, (old, one) -> (old + one) % NoteKey.PITCHES);
                    }
                } else {
                    this.leftClicks++;
                }
                if (!click.pos().equals(this.mute)) {
                    this.inFlight.add(new Sound(this.now + this.latency, click.pos(), pitch(click.pos())));
                }
            }
            if (inSong && !clicks.isEmpty()) {
                this.played.put(this.now - this.songStart,
                    clicks.stream().map(NotebotEngine.Click::pos).collect(Collectors.toSet()));
            }
        }

        private void run(final NotebotEngine engine, final int ticks) {
            for (int i = 0; i < ticks && engine.stage() != NotebotEngine.Stage.FINISHED
                && engine.stage() != NotebotEngine.Stage.FAILED; i++) {
                step(engine);
            }
        }
    }

    private static int[] note(final int tick, final int instrument, final int key) {
        return new int[]{tick, instrument, key, 100};
    }

    private static NbsSong read(final byte[] file) throws IOException {
        return NbsSong.read(new ByteArrayInputStream(file), "test");
    }

    /** Writes a song file of the given format version; notes must be in tick order. */
    private static byte[] nbs(final int version, final int tempo, final int[]... notes) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (version == 0) {
            le(out, 2, 400); // song length
        } else {
            le(out, 2, 0);
            le(out, 1, version);
            le(out, 1, 16); // vanilla instruments
            if (version >= 3) {
                le(out, 2, 400);
            }
        }
        le(out, 2, 3); // layers
        for (String text : new String[]{"Name", "Author", "", "A song"}) {
            text(out, text);
        }
        le(out, 2, tempo);
        le(out, 3, 0);
        for (int i = 0; i < 5; i++) {
            le(out, 4, 0);
        }
        text(out, "");
        if (version >= 4) {
            le(out, 4, 0);
        }
        int tick = -1;
        for (int i = 0; i < notes.length; ) {
            int at = notes[i][0];
            le(out, 2, at - tick);
            tick = at;
            for (; i < notes.length && notes[i][0] == at; i++) {
                le(out, 2, 1); // next layer
                le(out, 1, notes[i][1]);
                le(out, 1, notes[i][2]);
                if (version >= 4) {
                    le(out, 1, notes[i][3]);
                    le(out, 1, 100);
                    le(out, 2, 0);
                }
            }
            le(out, 2, 0);
        }
        le(out, 2, 0);
        return out.toByteArray();
    }

    private static void le(final ByteArrayOutputStream out, final int bytes, final int value) {
        for (int i = 0; i < bytes; i++) {
            out.write(value >>> (8 * i) & 0xFF);
        }
    }

    private static void text(final ByteArrayOutputStream out, final String text) {
        le(out, 4, text.length());
        out.writeBytes(text.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }
}
