package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.lite.LiteUi.Rect;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.music.MusicPlayer;
import com.mentalfrostbyte.jello.music.Track;
import com.mentalfrostbyte.jello.stats.ClientStats;
import java.time.LocalTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import org.jspecify.annotations.Nullable;

/**
 * Home: who is playing and where, play statistics (for this server or all of them, with what this session added),
 * the modules switched on most often this week, and a performance monitor with the client's own state beside it.
 */
final class LiteHomePage extends LitePage {
    private boolean allServers;
    private float contentH = 400F;

    LiteHomePage(LiteClickGuiScreen ui) {
        super(ui);
    }

    @Override
    void render(GuiGraphicsExtractor g, Rect area) {
        LiteGuiSettings settings = this.ui.settings();
        String name = settings.streamerMode ? Lite.t("Player", "玩家") : Minecraft.getInstance().getUser().getName();
        int hour = LocalTime.now().getHour();
        String greeting = hour < 5 ? Lite.t("Good night", "夜深了") : hour < 12 ? Lite.t("Good morning", "早上好")
            : hour < 18 ? Lite.t("Good afternoon", "下午好") : Lite.t("Good evening", "晚上好");
        int enabled = 0;
        List<Module> all = this.ui.allModules();
        for (Module m : all) if (m.isEnabled()) enabled++;
        String subtitle = Lite.chinese() ? "已开启 " + enabled + " / " + all.size() + " 个模块" : enabled + " of " + all.size() + " modules on";
        this.ui.pageTitle(g, area, greeting + Lite.t(", ", "，") + name, subtitle, area.w() - 50);

        Rect view = new Rect(area.x(), area.y() + 52, area.w(), area.h() - 52);
        this.ui.clip(view);
        float offset = this.ui.scroll("home", view, this.contentH);
        int top = Math.round(view.y() + 4 - offset);
        int x = area.x() + 12, w = area.w() - 24;
        int bottom;
        if (w >= 500) {
            int leftW = Math.round((w - 10) * 0.56F);
            int rightW = w - 10 - leftW;
            int left = drawLeft(g, x, top, leftW);
            int right = drawRight(g, x + leftW + 10, top, rightW);
            bottom = Math.max(left, right);
        } else {
            int y = drawLeft(g, x, top, w);
            bottom = drawRight(g, x, y, w);
        }
        this.contentH = bottom - top + 10;
        this.ui.unclip();
        this.ui.scrollbar(g, "home", view, this.contentH);
    }

    // --- left column: banner, statistics, most used ------------------------------------------------------

    private int drawLeft(GuiGraphicsExtractor g, int x, int y, int w) {
        y = banner(g, x, y, w) + 12;
        y = statistics(g, x, y, w) + 12;
        return mostUsed(g, x, y, w);
    }

    private int banner(GuiGraphicsExtractor g, int x, int y, int w) {
        Minecraft mc = Minecraft.getInstance();
        LiteTheme.Palette p = LiteTheme.p();
        LiteGuiSettings settings = this.ui.settings();
        int h = 66;
        int accent = p.accent();
        LiteShapes.shadow(g, x, y, w, h, 12F, 10F, 3, Lite.withAlpha(accent, 0.25F));
        LiteShapes.gradient(g, x, y, w, h, 12F, Lite.mix(accent, 0xFFFFFFFF, 0.12F), Lite.mix(accent, Lite.PURPLE, 0.45F));
        LiteShapes.blob(g, x + w - 30, y + 8, 90, 70, 0x22FFFFFF);
        int face = 34;
        int fy = y + (h - face) / 2;
        LiteShapes.fill(g, x + 13, fy - 2, face + 4, face + 4, 9F, 0x55FFFFFF);
        this.ui.drawFace(g, x + 15, fy, face);
        int tx = x + 15 + face + 10;
        int room = x + w - 12 - tx;
        String name = settings.streamerMode ? Lite.t("Player", "玩家") : mc.getUser().getName();
        LiteText.draw(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, name, 12F, room), tx, y + 14, 12F, 0xFFFFFFFF);

