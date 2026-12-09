package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.event.EventTarget;
import com.mentalfrostbyte.jello.event.impl.client.EventModuleToggle;
import com.mentalfrostbyte.jello.gui.ArrayListMotion;
import com.mentalfrostbyte.jello.gui.ModuleStyleFilter;
import com.mentalfrostbyte.jello.gui.legacy.LegacyKeys;
import com.mentalfrostbyte.jello.gui.modern.ModernHud;
import com.mentalfrostbyte.jello.lang.Translations;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.module.impl.gui.Keyboard;
import com.mentalfrostbyte.jello.module.impl.gui.ModuleArrayList;
import com.mentalfrostbyte.jello.module.impl.gui.PotionStatus;
import com.mentalfrostbyte.jello.module.impl.gui.TabGui;
import com.mentalfrostbyte.jello.module.impl.gui.TargetHud;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffectUtil;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelPart;
import org.jspecify.annotations.Nullable;

/**
 * SigmaModern Lite's in-game HUD: light glass over the world, in the manner of iOS 26's floating controls.
 *
 * <ul>
 *   <li>Top left: the wordmark with the time, then the TabGUI as two glass lists, then the keys.</li>
 *   <li>Top right (or the ArrayList's corner): the enabled modules form a joined glass list. Each row fits its name, optional suffix and category dot.</li>
 *   <li>A banner drops from the top centre, like an iOS notification, when a key switches a module.</li>
 *   <li>The hotbar is a clear glass capsule with a white lens over the chosen slot; the target card sits beside the
 *       crosshair; effects are capsules in the free right-hand corner.</li>
 * </ul>
 *
 * <p>The modules keep the policy (which corner, which order, how solid, whether to blur); the drawing is all here,
 * called from {@code Hud}. Render-thread state only.</p>
 */
public final class LiteHud {
    private static final int MARGIN = 6;
    private static final int GAP = 4;
    private static final TabGui.Layout TAB_LAYOUT = new TabGui.Layout(List.of(ModuleCategory.values()), false, ModuleStyleFilter.SHARED);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");

    private static final ArrayListMotion<Module> LIST_MOTION = new ArrayListMotion<>();
    private static final LiteListContour.Cache LIST_CONTOUR = new LiteListContour.Cache();
    private static final Map<Holder<MobEffect>, Line> EFFECTS = new java.util.HashMap<>();
    private static final Lite.Spring HOTBAR = new Lite.Spring(420F, 34F);
    private static final Lite.Spring TAB_CATEGORY = new Lite.Spring(380F, 32F);
    private static final Lite.Spring TAB_MODULE = new Lite.Spring(380F, 32F);
    private static long lastFrame;
    private static long hotbarFrame;
    private static float dt;
    private static float tabOpen;
    private static final float[] KEY_PRESS = new float[6];

    // Target card.
    private static @Nullable LivingEntity shownTarget;
    private static float targetAppear;
    private static float targetHealth;
    private static float targetAbsorb;
    private static String targetName = "";
    private static @Nullable Identifier targetSkin;
    private static boolean targetHat;
    private static float targetMax = 20F;
    private static float targetCurrent;
    private static double targetDistance;

    // Toggle banner.
    private static @Nullable Module bannerModule;
    private static boolean bannerOn;
    private static long bannerAt;
    private static final float BANNER_HOLD = 1.5F;

    private LiteHud() {}

    public static boolean isActive() {
        return Lite.active();
    }

    /** Whether vanilla's effect icons give way to Lite's effect capsules; asked by {@code Hud.extractEffects}. */
    public static boolean replacesEffectIcons() {
        return isActive() && Modules.enabled(PotionStatus.class) != null;
    }

    /** Called from {@code Hud} after the vanilla HUD and the modules' overlays; drawn in the ClickGUI's chosen theme. */
    public static void render(GuiGraphicsExtractor g) {
        try (var theme = LiteTheme.use(LiteTheme.hud())) {
            draw(g);
        }
    }

    /** A faint fill or line for HUD glass: dark on Light and Liquid Glass, white on Dark, at the same strength. */
    static int shade(int argb) {
        if (!LiteTheme.p().dark()) return argb;
        float alpha = (argb >>> 24) / 255F;
        return Lite.withAlpha(0xFFFFFF, Math.min(1F, alpha * 1.6F));
    }

    private static void draw(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !isActive()) {
            reset();
            return;
        }
        if (mc.gui.screen() instanceof LevelLoadingScreen loading && !loading.isWorldTransition()) return;
        long now = System.nanoTime();
        dt = lastFrame == 0L || now - lastFrame > 250_000_000L ? 0F : (now - lastFrame) / 1_000_000_000F;
        lastFrame = now;
        if (mc.gui.hud.isHidden()) {
            reset();
            return;
        }

