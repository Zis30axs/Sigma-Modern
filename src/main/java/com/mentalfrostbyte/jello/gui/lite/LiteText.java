package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.jello.gui.modern.LegacyFonts;
import io.github.humbleui.skija.Data;
import io.github.humbleui.skija.Font;
import io.github.humbleui.skija.FontMetrics;
import io.github.humbleui.skija.FontMgr;
import io.github.humbleui.skija.Typeface;
import java.io.InputStream;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Lite's typography: Sigma's own Helvetica Neue (the old Jello's face) for text, and SF UI Display Bold for titles,
 * the way iOS sets a large title over light body copy. All three go through the shared Skia text path, so they are
 * anti-aliased at the device's real density at any GUI scale.
 *
 * <p>Positions are by cap height, not by the font box: {@link #draw} puts the top of a capital at {@code y}, and
 * {@link #middle} centres the capitals on a line, which is what lines text up with icons, switches and pills.</p>
 */
public final class LiteText {
    public enum Face {
        /** Helvetica Neue Medium: labels and body text. */
        TEXT(LegacyFonts.Face.JELLO_MEDIUM, "/assets/minecraft/font/sigma/helvetica_neue_medium.ttf"),
        /** Helvetica Neue Light: secondary lines, large numerals. */
        LIGHT(LegacyFonts.Face.JELLO_LIGHT, "/assets/minecraft/font/sigma/helvetica_neue_light.ttf"),
        /** SF UI Display Bold: titles. */
        TITLE(LegacyFonts.Face.CLASSIC_BOLD, "/assets/minecraft/font/sigma/sf_ui_display_bold.ttf");

        final LegacyFonts.Face legacy;
        final String resource;

        Face(LegacyFonts.Face legacy, String resource) {
            this.legacy = legacy;
            this.resource = resource;
        }
    }

    /**
     * A typeface family the ClickGUI can be set in. {@link #HELVETICA} is Lite's own; {@link #CLASSIC} sets text in
     * Sigma's classic face, with SF UI Display Bold titles either way.
     */
    public enum Family {
        HELVETICA("Helvetica Neue", "Helvetica Neue"),
        CLASSIC("Sigma Classic", "Sigma 经典");

        public final String en;
        public final String zh;

        Family(String en, String zh) {
            this.en = en;
            this.zh = zh;
        }
    }

    /** Ascent above the baseline and cap height, both per em. */
    private record Metrics(float ascent, float cap) {}

    private static final Map<LegacyFonts.Face, Metrics> METRICS = new EnumMap<>(LegacyFonts.Face.class);
    private static final Map<LegacyFonts.Face, String> RESOURCES = Map.of(
        LegacyFonts.Face.JELLO_MEDIUM, "/assets/minecraft/font/sigma/helvetica_neue_medium.ttf",
        LegacyFonts.Face.JELLO_LIGHT, "/assets/minecraft/font/sigma/helvetica_neue_light.ttf",
        LegacyFonts.Face.CLASSIC, "/assets/minecraft/font/sigma/regular.ttf",
        LegacyFonts.Face.CLASSIC_BOLD, "/assets/minecraft/font/sigma/sf_ui_display_bold.ttf");

    private static Family family = Family.HELVETICA;

    /** Sets text in {@code chosen} until the scope closes (the ClickGUI's font setting). */
    public static FamilyScope family(Family chosen) {
        return new FamilyScope(chosen);
    }

    public static final class FamilyScope implements AutoCloseable {
        private final Family previous;

        private FamilyScope(Family chosen) {
            this.previous = family;
            family = chosen;
        }

        @Override
        public void close() {
            family = this.previous;
        }
    }

    /** The legacy face {@code face} draws with in the current family. */
    private static LegacyFonts.Face legacy(Face face) {
        if (family == Family.CLASSIC && face != Face.TITLE) return LegacyFonts.Face.CLASSIC;
        return face.legacy;
    }

    private LiteText() {}

    private static Metrics metrics(Face face) {
        LegacyFonts.Face legacy = legacy(face);
        Metrics cached = METRICS.get(legacy);
        if (cached != null) return cached;
        Metrics result = new Metrics(0.95F, 0.71F);
        try (InputStream in = LiteText.class.getResourceAsStream(RESOURCES.getOrDefault(legacy, face.resource))) {
            if (in != null) {
                try (Data data = Data.makeFromBytes(in.readAllBytes());
                     Typeface typeface = FontMgr.getDefault().makeFromData(data);
                     Font font = new Font(typeface, 100F)) {
                    FontMetrics m = font.getMetrics();
                    float cap = m.getCapHeight() > 0F ? m.getCapHeight() : 71F;
                    result = new Metrics(-m.getAscent() / 100F, cap / 100F);
                }
            }
        } catch (Exception ignored) {
            // The estimate above is close enough for Helvetica Neue and SF Display.
        }
        METRICS.put(legacy, result);
        return result;
    }

    /** Draws {@code text} with the top of its capitals at {@code y}. */
    public static void draw(GuiGraphicsExtractor g, Face face, String text, float x, float y, float size, int color) {
        color = Lite.a(color);
        if (text == null || text.isEmpty() || (color >>> 24) == 0) return;
        Metrics m = metrics(face);
        LegacyFonts.draw(g, legacy(face), text, x, y - (m.ascent - m.cap) * size, size, color);
    }

    /** Draws {@code text} with its capitals centred on {@code centerY}. */
    public static void middle(GuiGraphicsExtractor g, Face face, String text, float x, float centerY, float size, int color) {
        draw(g, face, text, x, centerY - capHeight(face, size) / 2F, size, color);
    }

    /** {@link #middle}, ending at {@code right}. */
    public static void middleRight(GuiGraphicsExtractor g, Face face, String text, float right, float centerY, float size, int color) {
        middle(g, face, text, right - width(face, text, size), centerY, size, color);
    }

    /** {@link #middle}, centred horizontally on {@code centerX}. */
    public static void middleCentered(GuiGraphicsExtractor g, Face face, String text, float centerX, float centerY, float size, int color) {
        middle(g, face, text, centerX - width(face, text, size) / 2F, centerY, size, color);
    }

    public static float width(Face face, String text, float size) {
        return LegacyFonts.width(legacy(face), text, size);
    }

    public static float capHeight(Face face, float size) {
        return metrics(face).cap * size;
    }

    /** {@code text} cut to {@code width} with a trailing ellipsis, or whole if it fits. */
    public static String fit(Face face, String text, float size, float width) {
        if (text == null || text.isEmpty() || width <= 0F) return "";
        if (width(face, text, size) <= width) return text;
        float room = width - width(face, "…", size);
        if (room <= 0F) return "";
        int lo = 0, hi = text.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (width(face, text.substring(0, mid), size) <= room) lo = mid;
            else hi = mid - 1;
        }
        return text.substring(0, lo).stripTrailing() + "…";
    }

    /**
     * Breaks {@code text} into at most {@code maxLines} lines no wider than {@code width}, the last one ellipsised if
     * the text runs on.
     */
    public static java.util.List<String> wrap(Face face, String text, float size, float width, int maxLines) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        if (text == null || text.isBlank() || maxLines <= 0) return lines;
        String[] words = text.trim().split("\\s+");
        StringBuilder line = new StringBuilder();
        int i = 0;
        while (i < words.length) {
            String candidate = line.isEmpty() ? words[i] : line + " " + words[i];
            if (width(face, candidate, size) <= width || line.isEmpty()) {
                line.setLength(0);
                line.append(candidate);
                i++;
                continue;
            }
            if (lines.size() == maxLines - 1) break;
            lines.add(line.toString());
            line.setLength(0);
        }
        if (!line.isEmpty()) {
            StringBuilder rest = new StringBuilder(line);
            for (int j = i; j < words.length; j++) rest.append(' ').append(words[j]);
            lines.add(i < words.length ? fit(face, rest.toString(), size, width) : fit(face, line.toString(), size, width));
        }
        return lines;
    }
}
