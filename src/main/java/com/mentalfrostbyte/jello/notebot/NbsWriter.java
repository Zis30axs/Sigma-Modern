package com.mentalfrostbyte.jello.notebot;

import java.io.IOException;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Writes a song as an {@code .nbs} file (version 5), which Note Block Studio and {@link NbsSong#read} both open. */
public final class NbsWriter {

    private static final int VERSION = 5;
    private static final int VANILLA_INSTRUMENTS = 16;

    private NbsWriter() {
    }

    /** Saves {@code song} to {@code file}, replacing it only once the whole song has been written. */
    public static void write(final NbsSong song, final Path file) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        write(song, bytes);
        Path partial = file.resolveSibling(file.getFileName() + ".part");
        Files.write(partial, bytes.toByteArray());
        Files.move(partial, file, StandardCopyOption.REPLACE_EXISTING);
    }

    public static void write(final NbsSong song, final OutputStream out) throws IOException {
        Map<Integer, List<NbsSong.Note>> notes = new TreeMap<>(song.notes());
        int layers = 1;
        int instruments = VANILLA_INSTRUMENTS;
        for (List<NbsSong.Note> struck : notes.values()) {
            layers = Math.max(layers, struck.size());
            for (NbsSong.Note note : struck) {
                instruments = Math.max(instruments, note.instrument() + 1);
            }
        }

        writeShort(out, 0); // marks the newer format
        out.write(VERSION);
        out.write(instruments);
        writeShort(out, Math.min(song.lastTick(), Short.MAX_VALUE));
        writeShort(out, layers);
        writeText(out, song.name());
        writeText(out, "");
        writeText(out, "");
        writeText(out, "");
        writeShort(out, (int) Math.round(song.ticksPerGameTick() * 20.0 * 100.0));
        out.write(0); // auto-saving
        out.write(10); // its interval
        out.write(4); // time signature
        for (int i = 0; i < 5; i++) {
            writeInt(out, 0); // minutes spent, clicks and block counters
        }
        writeText(out, "");
        out.write(0); // loop switch
        out.write(0); // loop count
        writeShort(out, 0); // loop start

        int previous = -1;
        for (Map.Entry<Integer, List<NbsSong.Note>> entry : notes.entrySet()) {
            if (entry.getValue().isEmpty()) {
                continue;
            }
            int jump = entry.getKey() - previous;
            if (jump <= 0 || jump > Short.MAX_VALUE) {
                throw new IOException("The song cannot be saved: a gap of " + jump + " ticks");
            }
            previous = entry.getKey();
            writeShort(out, jump);
            for (NbsSong.Note note : entry.getValue()) {
                writeShort(out, 1); // the next layer down
                out.write(Math.max(0, note.instrument()));
                out.write(note.key());
                out.write(100); // velocity
                out.write(100); // panning: centre
                writeShort(out, 0); // fine pitch
            }
            writeShort(out, 0);
        }
        writeShort(out, 0);

        for (int layer = 0; layer < layers; layer++) {
            writeText(out, "");
            out.write(0); // lock
            out.write(100); // volume
            out.write(100); // stereo: centre
        }
        out.write(0); // no custom instruments
    }

    private static void writeShort(final OutputStream out, final int value) throws IOException {
        out.write(value & 0xFF);
        out.write(value >>> 8 & 0xFF);
    }

    private static void writeInt(final OutputStream out, final int value) throws IOException {
        writeShort(out, value & 0xFFFF);
        writeShort(out, value >>> 16);
    }

    private static void writeText(final OutputStream out, final String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        writeInt(out, bytes.length);
        out.write(bytes);
    }
}