        boolean debug = ModernHud.debugShowing();
        boolean free = mc.gui.screen() == null;
        int left = MARGIN;
        if (!debug) {
            left = wordmark(g, mc) + GAP + 2;
            TabGui tab = Modules.enabled(TabGui.class);
            if (tab != null) left = tabGui(g, tab, left, free) + GAP + 2;
            Keyboard keyboard = Modules.enabled(Keyboard.class);
            if (keyboard != null) left = keys(g, mc, keyboard, left) + GAP + 2;
        }

        int rightTop = Math.max(MARGIN, Math.max(ModernHud.debugBottom(false) + GAP, replacesEffectIcons() ? 0 : ModernHud.effectIconsBottom(mc) + GAP));
        ModuleArrayList list = Modules.enabled(ModuleArrayList.class);
        int listBottom = rightTop;
        if (list == null) {
            LIST_MOTION.clear();
        } else {
            int leftTop = debug ? Math.max(MARGIN, ModernHud.debugBottom(true) + GAP) : left;
            listBottom = arrayList(g, list, leftTop, rightTop, now);
        }
        PotionStatus status = Modules.enabled(PotionStatus.class);
        if (status != null) {
            boolean listBottomRight = list != null && list.getPosition() == ModuleArrayList.Corner.BOTTOM_RIGHT;
            boolean listTopRight = list != null && list.getPosition() == ModuleArrayList.Corner.TOP_RIGHT;
            int top = listTopRight && listBottom > rightTop ? listBottom + GAP + 4 : rightTop;
            effects(g, mc, status, top, !listBottomRight);
        } else {
            EFFECTS.clear();
        }

        TargetHud target = Modules.enabled(TargetHud.class);
        if (target != null) targetCard(g, mc, target);
        else shownTarget = null;

