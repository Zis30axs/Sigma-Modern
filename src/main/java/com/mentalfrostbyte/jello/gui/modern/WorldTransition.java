package com.mentalfrostbyte.jello.gui.modern;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Util;

/** The world layer of the in-game loading screen, drawn underneath the HUD. */
public final class WorldTransition {
    private static final long REVEAL_MS = 450L;
    private static final long PULSE_MS = 1800L;
    private final long startedAt = Util.getMillis();
    private long readyAt = -1L;

    public void reveal() {
        this.readyAt = Util.getMillis();
    }

    public boolean isRevealing() {
        return this.readyAt >= 0L;
    }

    public boolean isFinished() {
        return this.isRevealing() && Util.getMillis() - this.readyAt >= REVEAL_MS;
    }

    public void extract(GuiGraphicsExtractor graphics) {
        long now = Util.getMillis();
        float reveal = this.isRevealing() ? Math.clamp((now - this.readyAt) / (float)REVEAL_MS, 0F, 1F) : 0F;
        float opacity = 1F - reveal * reveal * (3F - 2F * reveal);
        if (opacity <= 0F) return;

        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        graphics.fill(0, 0, width, height, Math.round(255F * opacity) << 24);
        float radius = (float)Math.hypot(width, height) * 0.55F;
        for (int i = 0; i < 2; i++) {
            float phase = ((now - this.startedAt + i * PULSE_MS / 2) % PULSE_MS) / (float)PULSE_MS;
            int alpha = Math.round(160F * opacity * (1F - phase));
            RadarScopeDrawing.ring(graphics, width * 0.5F, height * 0.5F, Math.max(1F, radius * phase), alpha << 24 | 0x54DFC9);
        }
    }
}
