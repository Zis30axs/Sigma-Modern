package com.mentalfrostbyte.jello.music.lyrics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Whether two services' lyrics of a song run to the same clock, told by the lines that read the same in both. */
public final class LyricsAgreement {

    /** Fewer lines in common than this tell nothing. */
    private static final int ENOUGH = 6;
    /** How far from the usual difference a line may start and still count as on time. */
    private static final long CLOSE_MS = 500L;

    /**
     * @param offsetMs what to add to the other copy's times to put them on the reference's clock
     * @param agrees   at least half of the shared lines keep to that offset
     */
    public record Result(long offsetMs, boolean agrees) {}

    private LyricsAgreement() {}

    /** {@code null} when the two share too few lines to say anything. */
    public static @Nullable Result compare(Lyrics reference, Lyrics other) {
        Map<String, List<Long>> starts = new HashMap<>();
        for (Lyrics.Line line : other.lines()) starts.computeIfAbsent(words(line.text()), k -> new ArrayList<>()).add(line.startMs());
        List<Long> gaps = new ArrayList<>();
        for (Lyrics.Line line : reference.lines()) {
            String key = words(line.text());
            if (key.length() < 4 || !starts.containsKey(key)) continue;
            // A line that comes again (a chorus) is compared with its nearest namesake.
            long gap = Long.MAX_VALUE;
            for (long start : starts.get(key)) {
                if (Math.abs(line.startMs() - start) < Math.abs(gap)) gap = line.startMs() - start;
            }
            gaps.add(gap);
        }
        if (gaps.size() < ENOUGH) return null;
        Collections.sort(gaps);
        long usual = gaps.get(gaps.size() / 2);
        long close = gaps.stream().filter(gap -> Math.abs(gap - usual) <= CLOSE_MS).count();
        return new Result(usual, close * 2 >= gaps.size());
    }

    /** {@code lyrics} with every time moved by {@code offsetMs} (never to before the start). */
    public static Lyrics moved(Lyrics lyrics, long offsetMs) {
        if (offsetMs == 0L) return lyrics;
        List<Lyrics.Line> lines = new ArrayList<>(lyrics.lines().size());
        for (Lyrics.Line line : lyrics.lines()) {
            List<Lyrics.Word> words = line.words().stream()
                .map(word -> new Lyrics.Word(Math.max(0L, word.startMs() + offsetMs), word.durationMs(), word.text())).toList();
            lines.add(new Lyrics.Line(Math.max(0L, line.startMs() + offsetMs), Math.max(0L, line.endMs() + offsetMs), line.text(),
                words, line.translation(), line.romanization()));
        }
        return new Lyrics(lyrics.kind(), List.copyOf(lines));
    }

    private static String words(String text) {
        return text.replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(Locale.ROOT);
    }
}
