package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.ClientMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.util.Util;

/**
 * SigmaModern Lite's chrome for vanilla widgets and screens - the options pages, world creation, confirmations - so
 * they read as part of Lite rather than stone-grey sprites.
 *
 * <p>Vanilla keeps its layout, its font and its white labels. White text can't sit on white glass, so behind a vanilla
 * page Lite does what iOS does behind a sheet or Control Center: the wallpaper (or the world) is blurred and dimmed,
 * and the controls are clear glass capsules with a bright rim over it. The marked hooks in {@code AbstractButton},
 * {@code AbstractSliderButton}, {@code EditBox}, {@code Checkbox}, {@code AbstractSelectionList},
 * {@code AbstractScrollArea}, {@code MenuTabBar} and {@code Screen} call in here while Lite is active.</p>
 */
public final class LiteSkin {
    private LiteSkin() {}

    /** True while SigmaModern Lite is the active presentation. Safe from any render or input path. */
    public static boolean active() {
        Client client = Client.getInstance();
        return client != null && client.isStarted() && client.getClientModeManager().get() == ClientMode.SIGMA_LITE;
    }

    private static float radius(int h) {
        return h / 2F;
    }

    public static void button(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean enabled, boolean highlighted, float alpha) {
        try (var fade = Lite.fade(alpha * (enabled ? 1F : 0.5F))) {
            float r = radius(h);
            LiteShapes.fill(g, x, y, w, h, r, highlighted ? 0x4DFFFFFF : 0x2BFFFFFF);
            LiteShapes.rim(g, x, y, w, h, r, highlighted ? 0xE6FFFFFF : 0x99FFFFFF, 0x40FFFFFF, highlighted ? 0x80FFFFFF : 0x4DFFFFFF);
            if (highlighted && enabled) LiteGlass.sheen(g, x, y, w, h, r, 0x26FFFFFF);
        }
    }

    /** A clear capsule track, the part left of the handle a brighter glass, and a slim white handle where vanilla's is. */
    public static void slider(GuiGraphicsExtractor g, int x, int y, int w, int h, double value, boolean enabled, boolean highlighted, float alpha) {
        try (var fade = Lite.fade(alpha * (enabled ? 1F : 0.5F))) {
            float r = radius(h);
            LiteShapes.fill(g, x, y, w, h, r, 0x24FFFFFF);
            int handleX = x + (int) (value * (w - 8));
            int filled = handleX + 4 - x;
            if (filled > 2) LiteShapes.fill(g, x, y, Math.max(h, filled + 3), h, r, highlighted ? 0x40FFFFFF : 0x33FFFFFF);
            LiteShapes.rim(g, x, y, w, h, r, highlighted ? 0xCCFFFFFF : 0x8CFFFFFF, 0x33FFFFFF, 0x4DFFFFFF);
            // Vanilla centres the label over the track, so the handle stays slim enough to read past.
            int hw = highlighted ? 6 : 5;
            LiteShapes.shadow(g, handleX + 4 - hw / 2, y + 3, hw, h - 6, hw / 2F, 3F, 1, 0x40000000);
            LiteShapes.fill(g, handleX + 4 - hw / 2, y + 3, hw, h - 6, hw / 2F, 0xFFFFFFFF);
        }
    }

    public static void field(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean enabled, boolean focused) {
        try (var fade = Lite.fade(enabled ? 1F : 0.6F)) {
            float r = Math.min(8F, h / 2F);
            LiteShapes.fill(g, x, y, w, h, r, focused ? 0x4D000000 : 0x33000000);
            LiteShapes.rim(g, x, y, w, h, r, 0x1A000000, 0x26FFFFFF, 0x59FFFFFF);
            if (focused) LiteShapes.ring(g, x - 1, y - 1, w + 2, h + 2, r + 1F, 3, Lite.withAlpha(0x0A84FF, 0.9F));
        }
    }

    public static void checkbox(GuiGraphicsExtractor g, int x, int y, int size, boolean selected, boolean focused, float alpha) {
        try (var fade = Lite.fade(alpha)) {
            float r = size * 0.3F;
            if (selected) {
                LiteShapes.fill(g, x, y, size, size, r, 0xFF0A84FF);
                LiteIcons.centered(g, LiteIcons.Icon.CHECK, x + size / 2F, y + size / 2F, size * 0.72F, 0xFFFFFFFF);
            } else {
                LiteShapes.fill(g, x, y, size, size, r, 0x2BFFFFFF);
                LiteShapes.rim(g, x, y, size, size, r, 0x99FFFFFF, 0x40FFFFFF, 0x4DFFFFFF);
            }
            if (focused) LiteShapes.ring(g, x - 1, y - 1, size + 2, size + 2, r + 1F, 3, 0xCCFFFFFF);
        }
    }

    /** The selected row: a soft white band, as a selected cell in a list on glass. */
    public static void listSelection(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean focused) {
        LiteShapes.fill(g, x - 4, y, w + 6, h, 9F, focused ? 0x33FFFFFF : 0x24FFFFFF);
        LiteShapes.rim(g, x - 4, y, w + 6, h, 9F, 0x73FFFFFF, 0x26FFFFFF, 0x33FFFFFF);
    }

