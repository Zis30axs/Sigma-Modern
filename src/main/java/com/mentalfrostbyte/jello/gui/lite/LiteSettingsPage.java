package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.lite.LiteUi.Rect;
import com.mentalfrostbyte.jello.lang.ClientLanguage;
import com.mentalfrostbyte.jello.module.Module;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.irisshaders.iris.gui.FileDialogUtil;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Util;

/**
 * Settings for the Lite ClickGUI itself, in sections down the left: general, appearance (theme, accent, glass, blur,
 * motion, corners, background picture, font, with a live preview), the ClickGUI's lists, controls, the performance
 * monitor, notifications, privacy, advanced and about. A change takes effect at once and is saved with the config.
 */
final class LiteSettingsPage extends LitePage {
    enum Section {
        GENERAL(LiteIcons.Icon.GEAR, "General", "通用", Lite.INK_2),
        APPEARANCE(LiteIcons.Icon.PALETTE, "Appearance", "外观", Lite.BLUE),
        CLICKGUI(LiteIcons.Icon.COLUMNS, "ClickGUI", "ClickGUI", Lite.PURPLE),
        CONTROLS(LiteIcons.Icon.KEYBOARD, "Controls", "操作", Lite.TEAL),
        PERFORMANCE(LiteIcons.Icon.PULSE, "Performance", "性能", Lite.GREEN),
        NOTIFICATIONS(LiteIcons.Icon.BELL, "Notifications", "通知", Lite.RED),
        PRIVACY(LiteIcons.Icon.HAND, "Privacy", "隐私", Lite.BLUE),
        ADVANCED(LiteIcons.Icon.WRENCH, "Advanced", "高级", Lite.INK_2),
        ABOUT(LiteIcons.Icon.INFO, "About", "关于", Lite.INK_3);

        final LiteIcons.Icon icon;
        final String en;
        final String zh;
        final int color;

        Section(LiteIcons.Icon icon, String en, String zh, int color) {
            this.icon = icon;
            this.en = en;
            this.zh = zh;
            this.color = color;
        }

        String label() {
            return Lite.t(this.en, this.zh);
        }
    }

    private Section section = Section.GENERAL;
    private final LiteField hex = new LiteField(7, c -> c == '#' || Character.digit(c, 16) >= 0);
    private float contentH = 500F;
    private @org.jspecify.annotations.Nullable String backgroundProblem;

    LiteSettingsPage(LiteClickGuiScreen ui) {
        super(ui);
        this.hex.onSubmit = text -> {
            int rgb = LiteGuiSettings.parseHex(text);
            if (rgb < 0) {
                this.ui.toast(Lite.t("That isn't a colour", "这不是有效的颜色"));
            } else {
                this.ui.settings().accent = rgb;
            }
            syncHex();
        };
    }

    void restoreNavigation(LiteGuiNavigation nav) {
        this.section = Section.GENERAL;
        for (Section candidate : Section.values()) {
            if (candidate.name().equalsIgnoreCase(nav.settingsSection)) {
                this.section = candidate;
                break;
            }
        }
    }

    void saveNavigation(LiteGuiNavigation nav) {
        nav.settingsSection = this.section.name();
    }

    @Override
    void opened() {
        syncHex();
    }

    private void syncHex() {
        this.hex.set(String.format(Locale.ROOT, "#%06X", this.ui.settings().accent & 0xFFFFFF));
    }

    /** Opens a section by its English name (for previews). */
    void select(String name) {
        for (Section s : Section.values()) if (s.name().equalsIgnoreCase(name) || s.en.equalsIgnoreCase(name)) open(s);
    }

    private void open(Section next) {
        if (next == this.section) return;
        this.section = next;
        this.ui.resetScroll("settings");
        if (next == Section.APPEARANCE) syncHex();
    }

