package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.config.ProfileStore;
import com.mentalfrostbyte.jello.gui.ClickGuiInteractions;
import com.mentalfrostbyte.jello.gui.SettingEditor;
import com.mentalfrostbyte.jello.gui.SigmaClickGui;
import com.mentalfrostbyte.jello.gui.TextEntryScreen;
import com.mentalfrostbyte.jello.gui.click.ClickGuiHandler;
import com.mentalfrostbyte.jello.gui.legacy.LegacyKeys;
import com.mentalfrostbyte.jello.gui.lite.LiteUi.Rect;
import com.mentalfrostbyte.jello.gui.modern.ModernBlurredBackdrop;
import com.mentalfrostbyte.jello.lang.Translations;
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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.component.ResolvableProfile;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * SigmaModern Lite's ClickGUI: one glass window with a sidebar and a page beside it.
 *
 * <ul>
 *   <li>The sidebar has Home, the module categories (each with its icon and how many modules it holds), and the
 *       configuration pages - Profiles, Settings and the music player.</li>
 *   <li>A category is a three-pane view: the sidebar, the category's modules (searchable across every category and
 *       filterable by on/off), and the chosen module's page - its switch, key, bind mode and settings, with the
 *       changed ones marked and a reset for all of them.</li>
 *   <li>Home sums up the account, the server, play statistics, the most used modules and a performance monitor;
 *       Profiles manages saved module profiles with their version history; Settings holds the window's own
 *       appearance and behaviour; Music is the NetEase player.</li>
 * </ul>
 *
 * <p>It is drawn immediately: each frame lays everything out from the live model and records the clickable
 * rectangles as it draws them, and a click goes to the topmost rectangle of the last frame. It owns no module state;
 * key capture, text editing and slider dragging for module settings live in the shared {@link ClickGuiInteractions}.
 * The window's colours come from the theme in {@link LiteGuiSettings}, made current only while it draws.</p>
 */
public final class LiteClickGuiScreen extends Screen implements SigmaClickGui, ModernBlurredBackdrop, TextEntryScreen {
    private static final float CLOSE_SECONDS = 0.16F;
    private static final float PAGE_SECONDS = 0.3F;
    private static final int SETTING_H = 30;
    private static final int SLIDER_H = 40;

    enum View { HOME, MODULES, PROFILES, SETTINGS, MUSIC, ACCOUNTS }

    @FunctionalInterface
    interface Action {
        void click(int button, double mx, double my);
    }

    private record Hit(Rect r, Action a) {}

    private record Area(Rect r, String key) {}

    private record Wheel(Rect r, DoubleConsumer onScroll) {}

    private static final class Scroll {
        float value;
        float target;
        float max;
        float restore = -1F;
        long last;
    }

    /** An open pop-up: a list of choices, or colour swatches, anchored under the control that opened it. */
    private record Popover(int x, int y, int w, int h, long start, List<String> items, int selected, @Nullable IntConsumer pick,
                           @Nullable ColorSetting color, int columns) {
        boolean contains(double mx, double my) {
            return Lite.inside(mx, my, this.x, this.y, this.w, this.h);
        }
    }

    private final ModuleManager modules;
    private final LiteGuiSettings settings;
    private final ClickGuiInteractions interactions = new ClickGuiInteractions();
    private final Map<Object, Float> anim = new HashMap<>();
    private final Map<String, Scroll> scrolls = new HashMap<>();
    private final Map<Object, LiteField> fields = new HashMap<>();
    private final LiteHomePage home = new LiteHomePage(this);
    private final LiteProfilesPage profiles = new LiteProfilesPage(this);
    private final LiteSettingsPage settingsPage = new LiteSettingsPage(this);
    private final LiteMusicPage music = new LiteMusicPage(this);
    private final LiteAccountsPage accounts = new LiteAccountsPage(this);
    /** Set when the window is the main menu's account manager on its own: closing it goes back here. */
    private final @Nullable Screen parent;
    private final LiteField search = new LiteField(40);

    private List<Hit> hits = new ArrayList<>();
    private List<Hit> lastHits = new ArrayList<>();
    private List<Area> areas = new ArrayList<>();
    private List<Area> lastAreas = new ArrayList<>();
    private List<Wheel> wheels = new ArrayList<>();
    private List<Wheel> lastWheels = new ArrayList<>();
    private final Deque<Rect> clips = new ArrayDeque<>();
    private @Nullable GuiGraphicsExtractor frame;

    private View view;
    /** Where the "—" button of a whole-window page (music, accounts) goes back to. */
    private View beforeWhole = View.HOME;
    private ModuleCategory category;
    private @Nullable Module selected;
    private boolean narrowDetail;
    private int filter;
    private @Nullable LiteField focused;
    private @Nullable DoubleConsumer drag;
    private @Nullable Popover popover;
    private @Nullable String toast;
    private long toastAt;
    private @Nullable Object confirmKey;
    private long confirmAt;
    private int mx;
    private int my;
    private float dt;
    private long lastFrame;
    private long pageStart = System.nanoTime();
    private final long openStart = System.nanoTime();
    private long closeStart;
    private float frameClose;
    private float frameAlpha;
    private @Nullable ResolvableProfile face;

    public LiteClickGuiScreen(ModuleManager modules) {
        this(modules, null);
    }

    /** The account manager on its own, in the ClickGUI's window and theme, opened from the main menu. */
    static LiteClickGuiScreen accounts(Screen parent) {
        return new LiteClickGuiScreen(Client.getInstance().getModuleManager(), parent);
    }

    private LiteClickGuiScreen(ModuleManager modules, @Nullable Screen parent) {
        super(Component.literal("Sigma Lite"));
        this.modules = modules;
        this.parent = parent;
        this.settings = Client.getInstance().getLiteGuiSettings();
        List<ModuleCategory> tabs = tabs();
        ModuleCategory remembered = null;
        for (ModuleCategory c : tabs) if (c.name().equalsIgnoreCase(this.settings.lastCategory)) remembered = c;
        this.category = remembered != null ? remembered : tabs.isEmpty() ? ModuleCategory.COMBAT : tabs.get(0);
        this.search.onChange = text -> {
            if (this.view != View.MODULES) goTo(View.MODULES);
            resetScroll(listKey());
        };
        if (parent != null) {
            this.view = View.ACCOUNTS;
        } else {
            this.view = switch (this.settings.startPage) {
                case HOME -> View.HOME;
                case MODULES -> View.MODULES;
                case LAST -> savedView(this.settings.lastPage);
            };
            restoreNavigation(this.settings.navigation);
            ensureProfile();
        }
        pageOpened();
    }

    private static View savedView(String name) {
        for (View view : View.values()) if (view.name().equalsIgnoreCase(name)) return view;
        return View.HOME;
    }

    private void restoreNavigation(LiteGuiNavigation nav) {
        View previous = savedView(nav.beforeWhole);
        this.beforeWhole = previous == View.MUSIC || previous == View.ACCOUNTS ? View.HOME : previous;
        this.search.set(nav.query);
        this.filter = Math.clamp(nav.filter, 0, 2);
        this.selected = this.modules.find(nav.module).filter(LiteModules::shows)
            .filter(m -> searching() || m.getCategory() == this.category).orElse(null);
        this.narrowDetail = this.selected != null && nav.narrowDetail;
        nav.scrolls.forEach((key, offset) -> scrollState(key).restore = offset);
        this.settingsPage.restoreNavigation(nav);
        this.profiles.restoreNavigation(nav);
        this.music.restoreNavigation(nav);
    }

    /** Captured when leaving the ClickGUI, including quitting the client while its window is open. */
    public void saveNavigation() {
        if (this.parent != null) return;
        this.settings.lastPage = this.view.name();
        this.settings.lastCategory = this.category.name();
        LiteGuiNavigation nav = this.settings.navigation;
        nav.beforeWhole = this.beforeWhole.name();
        nav.module = this.selected == null ? "" : this.selected.getName();
        nav.query = this.search.text;
        nav.filter = this.filter;
        nav.narrowDetail = this.narrowDetail;
        this.settingsPage.saveNavigation(nav);
        this.profiles.saveNavigation(nav);
        this.music.saveNavigation(nav);
        // A narrow module detail hides its list. Keep that list's position for the Back button too.
        if (!this.lastAreas.isEmpty()) {
            nav.scrolls.clear();
            rememberScroll(nav, "sidebar");
            rememberScroll(nav, listKey());
            rememberScroll(nav, detailKey());
            for (Area area : this.lastAreas) rememberScroll(nav, area.key);
        }
    }

    private void rememberScroll(LiteGuiNavigation nav, String key) {
        Scroll scroll = this.scrolls.get(key);
        if (scroll == null) return;
        float offset = scroll.restore >= 0F ? scroll.restore : scroll.target;
        if (offset > 0F) nav.scrolls.put(key, offset);
    }

    /** Pages that fill the whole window, with no sidebar. */
    private boolean wholeWindow() {
        return this.view == View.MUSIC || this.view == View.ACCOUNTS;
    }

    /** Where the window goes when it closes: back to the menu it came from, or out of the ClickGUI. */
    private void finish() {
        if (this.parent != null) {
            this.minecraft.gui.setScreen(this.parent);
        } else {
            ClickGuiHandler.close();
        }
    }