    /** A menu tab: quiet until hovered, a glass capsule when selected; no underline. */
    public static void tab(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean selected, boolean highlighted, boolean enabled) {
        try (var fade = Lite.fade(enabled ? 1F : 0.5F)) {
            int inset = 3;
            int th = h - 6;
            if (selected) {
                LiteShapes.fill(g, x + inset, y + 3, w - inset * 2, th, th / 2F, 0x40FFFFFF);
                LiteShapes.rim(g, x + inset, y + 3, w - inset * 2, th, th / 2F, 0xD9FFFFFF, 0x40FFFFFF, 0x66FFFFFF);
            } else if (highlighted) {
                LiteShapes.fill(g, x + inset, y + 4, w - inset * 2, th - 2, (th - 2) / 2F, 0x1FFFFFFF);
            }
        }
    }

    /** A slim thumb that contrasts with the surface behind the list and widens under the pointer. */
    public static void scrollbar(GuiGraphicsExtractor g, int x, int y, int w, int h, int thumbY, int thumbH, boolean hot) {
        int tw = hot ? 5 : 3;
        int cx = x + w / 2;
        Screen screen = Minecraft.getInstance().gui.screen();
        boolean lightPanel = screen instanceof LiteWorldsScreen || screen instanceof LiteServersScreen || screen instanceof LiteOptionsScreen;
        int ink = lightPanel ? Lite.INK_2 : 0xFFFFFFFF;
        LiteShapes.fill(g, cx - tw / 2, thumbY + 1, tw, Math.max(tw, thumbH - 2), tw / 2F, Lite.withAlpha(ink, hot ? 0.85F : 0.5F));
    }

    /**
     * Lite's wallpaper in place of the title panorama, ending its stratum so the screen's blur pass (which blurs only
     * earlier strata) softens it.
     */
    public static void panorama(GuiGraphicsExtractor g, int width, int height) {
        LiteWallpaper.render(g, width, height, 0F, 0F, 1F);
        g.nextStratum();
    }

    /** The dimming veil over the blurred wallpaper or world, so vanilla's white text reads. */
    public static void menuBackground(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean inWorld) {
        int top = inWorld ? 0x6610131A : 0x4D323A50;
        int bottom = inWorld ? 0x8C10131A : 0x6B262C3E;
        g.fillGradient(x, y, x + w, y + h, top, bottom);
    }

    /**
     * The server list's signal, Lite's take on Modern's: five rising bars in place of vanilla's sprite, right-aligned to
     * {@code right} with their feet on {@code bottom}. Answered servers light as many bars as their latency earns, in
     * green, yellow or red; while a server is still being pinged a pulse travels up the bars and starts over, the loading
     * wave. The pulse takes the ClickGUI's accent and the bars the theme: Light as is, Dark a touch brighter, Liquid
     * Glass clearer bars with a white sheen on top. Empty bars contrast with the list surface.
     */
    public static void serverSignal(GuiGraphicsExtractor g, ServerData data, int right, int bottom) {
        ServerData.State state = data.state();
        if (state == ServerData.State.UNREACHABLE || state == ServerData.State.INCOMPATIBLE) {
            LiteIcons.centered(g, LiteIcons.Icon.XMARK, right - 5F, bottom - 5F, 10F,
                state == ServerData.State.UNREACHABLE ? Lite.RED : Lite.ORANGE);
            return;
        }
        LiteTheme.Palette p = LiteTheme.hud();
        int track = Minecraft.getInstance().gui.screen() instanceof LiteServersScreen
            ? 0x38636366 : p.liquid() ? 0x4DFFFFFF : p.dark() ? 0x2EFFFFFF : 0x33FFFFFF;
        int lit;
        int color;
        if (state == ServerData.State.SUCCESSFUL) {
            long ping = data.ping;
            lit = ping < 150L ? 5 : ping < 300L ? 4 : ping < 600L ? 3 : ping < 1000L ? 2 : 1;
            color = lit >= 4 ? Lite.GREEN : lit == 3 ? Lite.YELLOW : Lite.RED;
        } else {
            lit = -1;
            color = p.liquid() ? Lite.mix(p.accent(), 0xFFFFFFFF, 0.35F) : p.dark() ? Lite.mix(p.accent(), 0xFFFFFFFF, 0.15F) : p.accent();
        }
        // One pass every second, starting below the first bar and running out past the last.
        float wave = (Util.getMillis() % 1000L) / 1000F * 7F - 1F;
        int x = right - 14;
        for (int i = 0; i < 5; i++) {
            int h = 3 + i * 2;
            int bx = x + i * 3, by = bottom - h;
            int c;
            if (lit < 0) {
                float strength = Math.max(0F, 1F - Math.abs(wave - i) * 0.45F);
                c = Lite.mix(track, color, strength);
            } else {
                c = i < lit ? color : track;
            }
            LiteShapes.fill(g, bx, by, 2, h, 1F, c);
            if (p.liquid() && (lit < 0 || i < lit)) LiteShapes.fill(g, bx, by, 2, 1, 0.5F, 0x66FFFFFF);
        }
    }
}
