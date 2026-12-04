package com.mentalfrostbyte.jello.gui.modern;

import com.mentalfrostbyte.jello.music.Track;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * SigmaModern's look for {@link MusicBrowse}'s download prompt: a card over the music window's page asking whether the
 * song that was middle-clicked should be made into a Notebot score, and the line that says how a download is going.
 */
final class ModernDownloadPrompt {
    private static final int BUTTON_H = 18, BUTTON_GAP = 4, PAD = 8;
    private static final float TITLE = 0.95F, SONG = 0.82F, NOTE = 0.66F;

    private record Line(String text, float scale, int color, float y) {}

    private record Layout(ModernMusicView.Box card, List<Line> lines, List<ModernMusicView.Box> buttons) {}

    private ModernDownloadPrompt() {}

    /** The same numbers for drawing and for clicks. */
    private static Layout layout(ModernMusicView.Box c, Track track) {
        float room = c.w() - 2 * PAD;
        List<Line> lines = new ArrayList<>();
        float y = PAD;
        for (String line : ModernTypography.wrap(ModernTypography.Face.DISPLAY, MusicBrowse.promptTitle(), TITLE, room, 2)) {
            lines.add(new Line(line, TITLE, 0xFFF2F8FC, y));
            y += 12F;
        }
        y += 3F;
        for (String line : ModernTypography.wrap(ModernTypography.Face.TEXT, MusicBrowse.promptSong(track), SONG, room, 2)) {
            lines.add(new Line(line, SONG, 0xFF9FDCFF, y));
            y += 10F;
        }
        for (String note : MusicBrowse.promptNotes(track)) {
            y += 3F;
            for (String line : ModernTypography.wrap(ModernTypography.Face.TEXT, note, NOTE, room, 3)) {
                lines.add(new Line(line, NOTE, 0xFF9DB9CF, y));
                y += 8F;
            }
        }
        y += 7F;
        int choices = MusicBrowse.Download.values().length;
        int height = Math.round(y) + choices * (BUTTON_H + BUTTON_GAP) - BUTTON_GAP + PAD;
        int top = c.y() + Math.max(0, (c.h() - height) / 2);
        List<ModernMusicView.Box> buttons = new ArrayList<>();
        for (int i = 0; i < choices; i++) {
            buttons.add(new ModernMusicView.Box(c.x() + PAD, top + Math.round(y) + i * (BUTTON_H + BUTTON_GAP), c.w() - 2 * PAD, BUTTON_H));
        }
        return new Layout(new ModernMusicView.Box(c.x(), top, c.w(), height), lines, buttons);
    }

    /** Draws the prompt when one is up, else the download line when there is something to say. */
    static void render(GuiGraphicsExtractor g, ModernMusicView.Box c, int mx, int my, boolean aboveStrip) {
        Track track = MusicBrowse.offered();
        if (track == null) {
            drawStatus(g, c, aboveStrip);
            return;
        }
        Layout l = layout(c, track);
        g.nextStratum();
        ModernStyle.rounded(g, c.x() - 4, c.y() - 2, c.w() + 8, c.h() + 4, 8, 0xB3050D16);
        ModernMusicView.Box card = l.card();
        ModernStyle.darkGlass(g, card.x(), card.y(), card.w(), card.h(), 10, 0xF8132A3E);
        for (Line line : l.lines()) {
            ModernTypography.draw(g, line.scale() == TITLE ? ModernTypography.Face.DISPLAY : ModernTypography.Face.TEXT, line.text(),
                card.x() + PAD, card.y() + line.y(), line.scale(), line.color());
        }
        MusicBrowse.Download[] choices = MusicBrowse.Download.values();
        for (int i = 0; i < choices.length; i++) {
            ModernMusicView.Box b = l.buttons().get(i);
            boolean hover = b.contains(mx, my);
            int fill = switch (choices[i]) {
                case FULL -> hover ? 0xFF2F9DD8 : 0xFF237FB6;
                case MELODY -> hover ? 0xFF1F4560 : 0xFF17364C;
                case CANCEL -> hover ? 0x2ECDEBFF : 0x14CDEBFF;
            };
            ModernStyle.rounded(g, b.x(), b.y(), b.w(), b.h(), 8, fill);
            String label = ModernTypography.wrap(ModernTypography.Face.TEXT, MusicBrowse.choiceLabel(choices[i]), 0.78F, b.w() - 8F, 1).getFirst();
            ModernTypography.draw(g, ModernTypography.Face.TEXT, label,
                b.x() + (b.w() - ModernTypography.width(ModernTypography.Face.TEXT, label, 0.78F)) / 2F, b.y() + 5F, 0.78F, 0xFFF0F8FF);
        }
    }

    private static void drawStatus(GuiGraphicsExtractor g, ModernMusicView.Box c, boolean aboveStrip) {
        String status = MusicBrowse.downloadStatus();
        if (status == null) return;
        g.nextStratum();
        int y = c.y() + c.h() - 15 - (aboveStrip ? 34 : 0);
        ModernStyle.rounded(g, c.x() - 3, y, c.w() + 6, 15, 7, 0xF20F2E45);
        String line = ModernTypography.wrap(ModernTypography.Face.TEXT, status, 0.66F, c.w() - 8F, 1).getFirst();
        ModernTypography.draw(g, ModernTypography.Face.TEXT, line, c.x() + 4F, y + 4F, 0.66F, 0xFFD8EEFB);
    }

    /** A click while the prompt is up: a button answers it, anywhere off the card cancels it. */
    static void mouseClicked(ModernMusicView.Box c, double mx, double my, int button) {
        Track track = MusicBrowse.offered();
        if (track == null || button != 0) return;
        Layout l = layout(c, track);
        for (int i = 0; i < l.buttons().size(); i++) {
            if (l.buttons().get(i).contains(mx, my)) {
                MusicBrowse.answer(MusicBrowse.Download.values()[i]);
                return;
            }
        }
        if (!l.card().contains(mx, my)) MusicBrowse.answer(MusicBrowse.Download.CANCEL);
    }
}
