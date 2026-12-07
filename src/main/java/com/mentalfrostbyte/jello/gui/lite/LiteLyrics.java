package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.music.MusicPlayer;
import com.mentalfrostbyte.jello.music.Track;
import com.mentalfrostbyte.jello.music.lyrics.LyricCredits;
import com.mentalfrostbyte.jello.music.lyrics.Lyrics;
import com.mentalfrostbyte.jello.music.lyrics.LyricsService;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.jspecify.annotations.Nullable;

/**
 * Lyrics as Lite shows them, in the music page and in the in-game corner: which line is sung now and how far, and a
 * line drawn with its sung part lit, word by word where the lyrics are word-timed.
 */
final class LiteLyrics {
    /** Past this, the gap before the next line counts as a break and the finished line is let go. */
    private static final long HOLD_MS = 2_500L;

    private LiteLyrics() {}

    /** The line being sung: {@code progress} is 0..1 through it (always 1 for line-timed lyrics). */
    record Now(Lyrics lyrics, int index, Lyrics.Line line, float progress) {}

    static Lyrics of(@Nullable Track track) {
        return Client.getInstance().getMusicLibrary().lyrics().get(track);
    }

    /** Why there are no lines to show, in words; {@code null} while there are. */
    static @Nullable String missing(@Nullable Track track) {
        if (track == null) return null;
        Lyrics lyrics = of(track);
        if (lyrics.hasLines()) return null;
        if (lyrics.kind() == Lyrics.Kind.INSTRUMENTAL) return Lite.t("Instrumental, enjoy", "纯音乐，请欣赏");
        LyricsService.Why why = Client.getInstance().getMusicLibrary().lyrics().why(track);
        if (why == LyricsService.Why.SEARCHING) return Lite.t("Looking for lyrics…", "正在找歌词…");
        if (why == LyricsService.Why.INSTRUMENTAL) return Lite.t("Instrumental, enjoy", "纯音乐，请欣赏");
        return Lite.t("No lyrics for this song", "这首歌暂无歌词");
    }

    /**
     * What is sung now, or {@code null} between lines, without lyrics, and on the credit lines lyrics open with
     * ("作词 : ..."), which aren't sung.
     */
    static @Nullable Now now(MusicPlayer player) {
        Track track = player.current();
        if (track == null) return null;
        Lyrics lyrics = of(track);
        if (!lyrics.hasLines()) return null;
        long position = player.positionMs();
        int index = lyrics.indexAt(position);
        if (index < 0) return null;
        Lyrics.Line line = lyrics.lines().get(index);
        float progress = progress(lyrics, index, position);
        if (line.text().isBlank() || progress < 0F || LyricCredits.isCredit(line, track)) return null;
        return new Now(lyrics, index, line, progress);
    }

    /** How far line {@code index} is sung at {@code position}, or -1 once it is over and a pause has begun. */
    static float progress(Lyrics lyrics, int index, long position) {
        Lyrics.Line line = lyrics.lines().get(index);
        if (position < line.startMs()) return 0F;
        if (position >= line.endMs()) {
            boolean last = index + 1 >= lyrics.lines().size();
            long nextStart = last ? Long.MAX_VALUE : lyrics.lines().get(index + 1).startMs();
            if (nextStart - line.endMs() > HOLD_MS || position - line.endMs() > HOLD_MS) return -1F;
            return 1F;
        }
        return lyrics.kind() == Lyrics.Kind.WORD ? line.progress(position) : 1F;
    }

    /** Where the sweep's edge falls in {@code text} with {@code lit} (0..1 of its characters) sung. */
    static float edgeX(LiteText.Face face, String text, float size, float lit) {
        lit = Lite.clamp01(lit);
        float chars = lit * text.length();
        int whole = Math.min(text.length(), (int) chars);
        int next = whole;
        if (next < text.length()) next += Character.isHighSurrogate(text.charAt(next)) && next + 1 < text.length() ? 2 : 1;
        float before = LiteText.width(face, text.substring(0, whole), size);
        float glyph = LiteText.width(face, text.substring(0, next), size) - before;
        return before + glyph * (chars - whole) / Math.max(1, next - whole);
    }

    /**
     * Draws {@code text} (vertically centred on {@code cy}) in {@code dim}, then its first {@code lit} again in
     * {@code bright}, clipped at the sweep.
     */
    static void sweep(GuiGraphicsExtractor g, LiteText.Face face, String text, float x, float cy, float size, float lit, int dim, int bright) {
        if (text.isEmpty()) return;
        lit = Lite.clamp01(lit);
        if (lit >= 1F) {
            LiteText.middle(g, face, text, x, cy, size, bright);
            return;
        }
        LiteText.middle(g, face, text, x, cy, size, dim);
        if (lit <= 0F) return;
        float edge = x + edgeX(face, text, size, lit);
        int top = (int) Math.floor(cy - size * 1.2F), bottom = (int) Math.ceil(cy + size * 1.2F);
        int full = (int) Math.floor(edge);
        int left = (int) Math.floor(x - 2F);
        if (full > left) {
            g.enableScissor(left, top, full, bottom);
            try {
                LiteText.middle(g, face, text, x, cy, size, bright);
            } finally {
                g.disableScissor();
            }
        }
        float partial = edge - full;
        if (partial > 0.02F) {
            g.enableScissor(full, top, full + 1, bottom);
            try {
                LiteText.middle(g, face, text, x, cy, size, Lite.mix(dim, bright, partial));
            } finally {
                g.disableScissor();
            }
        }
    }
}