    /** The first time the window opens, the modules as they are become a profile called Default. */
    private void ensureProfile() {
        ProfileStore store = Client.getInstance().getProfileStore();
        if (!this.settings.profile.isBlank() && store.exists(this.settings.profile)) return;
        List<String> names = store.names();
        if (names.isEmpty()) {
            if (store.create("Default", Lite.t("Created from your modules", "由当前模块创建"))) this.settings.profile = "Default";
        } else if (this.settings.profile.isBlank() || !store.exists(this.settings.profile)) {
            this.settings.profile = "";
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean isTypingText() {
        return this.focused != null || this.interactions.isEnteringInput();
    }

    public boolean usesLiquidBackdrop() {
        return this.settings.acrylic && this.settings.theme == LiteTheme.Theme.GLASS;
    }

    @Override
    public int backdropBlurRadius(int max) {
        // GameRenderer extracts this once before the GUI. Keep the same sample for every layer of this frame.
        long now = System.nanoTime();
        float opened = (now - this.openStart) / 1_000_000_000F;
        float fadeIn = Lite.easeOut(opened / this.settings.duration(0.22F));
        this.frameClose = this.closeStart == 0L ? 0F : Lite.easeOut((now - this.closeStart) / (CLOSE_SECONDS * 1_000_000_000F));
        this.frameAlpha = fadeIn * (1F - this.frameClose);
        return this.settings.acrylic ? Math.round(max * this.settings.blur * this.frameAlpha) : 0;
    }

    // --- host API for the pages ---------------------------------------------------------------------------

    LiteGuiSettings settings() {
        return this.settings;
    }

    ModuleManager modules() {
        return this.modules;
    }

    float dt() {
        return this.dt;
    }

    int mx() {
        return this.mx;
    }

    int my() {
        return this.my;
    }

    /** Whether the pointer is over {@code r} (and inside the region being drawn). */
    boolean over(Rect r) {
        if (!r.contains(this.mx, this.my)) return false;
        Rect clip = this.clips.peek();
        return clip == null || clip.contains(this.mx, this.my);
    }

    /** Records {@code r} as clickable this frame; a click goes to the last one recorded under the pointer. */
    void hit(Rect r, Action action) {
        Rect clip = this.clips.peek();
        Rect visible = clip == null ? r : r.intersect(clip);
        if (!visible.empty()) this.hits.add(new Hit(visible, action));
    }

    /** Lets the wheel over {@code r} do something other than scroll. */
    void wheel(Rect r, DoubleConsumer onScroll) {
        Rect clip = this.clips.peek();
        Rect visible = clip == null ? r : r.intersect(clip);
        if (!visible.empty()) this.wheels.add(new Wheel(visible, onScroll));
    }

    void clip(Rect r) {
        Rect clip = this.clips.peek();
        Rect next = clip == null ? r : r.intersect(clip);
        this.clips.push(next);
        Objects.requireNonNull(this.frame).enableScissor(next.x(), next.y(), next.right(), next.bottom());
    }

    void unclip() {
        this.clips.pop();
        Objects.requireNonNull(this.frame).disableScissor();
    }

    private Scroll scrollState(String key) {
        return this.scrolls.computeIfAbsent(key, ignored -> new Scroll());
    }

    /** The smoothed scroll offset of {@code view} for {@code content} units of content; the wheel over it scrolls it. */
    float scroll(String key, Rect view, float content) {
        Scroll s = scrollState(key);
        s.max = Math.max(0F, content - view.h());
        // Some pages measure their full height after their first layout or after data arrives.
        if (s.restore >= 0F) {
            s.target = s.value = Math.min(s.restore, s.max);
            if (s.restore <= s.max) s.restore = -1F;
        }
        s.target = Math.clamp(s.target, 0F, s.max);
        s.value = Math.clamp(Lite.approach(s.value, s.target, this.dt, 20F), 0F, s.max);
        if (Math.abs(s.value - s.target) < 0.05F) s.value = s.target;
        Rect clip = this.clips.peek();
        Rect visible = clip == null ? view : view.intersect(clip);
        if (!visible.empty()) this.areas.add(new Area(visible, key));
        return s.value;
    }

    void resetScroll(String key) {
        Scroll s = scrollState(key);
        s.restore = -1F;
        s.value = 0F;
        s.target = 0F;
    }

    /** The thin indicator at the right of a scrolled view, shown while it moves. */
    void scrollbar(GuiGraphicsExtractor g, String key, Rect view, float content) {
        Scroll s = scrollState(key);
        if (s.max <= 0F) return;
        float since = Lite.since(s.last);
        float visible = since < 0.9F ? 1F : 1F - (since - 0.9F) / 0.3F;
        if (visible <= 0F) return;
        int thumb = Math.max(16, Math.round(view.h() * view.h() / Math.max(1F, content)));
        int y = view.y() + 2 + Math.round((view.h() - 4 - thumb) * (s.value / s.max));
        try (var fade = Lite.fade(visible)) {
            LiteShapes.fill(g, view.right() - 4, y, 3, thumb, 2F, LiteTheme.p().dark() ? 0x66FFFFFF : 0x59000000);
        }
    }

    /** Follows the pointer's x until the button is released (sliders). */
    void drag(DoubleConsumer onX) {
        this.drag = onX;
    }

    LiteField field(Object key, int max) {
        return this.fields.computeIfAbsent(key, ignored -> new LiteField(max));
    }

    boolean focused(LiteField field) {
        return this.focused == field;
    }

    void focus(@Nullable LiteField field) {
        this.focused = field;
        if (field != null) field.caretStart = System.nanoTime();
    }

    float animate(Object key, float target, float speed) {
        float value = this.anim.getOrDefault(key, target);
        if (!this.settings.animations) value = target;
        value = Lite.approach(value, target, this.dt, speed);
        if (Math.abs(value - target) < 0.002F) value = target;
        this.anim.put(key, value);
        return value;
    }

    /** Opens a menu of {@code items} under {@code anchor}; {@code pick} gets the chosen index. */
    void menu(Rect anchor, List<String> items, int chosen, IntConsumer pick) {
        float widest = 0F;
        for (String item : items) widest = Math.max(widest, LiteText.width(LiteText.Face.TEXT, item, 7.5F));
        int columns = items.size() > 12 ? 2 : 1;
        int rows = (items.size() + columns - 1) / columns;
        int w = Math.max(110, Math.round(widest) + 34) * columns + 8;
        int h = rows * POP_ITEM_H + 8;
        int x = Math.min(this.width - 6 - w, Math.max(6, anchor.right() - w));
        int y = anchor.bottom() + 4;
        if (y + h > this.height - 6) y = Math.max(6, anchor.y() - h - 4);
        this.popover = new Popover(x, y, w, h, System.nanoTime(), List.copyOf(items), chosen, pick, null, columns);
    }

    /** A short message at the bottom of the window. */
    void toast(String text) {
        this.toast = text;
        this.toastAt = System.nanoTime();
    }

    /** A two-step button: the first click arms it, a second within four seconds returns true. */
    boolean confirm(Object key) {
        if (key.equals(this.confirmKey) && Lite.since(this.confirmAt) < 4F) {
            this.confirmKey = null;
            return true;
        }
        this.confirmKey = key;
        this.confirmAt = System.nanoTime();
        return false;
    }

    boolean armed(Object key) {
        return key.equals(this.confirmKey) && Lite.since(this.confirmAt) < 4F;
    }

    void goTo(View next) {
        if (next == this.view) return;
        if ((next == View.MUSIC || next == View.ACCOUNTS) && this.view != View.MUSIC && this.view != View.ACCOUNTS) this.beforeWhole = this.view;
        this.view = next;
        this.popover = null;
        this.pageStart = System.nanoTime();
        if (this.parent == null) this.settings.lastPage = next.name();
        pageOpened();
    }

    private void pageOpened() {
        switch (this.view) {
            case HOME -> this.home.opened();
            case PROFILES -> this.profiles.opened();
            case SETTINGS -> this.settingsPage.opened();
            case MUSIC -> this.music.opened();
            case ACCOUNTS -> this.accounts.opened();
            default -> {
            }
        }
    }

    void openCategory(ModuleCategory next) {
        boolean changed = next != this.category || this.view != View.MODULES || !this.search.text.isEmpty();
        this.category = next;
        this.settings.lastCategory = next.name();
        this.search.set("");
        this.narrowDetail = false;
        List<Module> list = modulesOf(next);
        if (this.selected == null || this.selected.getCategory() != next) this.selected = list.isEmpty() ? null : list.get(0);
        if (this.view != View.MODULES) {
            goTo(View.MODULES);
        } else if (changed) {
            this.pageStart = System.nanoTime();
        }
        resetScroll(listKey());
    }

    void openModule(Module module) {
        this.category = module.getCategory();
        this.settings.lastCategory = this.category.name();
        this.selected = module;
        this.narrowDetail = true;
        goTo(View.MODULES);
        resetScroll(detailKey());
    }

    // --- model --------------------------------------------------------------------------------------------

    List<ModuleCategory> tabs() {
        List<ModuleCategory> out = new ArrayList<>();
        for (ModuleCategory candidate : ModuleCategory.values()) {
            if (!modulesOf(candidate).isEmpty()) out.add(candidate);
        }
        return out;
    }

    List<Module> modulesOf(ModuleCategory c) {
        List<Module> out = new ArrayList<>();
        for (Module module : this.modules.byCategory(c)) {
            if (LiteModules.shows(module)) out.add(module);
        }
        out.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.getName(), b.getName()));
        return out;
    }

    /** Every module Lite shows. */
    List<Module> allModules() {
        List<Module> out = new ArrayList<>();
        for (ModuleCategory c : ModuleCategory.values()) out.addAll(modulesOf(c));
        return out;
    }

    private boolean searching() {
        return !this.search.text.isBlank();
    }

    private List<Module> listed() {
        List<Module> source;
        if (searching()) {
            String query = this.search.text.strip().toLowerCase(Locale.ROOT);
            source = new ArrayList<>();
            for (Module module : allModules()) {
                if (module.getName().toLowerCase(Locale.ROOT).contains(query)
                    || label(module.getName()).toLowerCase(Locale.ROOT).contains(query)
                    || module.getDescription().toLowerCase(Locale.ROOT).contains(query)
                    || label(module.getDescription()).toLowerCase(Locale.ROOT).contains(query)) {
                    source.add(module);
                }
            }
        } else {
            source = modulesOf(this.category);
        }
        if (this.filter == 0) return source;
        List<Module> out = new ArrayList<>();
        for (Module module : source) if (module.isEnabled() == (this.filter == 1)) out.add(module);
        return out;
    }

