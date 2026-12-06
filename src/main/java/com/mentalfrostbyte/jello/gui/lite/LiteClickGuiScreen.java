package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.ClickGuiInteractions;
import com.mentalfrostbyte.jello.gui.SettingEditor;
import com.mentalfrostbyte.jello.gui.SigmaClickGui;
import com.mentalfrostbyte.jello.gui.TextEntryScreen;
import com.mentalfrostbyte.jello.gui.click.ClickGuiHandler;
import com.mentalfrostbyte.jello.gui.modern.ModernBlurredBackdrop;
import com.mentalfrostbyte.jello.module.BindMode;
import com.mentalfrostbyte.jello.module.Keybind;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.ModuleManager;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import com.mentalfrostbyte.jello.setting.ColorSetting;
import com.mentalfrostbyte.jello.setting.EnumSetting;
import com.mentalfrostbyte.jello.setting.KeySetting;
import com.mentalfrostbyte.jello.setting.NumberSetting;
import com.mentalfrostbyte.jello.setting.Setting;
import com.mentalfrostbyte.jello.setting.TextSetting;
import com.mentalfrostbyte.jello.util.game.render.GuiVisuals;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * SigmaModern Lite's ClickGUI: one frosted white sheet, laid out like the iOS Settings app.
 *
 * <ul>
 *   <li>A large title names the category, with a search field beside it; typing anywhere starts a search.</li>
 *   <li>The category's modules are an inset grouped list: name, a line of description, the key chip when bound, a
 *       green switch and a chevron for modules with settings. Left-click switches, right-click (or the chevron)
 *       opens the module, middle-click binds it.</li>
 *   <li>A module's page is pushed in from the right, with a back button: its switch, key and bind mode, then its
 *       settings as rows - switches, sliders, segmented controls, pop-up menus, colour wells and fields.</li>
 *   <li>The categories sit in a floating glass tab bar along the bottom; a white lens slides to the chosen one.</li>
 * </ul>
 *
 * <p>It owns no module state: it reads the {@link ModuleManager} and the modules' settings every frame, and the only
 * transient state it keeps - key capture, text editing, slider dragging - lives in the shared
 * {@link ClickGuiInteractions}.</p>
 */
public final class LiteClickGuiScreen extends Screen implements SigmaClickGui, ModernBlurredBackdrop, TextEntryScreen {
    private static final int PAD = 16;
    private static final int RADIUS = 18;
    private static final int TAB_H = 30;
    private static final int TAB_W = 28;
    private static final int MODULE_H = 30;
    private static final int SETTING_H = 30;
    private static final int SLIDER_H = 40;
    private static final int GROUP_GAP = 12;
    private static final int HEADER_ROW_H = 18;
    private static final float CLOSE_SECONDS = 0.16F;
    private static final float PAGE_SECONDS = 0.32F;

    private enum Kind { HEADER, MODULE, SETTING, ENABLED, KEYBIND, BIND_MODE, NOTE }

    private record Row(Kind kind, int x, int y, int w, int h, @Nullable Module module, @Nullable Setting<?> setting,
                       @Nullable ModuleCategory category, String text, boolean last) {
        boolean contains(double mx, double my) {
            return Lite.inside(mx, my, this.x, this.y, this.w, this.h);
        }
    }

    private record Group(int x, int y, int w, int h) {}

    private record Page(List<Row> rows, List<Group> groups, int height) {}

    /** An open pop-up: the choices of an enum, or colour swatches, anchored under the control that opened it. */
    private record Popover(Setting<?> setting, int x, int y, int w, int h, long start) {}

    private record Rect(int x, int y, int w, int h) {
        boolean contains(double mx, double my) {
            return Lite.inside(mx, my, this.x, this.y, this.w, this.h);
        }
    }

    private final ModuleManager modules;
    private final ClickGuiInteractions interactions = new ClickGuiInteractions();
    private final Map<Object, Float> anim = new HashMap<>();
    private final Lite.Spring lensX = new Lite.Spring(340F, 30F);
    private final Lite.Spring lensW = new Lite.Spring(340F, 30F);
    private final Lite.Spring searchW = new Lite.Spring(300F, 30F);

    private ModuleCategory category;
    private @Nullable Module detail;
    private String search = "";
    private boolean searchFocused;
    private float scroll;
    private float scrollTarget;
    private int pageHeight;
    private long pageStart = System.nanoTime();
    private int pageDirection;
    private final long openStart = System.nanoTime();
    private long closeStart;
    private long lastFrame;
    private float dt;
    private @Nullable Popover popover;
    private @Nullable ModuleCategory hoveredTab;
    private float tabLabel;
    private long caretStart = System.nanoTime();

