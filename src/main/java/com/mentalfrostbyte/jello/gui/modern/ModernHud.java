package com.mentalfrostbyte.jello.gui.modern;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.ClientMode;
import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.module.impl.gui.Keyboard;
import com.mentalfrostbyte.jello.module.impl.gui.PotionStatus;
import com.mentalfrostbyte.jello.module.impl.gui.TargetHud;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.world.effect.MobEffectInstance;

/**
 * SigmaModern's in-game HUD decorations: the ArrayList module's list of switched-on modules
 * ({@link ModernArrayList}), status effects ({@link ModernPotionStatus}), the keyboard menu
 * ({@link ModernTabGui}), keyboard/mouse input, the clock ({@link ModernClock}), and the target card
 * ({@link ModernTargetHud}). The music "dynamic island" ({@link ModernIsland}) shows playback and
 * module toggles, alongside the suspect list's drawer ({@link ModernSuspectDrawer}) while it is left out.
 *
 * <p>These are pure overlay chrome: they never write to module/setting state. Gameplay decorations draw with no
 * screen open; {@link #renderBrand} is a separate resident layer above in-game screens.</p>
 */
public final class ModernHud {
    /** First free row below the resident wordmark, including its outer spacing: where the left stack starts. */
    static final int BRAND_BOTTOM = 38;
    private static final int BRAND_X = 10, BRAND_Y = 10, BRAND_H = 22;
    private static final float BRAND_MARK = 12F, BRAND_ITALIC = 0.64F;
    private static final int STACK_GAP = 6;
    /** Where the right side starts: the distance the ArrayList always kept from the top edge. */
    private static final int RIGHT_TOP = 10;
    private static final long DEBUG_STALE_NANOS = 200_000_000L;

    // The left side, the old client's way (its EventRender2DOffset): below the brand, each element starts where the one
    // above it ended - TabGUI, then the keystrokes, then a top-left ArrayList. Reset every frame.
    private static int leftStack = BRAND_BOTTOM;
    // Where a top-right ArrayList starts: below vanilla's effect icons while those are drawn there (PotionStatus off).
    // Reset every frame.
    private static int rightStack = RIGHT_TOP;
    // How far down F3's text reached on the left [0] and right [1], and when that was reported.
    private static final int[] debugBottom = new int[2];
    private static final long[] debugAt = new long[2];
    // Where the brand is drawn: eased between its corner and, while F3 is up, the top centre under the island.
    private static float brandX = -1F, brandY = -1F;
    private static long brandFrame;
    private static GuiGraphicsExtractor brandGraphics;
    private static HudLayout.Rect brandBounds;
    // Animated hotbar selection slot for smooth sub-pixel sliding transitions.
    private static float hotbarSlot = -1F;
    private static long hotbarFrame;

    private ModernHud() {}

    public static boolean isActive() {
        return Client.getInstance().getClientModeManager().get() == ClientMode.SIGMA_MODERN;
    }

    /**
     * Called from a Sigma hook in {@code DebugScreenOverlay}: F3's text on one side of the screen reached {@code bottom}
     * this frame. F3 is drawn after the HUD, so the HUD reads the previous frame's - a frame late, which nothing shows.
     */
    public static void debugColumn(boolean left, int bottom) {
        int side = left ? 0 : 1;
        debugBottom[side] = bottom;
        debugAt[side] = System.nanoTime();
    }

    /** How far down F3's text reaches on that side, in GUI units, or 0 while it shows none there. */
    public static int debugBottom(boolean left) {
        int side = left ? 0 : 1;
        return System.nanoTime() - debugAt[side] < DEBUG_STALE_NANOS ? debugBottom[side] : 0;
    }

    /**
     * Whether F3's text is up - as the old client did, the left stack (TabGUI, keystrokes) then hides, the ArrayList
     * starts below F3's right column and the brand moves to the top centre. Entries pinned to show without F3 count.
     */
    public static boolean debugShowing() {
        return Minecraft.getInstance().debugEntries.isOverlayVisible() || debugBottom(true) > 0 || debugBottom(false) > 0;
    }