    private String listKey() {
        return searching() ? "list:search" : "list:" + this.category.name();
    }

    private String detailKey() {
        return "detail:" + (this.selected == null ? "" : this.selected.getName());
    }

    static List<Setting<?>> visibleSettings(Module module) {
        List<Setting<?>> out = new ArrayList<>();
        for (Setting<?> setting : module.settings()) {
            if (setting.isVisible()) out.add(setting);
        }
        return out;
    }

    static String label(String source) {
        return Translations.current().text(source);
    }

    static String categoryName(ModuleCategory category) {
        return Translations.current().category(category);
    }

    private static boolean changed(Setting<?> setting) {
        return !Objects.equals(setting.get(), setting.getDefaultValue());
    }

    static int changedCount(Module module) {
        int n = 0;
        for (Setting<?> s : module.settings()) if (changed(s)) n++;
        return n;
    }

    // --- geometry -----------------------------------------------------------------------------------------

    private Rect window() {
        int w = Math.min(this.width - 12, Math.max(Math.min(this.width - 12, 380), Math.min(780, this.width - 40)));
        int h = Math.min(this.height - 12, Math.max(Math.min(this.height - 12, 220), Math.min(470, this.height - 30)));
        return new Rect((this.width - w) / 2, (this.height - h) / 2, w, h);
    }

    private boolean wideSidebar(Rect win) {
        return win.w() >= 600;
    }

    private Rect sidebar(Rect win) {
        return new Rect(win.x(), win.y(), wideSidebar(win) ? 146 : 44, win.h());
    }

    private Rect content(Rect win) {
        Rect side = sidebar(win);
        return new Rect(side.right(), win.y(), win.right() - side.right(), win.h());
    }

