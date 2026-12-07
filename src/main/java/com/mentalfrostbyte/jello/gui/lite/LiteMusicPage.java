package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.lite.LiteUi.Rect;
import com.mentalfrostbyte.jello.gui.modern.ModernCovers;
import com.mentalfrostbyte.jello.gui.modern.MusicBrowse;
import com.mentalfrostbyte.jello.music.MusicPlayer;
import com.mentalfrostbyte.jello.music.netease.NeteaseApi;
import com.mentalfrostbyte.jello.music.Track;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * The music player, where the sidebar's scripts entry was: what is playing (cover, seekable progress, previous /
 * play / next, volume), the queue, and NetEase's charts, search and the signed-in account's daily picks and
 * playlists. It is a view of the client's one {@link MusicPlayer}; nothing here plays on its own.
 */
final class LiteMusicPage extends LitePage {
    private static final int ROW = 26;

    private final LiteField search = new LiteField(60);

    LiteMusicPage(LiteClickGuiScreen ui) {
        super(ui);
        this.search.onChange = MusicBrowse::setQuery;
        this.search.onSubmit = text -> {
            MusicBrowse.setQuery(text);
            MusicBrowse.submit();
            this.ui.resetScroll("music-list");
        };
    }

    private static MusicPlayer player() {
        return Client.getInstance().getMusicPlayer();
    }