        LiteMusicHud.render(g, dt);
        banner(g);
    }

    private static void reset() {
        LIST_MOTION.clear();
        EFFECTS.clear();
        shownTarget = null;
        targetAppear = 0F;
    }

    // --- wordmark ---------------------------------------------------------------------------------------------

    /** Returns where it ends, downwards. */
    private static int wordmark(GuiGraphicsExtractor g, Minecraft mc) {
        String time = LocalTime.now().format(CLOCK);
        float size = 7.5F;
        float nameW = LiteText.width(LiteText.Face.TITLE, Client.NAME, size);
        float liteW = LiteText.width(LiteText.Face.LIGHT, "Lite", size);
        float timeW = LiteText.width(LiteText.Face.TEXT, time, 7F);
        int h = 17, mark = 11;
        int w = Math.round(3 + mark + 5 + nameW + 3 + liteW + 7 + 1 + 6 + timeW + 8);
        int x = MARGIN, y = MARGIN;
        LiteGlass.hud(g, x, y, w, h, h, 0.62F, 1F);
        int mx = x + 3, my = y + (h - mark) / 2;
        LiteShapes.gradient(g, mx, my, mark, mark, mark, 0xFF3A3A3F, 0xFF161618);
        LiteIcons.centered(g, LiteIcons.Icon.SIGMA, mx + mark / 2F, my + mark / 2F, mark * 0.7F, 0xFFFFFFFF);
        float cy = y + h / 2F;
        float tx = mx + mark + 5;
        LiteText.middle(g, LiteText.Face.TITLE, Client.NAME, tx, cy, size, LiteTheme.p().ink());
        tx += nameW + 3;
        LiteText.middle(g, LiteText.Face.LIGHT, "Lite", tx, cy, size, LiteTheme.p().ink2());
        tx += liteW + 7;
        g.fill(Math.round(tx), y + 5, Math.round(tx) + 1, y + h - 5, Lite.a(shade(0x1F000000)));
        tx += 7;
        LiteText.middle(g, LiteText.Face.TEXT, time, tx, cy, 7F, LiteTheme.p().ink2());
        return y + h;
    }

    // --- TabGUI -----------------------------------------------------------------------------------------------

    private static final int TAB_ROW = 15;
    private static final int TAB_W = 92;
    private static final int TAB_MODULE_W = 112;

    /** Returns where the category list ends. */
    private static int tabGui(GuiGraphicsExtractor g, TabGui tab, int top, boolean interactive) {
        tab.showLayout(TAB_LAYOUT, interactive);
        List<ModuleCategory> categories = tab.categories();
        if (categories.isEmpty()) return top - GAP - 2;
        int selected = Math.floorMod(tab.selectedCategory(), categories.size());
        float frost = 0.5F + 0.4F * tab.getBackground();
        int x = MARGIN, h = categories.size() * TAB_ROW + 6;
        LiteGlass.hud(g, x, top, TAB_W, h, 11F, frost, 1F);
        float lens = TAB_CATEGORY.update(top + 3 + selected * TAB_ROW, dt);
        LiteGlass.lens(g, x + 3, Math.round(lens), TAB_W - 6, TAB_ROW, 8F, tab.isOpen() ? shade(0x14000000) : 0x00000000);
        for (int i = 0; i < categories.size(); i++) {
            ModuleCategory category = categories.get(i);
            float cy = top + 3 + i * TAB_ROW + TAB_ROW / 2F;
            int tile = 10;
            int color = Lite.categoryColor(category);
            LiteShapes.gradient(g, x + 7, Math.round(cy - tile / 2F), tile, tile, 3F, Lite.mix(color, 0xFFFFFFFF, 0.16F), color);
            LiteIcons.centered(g, LiteIcons.of(category), x + 7 + tile / 2F, cy, tile * 0.66F, 0xFFFFFFFF);
            LiteText.middle(g, LiteText.Face.TEXT, categoryName(category), x + 22, cy, 7F, i == selected ? LiteTheme.p().ink() : LiteTheme.p().ink2());
        }

        tabOpen = Lite.approach(tabOpen, tab.isOpen() ? 1F : 0F, dt, 18F);
        if (tabOpen > 0.01F) {
            List<Module> modules = tab.modules(categories.get(selected));
            if (!modules.isEmpty()) {
                int module = Math.floorMod(tab.selectedModule(), modules.size());
                int maxRows = 12;
                int first = Math.max(0, Math.min(module - maxRows / 2, modules.size() - maxRows));
                int rows = Math.min(maxRows, modules.size());
                int mh = rows * TAB_ROW + 6;
                int mx = x + TAB_W + 4;
                int my = Math.round(Math.min(lens - 3, top + h - mh));
                my = Math.max(top, my);
                try (var fade = Lite.fade(tabOpen)) {
                    g.pose().pushMatrix();
                    try {
                        g.pose().translate((1F - tabOpen) * -8F, 0F);
                        LiteGlass.hud(g, mx, my, TAB_MODULE_W, mh, 11F, frost, 1F);
                        float moduleLens = TAB_MODULE.update(my + 3 + (module - first) * TAB_ROW, dt);
                        LiteGlass.lens(g, mx + 3, Math.round(moduleLens), TAB_MODULE_W - 6, TAB_ROW, 8F, 0);
                        for (int i = 0; i < rows; i++) {
                            Module m = modules.get(first + i);
                            float cy = my + 3 + i * TAB_ROW + TAB_ROW / 2F;
                            if (m.isEnabled()) LiteShapes.circle(g, mx + 8, Math.round(cy - 2), 4, Lite.GREEN);
                            int right = mx + TAB_MODULE_W - 7;
                            if (tab.showsKeybinds() && m.getKeybind().isBound()) {
                                String key = LegacyKeys.name(m.getKeybind());
                                LiteText.middleRight(g, LiteText.Face.TEXT, key, right, cy, 6F, LiteTheme.p().ink3());
                                right -= Math.round(LiteText.width(LiteText.Face.TEXT, key, 6F)) + 5;
                            }
                            String name = LiteText.fit(LiteText.Face.TEXT, label(m.getName()), 7F, right - (mx + 16));
                            LiteText.middle(g, LiteText.Face.TEXT, name, mx + 16, cy, 7F, m.isEnabled() ? LiteTheme.p().ink() : LiteTheme.p().ink2());
                        }
                    } finally {
                        g.pose().popMatrix();
                    }
                }
            }
        } else {
            TAB_MODULE.snap(top + 3 + selected * TAB_ROW);
        }
        return top + h;
    }

    // --- keys -------------------------------------------------------------------------------------------------

    private static int keys(GuiGraphicsExtractor g, Minecraft mc, Keyboard keyboard, int top) {
        var options = mc.options;
        float scale = keyboard.getScale();
        float frost = 0.3F + 0.6F * keyboard.getBackground();
        int key = 18, gap = 3;
        int height = 2 * key + gap;
        g.pose().pushMatrix();
        try {
            g.pose().translate(MARGIN, top);
            g.pose().scale(scale, scale);
            int row = 3 * key + 2 * gap;
            keycap(g, 0, options.keyUp, "W", key + gap, 0, key, key, frost);
            keycap(g, 1, options.keyLeft, "A", 0, key + gap, key, key, frost);
            keycap(g, 2, options.keyDown, "S", key + gap, key + gap, key, key, frost);
            keycap(g, 3, options.keyRight, "D", (key + gap) * 2, key + gap, key, key, frost);
            if (keyboard.showsMouseButtons()) {
                int w = (row - gap) / 2, h = keyboard.showsCps() ? 22 : key;
                int y = (key + gap) * 2;
                height = y + h;
                mouseKey(g, 4, mc.mouseHandler.isLeftPressed(), Translations.current().get("hud.keyboard.left_button"), 0, y, w, h, frost, keyboard.showsCps(), mc.mouseHandler.sigma$leftCps());
                mouseKey(g, 5, mc.mouseHandler.isRightPressed(), Translations.current().get("hud.keyboard.right_button"), w + gap, y, w, h, frost, keyboard.showsCps(), mc.mouseHandler.sigma$rightCps());
            }
        } finally {
            g.pose().popMatrix();
        }
        return top + Math.round(height * scale);
    }

    private static float press(int index, boolean down) {
        KEY_PRESS[index] = Lite.approach(KEY_PRESS[index], down ? 1F : 0F, dt, down ? 40F : 14F);
        return KEY_PRESS[index];
    }

    private static void keycap(GuiGraphicsExtractor g, int index, KeyMapping mapping, String label, int x, int y, int w, int h, float frost) {
        float p = press(index, mapping.isDown());
        capsuleKey(g, x, y, w, h, frost, p);
        LiteText.middleCentered(g, LiteText.Face.TEXT, label, x + w / 2F, y + h / 2F, 7F, Lite.mix(LiteTheme.p().ink(), Lite.BLUE, p));
    }

    private static void mouseKey(GuiGraphicsExtractor g, int index, boolean down, String label, int x, int y, int w, int h,
                                 float frost, boolean cps, int value) {
        float p = press(index, down);
        capsuleKey(g, x, y, w, h, frost, p);
        int color = Lite.mix(LiteTheme.p().ink(), Lite.BLUE, p);
        if (cps) {
            LiteText.middleCentered(g, LiteText.Face.TEXT, label, x + w / 2F, y + 7.5F, 6.5F, color);
            LiteText.middleCentered(g, LiteText.Face.LIGHT, Translations.current().get("hud.keyboard.cps", value), x + w / 2F, y + 15.5F, 5.5F, LiteTheme.p().ink2());
        } else {
            LiteText.middleCentered(g, LiteText.Face.TEXT, label, x + w / 2F, y + h / 2F, 6.5F, color);
        }
    }

    private static void capsuleKey(GuiGraphicsExtractor g, int x, int y, int w, int h, float frost, float press) {
        float shrink = press * 0.6F;
        g.pose().pushMatrix();
        try {
            float cx = x + w / 2F, cy = y + h / 2F;
            float s = 1F - 0.06F * press;
            g.pose().translate(cx, cy);
            g.pose().scale(s, s);
            g.pose().translate(-cx, -cy);
            LiteGlass.hud(g, x, y, w, h, 6F, Lite.clamp01(frost + 0.45F * press), 1F);
            if (shrink > 0.01F) LiteShapes.ring(g, x, y, w, h, 6F, 2, Lite.withAlpha(Lite.BLUE, 0.45F * press));
        } finally {
            g.pose().popMatrix();
        }
    }

    // --- ArrayList --------------------------------------------------------------------------------------------

    private record ListLabel(String name, @Nullable String suffix, float suffixX, float width) {
        static ListLabel measure(Module module, ModuleArrayList list, float size) {
            String name = label(module.getName());
            String mode = list.stuffOf(module);
            String suffix = mode == null ? null : Translations.current().option(mode);
            float nameEnd = 15F + LiteText.width(LiteText.Face.TEXT, name, size);
            float suffixX = nameEnd + size * 0.45F;
            float end = suffix == null ? nameEnd : suffixX + LiteText.width(LiteText.Face.LIGHT, suffix, size);
            return new ListLabel(name, suffix, suffixX, end + 7F);
        }
    }

    /** Draws one glass surface for all rows. Its bottom edge also bounds the right-hand effects stack. */
    private static int arrayList(GuiGraphicsExtractor g, ModuleArrayList list, int leftTop, int rightTop, long now) {
        float size = list.getFontSize() * 0.68F;
        int rowHeight = Math.round(size + 8F) + list.getSpacing();
        var modules = Client.getInstance().getModuleManager().all();
        var labels = new IdentityHashMap<Module, ListLabel>();
        Function<Module, ListLabel> measure = m -> ListLabel.measure(m, list, size);
        Function<Module, ListLabel> labelOf = m -> labels.computeIfAbsent(m, measure);
        var order = list.<Module>rowOrder(m -> labelOf.apply(m).name, m -> labelOf.apply(m).width);
        var active = list.listed(modules, order).stream().filter(LiteModules::shows).toList();
        var rows = LIST_MOTION.update(active, order, now, list.isAnimated());
        if (rows.isEmpty()) return rightTop;

        var corner = list.getPosition();
        boolean right = corner.isRight();
        float[] widths = new float[rows.size()];
        float[] bottoms = new float[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            ListLabel label = labelOf.apply(row.entry());
            widths[i] = label.width;
            bottoms[i] = (row.offset() + row.height()) * rowHeight;
        }
        float height = bottoms[bottoms.length - 1];
        if (height < 1F) return rightTop;
        float glassAlpha = LiteListWidths.animate(widths, rows, rowHeight);
        var contour = LIST_CONTOUR.get(widths, bottoms, right, rowHeight * 0.5F);
        float width = contour.width();
        int top = corner == ModuleArrayList.Corner.TOP_LEFT ? leftTop : rightTop;
        int bottom = g.guiHeight() - MARGIN - (corner.isBottom() ? 24 : 0);
        if (corner.isBottom()) top = MARGIN;
        float fit = Math.min(1F, Math.min((g.guiWidth() - 2F * MARGIN) / width, (bottom - top) / height));
        if (fit <= 0F) return rightTop;
        float x = right ? g.guiWidth() - MARGIN - width * fit : MARGIN;
        float y = corner.isBottom() ? bottom - height * fit : top;

        g.pose().pushMatrix();
        try {
            g.pose().translate(x, y);
            g.pose().scale(fit, fit);
            try (var fade = Lite.fade(glassAlpha)) {
                LiteListGlass.draw(g, contour, 0.42F + 0.5F * list.getBackground(),
                        list.hasBlur() ? list.getBlurStrength() : 0F);
            }
            for (int i = 0; i < rows.size(); i++) {
                var row = rows.get(i);
                if (row.alpha() <= 0F) continue;
                float rowX = right ? width - widths[i] : 0F;
                drawListRow(g, row, labels.get(row.entry()), rowX, widths[i], rowHeight, size);
            }
        } finally {
            g.pose().popMatrix();
        }
        return (int) Math.ceil(y + height * fit);
    }

    private static void drawListRow(GuiGraphicsExtractor g, ArrayListMotion.Row<Module> row, ListLabel label,
                                    float x, float width, int rowHeight, float size) {
        float cy = rowHeight * 0.5F;
        g.pose().pushMatrix();
        try (var fade = Lite.fade(row.alpha())) {
            g.pose().translate(x, row.offset() * rowHeight);
            g.pose().scale(Math.min(1F, width / label.width), row.height());
            LiteShapes.circle(g, 6, Math.round(cy - 2.5F), 5, Lite.categoryColor(row.entry().getCategory()));
            LiteText.middle(g, LiteText.Face.TEXT, label.name, 15F, cy, size, LiteTheme.p().ink());
            if (label.suffix != null) {
                LiteText.middle(g, LiteText.Face.LIGHT, label.suffix, label.suffixX, cy, size, LiteTheme.p().ink2());
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    // --- effects ----------------------------------------------------------------------------------------------

    private static final class Line {
        float appear;
        float slot = -1F;
        boolean listed;
        String name = "";
        int color;
        float fraction = 1F;
        String time = "";
        @Nullable Identifier sprite;
        float blink = 1F;
        float span;
    }

    private static void effects(GuiGraphicsExtractor g, Minecraft mc, PotionStatus status, int top, boolean fromBottom) {
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        float tickrate = mc.level.tickRateManager().tickrate();
        List<MobEffectInstance> active = status.listed(mc.player.getActiveEffects(), LiteHud::entry);
        for (Line line : EFFECTS.values()) line.listed = false;
        for (int i = 0; i < active.size(); i++) {
            MobEffectInstance instance = active.get(i);
            Line line = EFFECTS.computeIfAbsent(instance.getEffect(), ignored -> new Line());
            line.listed = true;
            String level = PotionStatus.level(instance.getAmplifier());
            String name = instance.getEffect().value().getDisplayName().getString();
            line.name = status.showsLevel() && !level.isEmpty() ? name + " " + level : name;
            line.time = status.showsTime() ? MobEffectUtil.formatDuration(instance, 1.0F, tickrate).getString() : "";
            line.sprite = Hud.getMobEffectSprite(instance.getEffect());
            line.color = 0xFF000000 | instance.getEffect().value().getColor();
            float ticks = Math.max(0F, instance.getDuration() - partial);
            line.blink = status.blinksExpiring() ? PotionStatus.blink(ticks, instance.isInfiniteDuration()) : 1F;
            line.span = Math.max(line.span, ticks);
            line.fraction = instance.isInfiniteDuration() || line.span <= 0F ? 1F : Lite.clamp01(ticks / line.span);
            if (line.slot < 0F) line.slot = i;
            line.slot = Lite.approach(line.slot, i, dt, 14F);
        }
        Iterator<Line> it = EFFECTS.values().iterator();
        while (it.hasNext()) {
            Line line = it.next();
            line.appear = Lite.approach(line.appear, line.listed ? 1F : 0F, dt, line.listed ? 12F : 16F);
            if (!line.listed && line.appear < 0.02F) it.remove();
        }

        int w = 0;
        for (Line line : EFFECTS.values()) {
            w = Math.max(w, Math.round(26 + Math.max(LiteText.width(LiteText.Face.TEXT, line.name, 7F), LiteText.width(LiteText.Face.LIGHT, line.time, 6F)) + 10));
        }
        int h = line2(status) ? 24 : 18, gap = 3;
        float frost = 0.5F + 0.4F * status.getBackground();
        int screenW = g.guiWidth(), screenH = g.guiHeight();
        int x = screenW - MARGIN - w;
        List<Line> ordered = new ArrayList<>(EFFECTS.values());
        ordered.sort((a, b) -> Float.compare(a.slot, b.slot));
        for (Line line : ordered) {
            float a = Lite.easeOut(line.appear);
            if (a <= 0.01F) continue;
            int y = Math.round(fromBottom ? screenH - MARGIN - 24 - h - line.slot * (h + gap) : top + line.slot * (h + gap));
            g.pose().pushMatrix();
            try (var fade = Lite.fade(a)) {
                g.pose().translate((1F - a) * 14F, 0F);
                LiteGlass.hud(g, x, y, w, h, 9F, frost, 1F);
                int icon = 14;
                int ix = x + 5, iy = y + (h - icon) / 2;
                LiteShapes.fill(g, ix - 1, iy - 1, icon + 2, icon + 2, 5F, Lite.withAlpha(line.color, 0.18F));
                if (line.sprite != null) {
                    g.blitSprite(RenderPipelines.GUI_TEXTURED, line.sprite, ix, iy, icon, icon, ARGB.white(line.blink * Lite.groupAlpha()));
                }
                float tx = x + 24;
                if (line2(status) && !line.time.isEmpty()) {
                    LiteText.middle(g, LiteText.Face.TEXT, line.name, tx, y + 8.5F, 7F, LiteTheme.p().ink());
                    LiteText.middle(g, LiteText.Face.LIGHT, line.time, tx, y + 16.5F, 6F, LiteTheme.p().ink2());
                } else {
                    LiteText.middle(g, LiteText.Face.TEXT, line.name, tx, y + h / 2F, 7F, LiteTheme.p().ink());
                }
                if (status.hasDurationBar() && line.fraction < 0.999F) {
                    int barW = w - 30;
                    LiteShapes.fill(g, Math.round(tx), y + h - 4, barW, 2, 1F, shade(0x14000000));
                    LiteShapes.fill(g, Math.round(tx), y + h - 4, Math.max(2, Math.round(barW * line.fraction)), 2, 1F, line.color);
                }
            } finally {
                g.pose().popMatrix();
            }
        }
    }

    private static boolean line2(PotionStatus status) {
        return status.showsTime();
    }

    private static PotionStatus.Entry entry(MobEffectInstance instance) {
        MobEffect effect = instance.getEffect().value();
        return new PotionStatus.Entry(effect.getDisplayName().getString(), effect.getCategory(), instance.getDuration(),
            instance.isInfiniteDuration(), instance.isAmbient(), instance.showIcon());
    }

    // --- target card ------------------------------------------------------------------------------------------

    private static void targetCard(GuiGraphicsExtractor g, Minecraft mc, TargetHud options) {
        LivingEntity target = options.getTarget(false);
        if (target != null) {
            if (target != shownTarget) {
                shownTarget = target;
                targetHealth = -1F;
            }
            float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
            targetName = target.getDisplayName().getString();
            if (targetName.length() > 32) targetName = targetName.substring(0, 32);
            targetSkin = target instanceof AbstractClientPlayer player ? player.getSkin().body().texturePath() : null;
            targetHat = target instanceof AbstractClientPlayer player && player.isModelPartShown(PlayerModelPart.HAT);
            targetCurrent = target.getHealth();
            targetMax = Math.max(1F, target.getMaxHealth());
            float absorb = target.getAbsorptionAmount();
            float total = targetMax + absorb;
            float health = Lite.clamp01(targetCurrent / total);
            float absorbFraction = Lite.clamp01(absorb / total);
            if (targetHealth < 0F) {
                targetHealth = health;
                targetAbsorb = absorbFraction;
            }
            targetHealth = Lite.approach(targetHealth, health, dt, 10F);
            targetAbsorb = Lite.approach(targetAbsorb, absorbFraction, dt, 10F);
            targetDistance = mc.player.getPosition(partial).distanceTo(target.getPosition(partial));
        }
        targetAppear = Lite.approach(targetAppear, target != null ? 1F : 0F, dt, target != null ? 14F : 10F);
        if (targetAppear < 0.01F) {
            shownTarget = null;
            return;
        }

        int w = 132, h = 44;
        float scale = options.getScale();
        float cx = g.guiWidth() / 2F + 18F, cy = g.guiHeight() / 2F + 14F;
        float a = Lite.easeOut(targetAppear);
        g.pose().pushMatrix();
        try (var fade = Lite.fade(a)) {
            g.pose().translate(cx, cy);
            float s = scale * (0.92F + 0.08F * a);
            g.pose().scale(s, s);
            LiteGlass.hud(g, 0, 0, w, h, 13F, 0.55F + 0.4F * options.getBackground(), 1F);
            int face = 28;
            LiteShapes.fill(g, 7, 8, face + 2, face + 2, 7F, shade(0x14000000));
            if (targetSkin != null) {
                PlayerFaceExtractor.extractRenderState(g, targetSkin, 8, 9, face, targetHat, false, ARGB.white(Lite.groupAlpha()));
            } else {
                LiteShapes.gradient(g, 8, 9, face, face, 7F, 0xFFB9BAC1, 0xFF85868E);
                LiteIcons.centered(g, LiteIcons.Icon.PERSON, 8 + face / 2F, 9 + face / 2F, face * 0.6F, 0xFFFFFFFF);
            }
            int tx = 8 + face + 8;
            int room = w - tx - 8;
            LiteText.draw(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, targetName, 8F, room), tx, 9.5F, 8F, LiteTheme.p().ink());
            String hp = Translations.current().get("hud.target.health", formatHealth(targetCurrent));
            String dist = String.format(java.util.Locale.ROOT, "%.1f m", targetDistance);
            LiteText.middle(g, LiteText.Face.LIGHT, hp, tx, 24.5F, 6.5F, LiteTheme.p().ink2());
            LiteText.middleRight(g, LiteText.Face.LIGHT, dist, w - 8, 24.5F, 6.5F, LiteTheme.p().ink3());
            int barY = 31, barW = room;
            LiteShapes.fill(g, tx, barY, barW, 5, 3F, shade(0x1A000000));
            int healthW = Math.round(barW * targetHealth);
            if (healthW > 0) LiteShapes.fill(g, tx, barY, Math.max(5, healthW), 5, 3F, healthColor(targetHealth * (1F + targetAbsorb)));
            int absorbW = Math.round(barW * targetAbsorb);
            if (absorbW > 0) LiteShapes.fill(g, tx + healthW, barY, Math.max(3, absorbW), 5, 3F, Lite.YELLOW);
        } finally {
            g.pose().popMatrix();
        }
    }

    private static int healthColor(float fraction) {
        if (fraction > 0.5F) return Lite.GREEN;
        if (fraction > 0.25F) return Lite.ORANGE;
        return Lite.RED;
    }

    private static String formatHealth(float health) {
        float halves = Math.round(health * 2F) / 2F;
        return halves == Math.floor(halves) ? Integer.toString((int) halves) : String.format(java.util.Locale.ROOT, "%.1f", halves);
    }

    // --- hotbar -----------------------------------------------------------------------------------------------

    /** The hotbar's glass, called from {@code Hud.extractItemHotbar} in place of the vanilla strip. */
    public static void hotbarBackground(GuiGraphicsExtractor g, int screenCenter, int selectedSlot) {
        try (var theme = LiteTheme.use(LiteTheme.hud())) {
            hotbar(g, screenCenter, selectedSlot);
        }
    }

    private static void hotbar(GuiGraphicsExtractor g, int screenCenter, int selectedSlot) {
        int w = 182, h = 22;
        int x = screenCenter - w / 2, y = g.guiHeight() - h;
        long now = System.nanoTime();
        float step = hotbarFrame == 0L || now - hotbarFrame > 250_000_000L ? 0F : (now - hotbarFrame) / 1_000_000_000F;
        if (step == 0F) HOTBAR.snap(selectedSlot);
        hotbarFrame = now;
        float slot = HOTBAR.update(selectedSlot, step);
        LiteGlass.hud(g, x, y, w, h, 11F, 0.26F, 1F);
        float travel = Math.min(1F, Math.abs(selectedSlot - slot));
        float stretch = travel * 4F;
        float lensX = x + 1 + slot * 20F - stretch / 2F;
        lensX = Math.clamp(lensX, x + 1F, x + w - 21F - stretch);
        g.pose().pushMatrix();
        try {
            g.pose().translate(lensX - Math.round(lensX), 0F);
            LiteGlass.lens(g, Math.round(lensX), y + 1, Math.round(20 + stretch), 20, 10F, 0x26FFFFFF);
        } finally {
            g.pose().popMatrix();
        }
    }

    /** The off-hand slot's glass, beside the hotbar. */
    public static void offhandBackground(GuiGraphicsExtractor g, int x, int y) {
        try (var theme = LiteTheme.use(LiteTheme.hud())) {
            LiteGlass.hud(g, x, y, 22, 22, 11F, 0.26F, 1F);
        }
    }

    // --- toggle banner ----------------------------------------------------------------------------------------

    /** Registered on the event bus for the whole run; drops a banner when a key switches a module during play. */
    public static final class ToggleBanner {
        @EventTarget
        public void onToggle(EventModuleToggle event) {
            Minecraft mc = Minecraft.getInstance();
            if (!isActive() || mc.player == null) return;
            com.mentalfrostbyte.Client client = com.mentalfrostbyte.Client.getInstance();
            if (client != null && !client.getLiteGuiSettings().toggleBanner) return;
            mc.execute(() -> {
                if (mc.gui.screen() != null) return;
                bannerModule = event.getModule();
                bannerOn = event.isEnabled();
                bannerAt = System.nanoTime();
            });
        }
    }

    private static void banner(GuiGraphicsExtractor g) {
        Module module = bannerModule;
        if (module == null) return;
        float t = Lite.since(bannerAt);
        if (t > BANNER_HOLD + 0.5F) {
            bannerModule = null;
            return;
        }
        float in = Lite.springOut(t, 0.22F);
        float out = t > BANNER_HOLD ? Lite.easeInOut((t - BANNER_HOLD) / 0.4F) : 0F;
        float shown = in * (1F - out);
        String name = label(module.getName());
        String state = bannerOn ? Lite.t("On", "已开启") : Lite.t("Off", "已关闭");
        float nameW = LiteText.width(LiteText.Face.TEXT, name, 8F);
        float stateW = LiteText.width(LiteText.Face.TEXT, state, 7F);
        int h = 24, tile = 16;
        int w = Math.round(4 + tile + 7 + nameW + 10 + stateW + 12);
        int x = (g.guiWidth() - w) / 2;
        float y = -h - 4 + (MARGIN + h + 4) * shown;
        g.pose().pushMatrix();
        try (var fade = Lite.fade(Lite.clamp01(shown * 1.6F))) {
            g.pose().translate(0F, y - Math.round(y));
            int iy = Math.round(y);
            LiteGlass.hud(g, x, iy, w, h, h, 0.82F, 1F);
            int color = Lite.categoryColor(module.getCategory());
            LiteShapes.gradient(g, x + 4, iy + 4, tile, tile, tile, Lite.mix(color, 0xFFFFFFFF, 0.16F), color);
            LiteIcons.centered(g, LiteIcons.of(module.getCategory()), x + 4 + tile / 2F, iy + 4 + tile / 2F, tile * 0.6F, 0xFFFFFFFF);
            float cy = iy + h / 2F;
            LiteText.middle(g, LiteText.Face.TEXT, name, x + 4 + tile + 7, cy, 8F, LiteTheme.p().ink());
            int pillW = Math.round(stateW + 10);
            int px = x + w - 6 - pillW;
            LiteShapes.fill(g, px, iy + 6, pillW, h - 12, h - 12, bannerOn ? Lite.withAlpha(Lite.GREEN, 0.16F) : shade(0x12000000));
            LiteText.middleCentered(g, LiteText.Face.TEXT, state, px + pillW / 2F, cy, 7F, bannerOn ? (LiteTheme.p().dark() ? Lite.GREEN : 0xFF248A3D) : LiteTheme.p().ink2());
        } finally {
            g.pose().popMatrix();
        }
    }

    // --- text -------------------------------------------------------------------------------------------------

    private static String label(String source) {
        return Translations.current().text(source);
    }

    private static String categoryName(ModuleCategory category) {
        return Translations.current().category(category);
    }
}
