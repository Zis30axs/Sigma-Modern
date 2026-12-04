package com.mentalfrostbyte.jello.notebot;

import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;

/**
 * A sound a note block can make: its instrument, set by the block under it, and its pitch, 0 to 24.
 *
 * <p>The instrument numbering follows LiquidBounce's Notebot (GPL-3.0, Copyright (c) 2015 - 2026 CCBlueX).</p>
 */
public record NoteKey(NoteBlockInstrument instrument, int pitch) {

    public static final int PITCHES = 25;
    /** The NBS key of pitch 0. */
    private static final int LOWEST_KEY = 33;

    /** What plays {@code note}; keys outside a note block's two octaves are pulled to the nearest end. */
    public static NoteKey of(final NbsSong.Note note, final boolean pianoOnly) {
        return new NoteKey(
            pianoOnly ? NoteBlockInstrument.HARP : instrumentFor(note.instrument()),
            Math.clamp(note.key() - LOWEST_KEY, 0, PITCHES - 1));
    }

    /** The note block instrument for an NBS instrument id; the harp for a song's own sounds and unknown ids. */
    public static NoteBlockInstrument instrumentFor(final int id) {
        return switch (id) {
            case 1 -> NoteBlockInstrument.BASS;
            case 2 -> NoteBlockInstrument.BASEDRUM;
            case 3 -> NoteBlockInstrument.SNARE;
            case 4 -> NoteBlockInstrument.HAT;
            case 5 -> NoteBlockInstrument.GUITAR;
            case 6 -> NoteBlockInstrument.FLUTE;
            case 7 -> NoteBlockInstrument.BELL;
            case 8 -> NoteBlockInstrument.CHIME;
            case 9 -> NoteBlockInstrument.XYLOPHONE;
            case 10 -> NoteBlockInstrument.IRON_XYLOPHONE;
            case 11 -> NoteBlockInstrument.COW_BELL;
            case 12 -> NoteBlockInstrument.DIDGERIDOO;
            case 13 -> NoteBlockInstrument.BIT;
            case 14 -> NoteBlockInstrument.BANJO;
            case 15 -> NoteBlockInstrument.PLING;
            case 16 -> NoteBlockInstrument.TRUMPET;
            case 17 -> NoteBlockInstrument.TRUMPET_EXPOSED;
            case 18 -> NoteBlockInstrument.TRUMPET_WEATHERED;
            case 19 -> NoteBlockInstrument.TRUMPET_OXIDIZED;
            default -> NoteBlockInstrument.HARP;
        };
    }

    /** The right clicks that take a block from one pitch to another: each raises it by one, and 24 wraps to 0. */
    public static int clicks(final int from, final int to) {
        return Math.floorMod(to - from, PITCHES);
    }
}
