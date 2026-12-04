package com.mentalfrostbyte.jello.notebot;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A song in Open Note Block Studio's {@code .nbs} format (https://opennbs.org/nbs), reduced to what note blocks can
 * play: which notes are struck on which song tick, and how fast the song ticks pass.
 *
 * <p>The reading follows the Notebot of LiquidBounce (https://github.com/CCBlueX/LiquidBounce, GPL-3.0,
 * Copyright (c) 2015 - 2026 CCBlueX).</p>
 *
 * @param ticksPerGameTick song ticks that pass in one game tick (the tempo in ticks per second, over 20)
 * @param lastTick         the song tick of the last note
 * @param notes            the notes of every song tick that has any
 */
public record NbsSong(String name, double ticksPerGameTick, int lastTick, Map<Integer, List<Note>> notes) {

    /**
     * One note.
     *
     * @param instrument the NBS id of a vanilla instrument, or {@link #CUSTOM_INSTRUMENT}
     * @param key        the NBS key; 33 is the lowest pitch a note block has
     */
    public record Note(int instrument, int key) {
    }

    /** The instrument of a note that uses one of the song's own sounds. */
    public static final int CUSTOM_INSTRUMENT = -1;

    /** Larger files are not songs anyone wrote. */
    public static final long MAX_FILE_BYTES = 8L << 20;
    static final int MAX_NOTES = 200_000;
    static final int MAX_TICK = 1_000_000;
    private static final int MAX_TEXT = 1 << 16;

    public int noteCount() {
        int count = 0;
        for (List<Note> struck : this.notes.values()) {
            count += struck.size();
        }
        return count;
    }

    /** Reads {@code file}, naming the song after it. */
    public static NbsSong read(final Path file) throws IOException {
        long size = Files.size(file);
        if (size > MAX_FILE_BYTES) {
            throw new IOException("The file is too large: " + size + " bytes");
        }
        try (InputStream stream = new BufferedInputStream(Files.newInputStream(file))) {
            return read(stream, SongLibrary.songName(file));
        }
    }

    public static NbsSong read(final InputStream stream, final String name) throws IOException {
        DataInputStream in = new DataInputStream(stream);
        try {
            return parse(in, name);
        } catch (final EOFException cutShort) {
            throw new IOException("The file ends in the middle of the song", cutShort);
        }
    }

    private static NbsSong parse(final DataInputStream in, final String name) throws IOException {
        // The classic format starts with the song length; the newer one with a zero where that length would be.
        int version = 0;
        int vanillaInstruments = 10;
        if (readShort(in) == 0) {
            version = in.readUnsignedByte();
            vanillaInstruments = in.readUnsignedByte();
            if (version >= 3) {
                readShort(in); // song length, taken from the notes instead
            }
        }
        readShort(in); // layer count
        for (int i = 0; i < 4; i++) {
            skipText(in); // name, author, original author, description
        }
        int tempo = readShort(in); // song ticks per second, times 100
        in.skipNBytes(3); // auto-saving, its interval, time signature
        in.skipNBytes(20); // minutes spent, clicks and block counters
        skipText(in); // imported file name
        if (version >= 4) {
            in.skipNBytes(4); // loop switch, loop count, loop start
        }
        if (tempo <= 0) {
            throw new IOException("The song's tempo is " + tempo / 100.0 + " ticks per second");
        }

        Map<Integer, List<Note>> notes = new TreeMap<>();
        int tick = -1;
        int count = 0;
        int lastTick = -1;
        for (int jump = readShort(in); jump != 0; jump = readShort(in)) {
            tick += jump;
            if (jump < 0 || tick > MAX_TICK) {
                throw new IOException("Not a song: a note sits at tick " + tick);
            }
            // Each entry: how many layers further down, instrument, key and, from version 4, velocity and tuning.
            while (readShort(in) != 0) {
                int instrument = in.readUnsignedByte();
                int key = in.readUnsignedByte();
                int velocity = 100;
                if (version >= 4) {
                    velocity = in.readUnsignedByte();
                    in.skipNBytes(3); // panning, fine pitch
                }
                if (++count > MAX_NOTES) {
                    throw new IOException("The song has more than " + MAX_NOTES + " notes");
                }
                if (velocity > 0) { // a note block cannot be played silently
                    notes.computeIfAbsent(tick, ignored -> new ArrayList<>())
                        .add(new Note(instrument < vanillaInstruments ? instrument : CUSTOM_INSTRUMENT, key));
                    lastTick = tick;
                }
            }
        }
        if (notes.isEmpty()) {
            throw new IOException("The song has no notes");
        }
        return new NbsSong(name, tempo / 100.0 / 20.0, lastTick, Collections.unmodifiableMap(notes));
    }

    private static int readShort(final DataInputStream in) throws IOException {
        return Short.reverseBytes(in.readShort());
    }

    private static void skipText(final DataInputStream in) throws IOException {
        int length = Integer.reverseBytes(in.readInt());
        if (length < 0 || length > MAX_TEXT) {
            throw new IOException("Not a song: a text of " + length + " bytes");
        }
        in.skipNBytes(length);
    }
}
