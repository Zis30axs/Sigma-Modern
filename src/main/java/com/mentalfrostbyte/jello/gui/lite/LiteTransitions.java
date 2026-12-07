package com.mentalfrostbyte.jello.gui.lite;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * The white cross-fade between screens. A Lite screen that fades itself out to paper before navigating calls
 * {@link #fadeInNextScreen()}; the next screen - a vanilla one included - then rises out of the same white instead of
 * appearing at once. The clock starts on that screen's first frame, so a slow first frame can't eat the fade.
 */
public final class LiteTransitions {
    private static final float DURATION = 0.32F;
    private static boolean pending;
    private static long start;

    private LiteTransitions() {}

    static void fadeInNextScreen() {
        pending = true;
        start = 0L;
    }

    /** Called once per rendered screen frame from {@code Gui}, after the screen itself. */
    public static void render(GuiGraphicsExtractor g) {
        if (pending) {
            pending = false;
            start = System.nanoTime();
        }
        float opacity = Minecraft.getInstance().gui.screen() instanceof LiteMainMenuScreen menu ? menu.transitionOpacity() : 0F;
        if (start != 0L) {
            float t = Lite.since(start) / DURATION;
            opacity = Math.max(opacity, 1F - Lite.easeOut(t));
            if (t >= 1F) start = 0L;
        }
        if (opacity <= 0F) return;
        g.nextStratum();
        g.fill(0, 0, g.guiWidth(), g.guiHeight(), Lite.withAlpha(0xF8F9FC, opacity));
    }
}