        String where;
        String detail = "";
        ClientPacketListener connection = mc.getConnection();
        if (mc.player == null || connection == null) {
            where = Lite.t("Main menu", "主菜单");
        } else if (mc.hasSingleplayerServer()) {
            where = Lite.t("Singleplayer", "单人游戏");
        } else {
            ServerData server = mc.getCurrentServer();
            where = server == null ? Lite.t("Online", "在线") : settings.streamerMode ? Lite.t("Multiplayer", "多人游戏") : server.name;
        }
        if (mc.player != null && connection != null) {
            String mode = mc.gameMode == null ? "" : mc.gameMode.getPlayerMode().getLongDisplayName().getString();
            int online = connection.getOnlinePlayers().size();
            detail = mode + " · " + (Lite.chinese() ? online + " 人在线" : online + " online");
            if (!mc.hasSingleplayerServer()) detail += " · " + ClientStats.currentLatency() + " ms";
        }
        int pill = LiteUi.badge(g, tx, y + 38, LiteText.fit(LiteText.Face.TEXT, where, 7F, room - 10), 0xFFFFFFFF, 7F);
        if (!detail.isEmpty()) {
            LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, detail, 7F, room - pill - 8), tx + pill + 6, y + 38, 7F,
                0xE6FFFFFF);
        }
        LiteText.middle(g, LiteText.Face.LIGHT, "Sigma-Modern " + Client.FULL_VERSION + " · Lite", tx, y + 53, 6.5F, 0xB3FFFFFF);
        return y + h;
    }

    private int statistics(GuiGraphicsExtractor g, int x, int y, int w) {
        LiteTheme.Palette p = LiteTheme.p();
        ClientStats stats = Client.getInstance().getClientStats();
        String server = ClientStats.currentServerKey();
        boolean all = this.allServers || server == null;
        LiteUi.caption(g, Lite.t("Statistics", "数据统计"), x + 4, y + 8);
        if (server != null) {
            Rect seg = new Rect(x + w - 150, y, 150, 16);
            List<String> labels = List.of(Lite.t("This server", "当前服务器"), Lite.t("All servers", "全部服务器"));
            float position = this.ui.animate("home-scope", this.allServers ? 1F : 0F, 18F);
            int hovered = this.ui.over(seg) ? (this.ui.mx() < seg.cx() ? 0 : 1) : -1;
            LiteControls.segmented(g, seg.x(), seg.y(), seg.w(), seg.h(), labels, position, hovered);
            this.ui.hit(seg, (b, mx, my) -> {
                if (b == 0) this.allServers = mx >= seg.cx();
            });
        }
        y += 22;
        ClientStats.Totals totals = stats.totals(all ? null : server);
        ClientStats.Totals session = stats.session();
        int columns = w >= 330 ? 4 : 2;
        int gap = 8;
        int tileW = (w - gap * (columns - 1)) / columns, tileH = 58;
        String kd = totals.deaths == 0 ? String.valueOf(totals.kills)
            : String.format(Locale.ROOT, "%.2f", totals.kills / (float) totals.deaths);
        String sessionKd = session.deaths == 0 ? String.valueOf(session.kills)
            : String.format(Locale.ROOT, "%.2f", session.kills / (float) session.deaths);
        String[][] tiles = {
            {Lite.t("Playtime", "游戏时长"), LiteUi.duration(totals.ticks), "+" + LiteUi.duration(session.ticks)},
            {Lite.t("Kills", "击杀"), String.valueOf(totals.kills), "+" + session.kills},
            {Lite.t("Deaths", "死亡"), String.valueOf(totals.deaths), "+" + session.deaths},
            {"K/D", kd, sessionKd},
        };
        LiteIcons.Icon[] icons = {LiteIcons.Icon.CLOCK, LiteIcons.Icon.TARGET, LiteIcons.Icon.SKULL, LiteIcons.Icon.TROPHY};
        int[] colors = {Lite.BLUE, Lite.RED, Lite.INK_2, Lite.ORANGE};
        for (int i = 0; i < tiles.length; i++) {
            int col = i % columns, row = i / columns;
            Rect r = new Rect(x + col * (tileW + gap), y + row * (tileH + gap), tileW, tileH);
            LiteUi.card(g, r, 11F);
            LiteUi.tile(g, icons[i], r.x() + 9, r.y() + 9, 15, colors[i]);
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, tiles[i][0], 7F, r.w() - 32), r.x() + 29, r.y() + 16.5F, 7F, p.ink2());
            LiteText.draw(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, tiles[i][1], 13F, r.w() - 18), r.x() + 9, r.y() + 28, 13F, p.ink());
            String delta = (i == 3 ? Lite.t("Session ", "本次 ") : Lite.t("Session ", "本次 ")) + tiles[i][2];
            LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, delta, 6.5F, r.w() - 18), r.x() + 9, r.y() + 49, 6.5F,
                i == 2 ? p.ink3() : Lite.GREEN);
        }
        int rows = (tiles.length + columns - 1) / columns;
        y += rows * tileH + (rows - 1) * gap;
        if (!this.ui.settings().recordStats) {
            y += 6;
            LiteText.middle(g, LiteText.Face.LIGHT, Lite.t("Recording is off in Settings · Privacy.", "统计记录已在 设置 · 隐私 中关闭。"), x + 4, y + 3, 6.5F,
                p.ink3());
            y += 8;
        }
        return y;
    }

    private int mostUsed(GuiGraphicsExtractor g, int x, int y, int w) {
        LiteTheme.Palette p = LiteTheme.p();
        LiteUi.caption(g, Lite.t("Switched on most this week", "本周最常开启"), x + 4, y + 8);
        y += 16;
        List<Map.Entry<String, Long>> top = Client.getInstance().getClientStats().topModules(5);
        int rowH = 24;
        int h = top.isEmpty() ? 34 : top.size() * rowH + 6;
        LiteUi.card(g, new Rect(x, y, w, h), 11F);
        if (top.isEmpty()) {
            LiteText.middleCentered(g, LiteText.Face.LIGHT, Lite.t("Turn modules on in game and they show up here.", "在游戏中开启模块后会显示在这里。"),
                x + w / 2F, y + h / 2F, 7F, p.ink3());
            return y + h;
        }
        long most = Math.max(1L, top.get(0).getValue());
        for (int i = 0; i < top.size(); i++) {
            Map.Entry<String, Long> entry = top.get(i);
            Rect row = new Rect(x, y + 3 + i * rowH, w, rowH);
            @Nullable Module module = this.ui.modules().find(entry.getKey()).orElse(null);
            boolean hover = module != null && this.ui.over(row);
            if (hover) LiteShapes.fill(g, row.x() + 3, row.y() + 1, row.w() - 6, row.h() - 2, 8F, p.fill());
            LiteText.middleCentered(g, LiteText.Face.TITLE, String.valueOf(i + 1), row.x() + 13, row.cy(), 8F, i == 0 ? p.accent() : p.ink3());
            if (module != null) LiteUi.categoryTile(g, module.getCategory(), row.x() + 24, Math.round(row.cy() - 7), 14);
            String label = LiteClickGuiScreen.label(module != null ? module.getName() : entry.getKey());
            int nameW = Math.min(120, Math.round(w * 0.38F));
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, label, 7.5F, nameW), row.x() + 44, row.cy(), 7.5F, p.ink());
            String time = Lite.t(entry.getValue() + (entry.getValue() == 1 ? " time" : " times"), entry.getValue() + " 次");
            int timeW = Math.round(LiteText.width(LiteText.Face.TEXT, time, 7F));
            LiteText.middleRight(g, LiteText.Face.TEXT, time, row.right() - 12, row.cy(), 7F, p.ink2());
            int barX = row.x() + 44 + nameW + 8, barW = row.right() - 20 - timeW - barX;
            if (barW > 20) LiteUi.bar(g, barX, Math.round(row.cy() - 2), barW, 4, entry.getValue() / (float) most, p.accent());
            if (module != null) {
                this.ui.hit(row, (b, mx, my) -> {
                    if (b == 0) this.ui.openModule(module);
                });
            }
        }
        return y + h;
    }

    // --- right column: performance and client state ------------------------------------------------------

    private int drawRight(GuiGraphicsExtractor g, int x, int y, int w) {
        LiteTheme.Palette p = LiteTheme.p();
        LiteGuiSettings settings = this.ui.settings();
        ClientStats stats = Client.getInstance().getClientStats();
        Minecraft mc = Minecraft.getInstance();
        LiteUi.caption(g, Lite.t("Performance", "性能监控"), x + 4, y + 8);
        if (settings.monitor) {
            Rect seg = new Rect(x + w - 96, y, 96, 16);
            List<String> labels = List.of("30s", "1m", "2m");
            int index = settings.graphSeconds <= 30 ? 0 : settings.graphSeconds <= 60 ? 1 : 2;
            float position = this.ui.animate("home-range", index, 18F);
            int hovered = this.ui.over(seg) ? Math.min(2, (int) ((this.ui.mx() - seg.x()) / (seg.w() / 3F))) : -1;
            LiteControls.segmented(g, seg.x(), seg.y(), seg.w(), seg.h(), labels, position, hovered);
            this.ui.hit(seg, (b, mx, my) -> {
                if (b == 0) settings.graphSeconds = new int[]{30, 60, 120}[Math.clamp((int) ((mx - seg.x()) / (seg.w() / 3F)), 0, 2)];
            });
        }
        y += 22;
        if (!settings.monitor) {
            int h = 46;
            LiteUi.card(g, new Rect(x, y, w, h), 11F);
            LiteText.middle(g, LiteText.Face.TEXT, Lite.t("The monitor is off", "性能监控已关闭"), x + 12, y + 16, 8F, p.ink());
            LiteText.middle(g, LiteText.Face.LIGHT, Lite.t("Turn it on in Settings · Performance.", "可在 设置 · 性能 中开启。"), x + 12, y + 29, 6.5F, p.ink2());
            y += h;
        } else {
            int samples = Math.max(2, Math.round(settings.graphSeconds / ClientStats.SAMPLE_SECONDS));
            float frame = stats.frameMs.latest();
            y = graphCard(g, x, y, w, LiteIcons.Icon.MONITOR, Lite.t("Frame time", "帧时间"),
                String.format(Locale.ROOT, "%.1f ms · %d FPS", frame, mc.getFps()), stats.frameMs.last(samples), 50F, Lite.BLUE) + 8;
            float ping = stats.latency.latest();
            boolean online = mc.player != null && !mc.hasSingleplayerServer();
            y = graphCard(g, x, y, w, LiteIcons.Icon.PULSE, Lite.t("Latency", "延迟"),
                online ? Math.round(ping) + " ms" : Lite.t("Not on a server", "未连接服务器"), stats.latency.last(samples), 300F, Lite.GREEN) + 8;
            Runtime rt = Runtime.getRuntime();
            float maxMb = rt.maxMemory() / 1048576F;
            y = graphCard(g, x, y, w, LiteIcons.Icon.CHART, Lite.t("Memory", "内存"),
                String.format(Locale.ROOT, "%.0f / %.0f MB", stats.memoryMb.latest(), maxMb), stats.memoryMb.last(samples), maxMb, Lite.PURPLE) + 8;
        }
        y += 4;
        LiteUi.caption(g, Lite.t("Client", "客户端状态"), x + 4, y + 8);
        y += 16;
        LiteForm form = new LiteForm(this.ui, g, x, y, w);
        form.begin();
        int on = 0, total = 0;
        for (Module m : this.ui.allModules()) {
            total++;
            if (m.isEnabled()) on++;
        }
        form.value(Lite.t("Modules on", "已开启模块"), on + " / " + total);
        form.value(Lite.t("Profile", "当前配置"), settings.profile.isBlank() ? Lite.t("None", "无") : settings.profile);
        if (settings.monitor) {
            form.value(Lite.t("Tick time", "刻耗时"), String.format(Locale.ROOT, "%.2f ms", stats.lastTickMs()));
        }
        long[] gc = ClientStats.garbageCollections();
        form.value(Lite.t("Garbage collections", "垃圾回收"), Lite.chinese() ? gc[0] + " 次 · " + gc[1] + " ms" : gc[0] + " · " + gc[1] + " ms");
        int failures = ClientStats.listenerFailures();
        form.value(Lite.t("Event errors", "事件错误"), failures == 0 ? Lite.t("None", "无") : String.valueOf(failures));
        form.value(Lite.t("Music", "音乐"), musicStatus());
        form.value(Lite.t("Statistics", "统计记录"), settings.recordStats ? Lite.t("Recording", "记录中") : Lite.t("Off", "已关闭"));
        form.end();
        return form.y - 10;
    }

    private int graphCard(GuiGraphicsExtractor g, int x, int y, int w, LiteIcons.Icon icon, String title, String value, float[] values, float floor,
                          int color) {
        LiteTheme.Palette p = LiteTheme.p();
        int h = 62;
        LiteUi.card(g, new Rect(x, y, w, h), 11F);
        LiteUi.tile(g, icon, x + 9, y + 8, 14, color);
        LiteText.middle(g, LiteText.Face.TEXT, title, x + 28, y + 15, 7.5F, p.ink());
        LiteText.middleRight(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, value, 7F, w * 0.55F), x + w - 10, y + 15, 7F, p.ink2());
        float max = 0F;
        for (float v : values) max = Math.max(max, v);
        max = Math.max(floor * 0.2F, max * 1.2F);
        Rect plot = new Rect(x + 10, y + 27, w - 20, h - 35);
        LiteUi.hairline(g, plot.x(), plot.right(), plot.bottom());
        if (values.length < 2) {
            LiteText.middleCentered(g, LiteText.Face.LIGHT, Lite.t("Collecting…", "正在收集…"), plot.cx(), plot.cy(), 6.5F, p.ink3());
        } else {
            LiteUi.graph(g, plot, values, max, color);
        }
        return y + h;
    }

    private static String musicStatus() {
        MusicPlayer player = Client.getInstance().getMusicPlayer();
        Track track = player.current();
        if (track == null) return Lite.t("Nothing playing", "未在播放");
        String state = player.isBuffering() ? Lite.t("Loading", "缓冲中") : player.isPlaying() ? Lite.t("Playing", "正在播放") : Lite.t("Paused", "已暂停");
        return state + " · " + track.title();
    }
}