    @Override
    void opened() {
        this.search.set(MusicBrowse.query());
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

    @Override
    void render(GuiGraphicsExtractor g, Rect area) {
        MusicPlayer player = player();
        Track track = player.current();
        String subtitle = track == null ? Lite.t("Nothing playing", "未在播放")
            : (player.isPlaying() ? Lite.t("Playing · ", "正在播放 · ") : Lite.t("Paused · ", "已暂停 · ")) + track.title();
        this.ui.pageTitle(g, area, Lite.t("Music", "音乐"), subtitle, area.w() - 50);
        Rect body = new Rect(area.x() + 12, area.y() + 56, area.w() - 24, area.h() - 66);
        if (body.w() >= 460) {
            int leftW = Math.clamp(Math.round(body.w() * 0.4F), 200, 250);
            Rect left = new Rect(body.x(), body.y(), leftW, body.h());
            int cardH = nowPlaying(g, new Rect(left.x(), left.y(), left.w(), 0));
            queue(g, new Rect(left.x(), left.y() + cardH + 10, left.w(), left.h() - cardH - 10));
            browse(g, new Rect(body.x() + leftW + 10, body.y(), body.w() - leftW - 10, body.h()));
        } else {
            int cardH = nowPlaying(g, new Rect(body.x(), body.y(), body.w(), 0));
            browse(g, new Rect(body.x(), body.y() + cardH + 10, body.w(), body.h() - cardH - 10));
        }
    }

    // --- now playing --------------------------------------------------------------------------------------

    /** Draws the player card at the top of {@code r}; returns its height. */
    private int nowPlaying(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        MusicPlayer player = player();
        Track track = player.current();
        int h = 128;
        Rect card = new Rect(r.x(), r.y(), r.w(), h);
        LiteUi.card(g, card, 12F);
        int cover = 52;
        ModernCovers.draw(g, track, card.x() + 12, card.y() + 12, cover, 0.18F, 0xFFFFFFFF);
        int tx = card.x() + 12 + cover + 10, room = card.right() - 12 - tx;
        String title = track == null ? Lite.t("Nothing playing", "未在播放") : track.title();
        String artist = track == null ? Lite.t("Pick a song on the right", "从右侧选一首歌") : track.artist();
        LiteText.draw(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, title, 10F, room), tx, card.y() + 16, 10F, p.ink());
        LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, artist, 7F, room), tx, card.y() + 34, 7F, p.ink2());
        String status = status(player);
        if (status != null) {
            LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, status, 6.5F, room), tx, card.y() + 46, 6.5F,
                player.problem() != null ? Lite.RED : p.ink3());
        }

        // Progress: click or drag to seek.
        int py = card.y() + 74;
        Rect bar = new Rect(card.x() + 12, py - 4, card.w() - 24, 10);
        float progress = this.ui.animate("music-progress", player.progress(), 20F);
        boolean hover = this.ui.over(bar);
        LiteUi.bar(g, bar.x(), py - (hover ? 2 : 1), bar.w(), hover ? 4 : 3, progress, p.accent());
        LiteText.middle(g, LiteText.Face.TEXT, time(player.positionMs()), bar.x(), py + 9, 6.5F, p.ink3());
        LiteText.middleRight(g, LiteText.Face.TEXT, time(player.durationMs()), bar.right(), py + 9, 6.5F, p.ink3());
        if (track != null) {
            this.ui.hit(bar, (b, mx, my) -> {
                if (b != 0) return;
                java.util.function.DoubleConsumer seek = x -> player.seekFraction(Lite.clamp01((float) ((x - bar.x()) / Math.max(1, bar.w()))));
                seek.accept(mx);
                this.ui.drag(seek);
            });
        }

        // Previous, play or pause, next.
        int cy = card.y() + 100;
        int cx = Math.round(card.cx());
        if (card.w() >= 220) cx = card.x() + 12 + 50;
        controlButton(g, cx - 30, cy, 18, LiteIcons.Icon.PREVIOUS, false, player::previous);
        controlButton(g, cx, cy, 24, player.isPlaying() ? LiteIcons.Icon.PAUSE : LiteIcons.Icon.PLAY, true, player::toggle);
        controlButton(g, cx + 30, cy, 18, LiteIcons.Icon.NEXT, false, player::next);

        // Volume.
        if (card.w() >= 220) {
            int vx = cx + 50, vw = card.right() - 14 - vx - 14;
            LiteIcons.centered(g, LiteIcons.Icon.SPEAKER, vx + 4, cy, 9F, p.ink2());
            Rect slider = new Rect(vx + 14, cy - 7, vw, 14);
            LiteControls.slider(g, slider.x(), cy, slider.w(), this.ui.animate("music-volume", player.volume(), 22F), 0, this.ui.over(slider));
            this.ui.hit(slider, (b, mx, my) -> {
                if (b != 0) return;
                java.util.function.DoubleConsumer set = x -> player.setVolume(Lite.clamp01((float) ((x - slider.x()) / Math.max(1, slider.w()))));
                set.accept(mx);
                this.ui.drag(set);
            });
            this.ui.wheel(slider, amount -> player.setVolume(Lite.clamp01(player.volume() + (float) Math.signum(amount) * 0.05F)));
        }
        return h;
    }

    private void controlButton(GuiGraphicsExtractor g, int cx, int cy, int size, LiteIcons.Icon icon, boolean primary, Runnable run) {
        LiteTheme.Palette p = LiteTheme.p();
        Rect r = new Rect(cx - size / 2, cy - size / 2, size, size);
        boolean hover = this.ui.over(r);
        if (primary) {
            LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), size / 2F, hover ? Lite.mix(p.accent(), 0xFF000000, 0.12F) : p.accent());
            LiteIcons.centered(g, icon, r.cx(), r.cy(), size * 0.45F, 0xFFFFFFFF);
        } else {
            if (hover) LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), size / 2F, p.fill2());
            LiteIcons.centered(g, icon, r.cx(), r.cy(), size * 0.55F, p.ink());
        }
        this.ui.hit(r, (b, mx, my) -> {
            if (b == 0) run.run();
        });
    }

    private static @Nullable String status(MusicPlayer player) {
        if (player.problem() != null) return player.problem();
        if (player.isBuffering()) return Lite.t("Loading…", "正在缓冲…");
        if (player.isPreview()) return Lite.t("Preview only · sign in to NetEase for the full song", "仅试听片段 · 登录网易云可听完整歌曲");
        return null;
    }

    private static String time(long ms) {
        long s = Math.max(0L, ms) / 1000L;
        return String.format(Locale.ROOT, "%d:%02d", s / 60L, s % 60L);
    }

    // --- queue --------------------------------------------------------------------------------------------

    private void queue(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        MusicPlayer player = player();
        List<Track> queue = player.queue();
        LiteUi.caption(g, Lite.chinese() ? "播放队列（" + queue.size() + "）" : "Up next (" + queue.size() + ")", r.x() + 4, r.y() + 6);
        Rect view = new Rect(r.x(), r.y() + 14, r.w(), r.h() - 14);
        if (queue.isEmpty() || view.h() < 20) return;
        float contentH = queue.size() * ROW;
        this.ui.clip(view);
        float offset = this.ui.scroll("music-queue", view, contentH);
        int top = Math.round(view.y() - offset);
        LiteUi.card(g, new Rect(view.x(), top, view.w(), queue.size() * ROW), 11F);
        int playing = player.index();
        for (int i = 0; i < queue.size(); i++) {
            Rect row = new Rect(view.x(), top + i * ROW, view.w(), ROW);
            if (row.bottom() < view.y() || row.y() > view.bottom()) continue;
            Track t = queue.get(i);
            boolean current = i == playing;
            if (this.ui.over(row)) LiteShapes.fill(g, row.x() + 3, row.y() + 2, row.w() - 6, row.h() - 4, 7F, p.fill());
            if (current) {
                LiteIcons.centered(g, player.isPlaying() ? LiteIcons.Icon.SPEAKER : LiteIcons.Icon.PAUSE, row.x() + 13, row.cy(), 8F, p.accent());
            } else {
                LiteText.middleCentered(g, LiteText.Face.TEXT, String.valueOf(i + 1), row.x() + 13, row.cy(), 6.5F, p.ink3());
            }
            int textX = row.x() + 26, room = row.right() - 10 - textX;
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, t.title(), 7.5F, room), textX, row.cy() - 4F, 7.5F,
                current ? p.accent() : p.ink());
            LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, t.artist(), 6F, room), textX, row.cy() + 5F, 6F, p.ink2());
            int index = i;
            this.ui.hit(row, (b, mx, my) -> {
                if (b == 0) player.select(index, true);
            });
        }
        this.ui.unclip();
        this.ui.scrollbar(g, "music-queue", view, contentH);
    }

    // --- browsing -----------------------------------------------------------------------------------------

    private void browse(GuiGraphicsExtractor g, Rect r) {
        LiteTheme.Palette p = LiteTheme.p();
        MusicBrowse.Category current = MusicBrowse.current();
        // The categories as chips; they wrap onto a second line when the column is narrow.
        int x = r.x(), y = r.y();
        for (MusicBrowse.Category c : MusicBrowse.categories(MusicBrowse.signedIn())) {
            String label = Lite.t(c.en(), c.zh());
            int w = Math.round(LiteText.width(LiteText.Face.TEXT, label, 7F)) + 14;
            if (x + w > r.right()) {
                x = r.x();
                y += 20;
            }
            Rect chip = new Rect(x, y, w, 16);
            boolean chosen = c.key().equals(current.key());
            int fill = chosen ? p.accent() : this.ui.over(chip) ? p.fill2() : p.fill();
            LiteShapes.fill(g, chip.x(), chip.y(), chip.w(), chip.h(), 8F, fill);
            LiteText.middleCentered(g, LiteText.Face.TEXT, label, chip.cx(), chip.cy(), 7F, chosen ? 0xFFFFFFFF : p.ink());
            this.ui.hit(chip, (b, mx, my) -> {
                if (b == 0 && MusicBrowse.select(c.key())) this.ui.resetScroll("music-list");
            });
            x += w + 5;
        }
        y += 24;
        if (!MusicBrowse.signedIn()) {
            LiteText.middle(g, LiteText.Face.LIGHT, Lite.t("Sign in to NetEase in the Modern music screen for daily picks and playlists.",
                "在 Modern 音乐界面登录网易云后，可使用每日推荐和歌单。"), r.x() + 2, y + 2, 6F, p.ink3());
            y += 10;
        }
        if (current.kind() == MusicBrowse.Kind.SEARCH) {
            Rect field = new Rect(r.x(), y, r.w(), 18);
            this.search.draw(g, field, Lite.t("Songs, artists, albums · Enter", "歌曲、歌手、专辑 · 回车搜索"), this.ui.focused(this.search),
                this.ui.over(field), LiteIcons.Icon.SEARCH);
            this.ui.hit(field, (b, mx, my) -> {
                if (b == 0 && !this.search.text.isEmpty() && mx >= field.right() - 16) {
                    this.search.set("");
                    MusicBrowse.clearSearch();
                    return;
                }
                this.ui.focus(this.search);
            });
            if (!this.search.text.isEmpty()) {
                LiteIcons.centered(g, LiteIcons.Icon.XMARK_CIRCLE, field.right() - 9, field.cy(), 9F, p.ink3());
            }
            y += 24;
        }

        // Heading and count.
        boolean back = MusicBrowse.headingGoesBack(current);
        String heading = back || current.kind() == MusicBrowse.Kind.SEARCH && MusicBrowse.searched() != null
            ? MusicBrowse.heading(current) : Lite.t(current.titleEn(), current.titleZh());
        Rect head = new Rect(r.x(), y, r.w(), 14);
        LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, heading, 9F, r.w() - 40), r.x() + 2, head.cy(), 9F,
            back ? p.accent() : p.ink());
        LiteText.middleRight(g, LiteText.Face.TEXT, MusicBrowse.count(current), r.right() - 4, head.cy(), 7F, p.ink3());
        if (back) {
            this.ui.hit(head, (b, mx, my) -> {
                if (b == 0) {
                    MusicBrowse.back();
                    this.ui.resetScroll("music-list");
                }
            });
        }
        y += 18;

        Rect view = new Rect(r.x(), y, r.w(), r.bottom() - y);
        MusicBrowse.State state = MusicBrowse.state(current);
        if (state != MusicBrowse.State.READY) {
            String message = switch (state) {
                case IDLE -> Lite.t("Type a song or an artist above, then Enter", "在上方输入歌名或歌手，按回车搜索");
                case LOADING -> Lite.t("Loading…", "正在载入…");
                case FAILED -> Lite.t("Couldn't load · click to retry", "载入失败 · 点击重试");
                default -> Lite.t("Nothing here", "这里没有内容");
            };
            LiteUi.card(g, new Rect(view.x(), view.y(), view.w(), 40), 11F);
            LiteText.middleCentered(g, LiteText.Face.LIGHT, message, view.cx(), view.y() + 20, 7.5F, state == MusicBrowse.State.FAILED ? p.accent() : p.ink3());
            if (state == MusicBrowse.State.FAILED) {
                this.ui.hit(new Rect(view.x(), view.y(), view.w(), 40), (b, mx, my) -> {
                    if (b == 0) MusicBrowse.retry(current);
                });
            }
            return;
        }
        List<Track> tracks = MusicBrowse.tracks(current);
        List<NeteaseApi.PlaylistInfo> lists = tracks == null ? MusicBrowse.lists(current) : null;
        int size = tracks != null ? tracks.size() : lists != null ? lists.size() : 0;
        float contentH = size * ROW;
        this.ui.clip(view);
        float offset = this.ui.scroll("music-list", view, contentH);
        int top = Math.round(view.y() - offset);
        LiteUi.card(g, new Rect(view.x(), top, view.w(), size * ROW), 11F);
        Track playing = player().current();
        for (int i = 0; i < size; i++) {
            Rect row = new Rect(view.x(), top + i * ROW, view.w(), ROW);
            if (row.bottom() < view.y() || row.y() > view.bottom()) continue;
            Track t;
            String sub;
            String right;
            if (tracks != null) {
                t = tracks.get(i);
                sub = t.artist() + (t.album().isEmpty() ? "" : " · " + t.album());
                right = t.durationMs() > 0 ? time(t.durationMs()) : "";
            } else {
                NeteaseApi.PlaylistInfo list = lists.get(i);
                t = MusicBrowse.cover(list);
                sub = Lite.chinese() ? list.trackCount() + " 首" : list.trackCount() + " songs";
                right = "";
            }
            boolean nowPlaying = playing != null && tracks != null && playing.id().equals(t.id());
            if (this.ui.over(row)) LiteShapes.fill(g, row.x() + 3, row.y() + 2, row.w() - 6, row.h() - 4, 7F, p.fill());
            ModernCovers.draw(g, t, row.x() + 8, row.y() + 4, 18, 0.2F, 0xFFFFFFFF);
            int textX = row.x() + 32;
            float rightW = right.isEmpty() ? 0F : LiteText.width(LiteText.Face.TEXT, right, 6.5F) + 8;
            int room = Math.round(row.right() - 10 - rightW - textX);
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, t.title(), 7.5F, room), textX, row.cy() - 4F, 7.5F,
                nowPlaying ? p.accent() : p.ink());
            LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, sub, 6F, room), textX, row.cy() + 5F, 6F, p.ink2());
            if (!right.isEmpty()) LiteText.middleRight(g, LiteText.Face.TEXT, right, row.right() - 10, row.cy(), 6.5F, p.ink3());
            if (tracks == null) LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_RIGHT, row.right() - 10, row.cy(), 8F, p.ink4());
            int index = i;
            this.ui.hit(row, (b, mx, my) -> {
                if (b == 0 && MusicBrowse.pick(player(), current(), index)) this.ui.resetScroll("music-list");
            });
        }
        this.ui.unclip();
        this.ui.scrollbar(g, "music-list", view, contentH);
    }

    private static MusicBrowse.Category current() {
        return MusicBrowse.current();
    }
}