    @Override
    void render(GuiGraphicsExtractor g, Rect area) {
        this.ui.pageTitle(g, area, Lite.t("Settings", "设置"), this.section.label(), area.w() - 50);
        Rect body = new Rect(area.x() + 12, area.y() + 56, area.w() - 24, area.h() - 66);
        boolean wide = body.w() >= 420;
        int navW = wide ? 128 : 30;
        drawNav(g, new Rect(body.x(), body.y(), navW, body.h()), wide);
        Rect view = new Rect(body.x() + navW + 10, body.y(), body.w() - navW - 10, body.h());
        this.ui.clip(view);
        float offset = this.ui.scroll("settings", view, this.contentH);
        int top = Math.round(view.y() - offset);
        LiteForm form = new LiteForm(this.ui, g, view.x(), top, view.w() - 4);
        switch (this.section) {
            case GENERAL -> general(form);
            case APPEARANCE -> appearance(g, form);
            case CLICKGUI -> clickGui(form);
            case CONTROLS -> controls(form);
            case PERFORMANCE -> performance(form);
            case NOTIFICATIONS -> notifications(form);
            case PRIVACY -> privacy(form);
            case ADVANCED -> advanced(form);
            case ABOUT -> about(form);
        }
        this.contentH = form.y - top + 4;
        this.ui.unclip();
        this.ui.scrollbar(g, "settings", view, this.contentH);
    }

