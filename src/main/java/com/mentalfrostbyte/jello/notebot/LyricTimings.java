package com.mentalfrostbyte.jello.notebot;

import com.mentalfrostbyte.jello.music.Track;
import com.mentalfrostbyte.jello.music.lyrics.LyricCredits;
import com.mentalfrostbyte.jello.music.lyrics.Lyrics;
import com.mentalfrostbyte.jello.music.lyrics.LyricsService;
import com.mentalfrostbyte.jello.notebot.transcribe.SungTiming;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** What of a track's word-timed lyrics is sung, for the transcription to follow. */
public final class LyricTimings {

    private LyricTimings() {
    }

    /** @return null when there are no lyrics, they are not word-timed or they hold nothing sung */
    public static @Nullable SungTiming of(final LyricsService.@Nullable Timed found, final Track track) {
        if (found == null) {
            return null;
        }
        return of(found.lyrics(), track, switch (found.basis()) {
            case OWN -> SungTiming.Basis.SAME;
            case AGREED -> SungTiming.Basis.CLOSE;
            case UNCHECKED -> SungTiming.Basis.UNKNOWN;
        });
    }

    /** @return null when the lyrics are not word-timed or hold nothing sung */
    public static @Nullable SungTiming of(final Lyrics lyrics, final Track track, final SungTiming.Basis basis) {
        if (lyrics.kind() != Lyrics.Kind.WORD) {
            return null;
        }
        List<SungTiming.Word> words = new ArrayList<>();
        boolean singing = false;
        for (Lyrics.Line line : lyrics.lines()) {
            // The title and the writers come first, timed like words though nobody sings them. Only there: further on, a
            // "name: ..." line is a duet saying who sings.
            if (!singing && LyricCredits.isCredit(line, track)) {
                continue;
            }
            singing = true;
            for (Lyrics.Word word : line.words()) {
                if (word.text().codePoints().anyMatch(Character::isLetterOrDigit)) {
                    words.add(new SungTiming.Word(word.startMs(), word.durationMs()));
                }
            }
        }
        return words.isEmpty() ? null : new SungTiming(basis, List.copyOf(words));
    }
}
