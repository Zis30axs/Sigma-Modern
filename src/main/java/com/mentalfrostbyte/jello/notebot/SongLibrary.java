package com.mentalfrostbyte.jello.notebot;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** The {@code .nbs} files the user has put in {@code sigma5/notebot}. */
public final class SongLibrary {

    /** The folder, inside the client's own directory. */
    public static final String FOLDER = "notebot";
    private static final String EXTENSION = ".nbs";

    private SongLibrary() {
    }

    /** The songs in {@code folder}, sorted; empty when there is no such folder. */
    public static List<Path> files(final Path folder) {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.list(folder)) {
            return entries
                .filter(Files::isRegularFile)
                .filter(file -> file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(EXTENSION))
                .sorted()
                .toList();
        } catch (final IOException unreadable) {
            return List.of();
        }
    }

    public static List<String> names(final Path folder) {
        List<String> names = new ArrayList<>();
        for (Path file : files(folder)) {
            names.add(songName(file));
        }
        return names;
    }

    /**
     * The song called {@code name}, with or without the extension, ignoring case. Only files already in the folder
     * can be named, so a name never leads anywhere else.
     */
    public static @Nullable Path find(final Path folder, final String name) {
        String wanted = name.trim();
        if (wanted.toLowerCase(Locale.ROOT).endsWith(EXTENSION)) {
            wanted = wanted.substring(0, wanted.length() - EXTENSION.length());
        }
        for (Path file : files(folder)) {
            if (songName(file).equalsIgnoreCase(wanted)) {
                return file;
            }
        }
        return null;
    }

    /** The file name without its extension. */
    public static String songName(final Path file) {
        String name = file.getFileName().toString();
        return name.toLowerCase(Locale.ROOT).endsWith(EXTENSION)
            ? name.substring(0, name.length() - EXTENSION.length())
            : name;
    }
}