    public LiteClickGuiScreen(ModuleManager modules) {
        super(Component.literal("Sigma Lite"));
        this.modules = modules;
        List<ModuleCategory> tabs = tabs();
        this.category = tabs.isEmpty() ? ModuleCategory.COMBAT : tabs.get(0);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean isTypingText() {
        return this.searchFocused || this.interactions.isEnteringInput();
    }

    // --- model --------------------------------------------------------------------------------------------

    private List<ModuleCategory> tabs() {
        List<ModuleCategory> out = new ArrayList<>();
        for (ModuleCategory candidate : ModuleCategory.values()) {
            if (!modulesOf(candidate).isEmpty()) out.add(candidate);
        }
        return out;
    }

    private List<Module> modulesOf(ModuleCategory category) {
        List<Module> out = new ArrayList<>();
        for (Module module : this.modules.byCategory(category)) {
            if (LiteModules.shows(module)) out.add(module);
        }
        out.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.getName(), b.getName()));
        return out;
    }

    private boolean searching() {
        return this.detail == null && !this.search.isBlank();
    }

    private Map<ModuleCategory, List<Module>> searchResults() {
        String query = this.search.strip().toLowerCase(Locale.ROOT);
        Map<ModuleCategory, List<Module>> out = new EnumMap<>(ModuleCategory.class);
        for (ModuleCategory candidate : ModuleCategory.values()) {
            for (Module module : modulesOf(candidate)) {
                if (module.getName().toLowerCase(Locale.ROOT).contains(query)
                    || label(module.getName()).toLowerCase(Locale.ROOT).contains(query)
                    || label(module.getDescription()).toLowerCase(Locale.ROOT).contains(query)) {
                    out.computeIfAbsent(candidate, ignored -> new ArrayList<>()).add(module);
                }
            }
        }
        return out;
    }

    private static List<Setting<?>> visibleSettings(Module module) {
        List<Setting<?>> out = new ArrayList<>();
        for (Setting<?> setting : module.settings()) {
            if (setting.isVisible()) out.add(setting);
        }
        return out;
    }

    private static String label(String source) {
        return Client.getInstance().getTranslations().text(source);
    }

    private static String categoryName(ModuleCategory category) {
        return Client.getInstance().getTranslations().get("category." + category.name().toLowerCase(Locale.ROOT));
    }

    // --- geometry -----------------------------------------------------------------------------------------

    private int winW() {
        return Math.min(this.width - 8, Math.max(340, Math.min(580, this.width - 48)));
    }

    private int winH() {
        return Math.min(this.height - 8, Math.max(230, Math.min(400, this.height - 40)));
    }

    private int winX() {
        return (this.width - winW()) / 2;
    }

    private int winY() {
        return (this.height - winH()) / 2;
    }

    private List<String> detailLines() {
        if (this.detail == null) return List.of();
        return LiteText.wrap(LiteText.Face.LIGHT, label(this.detail.getDescription()), 7.5F, winW() - PAD * 2, 2);
    }

    private int headerH() {
        if (this.detail == null) return 56;
        return 50 + detailLines().size() * 10 + 8;
    }

    private int contentTop() {
        return winY() + headerH();
    }

    private int contentBottom() {
        return winY() + winH() - 2;
    }

    private Rect searchRect() {
        int w = Math.round(this.searchW.value() == 0F ? searchTargetW() : this.searchW.value());
        return new Rect(winX() + winW() - PAD - w, winY() + 17, w, 19);
    }

    private int searchTargetW() {
        return this.searchFocused || !this.search.isEmpty() ? Math.min(170, winW() / 2 - 20) : 104;
    }

    private Rect backRect() {
        String text = this.detail == null ? "" : categoryName(this.detail.getCategory());
        int w = Math.round(LiteText.width(LiteText.Face.TEXT, text, 8F)) + 18;
        return new Rect(winX() + PAD - 4, winY() + 11, w, 16);
    }

    /** The tabs' rectangles in the bar, the chosen one wide enough for its name. */
    private List<Rect> tabRects(List<ModuleCategory> tabs) {
        List<Rect> out = new ArrayList<>();
        int selected = this.searching() ? -1 : tabs.indexOf(this.category);
        int labelW = selected < 0 ? 0 : Math.round(LiteText.width(LiteText.Face.TEXT, categoryName(this.category), 7.5F)) + 8;
        int total = tabs.size() * TAB_W + labelW + 8;
        int x = (this.width - total) / 2 + 4;
        int y = winY() + winH() - 10 - TAB_H;
        for (int i = 0; i < tabs.size(); i++) {
            int w = TAB_W + (i == selected ? labelW : 0);
            out.add(new Rect(x, y + 3, w, TAB_H - 6));
            x += w;
        }
        return out;
    }

    private Rect tabBar(List<Rect> rects) {
        if (rects.isEmpty()) return new Rect(this.width / 2, winY() + winH() - 10 - TAB_H, 0, TAB_H);
        Rect first = rects.get(0), last = rects.get(rects.size() - 1);
        return new Rect(first.x - 4, first.y - 3, last.x + last.w - first.x + 8, TAB_H);
    }

    // --- layout -------------------------------------------------------------------------------------------

    private Page page() {
        List<Row> rows = new ArrayList<>();
        List<Group> groups = new ArrayList<>();
        int x = winX() + PAD, w = winW() - PAD * 2;
        int top = contentTop() + 2;
        int y = top - Math.round(this.scroll);

        if (this.detail != null) {
            Module m = this.detail;
            int start = y;
            rows.add(new Row(Kind.ENABLED, x, y, w, SETTING_H, m, null, null, "", false));
            y += SETTING_H;
            rows.add(new Row(Kind.KEYBIND, x, y, w, SETTING_H, m, null, null, "", false));
            y += SETTING_H;
            rows.add(new Row(Kind.BIND_MODE, x, y, w, SETTING_H, m, null, null, "", true));
            y += SETTING_H;
            groups.add(new Group(x, start, w, y - start));
            List<Setting<?>> settings = visibleSettings(m);
            y += GROUP_GAP;
            if (settings.isEmpty()) {
                rows.add(new Row(Kind.NOTE, x, y, w, 20, m, null, null, Lite.t("This module has no settings.", "这个模块没有设置。"), true));
                y += 20;
            } else {
                rows.add(new Row(Kind.HEADER, x, y, w, HEADER_ROW_H, m, null, null, Lite.t("SETTINGS", "设置"), false));
                y += HEADER_ROW_H;
                start = y;
                for (int i = 0; i < settings.size(); i++) {
                    Setting<?> setting = settings.get(i);
                    int h = setting instanceof NumberSetting ? SLIDER_H : SETTING_H;
                    rows.add(new Row(Kind.SETTING, x, y, w, h, m, setting, null, "", i == settings.size() - 1));
                    y += h;
                }
                groups.add(new Group(x, start, w, y - start));
            }
        } else if (searching()) {
            Map<ModuleCategory, List<Module>> results = searchResults();
            if (results.isEmpty()) {
                rows.add(new Row(Kind.NOTE, x, y + 20, w, 20, null, null, null,
                    Lite.t("No modules match \"", "没有匹配“") + this.search.strip() + Lite.t("\".", "”的模块。"), true));
                y += 40;
            }
            boolean first = true;
            for (Map.Entry<ModuleCategory, List<Module>> entry : results.entrySet()) {
                if (!first) y += GROUP_GAP - 4;
                first = false;
                rows.add(new Row(Kind.HEADER, x, y, w, HEADER_ROW_H, null, null, entry.getKey(),
                    categoryName(entry.getKey()).toUpperCase(Locale.ROOT), false));
                y += HEADER_ROW_H;
                int start = y;
                List<Module> list = entry.getValue();
                for (int i = 0; i < list.size(); i++) {
                    rows.add(new Row(Kind.MODULE, x, y, w, MODULE_H, list.get(i), null, entry.getKey(), "", i == list.size() - 1));
                    y += MODULE_H;
                }
                groups.add(new Group(x, start, w, y - start));
            }
        } else {
            List<Module> list = modulesOf(this.category);
            int start = y;
            for (int i = 0; i < list.size(); i++) {
                rows.add(new Row(Kind.MODULE, x, y, w, MODULE_H, list.get(i), null, null, "", i == list.size() - 1));
                y += MODULE_H;
            }
            if (!list.isEmpty()) groups.add(new Group(x, start, w, y - start));
        }
        // Room to scroll the last row clear of the floating tab bar.
        int height = y + Math.round(this.scroll) - top + TAB_H + 22;
        return new Page(rows, groups, height);
    }

    private int maxScroll(Page page) {
        return Math.max(0, page.height - (contentBottom() - contentTop()));
    }

    // --- frame --------------------------------------------------------------------------------------------

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float tick) {
        if (this.minecraft.level == null) {
            LiteWallpaper.render(g, this.width, this.height, 0F, 0F, 1F);
            // blurBeforeThisStratum() only blurs earlier strata: the wallpaper ends its own.
            g.nextStratum();
        }
        GuiVisuals.blurBackground(g);
        this.minecraft.gui.hud.extractDeferredSubtitles();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float tick) {
        long now = System.nanoTime();
        this.dt = this.lastFrame == 0L ? 0F : Math.min(0.05F, (now - this.lastFrame) / 1_000_000_000F);
        this.lastFrame = now;

        float open = Lite.springOut(Lite.since(this.openStart), 0.18F);
        float fadeIn = Lite.easeOut(Lite.since(this.openStart) / 0.22F);
        float close = this.closeStart == 0L ? 0F : Lite.easeOut(Lite.since(this.closeStart) / CLOSE_SECONDS);
        float alpha = fadeIn * (1F - close);

        g.fill(0, 0, this.width, this.height, Lite.withAlpha(0xF4F5F9, 0.28F * alpha));

        Page page = page();
        this.scrollTarget = Math.clamp(this.scrollTarget, 0F, maxScroll(page));
        this.scroll = Lite.approach(this.scroll, this.scrollTarget, this.dt, 20F);
        this.searchW.update(searchTargetW(), this.dt);

        int mx = this.closeStart != 0L ? -10000 : mouseX, my = this.closeStart != 0L ? -10000 : mouseY;
        boolean overPopover = this.popover != null && popoverContains(mx, my);
        int rowMx = overPopover ? -10000 : mx, rowMy = overPopover ? -10000 : my;

        float scale = (0.94F + 0.06F * open) * (1F - 0.04F * close);
        float cx = winX() + winW() / 2F, cy = winY() + winH() / 2F;
        g.pose().pushMatrix();
        try (var fade = Lite.fade(alpha)) {
            g.pose().translate(cx, cy + (1F - open) * 10F);
            g.pose().scale(scale, scale);
            g.pose().translate(-cx, -cy);

            LiteGlass.sheet(g, winX(), winY(), winW(), winH(), RADIUS);
            drawHeader(g, page, rowMx, rowMy);
            drawContent(g, page, rowMx, rowMy);
            drawTabBar(g, rowMx, rowMy);
            drawPopover(g, mx, my);
        } finally {
            g.pose().popMatrix();
        }
    }

    // --- header -------------------------------------------------------------------------------------------

    private void drawHeader(GuiGraphicsExtractor g, Page page, int mx, int my) {
        float t = pageProgress();
        int x = winX() + PAD;
        try (var fade = Lite.fade(t)) {
            g.pose().pushMatrix();
            try {
                g.pose().translate(this.pageDirection * (1F - t) * 24F, 0F);
                if (this.detail != null) {
                    Rect back = backRect();
                    boolean hover = back.contains(mx, my);
                    int color = hover ? Lite.mix(Lite.BLUE, 0xFF000000, 0.25F) : Lite.BLUE;
                    LiteIcons.draw(g, LiteIcons.Icon.CHEVRON_LEFT, back.x, back.y + 2, 12F, color);
                    LiteText.middle(g, LiteText.Face.TEXT, categoryName(this.detail.getCategory()), back.x + 13, back.y + back.h / 2F, 8F, color);
                    String name = label(this.detail.getName());
                    LiteText.draw(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, name, 15F, winW() - PAD * 2), x, winY() + 33, 15F, Lite.INK);
                    List<String> lines = detailLines();
                    for (int i = 0; i < lines.size(); i++) {
                        LiteText.middle(g, LiteText.Face.LIGHT, lines.get(i), x, winY() + 57 + i * 10, 7.5F, Lite.INK_2);
                    }
                } else {
                    String title = searching() ? Lite.t("Search", "搜索") : categoryName(this.category);
                    int room = searchRect().x - x - 10;
                    LiteText.draw(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, title, 18F, room), x, winY() + 18, 18F, Lite.INK);
                    LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, subtitle(page), 7.5F, room), x, winY() + 42, 7.5F, Lite.INK_2);
                }
            } finally {
                g.pose().popMatrix();
            }
        }
        if (this.detail == null) drawSearch(g, mx, my);
    }

    private String subtitle(Page page) {
        if (searching()) {
            int count = 0;
            for (Row row : page.rows) if (row.kind == Kind.MODULE) count++;
            return count == 1 ? Lite.t("1 result", "1 个结果") : count + Lite.t(" results", " 个结果");
        }
        List<Module> list = modulesOf(this.category);
        int on = 0;
        for (Module module : list) if (module.isEnabled()) on++;
        return Lite.chinese() ? list.size() + " 个模块 · " + on + " 个已开启" : on + " of " + list.size() + " on";
    }

    private void drawSearch(GuiGraphicsExtractor g, int mx, int my) {
        Rect r = searchRect();
        boolean hover = r.contains(mx, my);
        LiteShapes.fill(g, r.x, r.y, r.w, r.h, r.h, this.searchFocused ? 0x1F767680 : hover ? 0x1A767680 : 0x14767680);
        if (this.searchFocused) LiteShapes.ring(g, r.x - 1, r.y - 1, r.w + 2, r.h + 2, r.h + 2, 3, Lite.withAlpha(Lite.BLUE, 0.55F));
        LiteIcons.draw(g, LiteIcons.Icon.SEARCH, r.x + 6, r.y + 4.5F, 10F, Lite.INK_3);
        float textX = r.x + 19;
        float room = r.w - 19 - (this.search.isEmpty() ? 6 : 18);
        g.enableScissor(r.x, r.y, r.x + r.w, r.y + r.h);
        try {
            if (this.search.isEmpty()) {
                LiteText.middle(g, LiteText.Face.TEXT, Lite.t("Search", "搜索"), textX, r.y + r.h / 2F, 7.5F, Lite.INK_3);
            } else {
                String shown = this.search;
                while (shown.length() > 1 && LiteText.width(LiteText.Face.TEXT, shown, 7.5F) > room) shown = shown.substring(1);
                LiteText.middle(g, LiteText.Face.TEXT, shown, textX, r.y + r.h / 2F, 7.5F, Lite.INK);
                textX += LiteText.width(LiteText.Face.TEXT, shown, 7.5F);
            }
            if (this.searchFocused && caretVisible()) {
                LiteShapes.fill(g, Math.round(textX + 0.5F), r.y + 4, 1, r.h - 8, 0, Lite.BLUE);
            }
        } finally {
            g.disableScissor();
        }
        if (!this.search.isEmpty()) {
            LiteIcons.draw(g, LiteIcons.Icon.XMARK_CIRCLE, r.x + r.w - 15, r.y + 4.5F, 10F, Lite.INK_3);
        }
    }

    private boolean caretVisible() {
        return (Lite.since(this.caretStart) % 1.0F) < 0.55F;
    }

    // --- content ------------------------------------------------------------------------------------------

    private float pageProgress() {
        return Lite.easeOut(Lite.since(this.pageStart) / PAGE_SECONDS);
    }

    private void changePage(int direction) {
        this.pageStart = System.nanoTime();
        this.pageDirection = direction;
        this.scroll = 0F;
        this.scrollTarget = 0F;
        this.popover = null;
    }

    private void drawContent(GuiGraphicsExtractor g, Page page, int mx, int my) {
        int top = contentTop(), bottom = contentBottom();
        boolean inside = my >= top && my < bottom;
        float t = pageProgress();
        g.enableScissor(winX() + 1, top, winX() + winW() - 1, bottom);
        try (var fade = Lite.fade(t)) {
            g.pose().pushMatrix();
            try {
                g.pose().translate(this.pageDirection * (1F - t) * 32F, this.pageDirection == 0 ? (1F - t) * 6F : 0F);
                for (Group group : page.groups) {
                    if (group.y + group.h < top || group.y > bottom) continue;
                    LiteGlass.group(g, group.x, group.y, group.w, group.h, 12F);
                }
                for (Row row : page.rows) {
                    if (row.y + row.h < top - 4 || row.y > bottom + 4) continue;
                    boolean hover = inside && row.contains(mx, my);
                    switch (row.kind) {
                        case HEADER -> drawGroupHeader(g, row);
                        case NOTE -> LiteText.middleCentered(g, LiteText.Face.LIGHT, row.text, row.x + row.w / 2F, row.y + row.h / 2F, 7.5F, Lite.INK_3);
                        case MODULE -> drawModuleRow(g, row, hover, mx, my);
                        case ENABLED -> drawEnabledRow(g, row, hover);
                        case KEYBIND -> drawKeybindRow(g, row, hover);
                        case BIND_MODE -> drawBindModeRow(g, row, mx, my);
                        case SETTING -> drawSettingRow(g, row, hover, mx, my);
                    }
                    if (!row.last && (row.kind == Kind.MODULE || row.kind == Kind.SETTING || row.kind == Kind.ENABLED
                        || row.kind == Kind.KEYBIND)) {
                        int inset = row.kind == Kind.MODULE && this.searching() ? 36 : 12;
                        hairline(g, row.x + inset, row.x + row.w, row.y + row.h, Lite.SEPARATOR);
                    }
                }
            } finally {
                g.pose().popMatrix();
            }
        } finally {
            g.disableScissor();
        }
        // Scroll edges: rows dissolve into the sheet under the header and behind the floating tab bar, as iOS does.
        g.fillGradient(winX() + 1, top, winX() + winW() - 1, top + 8, Lite.a(0xB3F7F7F9), Lite.a(0x00F7F7F9));
        LiteShapes.gradient(g, winX(), winY() + winH() - 44, winW(), 44, RADIUS, 0x00F4F5F8, 0xE6F4F5F8);
        drawScrollIndicator(g, page);
    }

    private void drawScrollIndicator(GuiGraphicsExtractor g, Page page) {
        int max = maxScroll(page);
        if (max <= 0) return;
        float visible = Lite.clamp01((Lite.since(this.lastScroll) < 0.9F ? 1F : 1F - (Lite.since(this.lastScroll) - 0.9F) / 0.3F));
        if (visible <= 0F) return;
        int top = contentTop() + 4, height = contentBottom() - TAB_H - 16 - top;
        int view = contentBottom() - contentTop();
        int thumb = Math.max(18, Math.round(height * view / (float) page.height));
        int y = top + Math.round((height - thumb) * (this.scroll / max));
        try (var fade = Lite.fade(visible)) {
            LiteShapes.fill(g, winX() + winW() - 6, y, 3, thumb, 2F, 0x59000000);
        }
    }

    private long lastScroll;

    private static void hairline(GuiGraphicsExtractor g, int x0, int x1, float y, int color) {
        float scale = Math.max(1, net.minecraft.client.Minecraft.getInstance().getWindow().getGuiScale());
        g.pose().pushMatrix();
        try {
            g.pose().translate(0F, y - 1F / scale);
            g.pose().scale(1F, 1F / scale);
            g.fill(x0, 0, x1, 1, Lite.a(color));
        } finally {
            g.pose().popMatrix();
        }
    }

    private void drawGroupHeader(GuiGraphicsExtractor g, Row row) {
        float cy = row.y + row.h / 2F + 2F;
        float x = row.x + 12;
        if (row.category != null) {
            LiteShapes.circle(g, Math.round(x), Math.round(cy - 2.5F), 5, Lite.categoryColor(row.category));
            x += 9;
        }
        LiteText.middle(g, LiteText.Face.TEXT, row.text, x, cy, 6.5F, Lite.INK_2);
    }

    private float animate(Object key, float target, float speed) {
        float value = this.anim.getOrDefault(key, target);
        value = Lite.approach(value, target, this.dt, speed);
        if (Math.abs(value - target) < 0.002F) value = target;
        this.anim.put(key, value);
        return value;
    }

    /** {@link #animate(Object, float, float)} for a second animated value of the same object, told apart by {@code tag}. */
    private float animate(String tag, Object key, float target, float speed) {
        return animate(List.of(tag, key), target, speed);
    }

    private void hoverBand(GuiGraphicsExtractor g, Row row, float amount) {
        if (amount <= 0.01F) return;
        LiteShapes.fill(g, row.x + 3, row.y + 2, row.w - 6, row.h - 4, 8F, Lite.withAlpha(0x000000, 0.035F * amount));
    }

    /** Where a module row's switch sits. */
    private Rect switchRect(Row row, boolean chevron) {
        int right = row.x + row.w - (chevron ? 22 : 12);
        return new Rect(right - LiteControls.SWITCH_W, Math.round(row.y + (row.h - LiteControls.SWITCH_H) / 2F),
            LiteControls.SWITCH_W, LiteControls.SWITCH_H);
    }

    private Rect chevronRect(Row row) {
        return new Rect(row.x + row.w - 20, row.y, 20, row.h);
    }

    private void drawModuleRow(GuiGraphicsExtractor g, Row row, boolean hover, int mx, int my) {
        Module m = Objects.requireNonNull(row.module);
        hoverBand(g, row, animate("hover", m, hover ? 1F : 0F, 14F));
        boolean chevron = !visibleSettings(m).isEmpty();
        float cy = row.y + row.h / 2F;
        int textX = row.x + 12;
        if (row.category != null) {
            int tile = 18;
            categoryTile(g, row.category, row.x + 10, Math.round(cy - tile / 2F), tile);
            textX = row.x + 36;
        }
        Rect sw = switchRect(row, chevron);
        float on = animate(m, m.isEnabled() ? 1F : 0F, 16F);
        LiteControls.toggle(g, sw.x, sw.y, on, 0F);
        if (chevron) {
            Rect c = chevronRect(row);
            boolean overChevron = hover && c.contains(mx, my);
            LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_RIGHT, c.x + 9, cy, 9F, overChevron ? Lite.INK_2 : Lite.INK_4);
        }
        int right = sw.x - 8;
        boolean binding = this.interactions.isBinding(m);
        if (binding || m.getKeybind().isBound()) {
            String key = binding ? Lite.t("Press a key…", "按下按键…") : keyName(m.getKeybind());
            right -= LiteControls.keyChip(g, right, cy, key, binding) + 6;
        }
        int room = right - textX;
        LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, label(m.getName()), 8.5F, room), textX, row.y + 11F, 8.5F, Lite.INK);
        LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, label(m.getDescription()), 6.5F, room), textX, row.y + 20.5F,
            6.5F, Lite.INK_2);
    }

    private static void categoryTile(GuiGraphicsExtractor g, ModuleCategory category, int x, int y, int size) {
        int color = Lite.categoryColor(category);
        LiteShapes.gradient(g, x, y, size, size, size * 0.26F, Lite.mix(color, 0xFFFFFFFF, 0.16F), color);
        LiteIcons.centered(g, LiteIcons.of(category), x + size / 2F, y + size / 2F, size * 0.62F, 0xFFFFFFFF);
    }

    private static String keyName(Keybind keybind) {
        return keybind.isBound() ? keybind.key().getDisplayName().getString() : Lite.t("None", "无");
    }

    private void drawEnabledRow(GuiGraphicsExtractor g, Row row, boolean hover) {
        Module m = Objects.requireNonNull(row.module);
        hoverBand(g, row, animate("hover-enabled", m, hover ? 1F : 0F, 14F));
        float cy = row.y + row.h / 2F;
        LiteText.middle(g, LiteText.Face.TEXT, Lite.t("Enabled", "启用"), row.x + 12, cy, 8.5F, Lite.INK);
        Rect sw = switchRect(row, false);
        LiteControls.toggle(g, sw.x, sw.y, animate(m, m.isEnabled() ? 1F : 0F, 16F), 0F);
    }

    private void drawKeybindRow(GuiGraphicsExtractor g, Row row, boolean hover) {
        Module m = Objects.requireNonNull(row.module);
        hoverBand(g, row, animate("hover-key", m, hover ? 1F : 0F, 14F));
        LiteText.middle(g, LiteText.Face.TEXT, Lite.t("Keybind", "快捷键"), row.x + 12, row.y + 11F, 8.5F, Lite.INK);
        LiteText.middle(g, LiteText.Face.LIGHT, Lite.t("Click to bind · right-click to clear", "点击绑定 · 右键清除"), row.x + 12,
            row.y + 20.5F, 6.5F, Lite.INK_2);
        boolean binding = this.interactions.isBinding(m);
        String key = binding ? Lite.t("Press a key…", "按下按键…") : keyName(m.getKeybind());
        LiteControls.keyChip(g, row.x + row.w - 12, row.y + row.h / 2F, key, binding);
    }

    private Rect segmentedRect(Row row, int width) {
        return new Rect(row.x + row.w - 12 - width, Math.round(row.y + (row.h - 17) / 2F), width, 17);
    }

    private void drawBindModeRow(GuiGraphicsExtractor g, Row row, int mx, int my) {
        Module m = Objects.requireNonNull(row.module);
        LiteText.middle(g, LiteText.Face.TEXT, Lite.t("Bind Mode", "按键模式"), row.x + 12, row.y + row.h / 2F, 8.5F, Lite.INK);
        List<String> labels = List.of(Lite.t("Toggle", "切换"), Lite.t("Hold", "按住"));
        Rect r = segmentedRect(row, 110);
        float position = animate("bind-mode", m, m.getKeybind().mode().ordinal(), 18F);
        int hovered = r.contains(mx, my) ? Math.min(labels.size() - 1, (int) ((mx - r.x) / (r.w / (float) labels.size()))) : -1;
        LiteControls.segmented(g, r.x, r.y, r.w, r.h, labels, position, hovered);
    }

    // --- settings -----------------------------------------------------------------------------------------

    /** How wide a segmented control for {@code choice} would need to be, or -1 when it should be a pop-up instead. */
    private int segmentedWidth(EnumSetting<?> choice, Row row) {
        List<? extends Enum<?>> options = choice.getOptions();
        if (options.size() > 4) return -1;
        float widest = 0F;
        for (Enum<?> option : options) widest = Math.max(widest, LiteText.width(LiteText.Face.TEXT, EnumSetting.label(option), 7F));
        int width = Math.round((widest + 14F) * options.size()) + 4;
        return width <= row.w * 0.52F ? Math.max(width, 90) : -1;
    }

    /** The right-hand control area of a setting row, for hit testing. */
    private Rect controlRect(Row row) {
        Setting<?> s = Objects.requireNonNull(row.setting);
        int right = row.x + row.w - 12;
        float cy = row.y + row.h / 2F;
        if (s instanceof BooleanSetting) return switchRect(row, false);
        if (s instanceof NumberSetting) return new Rect(row.x + 12, row.y + 24, row.w - 24, 14);
        if (s instanceof EnumSetting<?> choice) {
            int seg = segmentedWidth(choice, row);
            if (seg > 0) return segmentedRect(row, seg);
            int w = Math.round(LiteText.width(LiteText.Face.TEXT, EnumSetting.label(choice.get()), 7.5F)) + 22;
            return new Rect(right - w, Math.round(cy - 9), w, 18);
        }
        if (s instanceof ColorSetting) return new Rect(right - 16, Math.round(cy - 8), 16, 16);
        if (s instanceof TextSetting) {
            int w = Math.round(Math.min(row.w * 0.45F, 150));
            return new Rect(right - w, Math.round(cy - 9), w, 18);
        }
        if (s instanceof KeySetting) return new Rect(right - 70, Math.round(cy - 8), 70, 16);
        return new Rect(right - 100, Math.round(cy - 9), 100, 18);
    }

    private Rect resetRect(Row row) {
        Setting<?> s = Objects.requireNonNull(row.setting);
        if (s instanceof NumberSetting) {
            String value = numberText((NumberSetting) s);
            int w = Math.round(LiteText.width(LiteText.Face.TEXT, value, 7.5F));
            return new Rect(row.x + row.w - 12 - w - 16, row.y + 4, 13, 13);
        }
        Rect control = controlRect(row);
        if (s instanceof ColorSetting color) {
            int hexW = Math.round(LiteText.width(LiteText.Face.TEXT, hex(color), 7F));
            return new Rect(control.x - hexW - 6 - 16, Math.round(row.y + row.h / 2F - 6.5F), 13, 13);
        }
        return new Rect(control.x - 17, Math.round(row.y + row.h / 2F - 6.5F), 13, 13);
    }

    private static boolean changed(Setting<?> setting) {
        return !Objects.equals(setting.get(), setting.getDefaultValue());
    }

    private void drawSettingRow(GuiGraphicsExtractor g, Row row, boolean hover, int mx, int my) {
        Setting<?> s = Objects.requireNonNull(row.setting);
        float hoverAmount = animate("hover-setting", s, hover ? 1F : 0F, 14F);
        if (!(s instanceof NumberSetting)) hoverBand(g, row, hoverAmount);
        Rect control = controlRect(row);
        boolean slider = s instanceof NumberSetting;
        int textRight = slider ? row.x + row.w - 70 : control.x - 22;
        float nameY = slider ? row.y + 10F : row.y + 11F;
        float descY = slider ? row.y + 19F : row.y + 20.5F;
        int room = textRight - (row.x + 12);
        LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, label(s.getName()), 8F, room), row.x + 12, nameY, 8F, Lite.INK);
        LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, label(s.getDescription()), 6.5F, room), row.x + 12, descY,
            6.5F, Lite.INK_2);

        float cy = row.y + row.h / 2F;
        boolean controlHover = control.contains(mx, my);
        SettingEditor editor = SettingEditor.forSetting(s);
        if (editor != null) {
            String summary = editor.summary(s);
            LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_RIGHT, row.x + row.w - 16, cy, 9F, Lite.INK_4);
            LiteText.middleRight(g, LiteText.Face.TEXT, summary, row.x + row.w - 24, cy, 7.5F, Lite.INK_2);
        } else switch (s) {
            case BooleanSetting flag -> LiteControls.toggle(g, control.x, control.y, animate(s, flag.get() ? 1F : 0F, 16F), 0F);
            case NumberSetting number -> drawNumber(g, row, number, hover);
            case EnumSetting<?> choice -> drawChoice(g, row, choice, control, controlHover, mx);
            case ColorSetting color -> {
                LiteControls.colorWell(g, control.x, control.y, control.w, color.get());
                boolean editing = this.interactions.isEditing(s);
                String hex = editing ? this.interactions.displayValue(s) + (caretVisible() ? "|" : " ") : hex(color);
                LiteText.middleRight(g, LiteText.Face.TEXT, hex, control.x - 6, cy, 7F, editing ? Lite.BLUE : Lite.INK_2);
            }
            case TextSetting text -> drawField(g, control, text, controlHover);
            case KeySetting key -> {
                boolean capturing = this.interactions.isBinding(key);
                LiteControls.keyChip(g, control.x + control.w, cy, capturing ? Lite.t("Press keys…", "按下按键…") : key.displayLabel(), capturing);
            }
            default -> LiteText.middleRight(g, LiteText.Face.TEXT, String.valueOf(s.get()), control.x + control.w, cy, 7.5F, Lite.INK_2);
        }

        if (changed(s) && (hover || hoverAmount > 0.05F)) {
            Rect reset = resetRect(row);
            boolean over = reset.contains(mx, my);
            try (var fade = Lite.fade(hoverAmount)) {
                LiteIcons.draw(g, LiteIcons.Icon.RESET, reset.x + 1.5F, reset.y + 1.5F, 10F, over ? Lite.BLUE : Lite.INK_3);
            }
        }
    }

    private String numberText(NumberSetting number) {
        if (this.interactions.isEditing(number)) return this.interactions.displayValue(number) + (caretVisible() ? "|" : " ");
        return String.format(Locale.ROOT, "%." + number.getDecimalPlaces() + "f", number.get());
    }

    private void drawNumber(GuiGraphicsExtractor g, Row row, NumberSetting number, boolean hover) {
        String value = numberText(number);
        boolean editing = this.interactions.isEditing(number);
        LiteText.middleRight(g, LiteText.Face.TEXT, value, row.x + row.w - 12, row.y + 10F, 7.5F, editing ? Lite.BLUE : Lite.INK_2);
        float range = number.getMax() - number.getMin();
        float fraction = range <= 0F ? 0F : (number.get() - number.getMin()) / range;
        fraction = animate(number, fraction, 22F);
        int ticks = number.getStep() > 0F ? Math.round(range / number.getStep()) : 0;
        LiteControls.slider(g, row.x + 18, row.y + 30, row.w - 36, fraction, ticks, hover);
    }

    private void drawChoice(GuiGraphicsExtractor g, Row row, EnumSetting<?> choice, Rect control, boolean hover, int mx) {
        if (segmentedWidth(choice, row) > 0) {
            List<String> labels = new ArrayList<>();
            for (Enum<?> option : choice.getOptions()) labels.add(EnumSetting.label(option));
            float position = animate(choice, choice.index(), 18F);
            int hovered = hover ? Math.min(labels.size() - 1, (int) ((mx - control.x) / (control.w / (float) labels.size()))) : -1;
            LiteControls.segmented(g, control.x, control.y, control.w, control.h, labels, position, hovered);
            return;
        }
        boolean open = this.popover != null && this.popover.setting == choice;
        if (hover || open) LiteShapes.fill(g, control.x, control.y, control.w, control.h, 6F, 0x0F007AFF);
        float cy = control.y + control.h / 2F;
        LiteText.middle(g, LiteText.Face.TEXT, EnumSetting.label(choice.get()), control.x + 6, cy, 7.5F, Lite.BLUE);
        LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_UP_DOWN, control.x + control.w - 8, cy, 9F, Lite.BLUE);
    }

    private void drawField(GuiGraphicsExtractor g, Rect r, TextSetting text, boolean hover) {
        boolean editing = this.interactions.isEditing(text);
        LiteShapes.fill(g, r.x, r.y, r.w, r.h, 6F, editing ? 0xFFFFFFFF : hover ? 0x1F767680 : 0x14767680);
        if (editing) LiteShapes.ring(g, r.x - 1, r.y - 1, r.w + 2, r.h + 2, 7F, 3, Lite.withAlpha(Lite.BLUE, 0.6F));
        String value = editing ? this.interactions.displayValue(text) : text.get();
        float room = r.w - 12;
        g.enableScissor(r.x + 2, r.y, r.x + r.w - 2, r.y + r.h);
        try {
            if (value.isEmpty() && !editing) {
                LiteText.middleRight(g, LiteText.Face.TEXT, Lite.t("Empty", "空"), r.x + r.w - 6, r.y + r.h / 2F, 7.5F, Lite.INK_3);
            } else if (editing) {
                String shown = value;
                while (shown.length() > 1 && LiteText.width(LiteText.Face.TEXT, shown, 7.5F) > room) shown = shown.substring(1);
                float w = LiteText.width(LiteText.Face.TEXT, shown, 7.5F);
                LiteText.middle(g, LiteText.Face.TEXT, shown, r.x + 6, r.y + r.h / 2F, 7.5F, Lite.INK);
                if (caretVisible()) LiteShapes.fill(g, Math.round(r.x + 6 + w + 0.5F), r.y + 4, 1, r.h - 8, 0, Lite.BLUE);
            } else {
                LiteText.middleRight(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, value, 7.5F, room), r.x + r.w - 6, r.y + r.h / 2F, 7.5F,
                    Lite.INK_2);
            }
        } finally {
            g.disableScissor();
        }
    }

    private static String hex(ColorSetting color) {
        int value = color.get();
        return color.isAlphaEnabled() ? String.format(Locale.ROOT, "#%08X", value) : String.format(Locale.ROOT, "#%06X", value & 0xFFFFFF);
    }

    // --- tab bar ------------------------------------------------------------------------------------------

    private void drawTabBar(GuiGraphicsExtractor g, int mx, int my) {
        List<ModuleCategory> tabs = tabs();
        if (tabs.isEmpty()) return;
        List<Rect> rects = tabRects(tabs);
        Rect bar = tabBar(rects);
        LiteGlass.bar(g, bar.x, bar.y, bar.w, bar.h, bar.h);
        int selected = this.searching() ? -1 : tabs.indexOf(this.category);
        if (selected >= 0) {
            Rect r = rects.get(selected);
            float lx = this.lensX.update(r.x, this.dt), lw = this.lensW.update(r.w, this.dt);
            int color = Lite.categoryColor(this.category);
            LiteGlass.lens(g, Math.round(lx), r.y, Math.round(lw), r.h, r.h, Lite.withAlpha(color, 0.1F));
        }
        this.hoveredTab = null;
        for (int i = 0; i < tabs.size(); i++) {
            ModuleCategory tab = tabs.get(i);
            Rect r = rects.get(i);
            boolean hover = r.contains(mx, my);
            if (hover) this.hoveredTab = tab;
            boolean chosen = i == selected;
            int color = chosen ? Lite.categoryColor(tab) : hover ? Lite.INK : Lite.INK_2;
            float cy = r.y + r.h / 2F;
            LiteIcons.centered(g, LiteIcons.of(tab), r.x + TAB_W / 2F, cy, 12F, color);
            if (chosen) {
                float labelAlpha = Lite.clamp01((this.lensW.value() - TAB_W) / Math.max(1F, r.w - TAB_W));
                try (var fade = Lite.fade(labelAlpha)) {
                    LiteText.middle(g, LiteText.Face.TEXT, categoryName(tab), r.x + TAB_W - 3, cy, 7.5F, color);
                }
            }
        }
        // The name of the tab under the pointer, in a bubble above the bar.
        this.tabLabel = Lite.approach(this.tabLabel, this.hoveredTab != null && this.hoveredTab != this.category ? 1F : 0F, this.dt, 16F);
        if (this.hoveredTab != null && this.tabLabel > 0.02F) {
            Rect r = rects.get(tabs.indexOf(this.hoveredTab));
            String text = categoryName(this.hoveredTab);
            int w = Math.round(LiteText.width(LiteText.Face.TEXT, text, 7F)) + 12, h = 14;
            int x = Math.round(r.x + TAB_W / 2F - w / 2F), y = bar.y - h - 5;
            try (var fade = Lite.fade(this.tabLabel)) {
                LiteGlass.bar(g, x, y, w, h, h);
                LiteText.middleCentered(g, LiteText.Face.TEXT, text, x + w / 2F, y + h / 2F, 7F, Lite.INK);
            }
        }
    }

    // --- popover ------------------------------------------------------------------------------------------

    private static final int POP_ITEM_H = 17;
    private static final int[] SWATCHES = {
        0xFFFF3B30, 0xFFFF9500, 0xFFFFCC00, 0xFF34C759, 0xFF00C7BE, 0xFF32ADE6, 0xFF007AFF, 0xFF5856D6, 0xFFAF52DE, 0xFFFF2D55,
        0xFFFF8A80, 0xFFFFC37A, 0xFFFFE680, 0xFF8EE3A5, 0xFF7FE6E0, 0xFF8CD5F5, 0xFF80BCFF, 0xFFA9A7F0, 0xFFD9A3F0, 0xFFFF8FAA,
        0xFFB3261E, 0xFFB86B00, 0xFFB38F00, 0xFF1E8C3D, 0xFF008C86, 0xFF1F7AA6, 0xFF0055B3, 0xFF3B3A99, 0xFF7A3A9C, 0xFFB31E3D,
        0xFFFFFFFF, 0xFFE5E5EA, 0xFFC7C7CC, 0xFFAEAEB2, 0xFF8E8E93, 0xFF636366, 0xFF48484A, 0xFF3A3A3C, 0xFF1C1C1E, 0xFF000000,
    };
    private static final int SWATCH = 13;

    private void openPopover(Setting<?> setting, Rect anchor) {
        int w, h;
        if (setting instanceof EnumSetting<?> choice) {
            float widest = 0F;
            for (Enum<?> option : choice.getOptions()) widest = Math.max(widest, LiteText.width(LiteText.Face.TEXT, EnumSetting.label(option), 7.5F));
            int columns = choice.getOptions().size() > 12 ? 2 : 1;
            int rowsPerColumn = (choice.getOptions().size() + columns - 1) / columns;
            w = Math.max(110, Math.round(widest) + 34) * columns + 8;
            h = rowsPerColumn * POP_ITEM_H + 8;
        } else {
            w = 10 * SWATCH + 9 * 2 + 16;
            h = 4 * SWATCH + 3 * 2 + 16;
        }
        int x = Math.min(this.width - 6 - w, Math.max(6, anchor.x + anchor.w - w));
        int y = anchor.y + anchor.h + 4;
        if (y + h > this.height - 6) y = Math.max(6, anchor.y - h - 4);
        this.popover = new Popover(setting, x, y, w, h, System.nanoTime());
    }

    private boolean popoverContains(double mx, double my) {
        Popover p = this.popover;
        return p != null && Lite.inside(mx, my, p.x, p.y, p.w, p.h);
    }

    private void drawPopover(GuiGraphicsExtractor g, int mx, int my) {
        Popover p = this.popover;
        if (p == null) return;
        float t = Lite.springOut(Lite.since(p.start), 0.2F);
        float a = Lite.easeOut(Lite.since(p.start) / 0.14F);
        g.pose().pushMatrix();
        try (var fade = Lite.fade(a)) {
            float ox = p.x + p.w, oy = p.y;
            g.pose().translate(ox, oy);
            g.pose().scale(0.9F + 0.1F * t, 0.9F + 0.1F * t);
            g.pose().translate(-ox, -oy);
            LiteShapes.shadow(g, p.x, p.y, p.w, p.h, 12F, 14F, 8, 0x33000000);
            LiteShapes.fill(g, p.x, p.y, p.w, p.h, 12F, 0xF7FCFCFD);
            LiteGlass.edge(g, p.x, p.y, p.w, p.h, 12F);
            if (p.setting instanceof EnumSetting<?> choice) {
                List<? extends Enum<?>> options = choice.getOptions();
                for (int i = 0; i < options.size(); i++) {
                    Rect r = popItem(p, choice, i);
                    boolean chosen = choice.get() == options.get(i);
                    if (r.contains(mx, my)) LiteShapes.fill(g, r.x, r.y, r.w, r.h, 6F, 0x14000000);
                    float cy = r.y + r.h / 2F;
                    if (chosen) LiteIcons.centered(g, LiteIcons.Icon.CHECK, r.x + 9, cy, 9F, Lite.BLUE);
                    LiteText.middle(g, LiteText.Face.TEXT, EnumSetting.label(options.get(i)), r.x + 19, cy, 7.5F, chosen ? Lite.BLUE : Lite.INK);
                }
            } else if (p.setting instanceof ColorSetting color) {
                for (int i = 0; i < SWATCHES.length; i++) {
                    Rect r = swatch(p, i);
                    boolean chosen = (color.get() & 0xFFFFFF) == (SWATCHES[i] & 0xFFFFFF);
                    boolean hover = r.contains(mx, my);
                    int grow = hover ? 1 : 0;
                    LiteShapes.fill(g, r.x - grow, r.y - grow, r.w + grow * 2, r.h + grow * 2, 4F, SWATCHES[i]);
                    LiteShapes.ring(g, r.x - grow, r.y - grow, r.w + grow * 2, r.h + grow * 2, 4F, 1, 0x1F000000);
                    if (chosen) LiteShapes.ring(g, r.x - 2, r.y - 2, r.w + 4, r.h + 4, 5F, 4, Lite.BLUE);
                }
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    private Rect popItem(Popover p, EnumSetting<?> choice, int i) {
        int columns = choice.getOptions().size() > 12 ? 2 : 1;
        int rowsPerColumn = (choice.getOptions().size() + columns - 1) / columns;
        int colW = (p.w - 8) / columns;
        int col = i / rowsPerColumn, row = i % rowsPerColumn;
        return new Rect(p.x + 4 + col * colW, p.y + 4 + row * POP_ITEM_H, colW, POP_ITEM_H);
    }

    private Rect swatch(Popover p, int i) {
        int col = i % 10, row = i / 10;
        return new Rect(p.x + 8 + col * (SWATCH + 2), p.y + 8 + row * (SWATCH + 2), SWATCH, SWATCH);
    }

    private boolean clickPopover(double mx, double my) {
        Popover p = this.popover;
        if (p == null) return false;
        if (!popoverContains(mx, my)) {
            this.popover = null;
            return false;
        }
        if (p.setting instanceof EnumSetting<?> choice) {
            for (int i = 0; i < choice.getOptions().size(); i++) {
                if (popItem(p, choice, i).contains(mx, my)) {
                    choice.setIndex(i);
                    this.popover = null;
                    return true;
                }
            }
        } else if (p.setting instanceof ColorSetting color) {
            for (int i = 0; i < SWATCHES.length; i++) {
                if (swatch(p, i).contains(mx, my)) {
                    int alpha = color.isAlphaEnabled() ? color.get() & 0xFF000000 : 0xFF000000;
                    color.set(alpha | SWATCHES[i] & 0xFFFFFF);
                    this.popover = null;
                    return true;
                }
            }
        }
        return true;
    }

    // --- input --------------------------------------------------------------------------------------------

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        if (this.closeStart != 0L) return true;
        double mx = e.x(), my = e.y();
        int button = e.button();
        if (this.interactions.isEnteringInput() && !this.interactions.isCapturingKey() && button >= 2) {
            // A side or middle button can be a module's key.
            if (this.interactions.mouseClickedBinding(e)) return true;
        }
        // A click anywhere ends what was being typed and keeps it, as a tap outside a field does on iOS; a waiting
        // key capture is dropped rather than bound to the button.
        this.interactions.commitEditing();
        this.interactions.cancelModuleBind();
        this.interactions.cancelKeyCapture();
        if (this.popover != null) {
            boolean inside = popoverContains(mx, my);
            if (clickPopover(mx, my) || inside) return true;
        }

        if (this.detail == null && searchRect().contains(mx, my)) {
            Rect r = searchRect();
            if (!this.search.isEmpty() && mx >= r.x + r.w - 18) {
                this.search = "";
                changePage(0);
            }
            this.searchFocused = true;
            this.caretStart = System.nanoTime();
            return true;
        }
        this.searchFocused = false;

        if (this.detail != null && backRect().contains(mx, my)) {
            goBack();
            return true;
        }

        List<ModuleCategory> tabs = tabs();
        List<Rect> rects = tabRects(tabs);
        if (tabBar(rects).contains(mx, my)) {
            for (int i = 0; i < tabs.size(); i++) {
                if (rects.get(i).contains(mx, my)) {
                    selectCategory(tabs.get(i));
                    return true;
                }
            }
            return true;
        }

        if (my < contentTop() || my >= contentBottom()) return super.mouseClicked(e, doubleClick);
        for (Row row : page().rows) {
            if (!row.contains(mx, my)) continue;
            if (clickRow(row, mx, my, button)) return true;
        }
        return super.mouseClicked(e, doubleClick);
    }

    private boolean clickRow(Row row, double mx, double my, int button) {
        switch (row.kind) {
            case MODULE -> {
                Module m = Objects.requireNonNull(row.module);
                boolean chevron = !visibleSettings(m).isEmpty();
                if (button == 2) {
                    this.interactions.startBind(m);
                } else if (button == 1 || button == 0 && chevron && chevronRect(row).contains(mx, my)) {
                    if (chevron) openDetail(m);
                } else if (button == 0) {
                    m.toggle();
                }
                return true;
            }
            case ENABLED -> {
                if (button == 0) Objects.requireNonNull(row.module).toggle();
                return true;
            }
            case KEYBIND -> {
                Module m = Objects.requireNonNull(row.module);
                if (button == 0) this.interactions.startBind(m);
                else if (button == 1) m.setKeybind(new Keybind(Keybind.UNBOUND.key(), m.getKeybind().mode()));
                return true;
            }
            case BIND_MODE -> {
                Module m = Objects.requireNonNull(row.module);
                Rect r = segmentedRect(row, 110);
                if (button == 0 && r.contains(mx, my)) {
                    BindMode mode = mx < r.x + r.w / 2F ? BindMode.TOGGLE : BindMode.HOLD;
                    m.setKeybind(new Keybind(m.getKeybind().key(), mode));
                }
                return true;
            }
            case SETTING -> {
                return clickSetting(row, mx, my, button);
            }
            default -> {
                return false;
            }
        }
    }

    private boolean clickSetting(Row row, double mx, double my, int button) {
        Setting<?> s = Objects.requireNonNull(row.setting);
        if (button != 0) return true;
        if (changed(s) && resetRect(row).contains(mx, my)) {
            s.reset();
            return true;
        }
        Rect control = controlRect(row);
        if (SettingEditor.forSetting(s) != null) {
            this.interactions.handleSettingClick(s, (int) mx, 0, 0);
            return true;
        }
        switch (s) {
            case BooleanSetting flag -> flag.toggle();
            case NumberSetting number -> {
                int left = row.x + 18, right = row.x + row.w - 18;
                if (my >= row.y + 22) {
                    this.interactions.handleSettingClick(number, (int) mx, left, right);
                } else if (mx >= row.x + row.w - 70) {
                    this.interactions.startEditing(number, String.format(Locale.ROOT, "%." + number.getDecimalPlaces() + "f", number.get()));
                    this.caretStart = System.nanoTime();
                }
            }
            case EnumSetting<?> choice -> {
                if (segmentedWidth(choice, row) > 0) {
                    if (control.contains(mx, my)) {
                        int n = choice.getOptions().size();
                        choice.setIndex(Math.min(n - 1, (int) ((mx - control.x) / (control.w / (float) n))));
                    }
                } else if (this.popover != null && this.popover.setting == choice) {
                    this.popover = null;
                } else {
                    openPopover(choice, control);
                }
            }
            case ColorSetting color -> {
                if (control.contains(mx, my)) {
                    openPopover(color, control);
                } else if (mx >= control.x - 50) {
                    this.interactions.handleSettingClick(color, (int) mx, 0, 0);
                    this.caretStart = System.nanoTime();
                }
            }
            case TextSetting text -> {
                if (control.contains(mx, my)) {
                    this.interactions.handleSettingClick(text, (int) mx, 0, 0);
                    this.caretStart = System.nanoTime();
                }
            }
            case KeySetting key -> this.interactions.startBind(key);
            default -> {
            }
        }
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (this.interactions.mouseDragged(e)) return true;
        return super.mouseDragged(e, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        this.interactions.mouseReleased();
        return super.mouseReleased(e);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double sx, double sy) {
        if (this.popover != null) return true;
        if (y >= contentTop() && y < contentBottom()) {
            for (Row row : page().rows) {
                if (row.kind != Kind.SETTING || !row.contains(x, y)) continue;
                if (row.setting instanceof NumberSetting number && y >= row.y + 22) {
                    number.set(number.get() + Math.signum((float) sy) * number.getStep());
                    return true;
                }
                if (row.setting instanceof EnumSetting<?> choice && segmentedWidth(choice, row) > 0 && controlRect(row).contains(x, y)) {
                    choice.step(sy > 0 ? -1 : 1);
                    return true;
                }
            }
            this.scrollTarget -= (float) sy * 26F;
            this.lastScroll = System.nanoTime();
            return true;
        }
        return super.mouseScrolled(x, y, sx, sy);
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        if (this.interactions.charTyped(e)) return true;
        if (!e.isAllowedChatCharacter() || this.detail != null && !this.searchFocused) return super.charTyped(e);
        String typed = e.codepointAsString();
        if (!this.searchFocused) {
            if (typed.isBlank()) return super.charTyped(e);
            // Typing anywhere searches.
            this.searchFocused = true;
            this.popover = null;
        }
        if (this.search.length() < 40) {
            boolean was = searching();
            this.search += typed;
            this.caretStart = System.nanoTime();
            if (was != searching()) changePage(0);
            this.scrollTarget = 0F;
        }
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (this.interactions.keyPressed(e)) return true;
        if (this.popover != null && e.isEscape()) {
            this.popover = null;
            return true;
        }
        if (this.searchFocused) {
            switch (e.key()) {
                case GLFW.GLFW_KEY_BACKSPACE -> {
                    if (!this.search.isEmpty()) {
                        this.search = this.search.substring(0, this.search.length() - 1);
                        if (this.search.isBlank()) changePage(0);
                    }
                    this.caretStart = System.nanoTime();
                    return true;
                }
                case GLFW.GLFW_KEY_ESCAPE -> {
                    if (this.search.isEmpty()) this.searchFocused = false;
                    else {
                        this.search = "";
                        changePage(0);
                    }
                    return true;
                }
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                    this.searchFocused = false;
                    return true;
                }
                default -> {
                }
            }
        }
        if (e.isEscape()) {
            if (this.detail != null) {
                goBack();
            } else if (!this.search.isEmpty()) {
                this.search = "";
                changePage(0);
            } else if (!beginClose()) {
                ClickGuiHandler.close();
            }
            return true;
        }
        if (e.key() == GLFW.GLFW_KEY_F && e.hasControlDown() || e.key() == GLFW.GLFW_KEY_SLASH) {
            if (this.detail == null) {
                this.searchFocused = true;
                this.caretStart = System.nanoTime();
            }
            return true;
        }
        if (this.detail == null && !this.searchFocused && (e.key() == GLFW.GLFW_KEY_LEFT || e.key() == GLFW.GLFW_KEY_RIGHT)) {
            List<ModuleCategory> tabs = tabs();
            int index = tabs.indexOf(this.category);
            if (index >= 0 && !tabs.isEmpty()) {
                selectCategory(tabs.get(Math.floorMod(index + (e.key() == GLFW.GLFW_KEY_LEFT ? -1 : 1), tabs.size())));
            }
            return true;
        }
        return super.keyPressed(e);
    }

    private void selectCategory(ModuleCategory tab) {
        boolean changed = tab != this.category || this.detail != null || !this.search.isEmpty();
        this.category = tab;
        this.detail = null;
        this.search = "";
        this.searchFocused = false;
        if (changed) changePage(0);
    }

    private void openDetail(Module module) {
        this.detail = module;
        this.searchFocused = false;
        changePage(1);
    }

    private void goBack() {
        if (this.detail == null) return;
        this.category = this.search.isBlank() ? this.detail.getCategory() : this.category;
        this.detail = null;
        changePage(-1);
    }

    @Override
    public boolean beginClose() {
        if (this.closeStart == 0L) this.closeStart = System.nanoTime();
        return true;
    }

    @Override
    public void onClose() {
        if (!beginClose()) ClickGuiHandler.close();
    }

    @Override
    public void tick() {
        super.tick();
        if (this.closeStart != 0L && Lite.since(this.closeStart) >= CLOSE_SECONDS) {
            this.closeStart = 0L;
            ClickGuiHandler.close();
        }
    }

    @Override
    public void removed() {
        this.searchFocused = false;
        this.interactions.mouseReleased();
        Client.getInstance().saveConfig();
        super.removed();
    }

    /** {@code -Dsigma.debug.modernPreviewView}: {@code CATEGORY:RENDER}, {@code DETAIL:KillAura} or {@code SEARCH:text}. */
    public void debugPreview(String view) {
        String[] parts = view.split(":", 2);
        if (parts.length != 2) return;
        switch (parts[0].trim().toUpperCase(Locale.ROOT)) {
            case "CATEGORY" -> {
                for (ModuleCategory candidate : ModuleCategory.values()) {
                    if (candidate.name().equalsIgnoreCase(parts[1].trim())) selectCategory(candidate);
                }
            }
            case "DETAIL" -> this.modules.all().stream()
                .filter(m -> m.getName().equalsIgnoreCase(parts[1].trim()))
                .findFirst()
                .ifPresent(m -> {
                    this.category = m.getCategory();
                    openDetail(m);
                });
            case "SEARCH" -> {
                this.search = parts[1];
                changePage(0);
            }
            default -> {
            }
        }
    }
}