    /** Where the next element down the left side starts. */
    static int leftStack() {
        return leftStack;
    }

    /** Claims {@code height} of the left side for the element just drawn at {@link #leftStack()}. */
    static void stack(int height) {
        leftStack += height + STACK_GAP;
    }

    /** Where the next element down the top-right corner starts. */
    static int rightStack() {
        return rightStack;
    }

    /**
     * How far down vanilla's effect icons reach in the top-right corner, or 0 while it draws none there: a row of
     * 24-pixel icons at the top for good effects and one under it for bad ones, 15 lower in a demo world (see
     * {@code Hud.extractEffects}). Only while PotionStatus isn't drawing them in its place.
     */
    static int vanillaEffectsBottom(Minecraft mc) {
        return Modules.enabled(PotionStatus.class) != null ? 0 : effectIconsBottom(mc);
    }

    /**
     * {@link #vanillaEffectsBottom} without PotionStatus's say: how far down vanilla's effect icons reach, in GUI
     * units, for a presentation that leaves them where they are (Jello and Classic have no PotionStatus).
     */
    public static int effectIconsBottom(Minecraft mc) {
        if (mc.gui.hud.isHidden() || mc.player == null) return 0;
        boolean harmful = false, any = false;
        for (MobEffectInstance instance : mc.player.getActiveEffects()) {
            if (!instance.showIcon()) continue;
            any = true;
            harmful |= !instance.getEffect().value().isBeneficial();
        }
        if (!any) return 0;
        return (mc.isDemo() ? 15 : 0) + (harmful ? 27 : 1) + 24;
    }

    /**
     * Whether vanilla's effect icons give way to PotionStatus: called from a Sigma hook at the top of
     * {@code Hud.extractEffects}. Only in SigmaModern, whose HUD is the one that draws them instead.
     */
    public static boolean replacesEffectIcons() {
        return isActive() && Modules.enabled(PotionStatus.class) != null;
    }

    /**
     * Resident branding, extracted after screens so it survives menus and the F1 HUD toggle: the main menu's lockup -
     * the faceted Σ, "Sigma", and "Modern" in ice-blue italic - in miniature, on a slim pill of the dynamic island's
     * own glass (its default ice colours), so the two read as one set along the top of the screen and the mark stays
     * legible over a bright sky or snow. It sits in the top-left corner; while F3's text is up it slides to the top
     * centre, under the island, as the old client's watermark did.
     */
    public static void renderBrand(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !isActive()) return;

        float markX = 8F, markY = (BRAND_H - BRAND_MARK) / 2F;
        float wordX = markX + BRAND_MARK * 0.92F + 5F, wordY = BRAND_H / 2F - 5.6F;
        float italicX = wordX + ModernTypography.width(ModernTypography.Face.DISPLAY, Client.NAME, 1F) + 4.2F;
        int w = Math.round(italicX + ModernTypography.width(ModernTypography.Face.DISPLAY_ITALIC, "Modern", BRAND_ITALIC) + 10F);
        int radius = BRAND_H / 2;
        float scale = ModernHudEditor.fittingScale("watermark", w, BRAND_H, g.guiWidth(), g.guiHeight());
        if (scale <= 0F) return;
        var placement = placeBrand(g, w);

