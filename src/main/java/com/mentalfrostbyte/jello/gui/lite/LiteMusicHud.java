package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.modern.ModernCoverColors;
import com.mentalfrostbyte.jello.gui.modern.ModernCovers;
import com.mentalfrostbyte.jello.music.AudioAnalyzer;
import com.mentalfrostbyte.jello.music.MusicPlayer;
import com.mentalfrostbyte.jello.music.Spectrum;
import com.mentalfrostbyte.jello.music.Track;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import org.jspecify.annotations.Nullable;

/**
 * Lite's in-game now-playing corner, the way Jello had it: at the bottom left, a spectrum rising from the screen's edge
 * and over it a glass card with the cover, the song and the line being sung, lit word by word. It shows while music
 * plays and fades out when it pauses; it steps aside while the chat is open. Setting: {@link LiteGuiSettings#musicHud}.
 */
final class LiteMusicHud {
    private static final int MARGIN = 6;
    private static final int CARD_H = 34;
    private static final int COVER = 26;
    private static final int BAR_W = 3, BAR_GAP = 1;
    private static final float BAR_MAX = 38F;
    private static final int MAX_BARS = 160;
    private static final float[] BARS = new float[MAX_BARS];
    private static float presence;
    private static int shownLine = -1;
    private static @Nullable String shownTrack;
    private static long lineAt;
    /** The cover's colour for the spectrum: 0 = none known (use the accent); eased into {@link #spectrumNow}. */
    private static int coverColor;
    private static @Nullable String coverTrack;
    private static int spectrumNow;

    private LiteMusicHud() {}

    static void render(GuiGraphicsExtractor g, float dt) {
        Minecraft mc = Minecraft.getInstance();
        LiteGuiSettings settings = Client.getInstance().getLiteGuiSettings();
        MusicPlayer player = Client.getInstance().getMusicPlayer();
        Track track = player.current();
        boolean show = settings.musicHud && track != null && player.isPlaying() && !(mc.gui.screen() instanceof ChatScreen);
        presence = Lite.approach(presence, show ? 1F : 0F, dt, show ? 6F : 4F);
        if (presence < 0.01F || track == null) {
            if (!show) java.util.Arrays.fill(BARS, 0F);
            return;
        }
        int screenW = g.guiWidth(), screenH = g.guiHeight();
        // Everything stays left of the hotbar.
        int room = screenW / 2 - 91 - 6;
        if (room < 80) return;
        int accent = LiteTheme.p().accent();
        float a = Lite.easeOut(presence);
        try (var fade = Lite.fade(a)) {
            spectrum(g, player, room, screenH, spectrumColor(track, accent, dt), dt);
            card(g, player, track, Math.min(200, room - MARGIN), screenH, accent);
        }
    }

    /**
     * The spectrum takes its colour from the cover, easing to the new one when the song changes. While a new cover is
     * still being looked at the previous colour stays; a cover with no colour to pick (or none) falls back to the accent.
     */
    private static int spectrumColor(Track track, int accent, float dt) {
        if (!track.id().equals(coverTrack)) {
            int known = ModernCoverColors.accentOf(track);
            if (known != -1) {
                coverColor = known;
                coverTrack = track.id();
            }
        }
        int target = coverColor != 0 ? coverColor : accent;
        if (spectrumNow == 0) spectrumNow = target;
        spectrumNow = Lite.mix(spectrumNow, target, 1F - (float) Math.exp(-dt * 3F));
        return spectrumNow;
    }

    /** Bars along the bottom edge from the left to the hotbar, low notes on the left; quick to rise, slow to fall. */
    private static void spectrum(GuiGraphicsExtractor g, MusicPlayer player, int room, int screenH, int accent, float dt) {
        Spectrum spectrum = player.isBuffering() ? null : player.spectrum();
        float[] bands = spectrum == null ? null : spectrum.bands();
        int count = Math.min(MAX_BARS, Math.max(8, room / (BAR_W + BAR_GAP)));
        int top = Lite.withAlpha(accent, 0.18F), bottom = Lite.withAlpha(accent, 0.62F);
        for (int i = 0; i < count; i++) {
            float target = 0F;
            if (bands != null) {
                // The lower two thirds of the bands carry nearly all of a song; the top third barely moves.
                float at = i * (AudioAnalyzer.BANDS * 0.7F - 1F) / Math.max(1, count - 1);
                int b = Math.min(AudioAnalyzer.BANDS - 1, (int) at);
                float frac = at - b;
                float v = bands[b] * (1F - frac) + bands[Math.min(AudioAnalyzer.BANDS - 1, b + 1)] * frac;
                target = Math.min(1F, (float) Math.pow(v, 1.4) * 1.15F);
            }
            BARS[i] = Lite.approach(BARS[i], target, dt, target > BARS[i] ? 26F : 6F);
            int h = Math.round(BARS[i] * BAR_MAX);
            if (h < 1) continue;
            int x = i * (BAR_W + BAR_GAP);
            LiteShapes.gradient(g, x, screenH - h, BAR_W, h, 1F, top, bottom);
        }
    }

    private static void card(GuiGraphicsExtractor g, MusicPlayer player, Track track, int w, int screenH, int accent) {
        int x = MARGIN, y = screenH - MARGIN - CARD_H;
        LiteGlass.hud(g, x, y, w, CARD_H, 11F, 0.62F, 1F);
        int coverX = x + 4, coverY = y + (CARD_H - COVER) / 2;
        ModernCovers.draw(g, track, coverX, coverY, COVER, 0.2F, Lite.withAlpha(0xFFFFFF, Lite.groupAlpha()));
        int tx = coverX + COVER + 7;
        int textRoom = x + w - 8 - tx;
        float titleCy = y + 11.5F, lineCy = y + 23.5F;
        String title = track.artist().isEmpty() ? track.title() : track.title() + "  ·  " + track.artist();
        LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, title, 7.5F, textRoom), tx, titleCy, 7.5F, LiteTheme.p().ink());

        LiteLyrics.Now now = LiteLyrics.now(player);
        if (now == null) {
            shownLine = -1;
            LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, track.album().isEmpty() ? track.artist() : track.album(), 6.5F, textRoom),
                tx, lineCy, 6.5F, LiteTheme.p().ink2());
        } else {
            if (now.index() != shownLine || !track.id().equals(shownTrack)) {
                shownLine = now.index();
                shownTrack = track.id();
                lineAt = System.nanoTime();
            }
            // A new line rises into place.
            float t = Lite.easeOut(Lite.clamp01(Lite.since(lineAt) / 0.25F));
            String text = LiteText.fit(LiteText.Face.TEXT, now.line().text().strip(), 7F, textRoom);
            int lit = Lite.mix(accent, LiteTheme.p().dark() ? 0xFFFFFFFF : 0xFF000000, 0.15F);
            try (var fade = Lite.fade(t)) {
                LiteLyrics.sweep(g, LiteText.Face.TEXT, text, tx, lineCy + (1F - t) * 3F, 7F, now.progress(), LiteTheme.p().ink3(), lit);
            }
        }

        // How far through the song, as a hairline along the card's foot.
        float progress = Lite.clamp01(player.progress());
        int barX = tx, barW = x + w - 8 - tx;
        LiteShapes.fill(g, barX, y + CARD_H - 4, barW, 1, 0.5F, Lite.a(LiteHud.shade(0x14000000)));
        if (progress > 0F) LiteShapes.fill(g, barX, y + CARD_H - 4, Math.max(1, Math.round(barW * progress)), 1, 0.5F, Lite.withAlpha(accent, 0.8F));
    }
}