    private void drawNav(GuiGraphicsExtractor g, Rect r, boolean wide) {
        LiteTheme.Palette p = LiteTheme.p();
        int rowH = 22;
        Section[] all = Section.values();
        LiteUi.card(g, new Rect(r.x(), r.y(), r.w(), all.length * rowH + 6), 11F);
        for (int i = 0; i < all.length; i++) {
            Section s = all[i];
            Rect row = new Rect(r.x() + 3, r.y() + 3 + i * rowH, r.w() - 6, rowH);
            boolean chosen = s == this.section;
            if (chosen) {
                LiteShapes.fill(g, row.x(), row.y() + 1, row.w(), row.h() - 2, 7F, p.wash(p.dark() ? 0.24F : 0.14F));
            } else if (this.ui.over(row)) {
                LiteShapes.fill(g, row.x(), row.y() + 1, row.w(), row.h() - 2, 7F, p.fill());
            }
            int tileX = wide ? row.x() + 6 : Math.round(row.cx() - 7);
            LiteUi.tile(g, s.icon, tileX, Math.round(row.cy() - 7), 14, s.color);
            if (wide) {
                LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, s.label(), 7.5F, row.w() - 30), tileX + 20, row.cy(), 7.5F,
                    chosen ? p.accent() : p.ink());
            }
            this.ui.hit(row, (b, x, y) -> {
                if (b == 0) open(s);
            });
        }
    }

    private void saved() {
        Client.getInstance().saveConfig();
    }

    // --- sections -----------------------------------------------------------------------------------------

    private void general(LiteForm form) {
        LiteGuiSettings s = this.ui.settings();
        form.begin();
        List<String> languages = new ArrayList<>();
        for (ClientLanguage language : ClientLanguage.values()) languages.add(language.nativeName());
        ClientLanguage selected = Client.getInstance().getTranslations().selected();
        form.menu(Lite.t("Language", "语言"), Lite.t("The client's language; the ClickGUI follows it", "客户端语言，ClickGUI 跟随它"), languages,
            selected.ordinal(), index -> {
                Client.getInstance().getTranslations().select(ClientLanguage.values()[index]);
                saved();
            });
        List<String> pages = new ArrayList<>();
        for (LiteGuiSettings.StartPage page : LiteGuiSettings.StartPage.values()) pages.add(page.label());
        form.segmented("start-page", Lite.t("Opens on", "打开时显示"), null, pages, s.startPage.ordinal(),
            index -> s.startPage = LiteGuiSettings.StartPage.values()[index]);
        form.end();
        form.note(Lite.t("The language also changes the HUD, menus and module names.", "语言也会改变 HUD、菜单和模块名称。"));
    }

    private void appearance(GuiGraphicsExtractor g, LiteForm form) {
        LiteGuiSettings s = this.ui.settings();
        LiteTheme.Palette p = LiteTheme.p();
        // A small window drawn with the current choices.
        form.caption(Lite.t("Preview", "实时预览"));
        int previewH = 92;
        form.block(previewH, r -> preview(g, r));
        form.gap(10);

        form.caption(Lite.t("Theme", "主题"));
        int cardH = 64;
        form.block(cardH, r -> {
            LiteTheme.Theme[] themes = LiteTheme.Theme.values();
            int gap = 8;
            int cw = (r.w() - gap * (themes.length - 1)) / themes.length;
            for (int i = 0; i < themes.length; i++) {
                LiteTheme.Theme theme = themes[i];
                Rect c = new Rect(r.x() + i * (cw + gap), r.y(), cw, r.h());
                themeCard(g, c, theme, s.theme == theme);
                this.ui.hit(c, (b, x, y) -> {
                    if (b == 0) s.theme = theme;
                });
            }
        });
        form.gap(10);

        form.caption(Lite.t("Accent colour", "强调色"));
        form.begin();
        form.row(30, r -> {
            int size = 16, gap = 6;
            int x = r.x() + 12;
            int hexW = 74;
            for (int rgb : LiteGuiSettings.ACCENTS) {
                if (x + size > r.right() - hexW - 18) break;
                Rect c = new Rect(x, Math.round(r.cy() - size / 2F), size, size);
                boolean chosen = (s.accent & 0xFFFFFF) == rgb;
                if (chosen) LiteShapes.ring(g, c.x() - 3, c.y() - 3, c.w() + 6, c.h() + 6, size / 2F + 3, 4, 0xFF000000 | rgb);
                LiteShapes.circle(g, c.x(), c.y(), size, 0xFF000000 | rgb);
                if (chosen) LiteIcons.centered(g, LiteIcons.Icon.CHECK, c.cx(), c.cy(), 9F, 0xFFFFFFFF);
                this.ui.hit(c.inset(-2, -2), (b, mx, my) -> {
                    if (b == 0) {
                        s.accent = rgb;
                        syncHex();
                    }
                });
                x += size + gap;
            }
            Rect field = new Rect(r.right() - 12 - hexW, Math.round(r.cy() - 9), hexW, 18);
            this.hex.draw(g, field, "#RRGGBB", this.ui.focused(this.hex), this.ui.over(field), null);
            this.ui.hit(field, (b, mx, my) -> this.ui.focus(this.hex));
        });
        form.end();

        form.caption(Lite.t("Glass and motion", "玻璃与动效"));
        form.begin();
        form.slider("opacity", Lite.t("Glass opacity", "玻璃不透明度"), Math.round(s.glassOpacity * 100) + "%", (s.glassOpacity - 0.4F) / 0.6F, 0,
            f -> s.glassOpacity = 0.4F + 0.6F * f);
        form.slider("blur", Lite.t("Background blur", "背景模糊"), s.blur <= 0.02F ? Lite.t("Off", "关") : Math.round(s.blur * 100) + "%", s.blur, 0,
            f -> s.blur = f);
        form.slider("speed", Lite.t("Animation speed", "动画速度"), Math.round(s.animationSpeed * 100) + "%", s.animationSpeed, 0,
            f -> s.animationSpeed = f);
        form.slider("radius", Lite.t("Corner radius", "圆角大小"), s.cornerRadius + " px", (s.cornerRadius - 4) / 16F, 16,
            f -> s.cornerRadius = 4 + Math.round(f * 16F));
        form.toggle("animations", Lite.t("Animations", "动画"), null, s.animations, v -> s.animations = v);
        form.toggle("acrylic", Lite.t("Blur behind the window", "窗口背后模糊"), Lite.t("Blurs the scene behind the window", "模糊窗口背后的场景"),
            s.acrylic, v -> s.acrylic = v);
        form.toggle("decorations", Lite.t("Glass decorations", "玻璃装饰"), Lite.t("Shadows, rims and highlights", "阴影、边框和高光"), s.decorations,
            v -> s.decorations = v);
        form.end();

        form.caption(Lite.t("Background and font", "背景与字体"));
        form.begin();
        String current = s.background.isBlank() ? Lite.t("None", "无") : Path.of(s.background).getFileName().toString();
        form.action(Lite.t("Window background picture", "窗口背景图片"), this.backgroundProblem != null ? this.backgroundProblem : current,
            Lite.t("Choose…", "选择…"), LiteIcons.Icon.IMAGE, LiteUi.Style.PLAIN, this::chooseBackground);
        if (!s.background.isBlank()) {
            form.action(Lite.t("Remove the picture", "移除图片"), null, Lite.t("Remove", "移除"), LiteIcons.Icon.TRASH, LiteUi.Style.DANGER, () -> {
                s.background = "";
                this.backgroundProblem = null;
            });
        }
        List<String> fonts = new ArrayList<>();
        for (LiteText.Family family : LiteText.Family.values()) fonts.add(Lite.chinese() ? family.zh : family.en);
        form.segmented("font", Lite.t("Font", "字体"), null, fonts, s.font.ordinal(), index -> s.font = LiteText.Family.values()[index]);
        form.end();
        form.note(Lite.t("The picture shows behind the window everywhere it opens. PNG or JPEG.",
            "图片会显示在窗口背后，支持 PNG 或 JPEG。"));

        form.begin();
        form.action(Lite.t("Reset appearance", "重置外观"), null, Lite.t("Reset", "重置"), LiteIcons.Icon.RESET, LiteUi.Style.PLAIN, () -> {
            LiteGuiSettings fresh = new LiteGuiSettings();
            s.theme = fresh.theme;
            s.accent = fresh.accent;
            s.glassOpacity = fresh.glassOpacity;
            s.blur = fresh.blur;
            s.animationSpeed = fresh.animationSpeed;
            s.cornerRadius = fresh.cornerRadius;
            s.background = fresh.background;
            s.font = fresh.font;
            s.decorations = fresh.decorations;
            s.animations = fresh.animations;
            s.acrylic = fresh.acrylic;
            syncHex();
        });
        form.end();
    }

    private void chooseBackground() {
        LiteGuiSettings s = this.ui.settings();
        try {
            FileDialogUtil.fileSelectDialog(FileDialogUtil.DialogType.OPEN, Lite.t("Window background picture", "窗口背景图片"), null,
                    Lite.t("Pictures", "图片"), "*.png", "*.jpg", "*.jpeg")
                .thenAccept(path -> path.ifPresent(chosen -> Minecraft.getInstance().execute(() -> {
                    String file = chosen.toAbsolutePath().toString();
                    this.backgroundProblem = LiteBackdrop.problem(file);
                    if (this.backgroundProblem == null) s.background = file;
                })));
        } catch (RuntimeException | LinkageError e) {
            this.backgroundProblem = Lite.t("The file picker isn't available", "无法打开文件选择器");
        }
    }

    /** A miniature of the window in the current theme: sidebar, a few rows, a switch and the accent. */
    private void preview(GuiGraphicsExtractor g, Rect r) {
        LiteGuiSettings s = this.ui.settings();
        LiteTheme.Palette p = LiteTheme.p();
        LiteUi.card(g, r, 11F);
        Rect win = new Rect(r.x() + 12, r.y() + 10, Math.min(r.w() - 24, 260), r.h() - 20);
        float radius = Math.max(3F, s.cornerRadius * 0.6F);
        this.ui.drawWindow(g, win, radius);
        int side = 56;
        this.ui.clip(new Rect(win.x(), win.y(), side, win.h()));
        LiteShapes.fill(g, win.x(), win.y(), side + Math.round(radius) + 2, win.h(), radius, p.sidebar());
        this.ui.unclip();
        LiteUi.vline(g, win.x() + side, win.y() + 1, win.bottom() - 1);
        String[] nav = {Lite.t("Home", "主页"), Lite.t("Combat", "战斗"), Lite.t("Render", "渲染")};
        for (int i = 0; i < nav.length; i++) {
            int y = win.y() + 8 + i * 14;
            if (i == 1) LiteShapes.fill(g, win.x() + 4, y - 1, side - 8, 12, 4F, p.wash(p.dark() ? 0.24F : 0.14F));
            LiteText.middle(g, LiteText.Face.TEXT, nav[i], win.x() + 9, y + 5, 6F, i == 1 ? p.accent() : p.ink());
        }
        int cx = win.x() + side + 8, cw = win.right() - cx - 8;
        LiteText.middle(g, LiteText.Face.TITLE, Lite.t("Combat", "战斗"), cx, win.y() + 10, 8.5F, p.ink());
        LiteUi.card(g, new Rect(cx, win.y() + 20, cw, 44), 7F);
        String[] rows = {"KillAura", "Velocity"};
        for (int i = 0; i < rows.length; i++) {
            int y = win.y() + 20 + i * 22;
            LiteText.middle(g, LiteText.Face.TEXT, rows[i], cx + 7, y + 11, 6.5F, p.ink());
            LiteControls.toggle(g, cx + cw - 6 - LiteControls.SWITCH_W, y + 11 - LiteControls.SWITCH_H / 2, i == 0 ? 1F : 0F, 0F);
            if (i == 0) LiteUi.hairline(g, cx + 7, cx + cw, y + 22);
        }
        if (r.w() - 24 > 300) {
            int bx = win.right() + 14;
            int bw = Math.min(110, r.right() - 12 - bx);
            if (bw >= 60) {
                LiteUi.button(g, new Rect(bx, r.y() + 18, bw, 18), Lite.t("Button", "按钮"), null, LiteUi.Style.PRIMARY, false, true);
                LiteUi.button(g, new Rect(bx, r.y() + 42, bw, 18), Lite.t("Tinted", "浅色按钮"), null, LiteUi.Style.TINTED, false, true);
                LiteControls.slider(g, bx + 4, r.y() + 72, bw - 8, 0.6F, 0, false);
            }
        }
    }

    private void themeCard(GuiGraphicsExtractor g, Rect c, LiteTheme.Theme theme, boolean chosen) {
        LiteTheme.Palette p = LiteTheme.p();
        LiteTheme.Palette sample = LiteTheme.build(theme, this.ui.settings().accent, this.ui.settings().glassOpacity);
        LiteUi.card(g, c, 10F);
        if (chosen) LiteShapes.ring(g, c.x() - 1, c.y() - 1, c.w() + 2, c.h() + 2, 11F, 4, p.accent());
        else if (this.ui.over(c)) LiteShapes.fill(g, c.x(), c.y(), c.w(), c.h(), 10F, p.fill());
        Rect swatch = new Rect(c.x() + 8, c.y() + 8, c.w() - 16, c.h() - 28);
        if (theme == LiteTheme.Theme.GLASS) {
            LiteShapes.gradient(g, swatch.x(), swatch.y(), swatch.w(), swatch.h(), 7F, 0xFF8EC5FF, 0xFFE0B3FF);
            LiteShapes.fill(g, swatch.x() + 6, swatch.y() + 5, swatch.w() - 12, swatch.h() - 10, 6F, sample.sheet());
        } else {
            LiteShapes.fill(g, swatch.x(), swatch.y(), swatch.w(), swatch.h(), 7F, theme == LiteTheme.Theme.DARK ? 0xFF1C1C1E : 0xFFF2F2F7);
            LiteShapes.fill(g, swatch.x() + 6, swatch.y() + 5, swatch.w() - 12, swatch.h() - 10, 6F, sample.sheet());
        }
        int lineX = swatch.x() + 12, lineY = swatch.y() + 10;
        LiteShapes.fill(g, lineX, lineY, Math.max(4, swatch.w() / 3), 3, 1.5F, sample.ink());
        LiteShapes.fill(g, lineX, lineY + 7, Math.max(4, swatch.w() / 2), 3, 1.5F, sample.ink3());
        LiteShapes.fill(g, swatch.right() - 22, swatch.bottom() - 13, 12, 7, 3.5F, sample.accent());
        String label = Lite.chinese() ? theme.zh : theme.en;
        LiteText.middleCentered(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, label, 7.5F, c.w() - 10), c.cx(), c.bottom() - 10, 7.5F,
            chosen ? p.accent() : p.ink());
    }

    private void clickGui(LiteForm form) {
        LiteGuiSettings s = this.ui.settings();
        form.begin();
        form.toggle("descriptions", Lite.t("Show descriptions", "显示描述"), Lite.t("Under module and setting names", "在模块和设置名称下方"), s.descriptions,
            v -> s.descriptions = v);
        form.toggle("compact", Lite.t("Compact rows", "紧凑行距"), Lite.t("Fits more on screen", "一屏显示更多"), s.compact, v -> s.compact = v);
        form.end();
        form.note(Lite.t("An orange dot marks a module or setting that was changed from its default.", "橙色圆点表示改过默认值的模块或设置。"));
    }

    private void controls(LiteForm form) {
        LiteGuiSettings s = this.ui.settings();
        form.begin();
        form.toggle("type-search", Lite.t("Type to search", "直接输入即可搜索"), Lite.t("Typing on Home or a module list searches", "在主页或模块列表中输入即可搜索"),
            s.typeToSearch, v -> s.typeToSearch = v);
        form.toggle("arrows", Lite.t("Arrow keys", "方向键导航"), Lite.t("← → categories, ↑ ↓ modules, Enter toggles", "← → 切换分类，↑ ↓ 选择模块，回车开关"),
            s.arrowKeys, v -> s.arrowKeys = v);
        form.toggle("middle-bind", Lite.t("Middle-click to bind", "中键绑定按键"), Lite.t("On a module row", "在模块行上"), s.middleClickBind,
            v -> s.middleClickBind = v);
        form.end();
        form.caption(Lite.t("Shortcuts", "快捷键"));
        form.begin();
        form.value(Lite.t("Search", "搜索"), "Ctrl+F  /  /");
        form.value(Lite.t("Toggle a module", "开关模块"), Lite.t("Right-click its row", "右键点击模块行"));
        form.value(Lite.t("Clear a key", "清除按键"), Lite.t("Right-click Keybind", "右键点击快捷键"));
        form.value(Lite.t("Back / close", "返回 / 关闭"), "Esc");
        form.end();
    }

    private void performance(LiteForm form) {
        LiteGuiSettings s = this.ui.settings();
        form.begin();
        form.toggle("monitor", Lite.t("Performance monitor", "性能监控"), Lite.t("Frame time, latency and memory on Home", "在主页显示帧时间、延迟和内存"),
            s.monitor, v -> s.monitor = v);
        int index = s.graphSeconds <= 30 ? 0 : s.graphSeconds <= 60 ? 1 : 2;
        form.segmented("graph-range", Lite.t("Graph range", "曲线时长"), null, List.of(Lite.t("30 s", "30 秒"), Lite.t("1 min", "1 分钟"),
            Lite.t("2 min", "2 分钟")), index, i -> s.graphSeconds = new int[]{30, 60, 120}[i]);
        form.end();
        form.note(Lite.t("The monitor samples twice a second while the game runs.", "游戏运行时每秒采样两次。"));
    }

    private void notifications(LiteForm form) {
        LiteGuiSettings s = this.ui.settings();
        form.begin();
        form.toggle("banner", Lite.t("Module banners", "模块开关提示"), Lite.t("A banner when a module is turned on or off", "模块开启或关闭时显示横幅"),
            s.toggleBanner, v -> s.toggleBanner = v);
        form.toggle("music-hud", Lite.t("Now playing in game", "正在播放（游戏内左下角）"),
            Lite.t("Cover, song, the sung line and a spectrum at the bottom left while music plays", "播放音乐时在左下角显示封面、歌名、当前歌词和频谱"),
            s.musicHud, v -> s.musicHud = v);
        var lyrics = Client.getInstance().getMusicLibrary().lyrics();
        form.toggle("world-lyrics", Lite.t("Lyrics in the world", "世界内歌词"), Lite.t("The sung line floats in front of you in 3D", "当前歌词以 3D 卡片浮在你面前"),
            lyrics.worldLyrics(), v -> {
                lyrics.setWorldLyrics(v);
                Client.getInstance().saveConfig();
            });
        form.end();
    }

    private void privacy(LiteForm form) {
        LiteGuiSettings s = this.ui.settings();
        form.begin();
        form.toggle("record", Lite.t("Record statistics", "记录统计数据"), Lite.t("Playtime, kills, deaths and module use", "游戏时长、击杀、死亡和模块使用"),
            s.recordStats, v -> s.recordStats = v);
        form.toggle("streamer", Lite.t("Streamer mode", "主播模式"), Lite.t("Hides your name, face and server", "隐藏名字、头像和服务器"), s.streamerMode,
            v -> s.streamerMode = v);
        boolean armed = this.ui.armed("clear-stats");
        form.action(Lite.t("Clear statistics", "清除统计数据"), Lite.t("For every server; can't be undone", "所有服务器，无法撤销"),
            armed ? Lite.t("Click again", "再点一次") : Lite.t("Clear", "清除"), LiteIcons.Icon.TRASH, LiteUi.Style.DANGER, () -> {
                if (this.ui.confirm("clear-stats")) {
                    Client.getInstance().getClientStats().clear();
                    this.ui.toast(Lite.t("Statistics cleared", "已清除统计数据"));
                }
            });
        form.end();
        form.note(Lite.t("Statistics stay in the client's folder on this computer and are never sent anywhere.",
            "统计数据只保存在这台电脑的客户端文件夹里，不会上传。"));
    }

    private void advanced(LiteForm form) {
        form.begin();
        form.action(Lite.t("Client folder", "客户端文件夹"), Lite.t("Config, profiles and statistics", "配置、配置档和统计数据"), Lite.t("Open", "打开"),
            LiteIcons.Icon.FOLDER, LiteUi.Style.PLAIN, () -> Util.getPlatform().openPath(Client.getInstance().getDirectory()));
        form.action(Lite.t("Save now", "立即保存"), Lite.t("Writes the config to disk", "把配置写入磁盘"), Lite.t("Save", "保存"), LiteIcons.Icon.CHECK,
            LiteUi.Style.PLAIN, () -> {
                saved();
                this.ui.toast(Lite.t("Saved", "已保存"));
            });
        boolean armed = this.ui.armed("reset-gui");
        form.action(Lite.t("Reset ClickGUI settings", "重置 ClickGUI 设置"), Lite.t("Everything on this page", "本页的全部设置"),
            armed ? Lite.t("Click again", "再点一次") : Lite.t("Reset", "重置"), LiteIcons.Icon.RESET, LiteUi.Style.DANGER, () -> {
                if (this.ui.confirm("reset-gui")) {
                    this.ui.settings().reset();
                    syncHex();
                    this.ui.toast(Lite.t("Settings reset", "已重置设置"));
                }
            });
        form.end();
        int failures = com.mentalfrostbyte.jello.stats.ClientStats.listenerFailures();
        form.begin();
        form.value(Lite.t("Event errors since start", "启动以来的事件错误"), String.valueOf(failures));
        form.end();
    }

    private void about(LiteForm form) {
        int total = 0, on = 0;
        for (Module m : this.ui.allModules()) {
            total++;
            if (m.isEnabled()) on++;
        }
        form.begin();
        form.value("Sigma-Modern", Client.FULL_VERSION + " · Lite");
        form.value("Minecraft", gameVersion());
        form.value(Lite.t("Modules", "模块"), Lite.chinese() ? total + " 个 · " + on + " 个已开启" : total + " · " + on + " on");
        form.value(Lite.t("Profiles", "配置"), String.valueOf(Client.getInstance().getProfileStore().names().size()));
        form.value(Lite.t("Language", "语言"), Client.getInstance().getTranslations().selected().nativeName());
        form.value(Lite.t("Theme", "主题"), Lite.chinese() ? this.ui.settings().theme.zh : this.ui.settings().theme.en);
        form.end();
        form.note(Lite.t("Everything here is stored on this computer only. There is no cloud sync.", "这里的所有内容都只保存在本机，没有云同步。"));
    }

    private static String gameVersion() {
        try {
            return SharedConstants.getCurrentVersion().name();
        } catch (RuntimeException e) {
            return "?";
        }
    }
}
