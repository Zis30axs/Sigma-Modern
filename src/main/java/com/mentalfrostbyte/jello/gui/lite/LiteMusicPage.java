package com.mentalfrostbyte.jello.gui.lite;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.lite.LiteUi.Rect;
import com.mentalfrostbyte.jello.gui.modern.ModernCovers;
import com.mentalfrostbyte.jello.music.ListSource;
import com.mentalfrostbyte.jello.music.MusicLibrary;
import com.mentalfrostbyte.jello.music.MusicPlayer;
import com.mentalfrostbyte.jello.music.Track;
import com.mentalfrostbyte.jello.music.lyrics.Lyrics;
import com.mentalfrostbyte.jello.music.lyrics.LyricsService;
import com.mentalfrostbyte.jello.music.netease.NeteaseAccount;
import com.mentalfrostbyte.jello.music.netease.NeteaseApi;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * The music player, a window of its own inside the ClickGUI: the screen's sidebar steps aside and this page draws the
 * whole window in three columns.
 *
 * <ul>
 *   <li>Left: Discover, Search, Hot Songs, Daily Mix and Playlists, then the NetEase account (sign in by QR code,
 *       sign out) and which source the lyrics come from.</li>
 *   <li>Middle: what the chosen entry lists. Discover shows NetEase's recommended playlists as cards (the charts
 *       when those can't be had) and a list to start from: the daily picks once signed in, else the hot chart.</li>
 *   <li>Right: now playing (cover, heart, word-by-word lyrics) or the queue, over the progress bar, the transport
 *       (shuffle, previous, play, next, repeat), the volume and the lyrics and full-screen buttons.</li>
 * </ul>
 *
 * <p>Hearts are this client's own favourites, kept in the Lite settings; NetEase's liked songs are not touched. It is a
 * view of the client's one {@link MusicPlayer}; nothing here plays on its own.</p>
 */
final class LiteMusicPage extends LitePage {
    private enum Section {
        DISCOVER(LiteIcons.Icon.HOUSE, "Discover", "发现"),
        SEARCH(LiteIcons.Icon.SEARCH, "Search", "搜索"),
        HOT(LiteIcons.Icon.FLAME, "Hot Songs", "热歌"),
        DAILY(LiteIcons.Icon.RADIO, "Daily Mix", "每日推荐"),
        PLAYLISTS(LiteIcons.Icon.PLAYLIST, "Playlists", "歌单");

        final LiteIcons.Icon icon;
        final String en;
        final String zh;

        Section(LiteIcons.Icon icon, String en, String zh) {
            this.icon = icon;
            this.en = en;
            this.zh = zh;
        }

        String label() {
            return Lite.t(this.en, this.zh);
        }
    }

    private static final int ROW = 28;
    private static final int PLAYLIST_LIMIT = 200;
    private static final long FAVOURITES = -1L;
    private static final long[] CHARTS = {NeteaseApi.CHART_HOT, NeteaseApi.CHART_NEW, NeteaseApi.CHART_SOARING, NeteaseApi.CHART_ORIGINAL};
    private static final String[][] CHART_NAMES = {{"Hot", "热歌榜"}, {"New", "新歌榜"}, {"Rising", "飙升榜"}, {"Original", "原创榜"}};
    private static final int NETEASE_RED = 0xFFE60026;
    private static final int QQ_GREEN = 0xFF31C27C;

    private final LiteField search = new LiteField(60);
    private Section section = Section.DISCOVER;
    /** The playlist opened over the section, or {@code null}; {@link #FAVOURITES} is the hearted songs. */
    private NeteaseApi.@Nullable PlaylistInfo open;
    private boolean login;
    private int chart;
    private int cardStart;
    private boolean queueTab;
    private boolean fullscreen;
    private long fullscreenAt;
    private @Nullable String searched;
    private @Nullable CompletableFuture<ListSource> results;
    private @Nullable String qrFor;
    private @Nullable BitMatrix qr;
    private float volumeBeforeMute = MusicPlayer.DEFAULT_VOLUME;

    LiteMusicPage(LiteClickGuiScreen ui) {
        super(ui);
        this.search.onSubmit = text -> {
            String q = text.strip();
            if (q.isEmpty()) {
                this.searched = null;
                this.results = null;
            } else {
                this.searched = q;
                this.results = library().search(q);
            }
            this.ui.resetScroll("music-SEARCH");
        };
    }

    private static MusicPlayer player() {
        return Client.getInstance().getMusicPlayer();
    }

    private static MusicLibrary library() {
        return Client.getInstance().getMusicLibrary();
    }

    private static boolean signedIn() {
        NeteaseAccount account = library().account();
        return account != null && account.state().phase() == NeteaseAccount.Phase.SIGNED_IN;
    }

    private static <T> @Nullable T ready(@Nullable CompletableFuture<T> future) {
        return future != null && future.isDone() && !future.isCompletedExceptionally() ? future.join() : null;
    }

    private static void save() {
        Client.getInstance().saveConfig();
    }

    void restoreNavigation(LiteGuiNavigation nav) {
        this.section = Section.DISCOVER;
        for (Section candidate : Section.values()) {
            if (candidate.name().equalsIgnoreCase(nav.musicSection)) {
                this.section = candidate;
                break;
            }
        }
        this.chart = Math.clamp(nav.musicChart, 0, CHARTS.length - 1);
        this.cardStart = Math.max(0, nav.musicCardStart);
        this.queueTab = nav.musicQueue;
        this.fullscreen = nav.musicFullscreen;
        this.fullscreenAt = System.nanoTime() - 300_000_000L;
        this.search.set(nav.musicSearch == null ? "" : nav.musicSearch.strip());
        this.searched = this.search.text.isEmpty() ? null : this.search.text;
        this.results = null;

        this.open = null;
        if (this.section == Section.PLAYLISTS && nav.musicPlaylistId == FAVOURITES) {
            this.open = new NeteaseApi.PlaylistInfo(FAVOURITES, "", null, 0);
        } else if ((this.section == Section.DISCOVER || this.section == Section.PLAYLISTS)
                && this.section.name().equalsIgnoreCase(nav.musicSection) && nav.musicPlaylistId > 0
                && nav.musicPlaylistName != null && !nav.musicPlaylistName.isBlank()) {
            this.open = new NeteaseApi.PlaylistInfo(nav.musicPlaylistId, nav.musicPlaylistName, null,
                    Math.max(0, nav.musicPlaylistTrackCount));
        }
    }

    void saveNavigation(LiteGuiNavigation nav) {
        nav.musicSection = this.section.name();
        nav.musicChart = this.chart;
        nav.musicCardStart = this.cardStart;
        nav.musicQueue = this.queueTab;
        nav.musicFullscreen = this.fullscreen;
        nav.musicSearch = this.searched == null ? "" : this.searched;
        nav.musicPlaylistId = this.open == null ? 0L : this.open.id();
        nav.musicPlaylistName = this.open == null ? "" : this.open.name();
        nav.musicPlaylistTrackCount = this.open == null ? 0 : this.open.trackCount();
    }

    @Override
    void opened() {
        if (this.searched != null) this.search.set(this.searched);
    }

    /** Esc first leaves full screen, the sign-in card or an opened playlist; returns whether it did. */
    @Override
    boolean escape() {
        if (this.fullscreen) {
            this.fullscreen = false;
            return true;
        }
        if (this.login) {
            closeLogin();
            return true;
        }
        if (this.open != null) {
            this.open = null;
            return true;
        }
        return false;
    }

    @Override
    boolean keyPressed(KeyEvent e) {
        MusicPlayer player = player();
        switch (e.key()) {
            case GLFW.GLFW_KEY_SPACE -> player.toggle();
            case GLFW.GLFW_KEY_LEFT -> player.seek(Math.max(0L, player.positionMs() - 5000L));
            case GLFW.GLFW_KEY_RIGHT -> player.seek(player.positionMs() + 5000L);
            default -> {
                return false;
            }
        }
        return true;
    }

    private void toggleFullscreen() {
        this.fullscreen = !this.fullscreen;
        this.fullscreenAt = System.nanoTime();
    }

    // --- layout -------------------------------------------------------------------------------------------

    @Override
    void render(GuiGraphicsExtractor g, Rect area) {
        if (this.login && signedIn()) {
            this.login = false;
            this.ui.toast(Lite.t("Signed in to NetEase", "已登录网易云音乐"));
        }
        if (this.fullscreen) {
            fullscreen(g, area);
            return;
        }
        boolean wideRail = area.w() >= 640;
        int railW = wideRail ? 128 : 36;
        boolean side = area.w() >= 560;
        int rightW = side ? Math.clamp(Math.round(area.w() * 0.33F), 200, 262) : 0;
        int top = area.y() + 28, bottom = area.bottom() - 10;
        Rect rail = new Rect(area.x() + 10, top, railW, bottom - top);
        Rect right = new Rect(area.right() - 10 - rightW, top, rightW, bottom - top);
        int midX = rail.right() + 8;
        Rect middle = new Rect(midX, top, (side ? right.x() - 8 : area.right() - 10) - midX, bottom - top);
        rail(g, rail, wideRail);
        LiteUi.card(g, middle, 12F);
        if (side) {
            LiteUi.card(g, right, 12F);
            nowPlayingPanel(g, right);
            middle(g, middle);
        } else {
            int strip = 36;
            middle(g, new Rect(middle.x(), middle.y(), middle.w(), middle.h() - strip));
            miniPlayer(g, new Rect(middle.x(), middle.bottom() - strip, middle.w(), strip));
        }
    }