        g.nextStratum();
        g.pose().pushMatrix();
        try {
            g.pose().translate(placement.x(), placement.y());
            g.pose().scale(scale, scale);
            ModernStyle.dropShadow(g, 0, 2, w, BRAND_H, radius, 0.6F);
            ModernStyle.rounded(g, 0, 0, w, BRAND_H, radius, 0x80EDFAFF);
            ModernStyle.rounded(g, 1, 1, w - 2, BRAND_H - 2, radius - 1, 0x9C000000 | (ModernCoverColors.ICE_DEEP & 0xFFFFFF));
            // Light catching the top-left of the glass, as on the island, kept inside the pill.
            g.enableScissor(0, 0, w, BRAND_H);
            g.pose().pushMatrix();
            try {
                g.pose().translate(w * 0.26F, 2F);
                g.pose().scale(1F, 0.5F);
                ModernIcons.draw(g, ModernIcons.Icon.SOFT_DOT, -30F, -30F, 60F, 0x24F5FEFF);
            } finally {
                g.pose().popMatrix();
                g.disableScissor();
            }

            float glow = BRAND_MARK * 2.4F;
            ModernIcons.draw(g, ModernIcons.Icon.SOFT_DOT, markX + BRAND_MARK * 0.46F - glow / 2F, markY + BRAND_MARK / 2F - glow / 2F, glow, 0x40BFE8FF);
            ModernIcons.draw(g, ModernIcons.Icon.SIGMA, markX, markY, BRAND_MARK, 0xFFD6F1FF);
            ModernTypography.draw(g, ModernTypography.Face.DISPLAY, Client.NAME, wordX, wordY, 1F, 0xFFF2F8FC);
            // On the same baseline as "Sigma".
            ModernTypography.draw(g, ModernTypography.Face.DISPLAY_ITALIC, "Modern", italicX, wordY + 9F - 9F * BRAND_ITALIC, BRAND_ITALIC, 0xFFA8DDFA);
        } finally {
            g.pose().popMatrix();
        }
    }

    /** Measure/reserve early, but keep the resident brand's actual draw above screens and the rest of the HUD. */
    private static HudLayout.Rect placeBrand(GuiGraphicsExtractor g, int width) {
        if (brandGraphics == g) return brandBounds;
        brandGraphics = g;
        float scale = ModernHudEditor.fittingScale("watermark", width, BRAND_H, g.guiWidth(), g.guiHeight());
        float scaledW = width * scale, scaledH = BRAND_H * scale;
        boolean aside = debugShowing() && !ModernHudEditor.isEditing();
        float targetX = aside ? (g.guiWidth() - scaledW) / 2F : BRAND_X;
        float targetY = aside ? Math.max(BRAND_Y, ModernIsland.bottom() + 6) : BRAND_Y;
        long now = System.nanoTime();
        float dt = Math.min(0.05F, (now - brandFrame) / 1_000_000_000F);
        boolean snap = ModernHudEditor.isEditing() || brandX < 0F || now - brandFrame > 250_000_000L;
        brandFrame = now;
        brandX = snap ? targetX : ModernStyle.smooth(brandX, targetX, dt, 12F);
        brandY = snap ? targetY : ModernStyle.smooth(brandY, targetY, dt, 12F);
        brandBounds = ModernHudEditor.place(g, "watermark", "Watermark", Math.round(brandX), Math.round(brandY), scaledW, scaledH);
        return brandBounds;
    }

    private static int brandWidth() {
        float wordX = 8F + BRAND_MARK * 0.92F + 5F;
        float italicX = wordX + ModernTypography.width(ModernTypography.Face.DISPLAY, Client.NAME, 1F) + 4.2F;
        return Math.round(italicX + ModernTypography.width(ModernTypography.Face.DISPLAY_ITALIC, "Modern", BRAND_ITALIC) + 10F);
    }

    public static void render(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || !isActive()) return;
        ModernHudEditor.beginFrame(g);
        if (mc.gui.screen() instanceof LevelLoadingScreen loading && !loading.isWorldTransition()) return;
        reserveVanillaHud(g, mc);
        if (!ModernHudEditor.allowsHud()) {
            // The sidebar has always remained behind in-game screens, while gameplay widgets hide there.
            ModernScoreboard.render(g);
            return;
        }
        leftStack = BRAND_BOTTOM;
        rightStack = Math.max(RIGHT_TOP, vanillaEffectsBottom(mc) + STACK_GAP);
        ModernSuspectDrawer.renderHud(g);
        // Pinned widgets claim their exact rectangles first, including ones drawn late in the normal priority.
        // No previous-frame reservations: disabling a module immediately frees its space.
        renderWidgets(g, true);
        renderWidgets(g, false);
    }

    private static void renderWidgets(GuiGraphicsExtractor g, boolean pinned) {
        if (ModernHudEditor.hasPosition("music_island") == pinned) ModernIsland.render(g);
        if (ModernHudEditor.hasPosition("watermark") == pinned) {
            if (ModernHudEditor.isEditing()) renderBrand(g);
            else placeBrand(g, brandWidth());
        }
        if (ModernHudEditor.hasPosition("tab-gui") == pinned) ModernTabGui.render(g);
        if (ModernHudEditor.hasPosition("keystrokes") == pinned) drawKeystrokes(g, Minecraft.getInstance().options);
        if (ModernHudEditor.hasPosition("array-list") == pinned) ModernArrayList.render(g);
        // Keep the existing potion folding rules, then fit the sidebar around both right-hand stacks.
        if (ModernHudEditor.hasPosition("potion-status") == pinned) ModernPotionStatus.render(g);
        if (ModernHudEditor.hasPosition("scoreboard") == pinned) ModernScoreboard.render(g);
        if (ModernHudEditor.hasPosition("clock") == pinned) ModernClock.render(g);
        TargetHud target = Modules.enabled(TargetHud.class);
        boolean pinnedTarget = target != null && target.getMode() == TargetHud.Mode.NORMAL && ModernHudEditor.hasPosition("target_hud");
        if (pinnedTarget == pinned) ModernTargetHud.render(g);
        if (ModernHudEditor.hasPosition("radar") == pinned) ModernRadar.render(g);
        if (ModernHudEditor.hasPosition("rwr") == pinned) ModernRwr.render(g);
        if (ModernHudEditor.hasPosition("relay_status") == pinned) drawRelayStatus(g);
    }

    private static void drawRelayStatus(GuiGraphicsExtractor g) {
        com.mentalfrostbyte.jello.module.impl.misc.Relay relay = Modules.enabled(com.mentalfrostbyte.jello.module.impl.misc.Relay.class);
        if (relay == null || !relay.showsHudStatus()) return;
        Minecraft mc = Minecraft.getInstance();
        if ((debugShowing() || mc.gui.hud.isHidden()) && !ModernHudEditor.isEditing()) return;

        com.mentalfrostbyte.jello.relay.RelayCoordinator coord = com.mentalfrostbyte.jello.relay.RelayCoordinator.get();
        String controller = coord.controllerName();
        boolean controlled = controller != null;
        int port = coord.isProxyRunning() ? coord.boundPort() : relay.parsedPort();
        String label = controlled
            ? "Relay · Controlled by " + controller
            : "Relay · :" + port;

        int textW = Math.round(ModernTypography.width(ModernTypography.Face.TEXT, label, 0.9F));
        int w = textW + 28, h = 18;
        int defaultX = (g.guiWidth() - w) / 2;
        int defaultY = Math.max(BRAND_Y, ModernIsland.bottom() + 6);
        var placement = ModernHudEditor.place(g, "relay_status", "Relay", defaultX, defaultY, w, h);

        g.pose().pushMatrix();
        try {
            g.pose().translate(placement.x(), placement.y());
            if (controlled) {
                ModernStyle.halo(g, 0, 0, w, h, 9, 0x62E6B8, 0.38F);
                ModernStyle.darkGlass(g, 0, 0, w, h, 9, 0xCC0D2824);
                ModernIcons.draw(g, ModernIcons.Icon.LAN, 7F, 3.5F, 11F, 0xFF7CF5CC);
                ModernTypography.draw(g, ModernTypography.Face.TEXT, label, 21F, 4.5F, 0.9F, 0xFFE6FFF6);
            } else {
                ModernStyle.darkGlass(g, 0, 0, w, h, 9, 0xB80E1D2B);
                ModernIcons.draw(g, ModernIcons.Icon.LAN, 7F, 3.5F, 11F, 0xFF9BD8FA);
                ModernTypography.draw(g, ModernTypography.Face.TEXT, label, 21F, 4.5F, 0.9F, 0xFFD9ECF7);
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    private static void reserveVanillaHud(GuiGraphicsExtractor g, Minecraft mc) {
        if (mc.gui.hud.isHidden()) return;
        ModernHudEditor.reserve(g, "vanilla-hotbar", (g.guiWidth() - 182F) / 2F, g.guiHeight() - 22F, 182F, 22F);
        if (replacesEffectIcons() || mc.gui.screen() != null && mc.gui.screen().showsActiveEffects()) return;
        int beneficial = 0, harmful = 0;
        for (MobEffectInstance effect : mc.player.getActiveEffects()) {
            if (!effect.showIcon()) continue;
            if (effect.getEffect().value().isBeneficial()) beneficial++;
            else harmful++;
        }
        int top = mc.isDemo() ? 16 : 1;
        if (beneficial > 0) ModernHudEditor.reserve(g, "vanilla-beneficial-effects",
                g.guiWidth() - beneficial * 25F, top, beneficial * 25F - 1F, 24F);
        if (harmful > 0) ModernHudEditor.reserve(g, "vanilla-harmful-effects",
                g.guiWidth() - harmful * 25F, top + 26, harmful * 25F - 1F, 24F);
    }

    /** The music visuals, under everything else on the HUD; called first thing in {@code Hud}'s pass. */
    public static void renderBackdrop(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (!ModernHudEditor.allowsHud() || mc.player == null || !isActive()) return;
        ModernMusicFx.render(g);
    }

    /** Reskins the vanilla hotbar strip as a glass cell row; called from {@code Hud.extractItemHotbar}. */
    public static void hotbarBackground(GuiGraphicsExtractor g, int screenCenter, int selectedSlot) {
        int w = 182, h = 22;
        int x = screenCenter - w / 2, y = g.guiHeight() - h;
        ModernStyle.darkGlass(g, x, y, w, h, 7, 0x611C2738);
        long now = System.nanoTime();
        float dt = Math.min(0.05F, (now - hotbarFrame) / 1_000_000_000F);
        boolean snap = hotbarSlot < 0F || now - hotbarFrame > 250_000_000L;
        hotbarFrame = now;
        hotbarSlot = snap ? selectedSlot : ModernStyle.smooth(hotbarSlot, selectedSlot, dt, 22F);
        if (Math.abs(hotbarSlot - selectedSlot) < 0.002F) hotbarSlot = selectedSlot;

        int cellW = w / 9, cellW2 = cellW - 2, cellH2 = h - 2;
        float travel = Math.min(1F, Math.abs(selectedSlot - hotbarSlot));
        int stretch = Math.round(Math.min(3.5F, travel * 2.2F));
        int pillW = cellW2 + stretch;
        float pillX = Math.clamp(x + hotbarSlot * cellW + 1F - stretch * 0.5F, x + 1F, x + w - 1F - pillW);

        g.pose().pushMatrix();
        try {
            g.pose().translate(pillX, y + 1F);
            ModernStyle.halo(g, 0, 0, pillW, cellH2, 4, ModernStyle.GLOW, 0.35F + travel * 0.22F);
            ModernStyle.rounded(g, 0, 0, pillW, cellH2, 4, 0x5CB6E9FF);
            ModernStyle.rounded(g, 5, cellH2 - 2, Math.max(4, pillW - 10), 2, 1, 0xCC9FE2FF);
        } finally {
            g.pose().popMatrix();
        }
    }

    /**
     * WASD and LMB/RMB with physical CPS, sharing the original draggable keyboard position below TabGUI.
     */
    private static void drawKeystrokes(GuiGraphicsExtractor g, Options options) {
        Minecraft mc = Minecraft.getInstance();
        Keyboard keyboard = Modules.enabled(Keyboard.class);
        if (keyboard == null || ((debugShowing() || mc.gui.hud.isHidden()) && !ModernHudEditor.isEditing())) return;
        int size = 20, gap = 3;
        int width = size * 3 + gap * 2;
        int mouseHeight = keyboard.showsCps() ? 27 : size;
        int height = size * 2 + gap + (keyboard.showsMouseButtons() ? gap + mouseHeight : 0);
        float scale = Math.min(keyboard.getScale() * ModernHudEditor.scaleOf("keystrokes"), Math.min(Math.max(0, g.guiWidth() - 8) / (float)width,
                Math.max(0, g.guiHeight() - 8) / (float)height));
        if (scale <= 0F) return;
        int y = leftStack();
        if (!ModernHudEditor.hasPosition("keystrokes")) stack((int)Math.ceil(height * scale));
        var placement = ModernHudEditor.place(g, "keystrokes", "Keyboard", BRAND_X, y, width * scale, height * scale);
        g.pose().pushMatrix();
        try {
            g.pose().translate(placement.x(), placement.y());
            g.pose().scale(scale, scale);
            key(g, size + gap, 0, size, "W", options.keyUp.isDown(), keyboard.getBackground());
            key(g, 0, size + gap, size, "A", options.keyLeft.isDown(), keyboard.getBackground());
            key(g, size + gap, size + gap, size, "S", options.keyDown.isDown(), keyboard.getBackground());
            key(g, (size + gap) * 2, size + gap, size, "D", options.keyRight.isDown(), keyboard.getBackground());
            if (keyboard.showsMouseButtons()) {
                int leftWidth = (width - gap) / 2;
                int mouseY = size * 2 + gap * 2;
                mouseKey(g, 0, mouseY, leftWidth, mouseHeight, ModernText.tr("hud.keyboard.left_button"), mc.mouseHandler.isLeftPressed(),
                        keyboard.showsCps(), mc.mouseHandler.sigma$leftCps(), keyboard.getBackground());
                mouseKey(g, leftWidth + gap, mouseY, width - leftWidth - gap, mouseHeight, ModernText.tr("hud.keyboard.right_button"), mc.mouseHandler.isRightPressed(),
                        keyboard.showsCps(), mc.mouseHandler.sigma$rightCps(), keyboard.getBackground());
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    private static void key(GuiGraphicsExtractor g, int x, int y, int size, String label, boolean pressed, float background) {
        keyBackground(g, x, y, size, size, pressed, background);
        int color = pressed ? 0xFF204C63 : ModernStyle.MUTED;
        int w = ModernTypography.width(label);
        ModernTypography.draw(g, label, x + (size - w) / 2, y + size / 2 - 4, color, false);
    }

    private static void mouseKey(GuiGraphicsExtractor g, int x, int y, int width, int height, String label,
                                 boolean pressed, boolean showCps, int cps, float background) {
        keyBackground(g, x, y, width, height, pressed, background);
        int color = pressed ? 0xFF204C63 : ModernStyle.MUTED;
        float labelWidth = ModernTypography.width(label);
        float labelScale = Math.min(0.7F, (width - 4F) / Math.max(1F, labelWidth));
        ModernTypography.draw(g, label, x + (width - labelWidth * labelScale) / 2F,
                y + (showCps ? 4F : 6F), labelScale, color, false);
        if (showCps) {
            String value = ModernText.tr("hud.keyboard.cps", cps);
            float textScale = Math.min(0.62F, (width - 4F) / Math.max(1, ModernTypography.width(value)));
            ModernTypography.draw(g, value, x + (width - ModernTypography.width(value) * textScale) / 2F,
                    y + 16F, textScale, color, false);
        }
    }

    private static void keyBackground(GuiGraphicsExtractor g, int x, int y, int width, int height, boolean pressed, float background) {
        if (pressed || background > 0F) {
            ModernStyle.darkGlass(g, x, y, width, height, 5,
                    pressed ? 0xE6C7EBFF : (Math.round(background * 255) << 24 | 0x1C2A38));
        }
    }

}
