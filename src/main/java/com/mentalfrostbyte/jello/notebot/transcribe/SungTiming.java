package com.mentalfrostbyte.jello.notebot.transcribe;

import java.util.List;

/**
 * When a song is sung, as word-timed lyrics tell it.
 *
 * @param basis how far the times can be relied on for the audio being transcribed
 * @param words in order of time
 */
public record SungTiming(Basis basis, List<Word> words) {

    public enum Basis {
        /** Timed to the very audio: followed as they are. */
        SAME,
        /** Another copy's, already known to keep time with this one: nudged to where they sit best. */
        CLOSE,
        /** Another copy's, with nothing known: checked against the audio first, then nudged. */
        UNKNOWN
    }

    /** A sung word (in Chinese, a character): when it starts and how long it is held. */
    public record Word(long startMs, long durationMs) {
    }
}