    // --- left column ----------------------------------------------------------------------------------------

    private void rail(GuiGraphicsExtractor g, Rect r, boolean wide) {
        LiteTheme.Palette p = LiteTheme.p();
        int headCy = r.y() + 12;
        if (wide) {
            LiteIcons.centered(g, LiteIcons.Icon.MUSIC, r.x() + 12, headCy, 13F, p.accent());
            LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, Lite.t("Music Player", "音乐播放器"), 9.5F, r.w() - 30),
                r.x() + 25, headCy, 9.5F, p.ink());
        } else {
            LiteIcons.centered(g, LiteIcons.Icon.MUSIC, r.cx(), headCy, 13F, p.accent());
        }
        int y = r.y() + 32;
        for (Section s : Section.values()) {
            Rect item = new Rect(r.x(), y, r.w(), 22);
            boolean chosen = s == this.section && this.open == null && !this.login;
            boolean hover = this.ui.over(item);
            if (chosen) LiteShapes.fill(g, item.x(), item.y(), item.w(), item.h(), 9F, p.wash(0.14F));
            else if (hover) LiteShapes.fill(g, item.x(), item.y(), item.w(), item.h(), 9F, p.fill());
            int ink = chosen ? p.accent() : p.ink();
            if (wide) {
                LiteIcons.centered(g, s.icon, item.x() + 13, item.cy(), 10F, chosen ? p.accent() : p.ink2());
                LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, s.label(), 8F, item.w() - 34), item.x() + 27, item.cy(), 8F, ink);
            } else {
                LiteIcons.centered(g, s.icon, item.cx(), item.cy(), 10F, chosen ? p.accent() : p.ink2());
            }
            this.ui.hit(item, (b, mx, my) -> {
                if (b == 0) choose(s);
            });
            y += 25;
        }

        Rect qq = new Rect(r.x(), r.bottom() - 22, r.w(), 22);
        Rect netease = new Rect(r.x(), qq.y() - 25, r.w(), 22);
        LiteUi.hairline(g, r.x() + 4, r.right() - 4, netease.y() - 6);
        String nickname = nickname();
        sourceRow(g, netease, wide, LiteIcons.Icon.NETEASE, NETEASE_RED, Lite.t("NetEase Music", "网易云音乐"), signedIn(),
            () -> accountMenu(netease, nickname));
        sourceRow(g, qq, wide, LiteIcons.Icon.QQ_LYRICS, QQ_GREEN, Lite.t("QQ Music (Lyrics)", "QQ 音乐（歌词）"), false, () -> lyricsMenu(qq));
    }

    private void sourceRow(GuiGraphicsExtractor g, Rect row, boolean wide, LiteIcons.Icon icon, int color, String label, boolean dot, Runnable click) {
        LiteTheme.Palette p = LiteTheme.p();
        if (this.ui.over(row)) LiteShapes.fill(g, row.x(), row.y(), row.w(), row.h(), 9F, p.fill());
        float iconX = wide ? row.x() + 13 : row.cx();
        LiteIcons.centered(g, icon, iconX, row.cy(), 12F, color);
        if (dot) LiteShapes.circle(g, Math.round(iconX + 3), row.y() + 13, 5, 0xFF34C759);
        if (wide) {
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, label, 7.5F, row.w() - 42), row.x() + 27, row.cy(), 7.5F, p.ink());
            LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_DOWN, row.right() - 10, row.cy(), 7F, p.ink3());
        }
        this.ui.hit(row, (b, mx, my) -> {
            if (b == 0) click.run();
        });
    }

    private static @Nullable String nickname() {
        NeteaseAccount account = library().account();
        if (account == null || account.state().phase() != NeteaseAccount.Phase.SIGNED_IN) return null;
        NeteaseAccount.Profile profile = ready(account.profile());
        return profile == null ? null : profile.nickname();
    }

    private void accountMenu(Rect anchor, @Nullable String nickname) {
        NeteaseAccount account = library().account();
        if (account == null) {
            this.ui.toast(Lite.t("NetEase can't be reached right now", "现在连不上网易云音乐"));
            return;
        }
        if (signedIn()) {
            String who = nickname == null ? Lite.t("Signed in", "已登录") : Lite.t("Signed in as ", "已登录：") + nickname;
            this.ui.menu(anchor, List.of(who, Lite.t("Sign out", "退出登录")), -1, i -> {
                if (i == 1) {
                    account.signOut();
                    this.ui.toast(Lite.t("Signed out of NetEase", "已退出网易云音乐"));
                }
            });
        } else {
            this.ui.menu(anchor, List.of(Lite.t("Sign in with a QR code", "扫码登录")), -1, i -> openLogin());
        }
    }

    private void lyricsMenu(Rect anchor) {
        LyricsService lyrics = library().lyrics();
        List<String> items = List.of(
            Lite.t("Lyrics: auto (NetEase word timing, QQ fills in)", "歌词：自动（网易云逐字，缺了用 QQ）"),
            Lite.t("Lyrics: QQ Music only", "歌词：只用 QQ 音乐"),
            Lite.t("Lyrics: NetEase only", "歌词：只用网易云"));
        LyricsService.Channel[] channels = {LyricsService.Channel.MIX, LyricsService.Channel.QQ, LyricsService.Channel.NETEASE};
        int chosen = 0;
        for (int i = 0; i < channels.length; i++) if (channels[i] == lyrics.channel()) chosen = i;
        this.ui.menu(anchor, items, chosen, i -> {
            lyrics.setChannel(channels[i]);
            save();
        });
    }

    private void choose(Section s) {
        this.section = s;
        this.open = null;
        if (this.login) closeLogin();
        this.ui.resetScroll("music-" + s.name());
        if (s == Section.SEARCH) this.ui.focus(this.search);
    }

    // --- middle column -------------------------------------------------------------------------------------

    private void middle(GuiGraphicsExtractor g, Rect r) {
        if (this.login) {
            login(g, r);
            return;
        }
        if (this.open != null) {
            opened(g, r, this.open);
            return;
        }
        switch (this.section) {
            case DISCOVER -> discover(g, r);
            case SEARCH -> searchPage(g, r);
            case HOT -> hot(g, r);
            case DAILY -> daily(g, r);
            case PLAYLISTS -> playlists(g, r);
        }
    }

    /** The large title and the line under it; returns where the content starts. */
    private int header(GuiGraphicsExtractor g, Rect r, String title, @Nullable String subtitle, int room) {
        LiteTheme.Palette p = LiteTheme.p();
        LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, title, 14F, room), r.x() + 12, r.y() + 17, 14F, p.ink());
        if (subtitle != null) {
            LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, subtitle, 7F, room), r.x() + 12, r.y() + 32, 7F, p.ink2());
            return r.y() + 44;
        }
        return r.y() + 32;
    }

    private void discover(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        int y = header(g, r, Lite.t("Discover", "发现"), Lite.t("Explore music and find your style.", "发现好音乐，找到你的风格。"), r.w() - 70);
        List<NeteaseApi.PlaylistInfo> cards = discoverCards();
        int inner = r.w() - 24, gap = 6;
        int visible = Math.max(2, (inner + gap) / (74 + gap));
        int size = Math.min(104, (inner - gap * (visible - 1)) / visible);
        size = Math.min(size, Math.max(48, (r.h() - (y - r.y())) / 2 - 20));
        int maxStart = Math.max(0, cards.size() - visible);
        // The four fallback charts may render before the user's much longer recommended list arrives.
        int first = Math.clamp(this.cardStart, 0, maxStart);
        int pageSize = visible;
        arrow(g, new Rect(r.right() - 44, r.y() + 10, 15, 15), LiteIcons.Icon.CHEVRON_LEFT, first > 0,
            () -> this.cardStart = Math.max(0, first - pageSize));
        arrow(g, new Rect(r.right() - 26, r.y() + 10, 15, 15), LiteIcons.Icon.CHEVRON_RIGHT, first < maxStart,
            () -> this.cardStart = Math.min(maxStart, first + pageSize));
        for (int i = 0; i < visible && first + i < cards.size(); i++) {
            playlistCard(g, new Rect(r.x() + 12 + i * (size + gap), y, size, size), cards.get(first + i));
        }
        if (cards.isEmpty()) {
            LiteText.middleCentered(g, LiteText.Face.LIGHT, Lite.t("Loading…", "正在载入…"), r.cx(), y + size / 2F, 7.5F, p.ink3());
        }
        y += size + 12;

        boolean daily = signedIn();
        CompletableFuture<ListSource> list = daily ? library().daily() : library().chart();
        LiteText.middle(g, LiteText.Face.TITLE, daily ? Lite.t("Recommended for You", "为你推荐") : Lite.t("Popular Now", "热门推荐"), r.x() + 12, y + 6, 9.5F,
            p.ink());
        playAll(g, r.right() - 12, y + 6, list);
        y += 16;
        songs(g, new Rect(r.x() + 6, y, r.w() - 12, r.bottom() - 6 - y), "music-DISCOVER", list, null);
    }

    /** NetEase's recommended playlists, or the four charts until (or unless) they come. */
    private static List<NeteaseApi.PlaylistInfo> discoverCards() {
        List<NeteaseApi.PlaylistInfo> recommended = ready(library().recommendedPlaylists());
        if (recommended != null && !recommended.isEmpty()) return recommended;
        List<NeteaseApi.PlaylistInfo> charts = new ArrayList<>();
        for (int i = 0; i < CHARTS.length; i++) {
            ListSource source = ready(chartSongs(i));
            String cover = source == null || source.tracks().isEmpty() ? null : source.tracks().getFirst().cover();
            charts.add(new NeteaseApi.PlaylistInfo(CHARTS[i], chartName(i), cover, source == null ? 0 : source.tracks().size()));
        }
        return charts;
    }

    private static String chartName(int i) {
        return Lite.t(CHART_NAMES[i][0], CHART_NAMES[i][1]);
    }

    private static CompletableFuture<ListSource> chartSongs(int i) {
        return library().playlist(CHARTS[i], "网易云 · " + CHART_NAMES[i][1], 100);
    }

    private void arrow(GuiGraphicsExtractor g, Rect r, LiteIcons.Icon icon, boolean enabled, Runnable click) {
        LiteTheme.Palette p = LiteTheme.p();
        boolean hover = enabled && this.ui.over(r);
        LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), r.h() / 2F, hover ? p.fill2() : p.fill());
        LiteIcons.centered(g, icon, r.cx(), r.cy(), 8F, enabled ? p.ink() : p.ink4());
        if (enabled) {
            this.ui.hit(r, (b, mx, my) -> {
                if (b == 0) click.run();
            });
        }
    }

    private static Track coverOf(NeteaseApi.PlaylistInfo list) {
        return new Track("netease-playlist:" + list.id(), list.name(), "", "", "", 0L, list.cover());
    }

    private static CompletableFuture<ListSource> songsOf(NeteaseApi.PlaylistInfo list) {
        if (list.id() == FAVOURITES) return CompletableFuture.completedFuture(favourites());
        for (int i = 0; i < CHARTS.length; i++) if (CHARTS[i] == list.id()) return chartSongs(i);
        return library().playlist(list.id(), list.name(), PLAYLIST_LIMIT);
    }

    private static ListSource favourites() {
        return new ListSource(Lite.t("Liked songs", "我喜欢的音乐"), List.copyOf(Client.getInstance().getLiteGuiSettings().favourites));
    }

    private static String songCount(int count) {
        return Lite.chinese() ? count + " 首" : count + (count == 1 ? " song" : " songs");
    }

    private void playlistCard(GuiGraphicsExtractor g, Rect c, NeteaseApi.PlaylistInfo list) {
        LiteTheme.Palette p = LiteTheme.p();
        boolean hover = this.ui.over(c);
        float lift = this.ui.animate("music-card-" + list.id(), hover ? 1F : 0F, 16F);
        int y = Math.round(c.y() - lift * 2F);
        LiteShapes.shadow(g, c.x(), y, c.w(), c.h(), 10F, 6F + lift * 4F, 2, p.dark() ? 0x40000000 : 0x1F000000);
        ModernCovers.draw(g, coverOf(list), c.x(), y, c.w(), 0.1F, Lite.a(0xFFFFFFFF));
        LiteShapes.gradient(g, c.x(), y + c.h() / 3, c.w(), c.h() - c.h() / 3, c.w() * 0.1F, 0x00000000, 0xA0000000);
        int room = c.w() - 14;
        LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, list.name(), 8F, room), c.x() + 7, y + c.h() - 19, 8F, 0xFFFFFFFF);
        if (list.trackCount() > 0) {
            LiteText.middle(g, LiteText.Face.LIGHT, songCount(list.trackCount()), c.x() + 7, y + c.h() - 9, 6.5F, 0xD9FFFFFF);
        }
        Rect play = new Rect(Math.round(c.cx() - 9), Math.round(y + c.h() / 2F - 14), 18, 18);
        if (hover) {
            LiteShapes.shadow(g, play.x(), play.y(), play.w(), play.h(), 9F, 4F, 1, 0x40000000);
            LiteShapes.circle(g, play.x(), play.y(), play.w(), this.ui.over(play) ? 0xFFFFFFFF : 0xF2FFFFFF);
            LiteIcons.centered(g, LiteIcons.Icon.PLAY, play.cx() + 0.8F, play.cy(), 8F, p.accent());
        }
        this.ui.hit(c, (b, mx, my) -> {
            if (b == 0) openList(list);
        });
        if (hover) {
            this.ui.hit(play, (b, mx, my) -> {
                if (b == 0) playLater(songsOf(list), 0);
            });
        }
    }

    private void openList(NeteaseApi.PlaylistInfo list) {
        this.open = list;
        this.ui.resetScroll("music-open-" + list.id());
    }

    /** Plays {@code future}'s songs from {@code start} once they have arrived. */
    private void playLater(CompletableFuture<ListSource> future, int start) {
        ListSource now = ready(future);
        if (now != null) {
            if (!now.tracks().isEmpty()) player().setSource(now, start, true);
            return;
        }
        this.ui.toast(Lite.t("Loading…", "正在载入…"));
        future.thenAccept(source -> Minecraft.getInstance().execute(() -> {
            if (!source.tracks().isEmpty()) player().setSource(source, start, true);
        }));
    }

    /** The accent "Play all" at the right of a heading row. */
    private void playAll(GuiGraphicsExtractor g, int right, float cy, @Nullable CompletableFuture<ListSource> list) {
        LiteTheme.Palette p = LiteTheme.p();
        ListSource source = ready(list);
        if (source == null || source.tracks().isEmpty()) return;
        String label = Lite.t("Play All", "播放全部");
        int w = Math.round(LiteText.width(LiteText.Face.TEXT, label, 7.5F)) + 22;
        Rect r = new Rect(right - w, Math.round(cy - 8), w, 16);
        if (this.ui.over(r)) LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), 8F, p.wash(0.12F));
        LiteIcons.centered(g, LiteIcons.Icon.PLAY, r.x() + 9, r.cy(), 7.5F, p.accent());
        LiteText.middle(g, LiteText.Face.TEXT, label, r.x() + 16, r.cy(), 7.5F, p.accent());
        this.ui.hit(r, (b, mx, my) -> {
            if (b != 0) return;
            MusicPlayer player = player();
            int start = player.shuffle() ? ThreadLocalRandom.current().nextInt(source.tracks().size()) : 0;
            player.setSource(source, start, true);
        });
    }

    private void searchPage(GuiGraphicsExtractor g, Rect r) {
        int y = header(g, r, Lite.t("Search", "搜索"), Lite.t("Songs, artists and albums on NetEase", "在网易云音乐里找歌曲、歌手和专辑"), r.w() - 24);
        Rect field = new Rect(r.x() + 12, y, r.w() - 24, 20);
        this.search.draw(g, field, Lite.t("Songs, artists, albums · Enter", "歌曲、歌手、专辑 · 回车搜索"), this.ui.focused(this.search),
            this.ui.over(field), LiteIcons.Icon.SEARCH);
        this.ui.hit(field, (b, mx, my) -> {
            if (b == 0 && !this.search.text.isEmpty() && mx >= field.right() - 16) {
                this.search.set("");
                this.searched = null;
                this.results = null;
                return;
            }
            this.ui.focus(this.search);
        });
        if (!this.search.text.isEmpty()) {
            LiteIcons.centered(g, LiteIcons.Icon.XMARK_CIRCLE, field.right() - 9, field.cy(), 9F, LiteTheme.p().ink3());
        }
        y += 28;
        if (this.searched != null) {
            // Reuse the library cache only when the restored search results are actually on screen.
            if (this.results == null) this.results = library().search(this.searched);
            LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, Lite.t("Results for ", "搜索 · ") + this.searched, 9F, r.w() - 100),
                r.x() + 12, y + 6, 9F, LiteTheme.p().ink());
            playAll(g, r.right() - 12, y + 6, this.results);
            y += 16;
        }
        songs(g, new Rect(r.x() + 6, y, r.w() - 12, r.bottom() - 6 - y), "music-SEARCH", this.searched == null ? null : this.results,
            Lite.t("Type a song or an artist above, then Enter", "在上方输入歌名或歌手，按回车搜索"));
    }

    private void hot(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        int y = header(g, r, Lite.t("Hot Songs", "热歌"), Lite.t("NetEase Cloud Music charts", "网易云音乐排行榜"), r.w() - 24);
        int x = r.x() + 12;
        for (int i = 0; i < CHARTS.length; i++) {
            String label = chartName(i);
            int w = Math.round(LiteText.width(LiteText.Face.TEXT, label, 7.5F)) + 16;
            Rect chip = new Rect(x, y, w, 17);
            boolean chosen = i == this.chart;
            LiteShapes.fill(g, chip.x(), chip.y(), chip.w(), chip.h(), 8.5F, chosen ? p.accent() : this.ui.over(chip) ? p.fill2() : p.fill());
            LiteText.middleCentered(g, LiteText.Face.TEXT, label, chip.cx(), chip.cy(), 7.5F, chosen ? 0xFFFFFFFF : p.ink());
            int index = i;
            this.ui.hit(chip, (b, mx, my) -> {
                if (b == 0 && this.chart != index) {
                    this.chart = index;
                    this.ui.resetScroll("music-HOT");
                }
            });
            x += w + 5;
        }
        CompletableFuture<ListSource> list = chartSongs(this.chart);
        playAll(g, r.right() - 12, y + 8.5F, list);
        y += 24;
        songs(g, new Rect(r.x() + 6, y, r.w() - 12, r.bottom() - 6 - y), "music-HOT", list, null);
    }

    private void daily(GuiGraphicsExtractor g, Rect r) {
        LocalDate today = LocalDate.now();
        String date = Lite.chinese() ? today.getMonthValue() + " 月 " + today.getDayOfMonth() + " 日"
            : today.getMonth().getDisplayName(TextStyle.FULL, Locale.ENGLISH) + " " + today.getDayOfMonth();
        int y = header(g, r, Lite.t("Daily Mix", "每日推荐"), Lite.t("Picked for you · ", "根据你的口味 · ") + date, r.w() - 110);
        if (!signedIn()) {
            loginPrompt(g, new Rect(r.x() + 12, y + 6, r.w() - 24, 70),
                Lite.t("Daily picks come from your NetEase account. Sign in to see them.", "每日推荐来自你的网易云账号，登录后才能看到。"));
            return;
        }
        CompletableFuture<ListSource> list = library().daily();
        playAll(g, r.right() - 12, r.y() + 17, list);
        songs(g, new Rect(r.x() + 6, y, r.w() - 12, r.bottom() - 6 - y), "music-DAILY", list, null);
    }

    private void loginPrompt(GuiGraphicsExtractor g, Rect r, String message) {
        LiteTheme.Palette p = LiteTheme.p();
        LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), 10F, p.fill());
        LiteIcons.centered(g, LiteIcons.Icon.NETEASE, r.x() + 20, r.y() + 20, 16F, NETEASE_RED);
        int tx = r.x() + 36;
        List<String> lines = LiteText.wrap(LiteText.Face.TEXT, message, 7.5F, r.right() - 10 - tx, 2);
        float ly = r.y() + 16;
        for (String line : lines) {
            LiteText.middle(g, LiteText.Face.TEXT, line, tx, ly, 7.5F, p.ink());
            ly += 10;
        }
        String label = Lite.t("Sign in with a QR code", "扫码登录");
        Rect button = new Rect(tx, r.bottom() - 26, LiteUi.buttonWidth(label, null, 7.5F), 18);
        LiteUi.button(g, button, label, null, LiteUi.Style.PRIMARY, this.ui.over(button), true);
        this.ui.hit(button, (b, mx, my) -> {
            if (b == 0) openLogin();
        });
    }

    private void playlists(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        int y = header(g, r, Lite.t("Playlists", "歌单"), Lite.t("Your liked songs and NetEase playlists", "你喜欢的歌和网易云歌单"), r.w() - 24);
        List<NeteaseApi.PlaylistInfo> lists = new ArrayList<>();
        List<Track> liked = Client.getInstance().getLiteGuiSettings().favourites;
        lists.add(new NeteaseApi.PlaylistInfo(FAVOURITES, Lite.t("Liked songs", "我喜欢的音乐"), liked.isEmpty() ? null : liked.getFirst().cover(), liked.size()));
        String note = null;
        CompletableFuture<List<NeteaseApi.PlaylistInfo>> mine = null;
        boolean signed = signedIn();
        if (signed) {
            mine = library().myPlaylists();
            List<NeteaseApi.PlaylistInfo> loaded = ready(mine);
            if (loaded != null) {
                lists.addAll(loaded);
            } else if (mine.isCompletedExceptionally()) {
                note = Lite.t("Your playlists couldn't load · click to retry", "你的歌单载入失败 · 点击重试");
            } else {
                note = Lite.t("Loading your playlists…", "正在载入你的歌单…");
            }
        }
        Rect view = new Rect(r.x() + 6, y, r.w() - 12, r.bottom() - 6 - y);
        int extra = signed ? (note == null ? 0 : ROW) : 80;
        float contentH = lists.size() * ROW + extra;
        this.ui.clip(view);
        float offset = this.ui.scroll("music-PLAYLISTS", view, contentH);
        int top = Math.round(view.y() - offset);
        for (int i = 0; i < lists.size(); i++) {
            Rect row = new Rect(view.x(), top + i * ROW, view.w(), ROW);
            if (row.bottom() < view.y() || row.y() > view.bottom()) continue;
            NeteaseApi.PlaylistInfo list = lists.get(i);
            if (this.ui.over(row)) LiteShapes.fill(g, row.x(), row.y() + 1, row.w(), row.h() - 2, 8F, p.fill());
            if (list.id() == FAVOURITES) {
                LiteShapes.gradient(g, row.x() + 6, row.y() + 4, 20, 20, 5F, Lite.mix(p.accent(), 0xFFFFFFFF, 0.3F), p.accent());
                LiteIcons.centered(g, LiteIcons.Icon.HEART, row.x() + 16, row.cy(), 10F, 0xFFFFFFFF);
            } else {
                ModernCovers.draw(g, coverOf(list), row.x() + 6, row.y() + 4, 20, 0.2F, Lite.a(0xFFFFFFFF));
            }
            int tx = row.x() + 32, room = row.right() - 24 - tx;
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, list.name(), 7.5F, room), tx, row.cy() - 4F, 7.5F, p.ink());
            LiteText.middle(g, LiteText.Face.LIGHT, songCount(list.trackCount()), tx, row.cy() + 5F, 6.5F, p.ink2());
            LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_RIGHT, row.right() - 10, row.cy(), 8F, p.ink4());
            this.ui.hit(row, (b, mx, my) -> {
                if (b == 0) openList(list);
            });
        }
        int below = top + lists.size() * ROW;
        if (note != null) {
            Rect row = new Rect(view.x(), below, view.w(), ROW);
            LiteText.middleCentered(g, LiteText.Face.LIGHT, note, row.cx(), row.cy(), 7F, p.ink3());
            CompletableFuture<List<NeteaseApi.PlaylistInfo>> failed = mine;
            if (failed != null && failed.isCompletedExceptionally()) {
                this.ui.hit(row, (b, mx, my) -> {
                    if (b == 0) library().retry(failed);
                });
            }
        } else if (!signed) {
            loginPrompt(g, new Rect(view.x() + 6, below + 8, view.w() - 12, 66),
                Lite.t("Sign in to NetEase to list your own playlists here.", "登录网易云后，这里会列出你自己的歌单。"));
        }
        this.ui.unclip();
        this.ui.scrollbar(g, "music-PLAYLISTS", view, contentH);
    }

    private void opened(GuiGraphicsExtractor g, Rect r, NeteaseApi.PlaylistInfo list) {
        LiteTheme.Palette p = LiteTheme.p();
        Rect back = new Rect(r.x() + 8, r.y() + 9, 16, 16);
        if (this.ui.over(back)) LiteShapes.fill(g, back.x(), back.y(), back.w(), back.h(), 8F, p.fill2());
        LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_LEFT, back.cx(), back.cy(), 9F, p.accent());
        this.ui.hit(back, (b, mx, my) -> {
            if (b == 0) this.open = null;
        });
        CompletableFuture<ListSource> songs = songsOf(list);
        ListSource loaded = ready(songs);
        int count = loaded != null ? loaded.tracks().size() : list.trackCount();
        String subtitle = songCount(count)
            + (list.trackCount() > PLAYLIST_LIMIT && loaded != null ? Lite.t(" · first " + PLAYLIST_LIMIT, " · 前 " + PLAYLIST_LIMIT + " 首") : "");
        String name = list.id() == FAVOURITES ? Lite.t("Liked songs", "我喜欢的音乐") : list.name();
        LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, name, 13F, r.w() - 120), r.x() + 28, r.y() + 17, 13F, p.ink());
        LiteText.middle(g, LiteText.Face.LIGHT, subtitle, r.x() + 28, r.y() + 32, 7F, p.ink2());
        playAll(g, r.right() - 12, r.y() + 17, songs);
        int y = r.y() + 44;
        songs(g, new Rect(r.x() + 6, y, r.w() - 12, r.bottom() - 6 - y), "music-open-" + list.id(), songs,
            list.id() == FAVOURITES ? Lite.t("Heart a song and it shows up here", "点歌曲旁的爱心，它就会出现在这里") : null);
    }

    // --- song lists -----------------------------------------------------------------------------------------

    /** A list's songs, or what stands in for them while it loads, failed or is empty. */
    private void songs(GuiGraphicsExtractor g, Rect view, String key, @Nullable CompletableFuture<ListSource> future, @Nullable String idle) {
        LiteTheme.Palette p = LiteTheme.p();
        if (view.h() < ROW) return;
        String message = null;
        boolean retry = false;
        ListSource source = ready(future);
        if (future == null) {
            message = idle;
        } else if (!future.isDone()) {
            message = Lite.t("Loading…", "正在载入…");
        } else if (future.isCompletedExceptionally()) {
            message = Lite.t("Couldn't load · click to retry", "载入失败 · 点击重试");
            retry = true;
        } else if (source == null || source.tracks().isEmpty()) {
            message = idle != null ? idle : Lite.t("Nothing here yet", "这里还没有歌曲");
        }
        if (message != null || source == null) {
            if (message == null) return;
            Rect box = new Rect(view.x() + 6, view.y() + 4, view.w() - 12, 40);
            LiteText.middleCentered(g, LiteText.Face.LIGHT, message, box.cx(), box.cy(), 7.5F, retry ? p.accent() : p.ink3());
            if (retry) {
                CompletableFuture<ListSource> failed = future;
                this.ui.hit(box, (b, mx, my) -> {
                    if (b == 0) library().retry(failed);
                });
            }
            return;
        }
        rows(g, view, key, source);
    }

    private void rows(GuiGraphicsExtractor g, Rect view, String key, ListSource source) {
        LiteTheme.Palette p = LiteTheme.p();
        MusicPlayer player = player();
        LiteGuiSettings settings = this.ui.settings();
        List<Track> tracks = source.tracks();
        float contentH = tracks.size() * ROW;
        this.ui.clip(view);
        float offset = this.ui.scroll(key, view, contentH);
        int top = Math.round(view.y() - offset);
        Track playing = player.current();
        for (int i = 0; i < tracks.size(); i++) {
            Rect row = new Rect(view.x(), top + i * ROW, view.w(), ROW);
            if (row.bottom() < view.y() || row.y() > view.bottom()) continue;
            Track t = tracks.get(i);
            boolean current = playing != null && playing.id().equals(t.id());
            boolean hover = this.ui.over(row);
            if (current) LiteShapes.fill(g, row.x(), row.y() + 1, row.w(), row.h() - 2, 9F, p.wash(0.12F));
            else if (hover) LiteShapes.fill(g, row.x(), row.y() + 1, row.w(), row.h() - 2, 9F, p.fill());
            ModernCovers.draw(g, t, row.x() + 6, row.y() + 4, 20, 0.2F, Lite.a(0xFFFFFFFF));

            Rect more = new Rect(row.right() - 20, row.y() + 6, 16, 16);
            Rect heart = new Rect(more.x() - 18, row.y() + 6, 16, 16);
            String duration = t.durationMs() > 0 ? time(t.durationMs()) : "";
            float durationRight = heart.x() - 6;
            float durationW = duration.isEmpty() ? 0F : LiteText.width(LiteText.Face.TEXT, duration, 7F);
            boolean wide = row.w() >= 240;
            int textX = row.x() + 32;
            float rightEdge = wide ? durationRight - durationW - (current ? 22 : 8) : heart.x() - 4;
            int room = Math.round(rightEdge - textX);
            String sub = t.artist() + (wide && !t.album().isEmpty() ? " · " + t.album() : "");
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, t.title(), 7.5F, room), textX, row.cy() - 4.5F, 7.5F,
                current ? p.accent() : p.ink());
            LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, sub, 6.5F, room), textX, row.cy() + 5F, 6.5F, p.ink2());
            if (wide && !duration.isEmpty()) LiteText.middleRight(g, LiteText.Face.TEXT, duration, durationRight, row.cy(), 7F, p.ink2());
            if (current && wide) equalizer(g, durationRight - durationW - 16, row.cy(), player.isPlaying(), p.accent());

            boolean liked = settings.isFavourite(t);
            LiteIcons.centered(g, liked ? LiteIcons.Icon.HEART : LiteIcons.Icon.HEART_OUTLINE, heart.cx(), heart.cy(), 9.5F,
                liked ? p.accent() : this.ui.over(heart) ? p.ink() : p.ink2());
            if (this.ui.over(more)) LiteShapes.fill(g, more.x(), more.y(), more.w(), more.h(), 8F, p.fill2());
            LiteIcons.centered(g, LiteIcons.Icon.ELLIPSIS, more.cx(), more.cy(), 9F, p.ink2());

            int index = i;
            this.ui.hit(row, (b, mx, my) -> {
                if (b == 0) player().setSource(source, index, true);
                else if (b == 1) songMenu(new Rect((int) Math.round(mx), (int) Math.round(my), 1, 1), source, index);
            });
            this.ui.hit(heart, (b, mx, my) -> {
                if (b == 0) heart(t);
            });
            this.ui.hit(more, (b, mx, my) -> {
                if (b == 0) songMenu(more, source, index);
            });
        }
        this.ui.unclip();
        this.ui.scrollbar(g, key, view, contentH);
    }

    private void heart(Track track) {
        boolean liked = this.ui.settings().toggleFavourite(track);
        save();
        this.ui.toast(liked ? Lite.t("Added to Liked songs", "已加入我喜欢的音乐") : Lite.t("Removed from Liked songs", "已从我喜欢的音乐移除"));
    }

    private static void copyName(Track t) {
        Minecraft.getInstance().keyboardHandler.setClipboard(t.artist().isEmpty() ? t.title() : t.title() + " - " + t.artist());
    }

    private void songMenu(Rect anchor, ListSource source, int index) {
        Track t = source.tracks().get(index);
        boolean liked = this.ui.settings().isFavourite(t);
        List<String> items = List.of(
            Lite.t("Play", "播放"),
            Lite.t("Play next", "下一首播放"),
            Lite.t("Add to queue", "加入播放队列"),
            liked ? Lite.t("Remove from Liked songs", "取消喜欢") : Lite.t("Add to Liked songs", "加入我喜欢的音乐"),
            Lite.t("Copy song name", "复制歌名"));
        this.ui.menu(anchor, items, -1, i -> {
            MusicPlayer player = player();
            switch (i) {
                case 0 -> player.setSource(source, index, true);
                case 1 -> {
                    player.insertNext(t);
                    this.ui.toast(Lite.t("Plays next", "下一首播放"));
                }
                case 2 -> {
                    player.enqueue(t);
                    this.ui.toast(Lite.t("Added to the queue", "已加入播放队列"));
                }
                case 3 -> heart(t);
                case 4 -> {
                    copyName(t);
                    this.ui.toast(Lite.t("Copied", "已复制"));
                }
                default -> {
                }
            }
        });
    }

    /** Four bars bouncing beside the song that is playing; still while paused. */
    private static void equalizer(GuiGraphicsExtractor g, float x, float cy, boolean moving, int color) {
        float t = (System.nanoTime() % 100_000_000_000L) / 1_000_000_000F;
        for (int i = 0; i < 4; i++) {
            float h = moving ? 3F + 6F * Math.abs((float) Math.sin(t * (5.1F + i * 1.7F) + i * 1.3F)) : 3F + i % 2 * 2F;
            int bh = Math.round(h);
            LiteShapes.fill(g, Math.round(x + i * 3), Math.round(cy + 4.5F - bh), 2, bh, 1F, color);
        }
    }

    private static String time(long ms) {
        long s = Math.max(0L, ms) / 1000L;
        return String.format(Locale.ROOT, "%d:%02d", s / 60L, s % 60L);
    }

    // --- signing in -----------------------------------------------------------------------------------------

    private void openLogin() {
        NeteaseAccount account = library().account();
        if (account == null) {
            this.ui.toast(Lite.t("NetEase can't be reached right now", "现在连不上网易云音乐"));
            return;
        }
        this.login = true;
        NeteaseAccount.Phase phase = account.state().phase();
        if (phase != NeteaseAccount.Phase.WAITING && phase != NeteaseAccount.Phase.SCANNED && phase != NeteaseAccount.Phase.FETCHING) {
            account.startLogin();
        }
    }

    private void closeLogin() {
        this.login = false;
        NeteaseAccount account = library().account();
        if (account != null && account.state().phase() != NeteaseAccount.Phase.SIGNED_IN) account.cancelLogin();
    }

    private void login(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        int y = header(g, r, Lite.t("Sign in to NetEase", "登录网易云音乐"),
            Lite.t("Scan the code with the NetEase Cloud Music app", "用网易云音乐 App 扫描二维码"), r.w() - 80);
        String cancel = Lite.t("Cancel", "取消");
        int cancelW = LiteUi.buttonWidth(cancel, null, 7.5F);
        Rect cancelButton = new Rect(r.right() - 12 - cancelW, r.y() + 10, cancelW, 18);
        LiteUi.button(g, cancelButton, cancel, null, LiteUi.Style.PLAIN, this.ui.over(cancelButton), true);
        this.ui.hit(cancelButton, (b, mx, my) -> {
            if (b == 0) closeLogin();
        });
        NeteaseAccount account = library().account();
        if (account == null) {
            closeLogin();
            return;
        }
        NeteaseAccount.State state = account.state();
        NeteaseAccount.Phase phase = state.phase();
        String text = state.qrText();
        if (text != null && !text.equals(this.qrFor)) {
            this.qrFor = text;
            this.qr = encode(text);
        }
        int size = Math.min(Math.min(150, r.w() - 40), r.bottom() - y - 46);
        if (size < 40) return;
        int cx = Math.round(r.cx());
        Rect card = new Rect(cx - size / 2, y + 6, size, size);
        boolean spent = phase == NeteaseAccount.Phase.EXPIRED || phase == NeteaseAccount.Phase.DENIED || phase == NeteaseAccount.Phase.FAILED
            || phase == NeteaseAccount.Phase.IDLE;
        BitMatrix code = text == null ? null : this.qr;
        LiteShapes.shadow(g, card.x(), card.y(), card.w(), card.h(), 10F, 8F, 3, 0x26000000);
        LiteShapes.fill(g, card.x(), card.y(), card.w(), card.h(), 10F, 0xFFFFFFFF);
        if (code != null && phase != NeteaseAccount.Phase.FETCHING) {
            int n = code.getWidth();
            int module = Math.max(1, (size - 12) / n);
            int x0 = card.x() + (size - module * n) / 2, y0 = card.y() + (size - module * n) / 2;
            for (int row = 0; row < n; row++) {
                int col = 0;
                while (col < n) {
                    if (!code.get(col, row)) {
                        col++;
                        continue;
                    }
                    int start = col;
                    while (col < n && code.get(col, row)) col++;
                    g.fill(x0 + start * module, y0 + row * module, x0 + col * module, y0 + (row + 1) * module, Lite.a(0xFF1D1D1F));
                }
            }
        }
        String status;
        int statusColor = p.ink2();
        switch (phase) {
            case FETCHING -> status = Lite.t("Getting a code…", "正在获取二维码…");
            case WAITING -> status = Lite.t("Open the app, tap the scan button, and point it here", "打开网易云音乐 App，点扫一扫，对准这里");
            case SCANNED -> {
                String who = state.scanner();
                status = who == null ? Lite.t("Scanned · confirm on your phone", "已扫码，请在手机上确认")
                    : Lite.t("Scanned by " + who + " · confirm on your phone", who + " 已扫码，请在手机上确认");
                statusColor = p.accent();
            }
            case EXPIRED -> status = Lite.t("The code ran out · click it for a new one", "二维码已过期 · 点它换一个");
            case DENIED -> status = Lite.t("Sign-in was declined on the phone · click for a new code", "手机上拒绝了登录 · 点二维码重试");
            case FAILED -> status = Lite.t("Couldn't get a code · click to try again", "获取二维码失败 · 点击重试");
            case SIGNED_IN -> status = Lite.t("Signed in", "已登录");
            default -> status = Lite.t("Click for a code", "点击获取二维码");
        }
        if (spent || phase == NeteaseAccount.Phase.SCANNED) {
            LiteShapes.fill(g, card.x(), card.y(), card.w(), card.h(), 10F, 0xE6FFFFFF);
            LiteIcons.centered(g, spent ? LiteIcons.Icon.RESET : LiteIcons.Icon.CHECK, card.cx(), card.cy(), 18F, spent ? 0xFF1D1D1F : p.accent());
        }
        if (spent) {
            this.ui.hit(card, (b, mx, my) -> {
                if (b == 0) account.startLogin();
            });
        }
        LiteText.middleCentered(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, status, 7.5F, r.w() - 24), r.cx(), card.bottom() + 14, 7.5F,
            statusColor);
        LiteText.middleCentered(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT,
                Lite.t("Signed in, VIP songs play in full · the login stays on this computer", "登录后 VIP 歌曲可完整播放 · 登录信息只存在本机"), 6.5F, r.w() - 24),
            r.cx(), card.bottom() + 27, 6.5F, p.ink3());
    }

    private static @Nullable BitMatrix encode(String text) {
        try {
            return new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0,
                Map.of(EncodeHintType.MARGIN, 0, EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.L));
        } catch (WriterException | IllegalArgumentException e) {
            return null;
        }
    }

    // --- right column ---------------------------------------------------------------------------------------

    private void nowPlayingPanel(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        MusicPlayer player = player();
        Rect tabs = new Rect(r.x() + 10, r.y() + 10, r.w() - 20, 18);
        LiteShapes.fill(g, tabs.x(), tabs.y(), tabs.w(), tabs.h(), 9F, p.fill());
        float position = this.ui.animate("music-tab", this.queueTab ? 1F : 0F, 18F);
        int half = tabs.w() / 2;
        LiteShapes.fill(g, Math.round(tabs.x() + 2 + position * (half - 2)), tabs.y() + 2, half - 2, tabs.h() - 4, 7F, p.wash(0.16F));
        String[] labels = {Lite.t("Now Playing", "正在播放"), Lite.t("Queue (", "队列（") + player.queue().size() + Lite.t(")", "）")};
        for (int i = 0; i < 2; i++) {
            Rect tab = new Rect(tabs.x() + i * half, tabs.y(), half, tabs.h());
            boolean chosen = (i == 1) == this.queueTab;
            LiteText.middleCentered(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, labels[i], 7.5F, half - 8), tab.cx(), tab.cy(), 7.5F,
                chosen ? p.accent() : this.ui.over(tab) ? p.ink() : p.ink2());
            boolean queue = i == 1;
            this.ui.hit(tab, (b, mx, my) -> {
                if (b == 0) this.queueTab = queue;
            });
        }

        int controlsH = 96;
        Rect body = new Rect(r.x() + 10, tabs.bottom() + 10, r.w() - 20, r.bottom() - controlsH - tabs.bottom() - 12);
        if (this.queueTab) queue(g, body);
        else nowPlaying(g, body);
        controls(g, new Rect(r.x() + 12, r.bottom() - controlsH, r.w() - 24, controlsH - 8), true);
    }

    private void nowPlaying(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        MusicPlayer player = player();
        Track track = player.current();
        if (track == null) {
            LiteUi.tile(g, LiteIcons.Icon.MUSIC, Math.round(r.cx() - 16), Math.round(r.cy() - 26), 32, p.accent());
            LiteText.middleCentered(g, LiteText.Face.TEXT, Lite.t("Nothing playing", "还没有在播放"), r.cx(), r.cy() + 16, 8F, p.ink());
            LiteText.middleCentered(g, LiteText.Face.LIGHT, Lite.t("Pick a song on the left", "从左边挑一首歌"), r.cx(), r.cy() + 28, 7F, p.ink3());
            return;
        }
        int cover = Math.clamp(Math.min(Math.round(r.w() * 0.5F), Math.round(r.h() * 0.5F)), 40, 110);
        LiteShapes.shadow(g, r.x(), r.y(), cover, cover, cover * 0.1F, 8F, 3, p.dark() ? 0x50000000 : 0x26000000);
        ModernCovers.draw(g, track, r.x(), r.y(), cover, 0.1F, Lite.a(0xFFFFFFFF));
        int tx = r.x() + cover + 10, room = r.right() - tx;
        List<String> title = LiteText.wrap(LiteText.Face.TITLE, track.title(), 11F, room, 2);
        float ty = r.y() + 12;
        for (String line : title) {
            LiteText.middle(g, LiteText.Face.TITLE, line, tx, ty, 11F, p.ink());
            ty += 13;
        }
        LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, track.artist(), 7.5F, room), tx, ty + 1, 7.5F, p.ink2());
        Rect heart = new Rect(tx - 2, Math.round(ty + 10), 16, 16);
        boolean liked = this.ui.settings().isFavourite(track);
        LiteIcons.centered(g, liked ? LiteIcons.Icon.HEART : LiteIcons.Icon.HEART_OUTLINE, heart.cx(), heart.cy(), 11F,
            liked ? p.accent() : this.ui.over(heart) ? p.ink() : p.ink2());
        this.ui.hit(heart, (b, mx, my) -> {
            if (b == 0) heart(track);
        });
        Rect more = new Rect(heart.right() + 4, heart.y(), 16, 16);
        LiteShapes.fill(g, more.x(), more.y(), more.w(), more.h(), 8F, this.ui.over(more) ? p.fill2() : p.fill());
        LiteIcons.centered(g, LiteIcons.Icon.ELLIPSIS, more.cx(), more.cy(), 9F, p.ink2());
        this.ui.hit(more, (b, mx, my) -> {
            if (b == 0) nowPlayingMenu(more, track);
        });
        String status = status(player);
        if (status != null && cover >= 60) {
            LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, status, 6.5F, room), tx, r.y() + cover - 4, 6.5F,
                player.problem() != null ? Lite.RED : p.ink3());
        }

        Rect lyrics = new Rect(r.x(), r.y() + cover + 8, r.w(), r.bottom() - r.y() - cover - 8);
        if (lyrics.h() < 12) return;
        if (this.ui.settings().musicLyrics) {
            lyricLines(g, lyrics, track, 7.5F, 15F, false, "music-lyrics");
        } else {
            LiteText.middleCentered(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, Lite.t("From ", "来自：") + player.sourceName(), 7F, r.w()),
                lyrics.cx(), lyrics.cy(), 7F, p.ink3());
        }
    }

    private void nowPlayingMenu(Rect anchor, Track track) {
        boolean liked = this.ui.settings().isFavourite(track);
        this.ui.menu(anchor, List.of(
            liked ? Lite.t("Remove from Liked songs", "取消喜欢") : Lite.t("Add to Liked songs", "加入我喜欢的音乐"),
            Lite.t("Copy song name", "复制歌名"),
            this.ui.settings().musicLyrics ? Lite.t("Hide lyrics", "隐藏歌词") : Lite.t("Show lyrics", "显示歌词"),
            Lite.t("Full screen", "全屏")), -1, i -> {
            switch (i) {
                case 0 -> heart(track);
                case 1 -> {
                    copyName(track);
                    this.ui.toast(Lite.t("Copied", "已复制"));
                }
                case 2 -> toggleLyrics();
                case 3 -> toggleFullscreen();
                default -> {
                }
            }
        });
    }

    private void toggleLyrics() {
        LiteGuiSettings settings = this.ui.settings();
        settings.musicLyrics = !settings.musicLyrics;
        save();
    }

    /**
     * The lyrics around the line being sung, the sung line lit word by word in the accent; they glide up as the song
     * goes on. Centred, or left-aligned with a bar before the sung line.
     */
    private void lyricLines(GuiGraphicsExtractor g, Rect r, Track track, float size, float lineH, boolean centred, String key) {
        LiteTheme.Palette p = LiteTheme.p();
        Lyrics lyrics = LiteLyrics.of(track);
        if (!lyrics.hasLines()) {
            String why = LiteLyrics.missing(track);
            if (why != null) LiteText.middleCentered(g, LiteText.Face.LIGHT, why, r.cx(), r.cy(), size, p.ink3());
            return;
        }
        long position = player().positionMs();
        int current = lyrics.indexAt(position);
        float at = this.ui.animate(key + track.id(), Math.max(0, current), 9F);
        float anchor = centred ? r.cy() : r.y() + lineH * 1.5F;
        List<Lyrics.Line> lines = lyrics.lines();
        LyricsService service = library().lyrics();
        this.ui.clip(r);
        try {
            int first = Math.max(0, (int) Math.floor(at - (anchor - r.y()) / lineH) - 1);
            for (int i = first; i < lines.size(); i++) {
                float cy = anchor + (i - at) * lineH;
                if (cy - lineH > r.bottom()) break;
                Lyrics.Line line = lines.get(i);
                String text = line.text().strip();
                if (text.isEmpty()) continue;
                float distance = Math.abs(cy - anchor) / Math.max(1F, r.h());
                float alpha = 1F - Lite.clamp01((distance - 0.25F) * 1.6F);
                text = LiteText.fit(LiteText.Face.TEXT, text, size, r.w() - 10);
                float w = LiteText.width(LiteText.Face.TEXT, text, size);
                float x = centred ? r.cx() - w / 2F : r.x() + 8;
                try (var fade = Lite.fade(alpha)) {
                    if (i == current) {
                        float lit = LiteLyrics.progress(lyrics, i, position);
                        if (!centred) LiteShapes.fill(g, r.x() + 1, Math.round(cy - size * 0.75F), 2, Math.round(size * 1.5F), 1F, p.accent());
                        LiteLyrics.sweep(g, LiteText.Face.TEXT, text, x, cy, size, lit < 0F ? 1F : lit,
                            Lite.mix(p.accent(), p.dark() ? 0xFF000000 : 0xFFFFFFFF, 0.55F), p.accent());
                        String extra = LyricsService.extra(line, service.language());
                        if (extra != null && centred) {
                            extra = LiteText.fit(LiteText.Face.LIGHT, extra, size * 0.7F, r.w() - 10);
                            float ew = LiteText.width(LiteText.Face.LIGHT, extra, size * 0.7F);
                            LiteText.middle(g, LiteText.Face.LIGHT, extra, r.cx() - ew / 2F, cy + size * 1.05F, size * 0.7F, p.ink2());
                        }
                    } else {
                        LiteText.middle(g, LiteText.Face.TEXT, text, x, cy, size, i < current ? p.ink3() : p.ink2());
                    }
                }
            }
        } finally {
            this.ui.unclip();
        }
    }

    private void queue(GuiGraphicsExtractor g, Rect view) {
        LiteTheme.Palette p = LiteTheme.p();
        MusicPlayer player = player();
        List<Track> queue = player.queue();
        if (queue.isEmpty()) {
            LiteText.middleCentered(g, LiteText.Face.LIGHT, Lite.t("The queue is empty", "队列是空的"), view.cx(), view.cy(), 7.5F, p.ink3());
            return;
        }
        int rowH = 26;
        float contentH = queue.size() * rowH;
        this.ui.clip(view);
        float offset = this.ui.scroll("music-queue", view, contentH);
        int top = Math.round(view.y() - offset);
        int playing = player.index();
        for (int i = 0; i < queue.size(); i++) {
            Rect row = new Rect(view.x(), top + i * rowH, view.w(), rowH);
            if (row.bottom() < view.y() || row.y() > view.bottom()) continue;
            Track t = queue.get(i);
            boolean current = i == playing;
            boolean hover = this.ui.over(row);
            if (current) LiteShapes.fill(g, row.x(), row.y() + 1, row.w(), row.h() - 2, 8F, p.wash(0.12F));
            else if (hover) LiteShapes.fill(g, row.x(), row.y() + 1, row.w(), row.h() - 2, 8F, p.fill());
            if (current) equalizer(g, row.x() + 5, row.cy(), player.isPlaying(), p.accent());
            else LiteText.middleCentered(g, LiteText.Face.TEXT, String.valueOf(i + 1), row.x() + 10, row.cy(), 6.5F, p.ink3());
            ModernCovers.draw(g, t, row.x() + 22, row.y() + 4, 18, 0.2F, Lite.a(0xFFFFFFFF));
            int tx = row.x() + 46, room = row.right() - (hover && !current ? 22 : 6) - tx;
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, t.title(), 7.5F, room), tx, row.cy() - 4F, 7.5F, current ? p.accent() : p.ink());
            LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, t.artist(), 6.5F, room), tx, row.cy() + 5F, 6.5F, p.ink2());
            int index = i;
            this.ui.hit(row, (b, mx, my) -> {
                if (b == 0) player.select(index, true);
            });
            if (hover && !current) {
                Rect remove = new Rect(row.right() - 18, row.y() + 5, 16, 16);
                LiteIcons.centered(g, LiteIcons.Icon.XMARK, remove.cx(), remove.cy(), 7F, this.ui.over(remove) ? p.ink() : p.ink3());
                this.ui.hit(remove, (b, mx, my) -> {
                    if (b == 0) player.remove(index);
                });
            }
        }
        this.ui.unclip();
        this.ui.scrollbar(g, "music-queue", view, contentH);
    }

    private static @Nullable String status(MusicPlayer player) {
        if (player.problem() != null) return player.problem();
        if (player.isBuffering()) return Lite.t("Loading…", "正在缓冲…");
        if (player.isPreview()) return Lite.t("Preview only · sign in for the full song", "仅试听片段 · 登录网易云可听完整歌曲");
        return null;
    }

    /** Progress, the transport and the volume, filling {@code r} from its top. */
    private void controls(GuiGraphicsExtractor g, Rect r, boolean buttons) {
        LiteTheme.Palette p = LiteTheme.p();
        MusicPlayer player = player();
        Track track = player.current();

        // Progress: click or drag to seek.
        int py = r.y() + 6;
        Rect bar = new Rect(r.x(), py - 5, r.w(), 10);
        float progress = Lite.clamp01(player.progress());
        boolean hover = this.ui.over(bar);
        LiteShapes.fill(g, bar.x(), py - 1, bar.w(), 3, 1.5F, p.trough());
        int filled = Math.round(bar.w() * progress);
        if (filled > 0) LiteShapes.fill(g, bar.x(), py - 1, Math.max(3, filled), 3, 1.5F, p.accent());
        if (track != null) {
            int knob = hover ? 10 : 8;
            int kx = bar.x() + filled - knob / 2, ky = Math.round(py + 0.5F - knob / 2F);
            LiteShapes.shadow(g, kx, ky, knob, knob, knob / 2F, 2F, 1, 0x30000000);
            LiteShapes.circle(g, kx, ky, knob, 0xFFFFFFFF);
            this.ui.hit(bar, (b, mx, my) -> {
                if (b != 0) return;
                DoubleConsumer seek = x -> player.seekFraction(Lite.clamp01((float) ((x - bar.x()) / Math.max(1, bar.w()))));
                seek.accept(mx);
                this.ui.drag(seek);
            });
        }
        LiteText.middle(g, LiteText.Face.TEXT, time(player.positionMs()), bar.x(), py + 11, 6.5F, p.ink3());
        LiteText.middleRight(g, LiteText.Face.TEXT, time(player.durationMs()), bar.right(), py + 11, 6.5F, p.ink3());

        // Shuffle, previous, play or pause, next, repeat.
        int cy = r.y() + 40;
        int cx = Math.round(r.cx());
        int step = Math.min(38, (r.w() - 20) / 4);
        toggleButton(g, cx - step * 2, cy, LiteIcons.Icon.SHUFFLE, player.shuffle(), () -> {
            player.setShuffle(!player.shuffle());
            this.ui.toast(player.shuffle() ? Lite.t("Shuffle on", "随机播放：开") : Lite.t("Shuffle off", "随机播放：关"));
            save();
        });
        controlButton(g, cx - step, cy, 20, LiteIcons.Icon.PREVIOUS, false, player::previous);
        controlButton(g, cx, cy, 28, player.isPlaying() ? LiteIcons.Icon.PAUSE : LiteIcons.Icon.PLAY, true, player::toggle);
        controlButton(g, cx + step, cy, 20, LiteIcons.Icon.NEXT, false, player::next);
        MusicPlayer.Repeat repeat = player.repeat();
        toggleButton(g, cx + step * 2, cy, repeat == MusicPlayer.Repeat.ONE ? LiteIcons.Icon.REPEAT_ONE : LiteIcons.Icon.REPEAT,
            repeat != MusicPlayer.Repeat.OFF, () -> {
                MusicPlayer.Repeat next = player.repeat().next();
                player.setRepeat(next);
                this.ui.toast(switch (next) {
                    case ALL -> Lite.t("Repeat all", "列表循环");
                    case ONE -> Lite.t("Repeat one", "单曲循环");
                    case OFF -> Lite.t("Repeat off", "不循环");
                });
                save();
            });

        // Volume, then lyrics and full screen.
        int vy = r.y() + 74;
        int right = r.right();
        if (buttons) {
            Rect fs = new Rect(right - 18, vy - 9, 18, 18);
            Rect ly = new Rect(fs.x() - 22, vy - 9, 18, 18);
            squareButton(g, ly, LiteIcons.Icon.LYRICS, this.ui.settings().musicLyrics, this::toggleLyrics);
            squareButton(g, fs, LiteIcons.Icon.EXPAND, false, this::toggleFullscreen);
            right = ly.x() - 8;
        }
        float volume = player.volume();
        Rect mute = new Rect(r.x() - 2, vy - 8, 16, 16);
        LiteIcons.centered(g, volume <= 0.001F ? LiteIcons.Icon.SPEAKER_OFF : LiteIcons.Icon.SPEAKER_LOW, mute.cx(), mute.cy(), 10F,
            this.ui.over(mute) ? p.ink() : p.ink2());
        this.ui.hit(mute, (b, mx, my) -> {
            if (b != 0) return;
            if (player.volume() > 0.001F) {
                this.volumeBeforeMute = player.volume();
                player.setVolume(0F);
            } else {
                player.setVolume(this.volumeBeforeMute > 0.001F ? this.volumeBeforeMute : MusicPlayer.DEFAULT_VOLUME);
            }
            save();
        });
        Rect loud = new Rect(right - 14, vy - 8, 14, 16);
        LiteIcons.centered(g, LiteIcons.Icon.SPEAKER, loud.cx(), loud.cy(), 10F, p.ink2());
        Rect slider = new Rect(mute.right() + 6, vy - 7, loud.x() - 6 - mute.right() - 6, 14);
        LiteControls.slider(g, slider.x(), vy, slider.w(), volume, 0, this.ui.over(slider));
        this.ui.hit(slider, (b, mx, my) -> {
            if (b != 0) return;
            DoubleConsumer set = x -> player.setVolume(Lite.clamp01((float) ((x - slider.x()) / Math.max(1, slider.w()))));
            set.accept(mx);
            this.ui.drag(set);
        });
        this.ui.wheel(slider, amount -> player.setVolume(Lite.clamp01(player.volume() + (float) Math.signum(amount) * 0.05F)));
    }

    private void controlButton(GuiGraphicsExtractor g, int cx, int cy, int size, LiteIcons.Icon icon, boolean primary, Runnable run) {
        LiteTheme.Palette p = LiteTheme.p();
        Rect r = new Rect(cx - size / 2, cy - size / 2, size, size);
        boolean hover = this.ui.over(r);
        if (primary) {
            LiteShapes.shadow(g, r.x(), r.y(), r.w(), r.h(), size / 2F, 6F, 2, Lite.withAlpha(p.accent(), 0.45F));
            LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), size / 2F, hover ? Lite.mix(p.accent(), 0xFF000000, 0.1F) : p.accent());
            LiteIcons.centered(g, icon, r.cx() + (icon == LiteIcons.Icon.PLAY ? 0.8F : 0F), r.cy(), size * 0.42F, 0xFFFFFFFF);
        } else {
            if (hover) LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), size / 2F, p.fill2());
            LiteIcons.centered(g, icon, r.cx(), r.cy(), size * 0.55F, p.ink());
        }
        this.ui.hit(r, (b, mx, my) -> {
            if (b == 0) run.run();
        });
    }

    private void toggleButton(GuiGraphicsExtractor g, int cx, int cy, LiteIcons.Icon icon, boolean on, Runnable run) {
        LiteTheme.Palette p = LiteTheme.p();
        Rect r = new Rect(cx - 9, cy - 9, 18, 18);
        if (this.ui.over(r)) LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), 9F, p.fill2());
        LiteIcons.centered(g, icon, r.cx(), r.cy(), 10F, on ? p.accent() : p.ink3());
        this.ui.hit(r, (b, mx, my) -> {
            if (b == 0) run.run();
        });
    }

    private void squareButton(GuiGraphicsExtractor g, Rect r, LiteIcons.Icon icon, boolean on, Runnable run) {
        LiteTheme.Palette p = LiteTheme.p();
        boolean hover = this.ui.over(r);
        LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), 6F, on ? p.wash(hover ? 0.22F : 0.15F) : hover ? p.fill2() : p.fill());
        LiteIcons.centered(g, icon, r.cx(), r.cy(), 9.5F, on ? p.accent() : p.ink2());
        this.ui.hit(r, (b, mx, my) -> {
            if (b == 0) run.run();
        });
    }

    /** The bottom strip that stands in for the right column when the window is too narrow for it. */
    private void miniPlayer(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        MusicPlayer player = player();
        Track track = player.current();
        LiteUi.hairline(g, r.x() + 8, r.right() - 8, r.y());
        ModernCovers.draw(g, track, r.x() + 8, r.y() + 6, 24, 0.2F, Lite.a(0xFFFFFFFF));
        int tx = r.x() + 38, room = r.right() - 80 - tx;
        String title = track == null ? Lite.t("Nothing playing", "还没有在播放") : track.title();
        LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, title, 7.5F, room), tx, r.cy() - 4F, 7.5F, p.ink());
        if (track != null) LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, track.artist(), 6.5F, room), tx, r.cy() + 5F, 6.5F, p.ink2());
        int cx = r.right() - 50;
        int cy = Math.round(r.cy());
        controlButton(g, cx - 22, cy, 18, LiteIcons.Icon.PREVIOUS, false, player::previous);
        controlButton(g, cx, cy, 22, player.isPlaying() ? LiteIcons.Icon.PAUSE : LiteIcons.Icon.PLAY, true, player::toggle);
        controlButton(g, cx + 22, cy, 18, LiteIcons.Icon.NEXT, false, player::next);
        controlButton(g, r.right() - 10, cy, 14, LiteIcons.Icon.EXPAND, false, this::toggleFullscreen);
    }

    // --- full screen ----------------------------------------------------------------------------------------

    /** The whole window as a lyrics view: the cover and the controls on the left, large lyrics on the right. */
    private void fullscreen(GuiGraphicsExtractor g, Rect area) {
        LiteTheme.Palette p = LiteTheme.p();
        MusicPlayer player = player();
        Track track = player.current();
        float t = Lite.easeOut(Lite.clamp01(Lite.since(this.fullscreenAt) / 0.3F));
        try (var fade = Lite.fade(t)) {
            Rect collapse = new Rect(area.right() - 58, area.y() + 9, 14, 14);
            boolean hover = this.ui.over(collapse);
            if (hover) LiteShapes.fill(g, collapse.x(), collapse.y(), collapse.w(), collapse.h(), 7F, p.fill2());
            LiteIcons.centered(g, LiteIcons.Icon.COLLAPSE, collapse.cx(), collapse.cy(), 8F, hover ? p.ink() : p.ink3());
            this.ui.hit(collapse, (b, mx, my) -> {
                if (b == 0) this.fullscreen = false;
            });

            int leftW = Math.clamp(Math.round(area.w() * 0.38F), 170, 280);
            Rect left = new Rect(area.x() + 24, area.y() + 30, leftW, area.h() - 44);
            int controlsH = 96;
            int cover = Math.max(40, Math.min(left.w() - 20, left.h() - controlsH - 40));
            int coverX = Math.round(left.cx() - cover / 2F);
            LiteShapes.shadow(g, coverX, left.y(), cover, cover, cover * 0.08F, 14F, 6, p.dark() ? 0x60000000 : 0x33000000);
            ModernCovers.draw(g, track, coverX, left.y(), cover, 0.08F, Lite.a(0xFFFFFFFF));
            String title = track == null ? Lite.t("Nothing playing", "还没有在播放") : track.title();
            float ty = left.y() + cover + 14;
            LiteText.middleCentered(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, title, 11F, left.w()), left.cx(), ty, 11F, p.ink());
            if (track != null) {
                LiteText.middleCentered(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, track.artist(), 7.5F, left.w()), left.cx(), ty + 13, 7.5F,
                    p.ink2());
            }
            controls(g, new Rect(left.x() + 10, left.bottom() - controlsH + 6, left.w() - 20, controlsH - 6), false);

            Rect lyrics = new Rect(left.right() + 24, area.y() + 30, area.right() - 24 - left.right() - 24, area.h() - 44);
            if (track != null && lyrics.w() > 60) lyricLines(g, lyrics, track, 11F, 24F, true, "music-full-lyrics");
        }
    }
}
