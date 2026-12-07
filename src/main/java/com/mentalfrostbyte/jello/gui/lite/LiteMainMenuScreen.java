package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.mainmenu.SigmaMainMenuScreen;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/**
 * SigmaModern Lite's main menu, laid out like a lock screen: the date and a large clock over a pastel wallpaper, a
 * status line along the top, and a glass dock of app icons along the bottom that swells under the pointer.
 *
 * <p>Every icon is a real {@link Button}, repositioned each frame to where it is drawn, so Tab, Enter, narration and
 * the disabled-multiplayer tooltip all behave as in vanilla. A choice fades the menu out to white first and navigates
 * from {@link #tick()}; the next screen then fades in out of the same white ({@link LiteTransitions}).</p>
 */
public final class LiteMainMenuScreen extends SigmaMainMenuScreen {
    private static final float EXIT_SECONDS = 0.28F;
    private static final int DOCK_PAD = 9;
    private static final int DOCK_GAP = 11;
    private static final int SEPARATOR_GAP = 12;

    private final List<AppIcon> icons = new ArrayList<>();
    private AccountPill account;
    private final long introStart = System.nanoTime();
    private float introTime;
    private long returnStart;
    private long exitStart;
    private Runnable exitAction;
    private boolean navigated;
    private long lastFrame;
    private float dt;
    private float parallaxX, parallaxY;
    private float dockLeft, dockWidth;
    private int dockTop;

    public LiteMainMenuScreen() {
        super(Component.literal("Sigma Lite"));
    }

    private boolean compact() {
        return this.height < 270;
    }

    private int iconSize() {
        return compact() ? 26 : 32;
    }

    @Override
    protected void init() {
        if (this.navigated) {
            // Back from a sub-screen: a short fade, not the whole entrance again.
            this.navigated = false;
            this.exitAction = null;
            this.returnStart = System.nanoTime();
        }
        this.icons.clear();
        add(new AppIcon(Lite.t("Singleplayer", "单人游戏"), LiteIcons.Icon.PERSON, 0xFF63E08C, 0xFF22B551,
            () -> leave(this::openSingleplayer)));
        AppIcon multiplayer = add(new AppIcon(Lite.t("Multiplayer", "多人游戏"), LiteIcons.Icon.PEOPLE, 0xFF52AEFF, 0xFF0A6BFF,
            () -> leave(this::openMultiplayer)));
        multiplayer.active = this.minecraft.allowsMultiplayer();
        if (!multiplayer.active) multiplayer.setTooltip(Tooltip.create(Component.translatable("title.multiplayer.disabled")));
        add(new AppIcon(Lite.t("Settings", "设置"), LiteIcons.Icon.GEAR, 0xFFB9BAC1, 0xFF85868E, () -> leave(this::openOptions)));
        add(new AppIcon(Lite.t("Accounts", "账户"), LiteIcons.Icon.PERSON_CIRCLE, 0xFFFFB648, 0xFFFF8A00,
            () -> leave(this::openAccounts)));
        add(new AppIcon(Lite.t("Modes", "模式"), LiteIcons.Icon.GRID, 0xFF8E8BFF, 0xFF5552D9, () -> leave(this::openModeSelect)));
        add(new AppIcon(Lite.t("Quit", "退出"), LiteIcons.Icon.POWER, 0xFFFF7168, 0xFFFF3B30, () -> leave(this::quitGame)));
        this.account = this.addRenderableWidget(new AccountPill(() -> leave(this::openAccounts)));
        layoutDock(0F, false);
    }

    private AppIcon add(AppIcon icon) {
        this.icons.add(icon);
        return this.addRenderableWidget(icon);
    }

    private void openAccounts() {
        this.minecraft.gui.setScreen(LiteClickGuiScreen.accounts(this));
    }

    // --- navigation -----------------------------------------------------------------------------------

    private void leave(Runnable action) {
        if (this.exitAction != null) return;
        this.exitAction = action;
        this.exitStart = System.nanoTime();
    }

    @Override
    public void tick() {
        super.tick();
        if (this.exitAction == null || this.navigated || Lite.since(this.exitStart) < EXIT_SECONDS) return;
        this.navigated = true;
        this.exitAction.run();
        if (this.minecraft.gui.screen() == this) {
            // The destination declined to open: come back in place.
            this.navigated = false;
            this.exitAction = null;
            this.returnStart = System.nanoTime();
        } else {
            LiteTransitions.fadeInNextScreen();
        }
    }