    // --- frame --------------------------------------------------------------------------------------------

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float tick) {
        if (this.minecraft.level == null) {
            g.fill(0, 0, this.width, this.height, 0xFFF8F9FC);
            try (var fade = Lite.fade(this.frameAlpha)) {
                LiteWallpaper.render(g, this.width, this.height, 0F, 0F, 1F);
                if (this.settings.theme == LiteTheme.Theme.DARK) g.fill(0, 0, this.width, this.height, Lite.a(0xB30B0B10));
            }
            g.nextStratum();
        }
        if (this.minecraft.gameRenderer.gameRenderState().optionsRenderState.menuBackgroundBlurriness > 0) {
            GuiVisuals.blurBackground(g);
        }
        this.minecraft.gui.hud.extractDeferredSubtitles();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float tick) {
        long now = System.nanoTime();
        this.dt = this.lastFrame == 0L ? 0F : Math.min(0.05F, (now - this.lastFrame) / 1_000_000_000F);
        this.lastFrame = now;
        this.frame = g;
        this.hits = new ArrayList<>();
        this.areas = new ArrayList<>();
        this.wheels = new ArrayList<>();
        this.clips.clear();

        float open = this.settings.animations ? Lite.springOut(Lite.since(this.openStart) / this.settings.duration(0.5F), 0.18F) : 1F;
        float alpha = this.frameAlpha;

        LiteTheme.Palette palette = this.settings.palette();
        boolean popoverOver = this.popover != null && this.popover.contains(mouseX, mouseY);
        this.mx = this.closeStart != 0L || popoverOver ? -10000 : mouseX;
        this.my = this.closeStart != 0L || popoverOver ? -10000 : mouseY;

        try (var theme = LiteTheme.use(palette); var font = LiteText.family(this.settings.font); var fade = Lite.fade(alpha)) {
            g.fill(0, 0, this.width, this.height, Lite.withAlpha(palette.veil(), (palette.dark() ? 0.4F : 0.26F) * alpha));
            Rect win = window();
            float scale = (0.95F + 0.05F * open) * (1F - 0.04F * this.frameClose);
            float cx = win.cx(), cy = win.cy();
            g.pose().pushMatrix();
            try {
                g.pose().translate(cx, cy + (1F - open) * 10F);
                g.pose().scale(scale, scale);
                g.pose().translate(-cx, -cy);
                drawWindow(g, win, this.settings.cornerRadius);
                if (!wholeWindow()) drawSidebar(g, win);
                drawContent(g, win);
                drawClose(g, win);
                drawToast(g, win);
                this.mx = this.closeStart != 0L ? -10000 : mouseX;
                this.my = this.closeStart != 0L ? -10000 : mouseY;
                drawPopover(g);
            } finally {
                g.pose().popMatrix();
            }
        } finally {
            while (!this.clips.isEmpty()) unclip();
            this.lastHits = this.hits;
            this.lastAreas = this.areas;
            this.lastWheels = this.wheels;
            this.frame = null;
        }
    }

    void drawWindow(GuiGraphicsExtractor g, Rect win, float radius) {
        LiteGlass.sheet(g, win.x(), win.y(), win.w(), win.h(), radius, this.settings.decorations,
            this.settings.background, this.settings.glassOpacity);
    }

    private void drawClose(GuiGraphicsExtractor g, Rect win) {
        Rect r = new Rect(win.right() - 22, win.y() + 9, 14, 14);
        boolean hover = over(r);
        LiteTheme.Palette p = LiteTheme.p();
        if (hover) LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), 7F, p.fill2());
        LiteIcons.centered(g, LiteIcons.Icon.XMARK, r.cx(), r.cy(), 8F, hover ? p.ink() : p.ink3());
        hit(r, (button, x, y) -> {
            if (button == 0) onClose();
        });
        if (wholeWindow() && this.parent == null) {
            // The page fills the window, so "—" leaves it for the page it was opened from.
            Rect back = new Rect(r.x() - 18, r.y(), 14, 14);
            boolean backHover = over(back);
            if (backHover) LiteShapes.fill(g, back.x(), back.y(), back.w(), back.h(), 7F, p.fill2());
            LiteIcons.centered(g, LiteIcons.Icon.MINUS, back.cx(), back.cy(), 8F, backHover ? p.ink() : p.ink3());
            hit(back, (button, x, y) -> {
                if (button == 0) goTo(this.beforeWhole);
            });
        }
    }

    private void drawToast(GuiGraphicsExtractor g, Rect win) {
        if (this.toast == null) return;
        float t = Lite.since(this.toastAt);
        if (t > 2.6F) {
            this.toast = null;
            return;
        }
        float a = Math.min(Lite.easeOut(t / 0.2F), 1F - Lite.clamp01((t - 2.2F) / 0.4F));
        LiteTheme.Palette p = LiteTheme.p();
        int w = Math.round(LiteText.width(LiteText.Face.TEXT, this.toast, 7.5F)) + 20, h = 18;
        int x = Math.round((wholeWindow() ? win.cx() : content(win).cx()) - w / 2F), y = win.bottom() - h - 12;
        try (var fade = Lite.fade(a)) {
            LiteShapes.shadow(g, x, y, w, h, h / 2F, 10F, 4, 0x26000000);
            LiteShapes.fill(g, x, y, w, h, h / 2F, p.dark() ? 0xF2F5F5F7 : 0xF21D1D1F);
            LiteText.middleCentered(g, LiteText.Face.TEXT, this.toast, x + w / 2F, y + h / 2F, 7.5F, p.dark() ? 0xFF1D1D1F : 0xFFFFFFFF);
        }
    }

    // --- sidebar ------------------------------------------------------------------------------------------

    private void drawSidebar(GuiGraphicsExtractor g, Rect win) {
        LiteTheme.Palette p = LiteTheme.p();
        Rect side = sidebar(win);
        boolean wide = wideSidebar(win);
        float radius = this.settings.cornerRadius;
        clip(side);
        LiteShapes.fill(g, side.x(), side.y(), side.w() + Math.round(radius) + 2, side.h(), radius, p.sidebar());
        unclip();
        LiteUi.vline(g, side.right(), side.y() + 1, side.bottom() - 1);

        // The client's mark.
        int logo = 22;
        int lx = wide ? side.x() + 12 : Math.round(side.cx() - logo / 2F);
        LiteShapes.gradient(g, lx, side.y() + 12, logo, logo, 7F, Lite.mix(p.accent(), 0xFFFFFFFF, 0.18F), Lite.mix(p.accent(), Lite.PURPLE, 0.35F));
        LiteIcons.centered(g, LiteIcons.Icon.SIGMA, lx + logo / 2F, side.y() + 12 + logo / 2F, 13F, 0xFFFFFFFF);
        if (wide) {
            LiteText.middle(g, LiteText.Face.TITLE, "Sigma-Modern", lx + logo + 7, side.y() + 18.5F, 8.5F, p.ink());
            LiteText.middle(g, LiteText.Face.LIGHT, "Lite · " + Client.FULL_VERSION, lx + logo + 7, side.y() + 28.5F, 6.5F, p.ink2());
        }
        hit(new Rect(side.x(), side.y(), side.w(), 42), (b, x, y) -> {
            if (b == 0) goTo(View.HOME);
        });

        int footer = wide ? 30 : 0;
        Rect list = new Rect(side.x(), side.y() + 44, side.w(), side.h() - 44 - footer);
        List<ModuleCategory> tabs = tabs();
        int itemH = 21;
        float contentH = itemH * (1 + tabs.size() + 3) + (wide ? 2 * 18 : 2 * 8) + 8;
        clip(list);
        float offset = scroll("sidebar", list, contentH);
        int y = Math.round(list.y() + 2 - offset);
        y = navItem(g, side, wide, y, itemH, LiteIcons.Icon.HOUSE, Lite.t("Home", "主页"), -1, this.view == View.HOME, () -> goTo(View.HOME), 0);
        y += wide ? 6 : 4;
        if (wide) {
            LiteUi.caption(g, Lite.t("Categories", "分类"), side.x() + 14, y + 6);
            y += 13;
        } else {
            LiteUi.hairline(g, side.x() + 10, side.right() - 10, y);
            y += 4;
        }
        for (ModuleCategory c : tabs) {
            boolean chosen = this.view == View.MODULES && !searching() && c == this.category;
            y = navItem(g, side, wide, y, itemH, null, categoryName(c), modulesOf(c).size(), chosen, () -> openCategory(c), Lite.categoryColor(c),
                c);
        }
        y += wide ? 6 : 4;
        if (wide) {
            LiteUi.caption(g, Lite.t("Configuration", "配置"), side.x() + 14, y + 6);
            y += 13;
        } else {
            LiteUi.hairline(g, side.x() + 10, side.right() - 10, y);
            y += 4;
        }
        y = navItem(g, side, wide, y, itemH, LiteIcons.Icon.LAYERS, Lite.t("Profiles", "配置管理"), -1, this.view == View.PROFILES,
            () -> goTo(View.PROFILES), 0);
        y = navItem(g, side, wide, y, itemH, LiteIcons.Icon.GEAR, Lite.t("Settings", "设置"), -1, this.view == View.SETTINGS,
            () -> goTo(View.SETTINGS), 0);
        navItem(g, side, wide, y, itemH, LiteIcons.Icon.MUSIC, Lite.t("Music", "音乐"), -1, this.view == View.MUSIC, () -> goTo(View.MUSIC), 0);
        unclip();
        scrollbar(g, "sidebar", list, contentH);

        if (wide) {
            Rect foot = new Rect(side.x(), side.bottom() - footer, side.w(), footer);
            LiteUi.hairline(g, foot.x() + 10, foot.right() - 10, foot.y());
            boolean hover = over(foot);
            if (hover) LiteShapes.fill(g, foot.x() + 6, foot.y() + 4, foot.w() - 12, foot.h() - 8, 7F, p.fill());
            int faceSize = 16;
            drawFace(g, foot.x() + 12, Math.round(foot.cy() - faceSize / 2F), faceSize);
            String name = this.settings.streamerMode ? Lite.t("Player", "玩家") : this.minecraft.getUser().getName();
            String where = this.minecraft.player == null ? Lite.t("Main menu", "主菜单")
                : this.minecraft.hasSingleplayerServer() ? Lite.t("Singleplayer", "单人游戏") : Lite.t("Online", "在线");
            int textX = foot.x() + 12 + faceSize + 6;
            float room = foot.right() - 10 - textX;
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, name, 7.5F, room), textX, foot.cy() - 4F, 7.5F, p.ink());
            LiteShapes.circle(g, textX, Math.round(foot.cy() + 3F), 4, this.minecraft.player == null ? p.ink4() : Lite.GREEN);
            LiteText.middle(g, LiteText.Face.LIGHT, where, textX + 6, foot.cy() + 5F, 6.5F, p.ink2());
            // The account card opens the account manager in the window; switching itself waits for the title screen.
            hit(foot, (b, x, yy) -> {
                if (b == 0) goTo(View.ACCOUNTS);
            });
        }
    }

    private int navItem(GuiGraphicsExtractor g, Rect side, boolean wide, int y, int h, LiteIcons.@Nullable Icon icon, String text, int count,
                        boolean chosen, Runnable open, int tint) {
        return navItem(g, side, wide, y, h, icon, text, count, chosen, open, tint, null);
    }

    private int navItem(GuiGraphicsExtractor g, Rect side, boolean wide, int y, int h, LiteIcons.@Nullable Icon icon, String text, int count,
                        boolean chosen, Runnable open, int tint, @Nullable ModuleCategory category) {
        LiteTheme.Palette p = LiteTheme.p();
        Rect r = new Rect(side.x() + 6, y, side.w() - 12, h - 2);
        boolean hover = over(r);
        float sel = animate(List.of("nav", text), chosen ? 1F : 0F, 18F);
        if (sel > 0.01F) {
            try (var fade = Lite.fade(sel)) {
                LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), 7F, p.wash(p.dark() ? 0.24F : 0.14F));
            }
        } else if (hover) {
            LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), 7F, p.fill());
        }
        int iconX = wide ? r.x() + 6 : Math.round(r.cx() - 7);
        if (category != null) {
            LiteUi.categoryTile(g, category, iconX, Math.round(r.cy() - 7), 14);
        } else if (icon != null) {
            LiteIcons.centered(g, icon, iconX + 7, r.cy(), 11F, chosen ? p.accent() : p.ink2());
        }
        if (wide) {
            float right = r.right() - 6;
            if (count >= 0) {
                String c = String.valueOf(count);
                int w = Math.round(LiteText.width(LiteText.Face.TEXT, c, 6.5F)) + 8;
                LiteShapes.fill(g, Math.round(right - w), Math.round(r.cy() - 5.5F), w, 11, 5.5F, chosen ? p.wash(0.2F) : p.fill());
                LiteText.middleCentered(g, LiteText.Face.TEXT, c, right - w / 2F, r.cy(), 6.5F, chosen ? p.accent() : p.ink2());
                right -= w + 4;
            }
            float room = right - (iconX + 20);
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, text, 7.5F, room), iconX + 20, r.cy(), 7.5F,
                chosen ? p.accent() : p.ink());
        }
        hit(r, (button, x, yy) -> {
            if (button == 0) open.run();
        });
        return y + h;
    }

    void drawFace(GuiGraphicsExtractor g, int x, int y, int size) {
        LiteTheme.Palette p = LiteTheme.p();
        if (this.settings.streamerMode) {
            LiteShapes.fill(g, x, y, size, size, size * 0.28F, p.fill2());
            LiteIcons.centered(g, LiteIcons.Icon.PERSON, x + size / 2F, y + size / 2F, size * 0.62F, p.ink2());
            return;
        }
        if (this.face == null) this.face = ResolvableProfile.createUnresolved(this.minecraft.getUser().getProfileId());
        try {
            var skin = this.minecraft.playerSkinRenderCache().getOrDefault(this.face).playerSkin();
            PlayerFaceExtractor.extractRenderState(g, skin, x, y, size, Lite.a(0xFFFFFFFF));
        } catch (RuntimeException e) {
            LiteShapes.fill(g, x, y, size, size, 3F, p.fill2());
        }
    }

    // --- content ------------------------------------------------------------------------------------------

    private float pageProgress() {
        return Lite.easeOut(Lite.since(this.pageStart) / this.settings.duration(PAGE_SECONDS));
    }

    private void drawContent(GuiGraphicsExtractor g, Rect win) {
        Rect area = wholeWindow() ? win : content(win);
        float t = pageProgress();
        try (var fade = Lite.fade(t)) {
            g.pose().pushMatrix();
            try {
                g.pose().translate(0F, (1F - t) * 6F);
                switch (this.view) {
                    case HOME -> this.home.render(g, area);
                    case MODULES -> drawModules(g, area);
                    case PROFILES -> this.profiles.render(g, area);
                    case SETTINGS -> this.settingsPage.render(g, area);
                    case MUSIC -> this.music.render(g, area);
                    case ACCOUNTS -> this.accounts.render(g, area);
                }
            } finally {
                g.pose().popMatrix();
            }
        }
    }

    /** A page's large title and the line under it. */
    void pageTitle(GuiGraphicsExtractor g, Rect area, String title, String subtitle, int room) {
        LiteTheme.Palette p = LiteTheme.p();
        LiteText.draw(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, title, 16F, room), area.x() + 16, area.y() + 15, 16F, p.ink());
        LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, subtitle, 7F, room), area.x() + 16, area.y() + 38, 7F, p.ink2());
    }

    // --- modules ------------------------------------------------------------------------------------------

    private void drawModules(GuiGraphicsExtractor g, Rect area) {
        LiteTheme.Palette p = LiteTheme.p();
        List<Module> list = listed();
        if (this.selected != null && !searching() && this.selected.getCategory() != this.category) this.selected = null;
        if (this.selected == null && !list.isEmpty() && area.w() >= 470) this.selected = list.get(0);

        // Header: the title, a count, the search field and the on/off filter.
        int searchW = Math.min(150, area.w() / 3);
        Rect searchRect = new Rect(area.right() - 30 - searchW, area.y() + 11, searchW, 18);
        List<String> filters = List.of(Lite.t("All", "全部"), Lite.t("On", "已开启"), Lite.t("Off", "已关闭"));
        Rect filterRect = new Rect(searchRect.right() - 120, area.y() + 33, 120, 16);
        int room = searchRect.x() - area.x() - 26;
        String title = searching() ? Lite.t("Search", "搜索") : categoryName(this.category);
        int on = 0, total = 0;
        for (Module m : searching() ? list : modulesOf(this.category)) {
            total++;
            if (m.isEnabled()) on++;
        }
        String subtitle = searching()
            ? (Lite.chinese() ? list.size() + " 个结果" : list.size() + (list.size() == 1 ? " result" : " results"))
            : (Lite.chinese() ? total + " 个模块 · " + on + " 个已开启" : total + " modules · " + on + " on");
        pageTitle(g, area, title, subtitle, Math.min(room, filterRect.x() - area.x() - 26));
        this.search.draw(g, searchRect, Lite.t("Search all modules", "搜索全部模块"), focused(this.search), over(searchRect), LiteIcons.Icon.SEARCH);
        hit(searchRect, (b, x, y) -> {
            if (b == 0 && !this.search.text.isEmpty() && x >= searchRect.right() - 16) {
                this.search.set("");
                resetScroll(listKey());
            }
            focus(this.search);
        });
        if (!this.search.text.isEmpty()) {
            LiteIcons.centered(g, LiteIcons.Icon.XMARK_CIRCLE, searchRect.right() - 9, searchRect.cy(), 9F, p.ink3());
        }
        float position = animate("filter", this.filter, 18F);
        int hovered = over(filterRect) ? Math.min(2, (int) ((this.mx - filterRect.x()) / (filterRect.w() / 3F))) : -1;
        LiteControls.segmented(g, filterRect.x(), filterRect.y(), filterRect.w(), filterRect.h(), filters, position, hovered);
        hit(filterRect, (b, x, y) -> {
            if (b == 0) {
                this.filter = Math.clamp((int) ((x - filterRect.x()) / (filterRect.w() / 3F)), 0, 2);
                resetScroll(listKey());
            }
        });

        Rect body = new Rect(area.x() + 12, area.y() + 56, area.w() - 24, area.h() - 56 - 10);
        boolean split = body.w() >= 450;
        if (split) {
            int listW = Math.clamp(Math.round(body.w() * 0.42F), 200, 290);
            drawModuleList(g, new Rect(body.x(), body.y(), listW, body.h()), list);
            Rect detail = new Rect(body.x() + listW + 10, body.y(), body.w() - listW - 10, body.h());
            if (this.selected != null) {
                drawDetail(g, detail, this.selected, false);
            } else {
                LiteUi.card(g, detail, 12F);
                LiteText.middleCentered(g, LiteText.Face.LIGHT, Lite.t("Choose a module", "选择一个模块"), detail.cx(), detail.cy(), 7.5F, p.ink3());
            }
        } else if (this.narrowDetail && this.selected != null) {
            drawDetail(g, body, this.selected, true);
        } else {
            drawModuleList(g, body, list);
        }
    }

    private void drawModuleList(GuiGraphicsExtractor g, Rect r, List<Module> list) {
        LiteTheme.Palette p = LiteTheme.p();
        int rowH = this.settings.compact ? 24 : this.settings.descriptions ? 30 : 24;
        String key = listKey();
        if (list.isEmpty()) {
            String text = searching() ? Lite.t("No modules match \"", "没有匹配“") + this.search.text.strip() + Lite.t("\".", "”的模块。")
                : Lite.t("No modules here.", "这里没有模块。");
            LiteText.middleCentered(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, text, 7.5F, r.w() - 10), r.cx(), r.y() + 40, 7.5F,
                p.ink3());
            return;
        }
        float contentH = list.size() * rowH;
        clip(r);
        float offset = scroll(key, r, contentH);
        int top = Math.round(r.y() - offset);
        LiteUi.card(g, new Rect(r.x(), top, r.w(), list.size() * rowH), 12F);
        for (int i = 0; i < list.size(); i++) {
            Rect row = new Rect(r.x(), top + i * rowH, r.w(), rowH);
            if (row.bottom() < r.y() || row.y() > r.bottom()) continue;
            moduleRow(g, row, list.get(i), i == list.size() - 1);
        }
        unclip();
        scrollbar(g, key, r, contentH);
    }

    private void moduleRow(GuiGraphicsExtractor g, Rect row, Module m, boolean last) {
        LiteTheme.Palette p = LiteTheme.p();
        boolean chosen = m == this.selected;
        boolean hover = over(row);
        float sel = animate(List.of("row-sel", m), chosen ? 1F : 0F, 18F);
        if (sel > 0.01F) {
            try (var fade = Lite.fade(sel)) {
                LiteShapes.fill(g, row.x() + 3, row.y() + 2, row.w() - 6, row.h() - 4, 8F, p.wash(p.dark() ? 0.22F : 0.12F));
            }
        } else {
            float h = animate(List.of("row-hover", m), hover ? 1F : 0F, 14F);
            if (h > 0.01F) LiteShapes.fill(g, row.x() + 3, row.y() + 2, row.w() - 6, row.h() - 4, 8F, Lite.alpha(p.fill(), h));
        }
        float cy = row.cy();
        int textX = row.x() + 12;
        if (searching()) {
            LiteUi.categoryTile(g, m.getCategory(), row.x() + 10, Math.round(cy - 8), 16);
            textX = row.x() + 32;
        }
        Rect sw = new Rect(row.right() - 12 - LiteControls.SWITCH_W, Math.round(cy - LiteControls.SWITCH_H / 2F), LiteControls.SWITCH_W,
            LiteControls.SWITCH_H);
        LiteControls.toggle(g, sw.x(), sw.y(), animate(m, m.isEnabled() ? 1F : 0F, 16F), 0F);
        int right = sw.x() - 6;
        boolean binding = this.interactions.isBinding(m);
        if (binding || m.getKeybind().isBound()) {
            String key = binding ? Lite.t("Press a key…", "按下按键…") : LegacyKeys.name(m.getKeybind());
            right -= LiteControls.keyChip(g, right, cy, key, binding) + 5;
        }
        int changedSettings = changedCount(m);
        int room = right - textX;
        boolean two = this.settings.descriptions && !this.settings.compact && row.h() >= 28;
        float nameY = two ? row.y() + 10.5F : cy;
        String name = LiteText.fit(LiteText.Face.TEXT, label(m.getName()), 8.5F, room - (changedSettings > 0 ? 8 : 0));
        LiteText.middle(g, LiteText.Face.TEXT, name, textX, nameY, 8.5F, chosen ? p.accent() : p.ink());
        if (changedSettings > 0) {
            float dotX = textX + LiteText.width(LiteText.Face.TEXT, name, 8.5F) + 4;
            LiteShapes.circle(g, Math.round(dotX), Math.round(nameY - 2), 4, Lite.ORANGE);
        }
        if (two) {
            LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, label(m.getDescription()), 6.5F, room), textX, row.y() + 20F,
                6.5F, p.ink2());
        }
        if (!last) LiteUi.hairline(g, textX, row.right(), row.bottom());
        hit(row, (button, x, y) -> {
            if (button == 0) {
                if (this.selected != m) resetScroll("detail:" + m.getName());
                this.selected = m;
                this.narrowDetail = true;
            } else if (button == 1) {
                m.toggle();
            } else if (button == 2 && this.settings.middleClickBind) {
                this.interactions.startBind(m);
            }
        });
        hit(sw, (button, x, y) -> {
            if (button == 0 || button == 1) m.toggle();
            else if (button == 2 && this.settings.middleClickBind) this.interactions.startBind(m);
        });
    }

    private void drawDetail(GuiGraphicsExtractor g, Rect d, Module m, boolean back) {
        LiteTheme.Palette p = LiteTheme.p();
        LiteUi.card(g, d, 12F);
        int y = d.y() + 12;
        if (back) {
            Rect b = new Rect(d.x() + 8, d.y() + 6, Math.round(LiteText.width(LiteText.Face.TEXT, categoryName(m.getCategory()), 7.5F)) + 16, 14);
            boolean hover = over(b);
            int color = hover ? Lite.mix(p.accent(), 0xFF000000, 0.2F) : p.accent();
            LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_LEFT, b.x() + 5, b.cy(), 10F, color);
            LiteText.middle(g, LiteText.Face.TEXT, categoryName(m.getCategory()), b.x() + 12, b.cy(), 7.5F, color);
            hit(b, (button, x, yy) -> {
                if (button == 0) this.narrowDetail = false;
            });
            y += 14;
        }
        int tile = 26;
        LiteUi.categoryTile(g, m.getCategory(), d.x() + 14, y, tile);
        Rect sw = new Rect(d.right() - 14 - LiteControls.SWITCH_W, y + 6, LiteControls.SWITCH_W, LiteControls.SWITCH_H);
        LiteControls.toggle(g, sw.x(), sw.y(), animate(m, m.isEnabled() ? 1F : 0F, 16F), 0F);
        hit(sw, (button, x, yy) -> {
            if (button == 0) m.toggle();
        });
        int textX = d.x() + 14 + tile + 9;
        int room = sw.x() - 8 - textX;
        LiteText.draw(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, label(m.getName()), 13F, room), textX, y + 2, 13F, p.ink());
        List<Setting<?>> settings = visibleSettings(m);
        String info = categoryName(m.getCategory()) + " · " + (Lite.chinese() ? settings.size() + " 项设置" : settings.size() + " settings")
            + " · " + (m.isEnabled() ? Lite.t("On", "已开启") : Lite.t("Off", "已关闭"));
        LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, info, 6.5F, room), textX, y + 21, 6.5F, p.ink2());
        y += tile + 6;
        if (this.settings.descriptions) {
            List<String> lines = LiteText.wrap(LiteText.Face.LIGHT, label(m.getDescription()), 7F, d.w() - 28, 2);
            for (String line : lines) {
                LiteText.middle(g, LiteText.Face.LIGHT, line, d.x() + 14, y + 4, 7F, p.ink2());
                y += 10;
            }
        }
        y += 4;
        LiteUi.hairline(g, d.x() + 10, d.right() - 10, y);

        Rect body = new Rect(d.x() + 1, y + 1, d.w() - 2, d.bottom() - y - 2);
        String key = detailKey();
        int rowH = this.settings.compact ? 26 : SETTING_H;
        int modified = changedCount(m);
        int contentH = 10 + rowH * 2 + 10 + 18;
        for (Setting<?> s : settings) contentH += s instanceof NumberSetting ? (this.settings.compact ? 36 : SLIDER_H) : rowH;
        contentH += settings.isEmpty() ? 24 : 12;
        clip(body);
        float offset = scroll(key, body, contentH);
        int x = d.x() + 10, w = d.w() - 20;
        int top = Math.round(body.y() + 10 - offset);
        // Key and bind mode.
        LiteUi.card(g, new Rect(x, top, w, rowH * 2), 10F);
        keybindRow(g, new Rect(x, top, w, rowH), m);
        LiteUi.hairline(g, x + 12, x + w, top + rowH);
        bindModeRow(g, new Rect(x, top + rowH, w, rowH), m);
        top += rowH * 2 + 10;
        // The settings, with how many have been changed and a reset for all of them.
        LiteUi.caption(g, Lite.t("Settings", "设置"), x + 12, top + 7);
        if (modified > 0) {
            String resetLabel = Lite.t("Reset all", "全部重置");
            int bw = LiteUi.buttonWidth(resetLabel, LiteIcons.Icon.RESET, 7F);
            Rect reset = new Rect(x + w - bw, top, bw, 14);
            LiteUi.button(g, reset, resetLabel, LiteIcons.Icon.RESET, LiteUi.Style.TINTED, over(reset), true);
            hit(reset, (button, xx, yy) -> {
                if (button == 0) {
                    for (Setting<?> s : m.settings()) s.reset();
                    toast(Lite.t("Settings reset", "已重置设置"));
                }
            });
            LiteUi.badgeRight(g, reset.x() - 6, top + 7, Lite.chinese() ? modified + " 项已修改" : modified + " modified", Lite.ORANGE, 6.5F);
        }
        top += 18;
        if (settings.isEmpty()) {
            LiteText.middleCentered(g, LiteText.Face.LIGHT, Lite.t("This module has no settings.", "这个模块没有设置。"), x + w / 2F, top + 10, 7.5F,
                p.ink3());
        } else {
            int groupH = 0;
            for (Setting<?> s : settings) groupH += s instanceof NumberSetting ? (this.settings.compact ? 36 : SLIDER_H) : rowH;
            LiteUi.card(g, new Rect(x, top, w, groupH), 10F);
            for (int i = 0; i < settings.size(); i++) {
                Setting<?> s = settings.get(i);
                int h = s instanceof NumberSetting ? (this.settings.compact ? 36 : SLIDER_H) : rowH;
                Rect row = new Rect(x, top, w, h);
                if (row.bottom() >= body.y() && row.y() <= body.bottom()) {
                    settingRow(g, row, s);
                    if (i < settings.size() - 1) LiteUi.hairline(g, x + 12, x + w, row.bottom());
                }
                top += h;
            }
        }
        unclip();
        scrollbar(g, key, body, contentH);
    }

    private void keybindRow(GuiGraphicsExtractor g, Rect row, Module m) {
        LiteTheme.Palette p = LiteTheme.p();
        boolean two = !this.settings.compact;
        LiteText.middle(g, LiteText.Face.TEXT, Lite.t("Keybind", "快捷键"), row.x() + 12, two ? row.y() + 10.5F : row.cy(), 8F, p.ink());
        if (two) {
            LiteText.middle(g, LiteText.Face.LIGHT, Lite.t("Click to bind · right-click to clear", "点击绑定 · 右键清除"), row.x() + 12,
                row.y() + 20F, 6.5F, p.ink2());
        }
        boolean binding = this.interactions.isBinding(m);
        String key = binding ? Lite.t("Press a key…", "按下按键…") : LegacyKeys.name(m.getKeybind());
        LiteControls.keyChip(g, row.right() - 12, row.cy(), key, binding);
        hit(row, (button, x, y) -> {
            if (button == 0) this.interactions.startBind(m);
            else if (button == 1) m.setKeybind(new Keybind(Keybind.UNBOUND.key(), m.getKeybind().mode()));
        });
    }

    private void bindModeRow(GuiGraphicsExtractor g, Rect row, Module m) {
        LiteTheme.Palette p = LiteTheme.p();
        LiteText.middle(g, LiteText.Face.TEXT, Lite.t("Bind Mode", "按键模式"), row.x() + 12, row.cy(), 8F, p.ink());
        List<String> labels = List.of(Translations.current().option(BindMode.TOGGLE), Translations.current().option(BindMode.HOLD));
        Rect r = new Rect(row.right() - 12 - 104, Math.round(row.cy() - 8.5F), 104, 17);
        float position = animate(List.of("bind-mode", m), m.getKeybind().mode().ordinal(), 18F);
        int hovered = over(r) ? Math.min(1, (int) ((this.mx - r.x()) / (r.w() / 2F))) : -1;
        LiteControls.segmented(g, r.x(), r.y(), r.w(), r.h(), labels, position, hovered);
        hit(r, (button, x, y) -> {
            if (button == 0) m.setKeybind(new Keybind(m.getKeybind().key(), x < r.cx() ? BindMode.TOGGLE : BindMode.HOLD));
        });
    }

    // --- settings rows ------------------------------------------------------------------------------------

    /** How wide a segmented control for {@code choice} would be, or -1 when it should be a pop-up instead. */
    private static int segmentedWidth(EnumSetting<?> choice, Rect row) {
        List<? extends Enum<?>> options = choice.getOptions();
        if (options.size() > 4) return -1;
        float widest = 0F;
        for (Enum<?> option : options) widest = Math.max(widest, LiteText.width(LiteText.Face.TEXT, Translations.current().option(option), 7F));
        int width = Math.round((widest + 14F) * options.size()) + 4;
        return width <= row.w() * 0.5F ? Math.max(width, 90) : -1;
    }

    private static Rect segmentedRect(Rect row, int width) {
        return new Rect(row.right() - 12 - width, Math.round(row.cy() - 8.5F), width, 17);
    }

    private static Rect controlRect(Rect row, Setting<?> s) {
        int right = row.right() - 12;
        float cy = row.cy();
        if (s instanceof BooleanSetting) {
            return new Rect(right - LiteControls.SWITCH_W, Math.round(cy - LiteControls.SWITCH_H / 2F), LiteControls.SWITCH_W, LiteControls.SWITCH_H);
        }
        if (s instanceof NumberSetting) return new Rect(row.x() + 12, row.y() + 22, row.w() - 24, 14);
        if (s instanceof EnumSetting<?> choice) {
            int seg = segmentedWidth(choice, row);
            if (seg > 0) return segmentedRect(row, seg);
            int w = Math.min(row.w() / 2, Math.round(LiteText.width(LiteText.Face.TEXT, Translations.current().option(choice.get()), 7.5F)) + 22);
            return new Rect(right - w, Math.round(cy - 9), w, 18);
        }
        if (s instanceof ColorSetting) return new Rect(right - 16, Math.round(cy - 8), 16, 16);
        if (s instanceof TextSetting) {
            int w = Math.round(Math.min(row.w() * 0.45F, 150));
            return new Rect(right - w, Math.round(cy - 9), w, 18);
        }
        if (s instanceof KeySetting) return new Rect(right - 70, Math.round(cy - 8), 70, 16);
        return new Rect(right - 100, Math.round(cy - 9), 100, 18);
    }

    private Rect resetRect(Rect row, Setting<?> s) {
        if (s instanceof NumberSetting number) {
            int w = Math.round(LiteText.width(LiteText.Face.TEXT, numberText(number), 7.5F));
            return new Rect(row.right() - 12 - w - 16, row.y() + 4, 13, 13);
        }
        Rect control = controlRect(row, s);
        if (s instanceof ColorSetting color) {
            int hexW = Math.round(LiteText.width(LiteText.Face.TEXT, hex(color), 7F));
            return new Rect(control.x() - hexW - 6 - 16, Math.round(row.cy() - 6.5F), 13, 13);
        }
        return new Rect(control.x() - 17, Math.round(row.cy() - 6.5F), 13, 13);
    }

    private void settingRow(GuiGraphicsExtractor g, Rect row, Setting<?> s) {
        LiteTheme.Palette p = LiteTheme.p();
        boolean hover = over(row);
        float hoverAmount = animate(List.of("hover-setting", s), hover ? 1F : 0F, 14F);
        boolean slider = s instanceof NumberSetting;
        if (!slider && hoverAmount > 0.01F) {
            LiteShapes.fill(g, row.x() + 3, row.y() + 2, row.w() - 6, row.h() - 4, 8F, Lite.alpha(p.fill(), hoverAmount));
        }
        Rect control = controlRect(row, s);
        boolean modified = changed(s);
        int textRight = slider ? row.right() - 70 : control.x() - 22;
        boolean two = !this.settings.compact && this.settings.descriptions;
        float nameY = slider ? row.y() + 10F : two ? row.y() + 10.5F : row.cy();
        int room = textRight - (row.x() + 12);
        String name = LiteText.fit(LiteText.Face.TEXT, label(s.getName()), 8F, room - (modified ? 8 : 0));
        LiteText.middle(g, LiteText.Face.TEXT, name, row.x() + 12, nameY, 8F, p.ink());
        if (modified) {
            LiteShapes.circle(g, Math.round(row.x() + 12 + LiteText.width(LiteText.Face.TEXT, name, 8F) + 4), Math.round(nameY - 2), 4, Lite.ORANGE);
        }
        if (two && !slider) {
            LiteText.middle(g, LiteText.Face.LIGHT, LiteText.fit(LiteText.Face.LIGHT, label(s.getDescription()), 6.5F, room), row.x() + 12,
                row.y() + 20F, 6.5F, p.ink2());
        }

        float cy = row.cy();
        boolean controlHover = over(control);
        SettingEditor editor = SettingEditor.forSetting(s);
        if (editor != null) {
            LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_RIGHT, row.right() - 16, cy, 9F, p.ink4());
            LiteText.middleRight(g, LiteText.Face.TEXT, editor.summary(s), row.right() - 24, cy, 7.5F, p.ink2());
        } else switch (s) {
            case BooleanSetting flag -> LiteControls.toggle(g, control.x(), control.y(), animate(s, flag.get() ? 1F : 0F, 16F), 0F);
            case NumberSetting number -> drawNumber(g, row, number, hover);
            case EnumSetting<?> choice -> drawChoice(g, row, choice, control, controlHover);
            case ColorSetting color -> {
                LiteControls.colorWell(g, control.x(), control.y(), control.w(), color.get());
                boolean editing = this.interactions.isEditing(s);
                String text = editing ? this.interactions.displayValue(s) + (caretVisible() ? "|" : " ") : hex(color);
                LiteText.middleRight(g, LiteText.Face.TEXT, text, control.x() - 6, cy, 7F, editing ? p.accent() : p.ink2());
            }
            case TextSetting text -> drawTextSetting(g, control, text, controlHover);
            case KeySetting key -> {
                boolean capturing = this.interactions.isBinding(key);
                LiteControls.keyChip(g, control.right(), cy, capturing ? Lite.t("Press keys…", "按下按键…") : key.displayLabel(Translations.current()), capturing);
            }
            default -> LiteText.middleRight(g, LiteText.Face.TEXT, String.valueOf(s.get()), control.right(), cy, 7.5F, p.ink2());
        }

        if (modified && hoverAmount > 0.05F) {
            Rect reset = resetRect(row, s);
            try (var fade = Lite.fade(hoverAmount)) {
                LiteIcons.draw(g, LiteIcons.Icon.RESET, reset.x() + 1.5F, reset.y() + 1.5F, 10F, over(reset) ? p.accent() : p.ink3());
            }
        }
        hit(row, (button, x, y) -> clickSetting(row, s, x, y, button));
        if (s instanceof NumberSetting number) {
            wheel(new Rect(row.x(), row.y() + 20, row.w(), row.h() - 20), amount -> number.set(number.get() + (float) Math.signum(amount) * number.getStep()));
        } else if (s instanceof EnumSetting<?> choice && segmentedWidth(choice, row) > 0) {
            wheel(control, amount -> choice.step(amount > 0 ? -1 : 1));
        }
    }

    private boolean caretVisible() {
        return (Lite.since(this.openStart) % 1.0F) < 0.55F;
    }

    private String numberText(NumberSetting number) {
        if (this.interactions.isEditing(number)) return this.interactions.displayValue(number) + (caretVisible() ? "|" : " ");
        return String.format(Locale.ROOT, "%." + number.getDecimalPlaces() + "f", number.get());
    }

    private void drawNumber(GuiGraphicsExtractor g, Rect row, NumberSetting number, boolean hover) {
        LiteTheme.Palette p = LiteTheme.p();
        boolean editing = this.interactions.isEditing(number);
        LiteText.middleRight(g, LiteText.Face.TEXT, numberText(number), row.right() - 12, row.y() + 10F, 7.5F, editing ? p.accent() : p.ink2());
        float range = number.getMax() - number.getMin();
        float fraction = range <= 0F ? 0F : (number.get() - number.getMin()) / range;
        fraction = animate(number, fraction, 22F);
        int ticks = number.getStep() > 0F ? Math.round(range / number.getStep()) : 0;
        LiteControls.slider(g, row.x() + 18, row.y() + (this.settings.compact ? 26 : 30), row.w() - 36, fraction, ticks, hover);
    }

    private void drawChoice(GuiGraphicsExtractor g, Rect row, EnumSetting<?> choice, Rect control, boolean hover) {
        LiteTheme.Palette p = LiteTheme.p();
        if (segmentedWidth(choice, row) > 0) {
            List<String> labels = choice.getOptions().stream().map(Translations.current()::option).toList();
            float position = animate(choice, choice.index(), 18F);
            int hovered = hover ? Math.min(labels.size() - 1, (int) ((this.mx - control.x()) / (control.w() / (float) labels.size()))) : -1;
            LiteControls.segmented(g, control.x(), control.y(), control.w(), control.h(), labels, position, hovered);
            return;
        }
        if (hover) LiteShapes.fill(g, control.x(), control.y(), control.w(), control.h(), 6F, p.wash(0.08F));
        String text = LiteText.fit(LiteText.Face.TEXT, Translations.current().option(choice.get()), 7.5F, control.w() - 20F);
        LiteText.middle(g, LiteText.Face.TEXT, text, control.x() + 6, control.cy(), 7.5F, p.accent());
        LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_UP_DOWN, control.right() - 8, control.cy(), 9F, p.accent());
    }

    private void drawTextSetting(GuiGraphicsExtractor g, Rect r, TextSetting text, boolean hover) {
        LiteTheme.Palette p = LiteTheme.p();
        boolean editing = this.interactions.isEditing(text);
        LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), 6F, editing ? p.fill2() : hover ? p.fill2() : p.fill());
        if (editing) LiteShapes.ring(g, r.x() - 1, r.y() - 1, r.w() + 2, r.h() + 2, 7F, 3, p.wash(0.6F));
        String value = editing ? this.interactions.displayValue(text) : text.get();
        float room = r.w() - 12;
        clip(new Rect(r.x() + 2, r.y(), r.w() - 4, r.h()));
        try {
            if (value.isEmpty() && !editing) {
                LiteText.middleRight(g, LiteText.Face.TEXT, Lite.t("Empty", "空"), r.right() - 6, r.cy(), 7.5F, p.ink3());
            } else if (editing) {
                String shown = value;
                while (shown.length() > 1 && LiteText.width(LiteText.Face.TEXT, shown, 7.5F) > room) shown = shown.substring(1);
                float w = LiteText.width(LiteText.Face.TEXT, shown, 7.5F);
                LiteText.middle(g, LiteText.Face.TEXT, shown, r.x() + 6, r.cy(), 7.5F, p.ink());
                if (caretVisible()) LiteShapes.fill(g, Math.round(r.x() + 6 + w + 0.5F), r.y() + 4, 1, r.h() - 8, 0, p.accent());
            } else {
                LiteText.middleRight(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, value, 7.5F, room), r.right() - 6, r.cy(), 7.5F, p.ink2());
            }
        } finally {
            unclip();
        }
    }

    private static String hex(ColorSetting color) {
        int value = color.get();
        return color.isAlphaEnabled() ? String.format(Locale.ROOT, "#%08X", value) : String.format(Locale.ROOT, "#%06X", value & 0xFFFFFF);
    }

    private void clickSetting(Rect row, Setting<?> s, double mx, double my, int button) {
        if (button != 0) return;
        if (changed(s) && resetRect(row, s).contains(mx, my)) {
            s.reset();
            return;
        }
        Rect control = controlRect(row, s);
        if (SettingEditor.forSetting(s) != null) {
            this.interactions.handleSettingClick(s, (int) mx, 0, 0);
            return;
        }
        switch (s) {
            case BooleanSetting flag -> flag.toggle();
            case NumberSetting number -> {
                int left = row.x() + 18, right = row.right() - 18;
                if (my >= row.y() + 20) {
                    this.interactions.handleSettingClick(number, (int) mx, left, right);
                } else if (mx >= row.right() - 70) {
                    this.interactions.startEditing(number, String.format(Locale.ROOT, "%." + number.getDecimalPlaces() + "f", number.get()));
                }
            }
            case EnumSetting<?> choice -> {
                if (segmentedWidth(choice, row) > 0) {
                    if (control.contains(mx, my)) {
                        int n = choice.getOptions().size();
                        choice.setIndex(Math.min(n - 1, (int) ((mx - control.x()) / (control.w() / (float) n))));
                    }
                } else {
                    List<String> labels = choice.getOptions().stream().map(Translations.current()::option).toList();
                    menu(control, labels, choice.index(), choice::setIndex);
                }
            }
            case ColorSetting color -> {
                if (control.contains(mx, my)) {
                    int x = Math.min(this.width - 6 - SWATCH_W, Math.max(6, control.right() - SWATCH_W));
                    int y = control.bottom() + 4;
                    if (y + SWATCH_H > this.height - 6) y = Math.max(6, control.y() - SWATCH_H - 4);
                    this.popover = new Popover(x, y, SWATCH_W, SWATCH_H, System.nanoTime(), List.of(), -1, null, color, 1);
                } else if (mx >= control.x() - 50) {
                    this.interactions.handleSettingClick(color, (int) mx, 0, 0);
                }
            }
            case TextSetting text -> {
                if (control.contains(mx, my)) this.interactions.handleSettingClick(text, (int) mx, 0, 0);
            }
            case KeySetting key -> this.interactions.startBind(key);
            default -> {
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
    private static final int SWATCH_W = 10 * SWATCH + 9 * 2 + 16;
    private static final int SWATCH_H = 4 * SWATCH + 3 * 2 + 16;

    private void drawPopover(GuiGraphicsExtractor g) {
        Popover p = this.popover;
        if (p == null) return;
        LiteTheme.Palette pal = LiteTheme.p();
        float t = this.settings.animations ? Lite.springOut(Lite.since(p.start), 0.2F) : 1F;
        float a = this.settings.animations ? Lite.easeOut(Lite.since(p.start) / 0.14F) : 1F;
        g.pose().pushMatrix();
        try (var fade = Lite.fade(a)) {
            float ox = p.x + p.w, oy = p.y;
            g.pose().translate(ox, oy);
            g.pose().scale(0.9F + 0.1F * t, 0.9F + 0.1F * t);
            g.pose().translate(-ox, -oy);
            LiteShapes.shadow(g, p.x, p.y, p.w, p.h, 12F, 14F, 8, 0x33000000);
            LiteShapes.fill(g, p.x, p.y, p.w, p.h, 12F, pal.dark() ? 0xF7303036 : 0xF7FCFCFD);
            LiteGlass.edge(g, p.x, p.y, p.w, p.h, 12F);
            if (p.color != null) {
                for (int i = 0; i < SWATCHES.length; i++) {
                    Rect r = swatch(p, i);
                    boolean chosen = (p.color.get() & 0xFFFFFF) == (SWATCHES[i] & 0xFFFFFF);
                    int grow = r.contains(this.mx, this.my) ? 1 : 0;
                    LiteShapes.fill(g, r.x() - grow, r.y() - grow, r.w() + grow * 2, r.h() + grow * 2, 4F, SWATCHES[i]);
                    LiteShapes.ring(g, r.x() - grow, r.y() - grow, r.w() + grow * 2, r.h() + grow * 2, 4F, 1, 0x1F000000);
                    if (chosen) LiteShapes.ring(g, r.x() - 2, r.y() - 2, r.w() + 4, r.h() + 4, 5F, 4, pal.accent());
                }
            } else {
                for (int i = 0; i < p.items.size(); i++) {
                    Rect r = popItem(p, i);
                    boolean chosen = i == p.selected;
                    if (r.contains(this.mx, this.my)) LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), 6F, pal.fill2());
                    if (chosen) LiteIcons.centered(g, LiteIcons.Icon.CHECK, r.x() + 9, r.cy(), 9F, pal.accent());
                    String item = LiteText.fit(LiteText.Face.TEXT, p.items.get(i), 7.5F, r.w() - 24);
                    LiteText.middle(g, LiteText.Face.TEXT, item, r.x() + 19, r.cy(), 7.5F, chosen ? pal.accent() : pal.ink());
                }
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    private static Rect popItem(Popover p, int i) {
        int rows = (p.items.size() + p.columns - 1) / p.columns;
        int colW = (p.w - 8) / p.columns;
        int col = i / rows, row = i % rows;
        return new Rect(p.x + 4 + col * colW, p.y + 4 + row * POP_ITEM_H, colW, POP_ITEM_H);
    }

    private static Rect swatch(Popover p, int i) {
        int col = i % 10, row = i / 10;
        return new Rect(p.x + 8 + col * (SWATCH + 2), p.y + 8 + row * (SWATCH + 2), SWATCH, SWATCH);
    }

    /** A click with a pop-up open: inside picks, outside closes it. Returns whether the click is used up. */
    private boolean clickPopover(double mx, double my) {
        Popover p = this.popover;
        if (p == null) return false;
        if (!p.contains(mx, my)) {
            this.popover = null;
            return true;
        }
        if (p.color != null) {
            for (int i = 0; i < SWATCHES.length; i++) {
                if (swatch(p, i).contains(mx, my)) {
                    int alpha = p.color.isAlphaEnabled() ? p.color.get() & 0xFF000000 : 0xFF000000;
                    p.color.set(alpha | SWATCHES[i] & 0xFFFFFF);
                    this.popover = null;
                    return true;
                }
            }
        } else {
            for (int i = 0; i < p.items.size(); i++) {
                if (popItem(p, i).contains(mx, my)) {
                    this.popover = null;
                    if (p.pick != null) p.pick.accept(i);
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
        double x = e.x(), y = e.y();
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
        if (this.popover != null && clickPopover(x, y)) return true;
        this.focused = null;
        for (int i = this.lastHits.size() - 1; i >= 0; i--) {
            Hit hit = this.lastHits.get(i);
            if (hit.r.contains(x, y)) {
                hit.a.click(button, x, y);
                return true;
            }
        }
        return super.mouseClicked(e, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (this.drag != null) {
            this.drag.accept(e.x());
            return true;
        }
        if (this.interactions.mouseDragged(e)) return true;
        return super.mouseDragged(e, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        this.drag = null;
        this.interactions.mouseReleased();
        return super.mouseReleased(e);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double sx, double sy) {
        if (this.popover != null) return true;
        for (int i = this.lastWheels.size() - 1; i >= 0; i--) {
            Wheel wheel = this.lastWheels.get(i);
            if (wheel.r.contains(x, y)) {
                wheel.onScroll.accept(sy);
                return true;
            }
        }
        for (int i = this.lastAreas.size() - 1; i >= 0; i--) {
            Area area = this.lastAreas.get(i);
            if (!area.r.contains(x, y)) continue;
            Scroll s = scrollState(area.key);
            if (s.max <= 0F) continue;
            s.restore = -1F;
            s.target = Math.clamp(s.target - (float) sy * 26F, 0F, s.max);
            s.last = System.nanoTime();
            return true;
        }
        return super.mouseScrolled(x, y, sx, sy);
    }

    @Override
    public boolean charTyped(CharacterEvent e) {
        if (this.interactions.charTyped(e)) return true;
        if (this.focused != null) return this.focused.charTyped(e);
        if (!e.isAllowedChatCharacter() || !this.settings.typeToSearch) return super.charTyped(e);
        String typed = e.codepointAsString();
        if (typed.isBlank() || this.view == View.MUSIC || this.view == View.ACCOUNTS || this.view == View.PROFILES || this.view == View.SETTINGS) {
            return super.charTyped(e);
        }
        // Typing on home or a module list searches every module.
        focus(this.search);
        this.popover = null;
        return this.search.charTyped(e);
    }

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (this.interactions.keyPressed(e)) return true;
        if (this.popover != null && e.isEscape()) {
            this.popover = null;
            return true;
        }
        if (this.focused != null) {
            LiteField field = this.focused;
            if (field.keyPressed(e, () -> this.focused = null)) {
                if (field == this.search && e.isEscape()) {
                    this.search.set("");
                    resetScroll(listKey());
                }
                return true;
            }
            // Other keys (arrows, tab) fall through while a field has focus, but don't type into the page.
        }
        if (e.isEscape()) {
            if (this.view == View.MUSIC && this.music.escape() || this.view == View.ACCOUNTS && this.accounts.escape()) {
                return true;
            } else if (this.view == View.MODULES && this.narrowDetail && content(window()).w() - 24 < 450) {
                this.narrowDetail = false;
            } else if (!this.search.text.isEmpty()) {
                this.search.set("");
                resetScroll(listKey());
            } else if (!beginClose()) {
                finish();
            }
            return true;
        }
        if (this.parent == null && (e.key() == GLFW.GLFW_KEY_F && e.hasControlDown() || e.key() == GLFW.GLFW_KEY_SLASH && this.focused == null)) {
            if (this.view != View.MODULES) goTo(View.MODULES);
            focus(this.search);
            return true;
        }
        if (this.focused == null && this.settings.arrowKeys && this.view == View.MODULES) {
            List<ModuleCategory> tabs = tabs();
            int index = tabs.indexOf(this.category);
            switch (e.key()) {
                case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT -> {
                    if (index >= 0 && !tabs.isEmpty() && !searching()) {
                        openCategory(tabs.get(Math.floorMod(index + (e.key() == GLFW.GLFW_KEY_LEFT ? -1 : 1), tabs.size())));
                    }
                    return true;
                }
                case GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN -> {
                    List<Module> list = listed();
                    if (!list.isEmpty()) {
                        int at = this.selected == null ? -1 : list.indexOf(this.selected);
                        int next = Math.clamp(at + (e.key() == GLFW.GLFW_KEY_UP ? -1 : 1), 0, list.size() - 1);
                        this.selected = list.get(next);
                    }
                    return true;
                }
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER, GLFW.GLFW_KEY_SPACE -> {
                    if (this.selected != null) this.selected.toggle();
                    return true;
                }
                default -> {
                }
            }
        }
        if (this.focused == null) {
            LitePage page = switch (this.view) {
                case HOME -> this.home;
                case PROFILES -> this.profiles;
                case SETTINGS -> this.settingsPage;
                case MUSIC -> this.music;
                case ACCOUNTS -> this.accounts;
                default -> null;
            };
            if (page != null && page.keyPressed(e)) return true;
        }
        return super.keyPressed(e);
    }

    @Override
    public boolean beginClose() {
        if (this.closeStart == 0L) this.closeStart = System.nanoTime();
        return true;
    }

    @Override
    public void onClose() {
        if (!beginClose()) finish();
    }

    @Override
    public void tick() {
        super.tick();
        if (this.closeStart != 0L && Lite.since(this.closeStart) >= CLOSE_SECONDS) {
            this.closeStart = 0L;
            finish();
        }
    }

    @Override
    public void removed() {
        saveNavigation();
        this.focused = null;
        this.drag = null;
        this.interactions.mouseReleased();
        // The profile in use keeps what changed while the window was open, as a new version.
        ProfileStore store = Client.getInstance().getProfileStore();
        if (this.parent == null && !this.settings.profile.isBlank() && store.exists(this.settings.profile)) {
            store.save(this.settings.profile, Lite.t("Saved when the ClickGUI closed", "关闭 ClickGUI 时自动保存"));
        }
        Client.getInstance().saveConfig();
        super.removed();
    }

    /**
     * {@code -Dsigma.debug.modernPreviewView}: {@code CATEGORY:RENDER}, {@code DETAIL:KillAura}, {@code SEARCH:text},
     * or {@code PAGE:HOME|PROFILES|SETTINGS|MUSIC} (and {@code SETTINGS:Appearance} for a settings section).
     */
    public void debugPreview(String view) {
        String[] parts = view.split(":", 2);
        if (parts.length != 2) return;
        String arg = parts[1].trim();
        switch (parts[0].trim().toUpperCase(Locale.ROOT)) {
            case "CATEGORY" -> {
                for (ModuleCategory candidate : ModuleCategory.values()) {
                    if (candidate.name().equalsIgnoreCase(arg)) openCategory(candidate);
                }
            }
            case "DETAIL" -> this.modules.all().stream()
                .filter(m -> m.getName().equalsIgnoreCase(arg))
                .findFirst()
                .ifPresent(this::openModule);
            case "SEARCH" -> {
                goTo(View.MODULES);
                this.search.set(parts[1]);
            }
            case "PAGE" -> {
                for (View candidate : View.values()) if (candidate.name().equalsIgnoreCase(arg)) goTo(candidate);
            }
            case "SETTINGS" -> {
                goTo(View.SETTINGS);
                this.settingsPage.select(arg);
            }
            default -> {
            }
        }
    }
}