    // --- rendering ------------------------------------------------------------------------------------

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float tick) {
        // Hold hover springs and any unfinished entrance motion at the moment of selection.
        long now = this.exitAction == null ? System.nanoTime() : this.exitStart;
        this.dt = this.lastFrame == 0L ? 0F : Math.min(0.05F, (now - this.lastFrame) / 1_000_000_000F);
        this.lastFrame = now;
        this.introTime = (now - this.introStart) / 1_000_000_000F;

        this.parallaxX = Lite.approach(this.parallaxX, Math.clamp(mouseX / (float) Math.max(1, this.width) * 2F - 1F, -1F, 1F), this.dt, 2.2F);
        this.parallaxY = Lite.approach(this.parallaxY, Math.clamp(mouseY / (float) Math.max(1, this.height) * 2F - 1F, -1F, 1F), this.dt, 2.2F);
        LiteWallpaper.render(g, this.width, this.height, this.parallaxX, this.parallaxY, Lite.easeOut(this.introTime / 0.9F));

        float dockRise = Lite.springOut(this.introTime - 0.22F, 0.22F);
        layoutDock(dockRise, true);
        drawStatus(g, this.introTime);
        drawHero(g, this.introTime);
        drawDock(g, dockRise);
        super.extractRenderState(g, mouseX, mouseY, tick);
        drawLabel(g);
    }

    /** Applied once above the whole menu, including wallpaper and deferred tooltips. */
    float transitionOpacity() {
        float exit = this.exitAction == null ? 0F : Lite.easeOut(Lite.since(this.exitStart) / EXIT_SECONDS);
        float back = this.returnStart == 0L ? 1F : Lite.easeOut(Lite.since(this.returnStart) / 0.3F);
        return 1F - (1F - exit) * back;
    }

    private void drawStatus(GuiGraphicsExtractor g, float intro) {
        float a = Lite.easeOut((intro - 0.15F) / 0.5F);
        g.pose().pushMatrix();
        try (var fade = Lite.fade(a)) {
            g.pose().translate(0F, (1F - a) * -6F);
            int x = 12, cy = 15;
            int mark = 14;
            LiteShapes.shadow(g, x, cy - mark / 2, mark, mark, 4F, 2F, 1, 0x26000000);
            LiteShapes.gradient(g, x, cy - mark / 2, mark, mark, 4F, 0xFF3A3A3F, 0xFF161618);
            LiteIcons.centered(g, LiteIcons.Icon.SIGMA, x + mark / 2F, cy, mark * 0.72F, 0xFFFFFFFF);
            float wordX = x + mark + 6;
            LiteText.middle(g, LiteText.Face.TITLE, Client.NAME, wordX, cy, 9F, Lite.INK);
            float liteX = wordX + LiteText.width(LiteText.Face.TITLE, Client.NAME, 9F) + 3F;
            LiteText.middle(g, LiteText.Face.LIGHT, "Lite", liteX, cy, 9F, Lite.INK_2);
        } finally {
            g.pose().popMatrix();
        }
    }

    private void drawHero(GuiGraphicsExtractor g, float intro) {
        float a = Lite.easeOut((intro - 0.05F) / 0.7F);
        boolean compact = compact();
        LocalDateTime now = LocalDateTime.now();
        Locale locale = Lite.chinese() ? Locale.SIMPLIFIED_CHINESE : Locale.ENGLISH;
        String date = now.format(DateTimeFormatter.ofPattern(Lite.chinese() ? "M月d日 EEEE" : "EEEE, MMMM d", locale));
        String time = now.format(DateTimeFormatter.ofPattern("HH:mm"));
        float clockSize = compact ? 40F : Math.clamp(this.height * 0.2F, 46F, 84F);
        float cx = this.width / 2F;
        float dateY = compact ? 26F : Math.max(34F, this.height * 0.15F);
        float clockTop = dateY + (compact ? 13F : 16F);
        float clockCap = LiteText.capHeight(LiteText.Face.TITLE, clockSize);

        g.pose().pushMatrix();
        try (var fade = Lite.fade(a)) {
            g.pose().translate(0F, (1F - a) * 10F);
            LiteText.middleCentered(g, LiteText.Face.TEXT, date, cx, dateY, compact ? 8F : 9.5F, Lite.withAlpha(0x1D1D1F, 0.62F));
            float w = LiteText.width(LiteText.Face.TITLE, time, clockSize);
            LiteText.draw(g, LiteText.Face.TITLE, time, cx - w / 2F, clockTop, clockSize, Lite.withAlpha(0x1D1D1F, 0.9F));
            String name = this.minecraft.getUser().getName();
            int hour = now.getHour();
            String greeting = hour < 5 || hour >= 18 ? Lite.t("Good evening", "晚上好")
                : hour < 12 ? Lite.t("Good morning", "早上好") : Lite.t("Good afternoon", "下午好");
            greeting = greeting + Lite.t(", ", "，") + name;
            LiteText.middleCentered(g, LiteText.Face.LIGHT, greeting, cx, clockTop + clockCap + (compact ? 12F : 18F),
                compact ? 8.5F : 10F, Lite.withAlpha(0x1D1D1F, 0.6F));
        } finally {
            g.pose().popMatrix();
        }
    }

    /**
     * Sizes every icon from its spring and lays the row out around the screen's centre, then moves each button to its
     * place, so what is clicked is what is drawn.
     */
    private void layoutDock(float rise, boolean animate) {
        int base = iconSize();
        int dockH = base + DOCK_PAD * 2;
        int bottom = compact() ? 10 : 16;
        this.dockTop = Math.round(this.height - bottom - dockH + (1F - rise) * (dockH + bottom + 30));
        double mx = this.minecraft.mouseHandler.getScaledXPos(this.minecraft.getWindow());
        double my = this.minecraft.mouseHandler.getScaledYPos(this.minecraft.getWindow());

        // Where each icon would sit unmagnified: the pointer's pull is measured from these, so the row can't chase it.
        float natural = naturalWidth(base);
        float left = (this.width - natural) / 2F;
        boolean near = my >= this.dockTop - base * 0.6F && my <= this.height && mx >= left - base && mx <= left + natural + base;
        float x = left + DOCK_PAD;
        for (int i = 0; i < this.icons.size(); i++) {
            if (i == this.icons.size() - 1) x += SEPARATOR_GAP;
            AppIcon icon = this.icons.get(i);
            float center = x + base / 2F;
            float target = 1F;
            if (near) {
                float d = (float) (mx - center) / (base * 1.25F);
                target += 0.34F * (float) Math.exp(-d * d);
            } else if (icon.isFocused()) {
                target = 1.18F;
            }
            icon.scale = animate ? icon.spring.update(target, this.dt) : target;
            if (!animate) icon.spring.snap(target);
            x += base + DOCK_GAP;
        }

        float total = DOCK_PAD * 2 + SEPARATOR_GAP + DOCK_GAP * (this.icons.size() - 1);
        for (AppIcon icon : this.icons) total += base * icon.scale;
        this.dockWidth = total;
        this.dockLeft = (this.width - total) / 2F;
        float cursor = this.dockLeft + DOCK_PAD;
        float iconBottom = this.dockTop + DOCK_PAD + base;
        for (int i = 0; i < this.icons.size(); i++) {
            if (i == this.icons.size() - 1) cursor += SEPARATOR_GAP;
            AppIcon icon = this.icons.get(i);
            float size = base * icon.scale;
            icon.cx = cursor + size / 2F;
            icon.cy = iconBottom - size / 2F;
            icon.setX(Math.round(cursor));
            icon.setY(Math.round(iconBottom - size));
            icon.setWidth(Math.round(size));
            icon.setHeight(Math.round(size));
            cursor += size + DOCK_GAP;
        }
        if (this.account != null) this.account.place();
    }

    private float naturalWidth(int base) {
        return DOCK_PAD * 2 + SEPARATOR_GAP + this.icons.size() * base + DOCK_GAP * (this.icons.size() - 1);
    }

    private void drawDock(GuiGraphicsExtractor g, float rise) {
        if (rise <= 0F) return;
        int base = iconSize();
        int h = base + DOCK_PAD * 2;
        LiteGlass.bar(g, Math.round(this.dockLeft), this.dockTop, Math.round(this.dockWidth), h, compact() ? 15F : 19F);
        AppIcon last = this.icons.get(this.icons.size() - 1);
        int sepX = Math.round(last.cx - base * last.scale / 2F - SEPARATOR_GAP / 2F - DOCK_GAP / 2F);
        LiteShapes.fill(g, sepX, this.dockTop + DOCK_PAD + 4, 1, h - DOCK_PAD * 2 - 8, 0, 0x29000000);
    }

    /** The name bubble over the icon under the pointer (or with keyboard focus), as the macOS dock labels its apps. */
    private void drawLabel(GuiGraphicsExtractor g) {
        for (AppIcon icon : this.icons) {
            icon.label = Lite.approach(icon.label, icon.isHoveredOrFocused() ? 1F : 0F, this.dt, 16F);
            if (icon.label < 0.02F) continue;
            String text = icon.getMessage().getString();
            float size = 7.5F;
            int w = Math.round(LiteText.width(LiteText.Face.TEXT, text, size)) + 14;
            int h = 15;
            float top = icon.cy - iconSize() * icon.scale / 2F - h - 7F + (1F - icon.label) * 4F;
            int x = Math.round(icon.cx - w / 2F), y = Math.round(top);
            try (var fade = Lite.fade(icon.label)) {
                LiteGlass.bar(g, x, y, w, h, h);
                LiteText.middleCentered(g, LiteText.Face.TEXT, text, icon.cx, y + h / 2F, size, Lite.INK);
            }
        }
    }

    // --- widgets ----------------------------------------------------------------------------------------

    /** An app icon in the dock: a gradient squircle with a white glyph, drawn at its spring's scale. */
    private final class AppIcon extends Button {
        private final LiteIcons.Icon glyph;
        private final int top, bottom;
        private final Lite.Spring spring = new Lite.Spring(320F, 26F);
        private float scale = 1F;
        private float cx, cy;
        private float label;
        private final int order;

        private AppIcon(String label, LiteIcons.Icon glyph, int top, int bottom, Runnable action) {
            super(0, 0, 32, 32, Component.literal(label), ignored -> action.run(), DEFAULT_NARRATION);
            this.glyph = glyph;
            this.top = top;
            this.bottom = bottom;
            this.order = LiteMainMenuScreen.this.icons.size();
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float tick) {
            float pop = Lite.springOut(LiteMainMenuScreen.this.introTime - 0.3F - this.order * 0.045F, 0.4F);
            if (pop <= 0.01F) return;
            int base = iconSize();
            float r = base * 0.235F;
            g.pose().pushMatrix();
            try {
                g.pose().translate(this.cx, this.cy);
                float s = this.scale * (0.55F + 0.45F * pop);
                g.pose().scale(s, s);
                int o = -base / 2;
                int top = this.active ? this.top : 0xFFC7C7CC, bottom = this.active ? this.bottom : 0xFFAEAEB2;
                try (var fade = Lite.fade(Lite.clamp01(pop * 1.4F))) {
                    LiteShapes.shadow(g, o, o, base, base, r, 3F, 2, 0x38000000);
                    LiteShapes.gradient(g, o, o, base, base, r, top, bottom);
                    LiteShapes.rim(g, o, o, base, base, r, 0x8CFFFFFF, 0x1AFFFFFF, 0x26FFFFFF);
                    LiteIcons.centered(g, this.glyph, 0F, 0F, base * 0.56F, 0xFFFFFFFF);
                    if (this.isFocused()) {
                        LiteShapes.ring(g, o - 3, o - 3, base + 6, base + 6, r + 3F, 4, Lite.withAlpha(Lite.BLUE, 0.85F));
                    }
                }
            } finally {
                g.pose().popMatrix();
            }
        }
    }

    /** The signed-in account at the top right, a small glass capsule; clicking it opens the account manager. */
    private final class AccountPill extends Button {
        private float hover;

        private AccountPill(Runnable action) {
            super(0, 0, 60, 18, Component.literal(""), ignored -> action.run(), DEFAULT_NARRATION);
        }

        private String name() {
            return LiteMainMenuScreen.this.minecraft.getUser().getName();
        }

        void place() {
            String name = name();
            int w = Math.round(LiteText.width(LiteText.Face.TEXT, name, 7.5F)) + 30;
            this.setWidth(w);
            this.setHeight(18);
            this.setX(LiteMainMenuScreen.this.width - 12 - w);
            this.setY(6);
            this.setMessage(Component.literal(name));
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float tick) {
            float a = Lite.easeOut((LiteMainMenuScreen.this.introTime - 0.2F) / 0.5F);
            this.hover = Lite.approach(this.hover, this.isHoveredOrFocused() ? 1F : 0F, LiteMainMenuScreen.this.dt, 14F);
            int x = this.getX(), y = this.getY(), w = this.getWidth(), h = this.getHeight();
            try (var fade = Lite.fade(a)) {
                LiteGlass.bar(g, x, y, w, h, h);
                if (this.hover > 0.01F) LiteShapes.fill(g, x, y, w, h, h, Lite.withAlpha(0xFFFFFF, 0.5F * this.hover));
                String name = name();
                int avatar = h - 6;
                LiteShapes.gradient(g, x + 3, y + 3, avatar, avatar, avatar, 0xFFAEB4C2, 0xFF7D8494);
                String initial = name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
                LiteText.middleCentered(g, LiteText.Face.TEXT, initial, x + 3 + avatar / 2F, y + h / 2F, 6.5F, 0xFFFFFFFF);
                LiteText.middle(g, LiteText.Face.TEXT, name, x + avatar + 9, y + h / 2F, 7.5F, Lite.INK);
            }
            if (this.isFocused()) LiteShapes.ring(g, x - 2, y - 2, w + 4, h + 4, h + 4, 4, Lite.withAlpha(Lite.BLUE, 0.85F));
        }
    }
}
