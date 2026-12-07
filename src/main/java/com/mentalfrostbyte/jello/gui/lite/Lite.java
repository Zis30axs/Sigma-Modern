package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.ClientMode;
import com.mentalfrostbyte.jello.module.ModuleCategory;

/**
 * SigmaModern Lite: the white, quiet branch of SigmaModern.
 *
 * <p>Lite shares nothing visual with SigmaModern. It is built from the old Jello's white-and-Helvetica restraint and
 * the iOS 26 vocabulary - frosted light glass with a specular rim, continuous ("squircle") corners, inset grouped
 * lists, capsule controls and spring motion. This class holds what every Lite surface agrees on: the palette, one
 * colour per module category (the way the iOS Settings app tints its rows), the group alpha that fades whole
 * blocks, and the motion helpers.</p>
 *
 * <p>Everything here is render-thread state; GUI extraction never runs concurrently.</p>
 */
public final class Lite {
    // Labels, light mode.
    public static final int INK = 0xFF1D1D1F;
    public static final int INK_2 = 0xFF6E6E73;
    public static final int INK_3 = 0xFFA1A1A6;
    public static final int INK_4 = 0xFFC7C7CC;
    public static final int SEPARATOR = 0x1E3C3C43;

    // Surfaces.
    public static final int PAPER = 0xFFF5F5F7;
    public static final int GROUPED = 0xFFF2F2F7;
    public static final int CARD = 0xFFFFFFFF;
    public static final int FILL = 0x14787880;
    public static final int FILL_2 = 0x28787880;

    // System colours.
    public static final int BLUE = 0xFF007AFF;
    public static final int GREEN = 0xFF34C759;
    public static final int RED = 0xFFFF3B30;
    public static final int ORANGE = 0xFFFF9500;
    public static final int YELLOW = 0xFFFFCC00;
    public static final int TEAL = 0xFF30B0C7;
    public static final int CYAN = 0xFF32ADE6;
    public static final int MINT = 0xFF00C7BE;
    public static final int INDIGO = 0xFF5856D6;
    public static final int PURPLE = 0xFFAF52DE;
    public static final int PINK = 0xFFFF2D55;
    public static final int GRAY = 0xFF8E8E93;

    private static float groupAlpha = 1F;

    private Lite() {}

    /** Whether the client is presenting SigmaModern Lite. */
    public static boolean active() {
        Client client = Client.getInstance();
        return client != null && client.getClientModeManager().get() == ClientMode.SIGMA_LITE;
    }

    /** The tint of a category's icon tile, as the Settings app colours its rows. */
    public static int categoryColor(ModuleCategory category) {
        return switch (category) {
            case COMBAT -> RED;
            case MOVEMENT -> BLUE;
            case PLAYER -> GREEN;
            case ITEM -> ORANGE;
            case WORLD -> CYAN;
            case RENDER -> PURPLE;
            case INTERFACE -> INDIGO;
            case EXPLOIT -> PINK;
            case MISC -> GRAY;
        };
    }

    // --- group alpha -----------------------------------------------------------------------------------

    /**
     * Fades everything Lite draws until the scope closes; nested scopes multiply. Every Lite primitive (shapes, text,
     * icons) honours it, so a whole card or a row fades by wrapping it.
     */
    public static Fade fade(float alpha) {
        return new Fade(alpha);
    }

    public static final class Fade implements AutoCloseable {
        private final float previous;

        private Fade(float alpha) {
            this.previous = groupAlpha;
            groupAlpha = this.previous * clamp01(alpha);
        }

        @Override
        public void close() {
            groupAlpha = this.previous;
        }
    }

    public static float groupAlpha() {
        return groupAlpha;
    }

    /** Applies the current {@link #fade} to an ARGB colour. */
    public static int a(int argb) {
        if (groupAlpha >= 1F) return argb;
        return Math.round((argb >>> 24) * groupAlpha) << 24 | argb & 0x00FFFFFF;
    }

    /** {@code argb} with its alpha multiplied by {@code alpha}. */
    public static int alpha(int argb, float alpha) {
        return Math.round((argb >>> 24) * clamp01(alpha)) << 24 | argb & 0x00FFFFFF;
    }

    /** {@code rgb} at an absolute alpha of {@code alpha} (0..1). */
    public static int withAlpha(int rgb, float alpha) {
        return Math.round(255 * clamp01(alpha)) << 24 | rgb & 0x00FFFFFF;
    }

    public static int mix(int a, int b, float t) {
        t = clamp01(t);
        int aa = a >>> 24, ar = a >> 16 & 0xFF, ag = a >> 8 & 0xFF, ab = a & 0xFF;
        int ba = b >>> 24, br = b >> 16 & 0xFF, bg = b >> 8 & 0xFF, bb = b & 0xFF;
        return Math.round(aa + (ba - aa) * t) << 24 | Math.round(ar + (br - ar) * t) << 16
            | Math.round(ag + (bg - ag) * t) << 8 | Math.round(ab + (bb - ab) * t);
    }

    // --- motion ----------------------------------------------------------------------------------------

    public static float clamp01(float t) {
        return t < 0F ? 0F : t > 1F ? 1F : t;
    }

    /** Exponential approach: frame-rate independent, never overshoots. */
    public static float approach(float current, float target, float dt, float speed) {
        return current + (target - current) * (1F - (float) Math.exp(-dt * speed));
    }

    /** Fast start, gentle settle. */
    public static float easeOut(float t) {
        t = clamp01(t);
        float inv = 1F - t;
        return 1F - inv * inv * inv;
    }

    public static float easeInOut(float t) {
        t = clamp01(t);
        return t < 0.5F ? 4F * t * t * t : 1F - (float) Math.pow(-2F * t + 2F, 3) / 2F;
    }

    /**
     * The settle of an underdamped spring released at t = 0 from 0 towards 1: the slight overshoot iOS gives a sheet
     * or a dock. {@code bounce} 0 is critically damped, 0.3 is lively.
     */
    public static float springOut(float t, float bounce) {
        if (t <= 0F) return 0F;
        if (t >= 1.6F) return 1F;
        float omega = 9.5F;
        float zeta = 1F - clamp01(bounce);
        if (zeta >= 1F) {
            return 1F - (1F + omega * t) * (float) Math.exp(-omega * t);
        }
        float wd = omega * (float) Math.sqrt(1F - zeta * zeta);
        float decay = (float) Math.exp(-zeta * omega * t);
        return 1F - decay * ((float) Math.cos(wd * t) + zeta * omega / wd * (float) Math.sin(wd * t));
    }

    /** Seconds since {@code nanos}. */
    public static float since(long nanos) {
        return (System.nanoTime() - nanos) / 1_000_000_000F;
    }

    /**
     * A damped spring that follows a moving target, for things the pointer drives (a lens sliding under the pointer,
     * a dock icon swelling). Frame-rate independent; integrates in small steps so a long frame can't blow it up.
     */
    public static final class Spring {
        private float value;
        private float velocity;
        private boolean started;
        private final float stiffness;
        private final float damping;

        public Spring(float stiffness, float damping) {
            this.stiffness = stiffness;
            this.damping = damping;
        }

        public float update(float target, float dt) {
            if (!this.started) {
                this.started = true;
                this.value = target;
                return this.value;
            }
            float remaining = Math.min(dt, 0.1F);
            while (remaining > 0F) {
                float step = Math.min(remaining, 1F / 240F);
                float force = (target - this.value) * this.stiffness - this.velocity * this.damping;
                this.velocity += force * step;
                this.value += this.velocity * step;
                remaining -= step;
            }
            if (Math.abs(target - this.value) < 1.0E-4F && Math.abs(this.velocity) < 1.0E-3F) {
                this.value = target;
                this.velocity = 0F;
            }
            return this.value;
        }

        public void snap(float value) {
            this.started = true;
            this.value = value;
            this.velocity = 0F;
        }

        public float value() {
            return this.value;
        }
    }

    /**
     * Whether the client's own language (the language picked in Sigma's settings, not the game's) is Chinese, which
     * Lite's own wording follows; every other language reads Lite's text in English.
     */
    public static boolean chinese() {
        Client client = Client.getInstance();
        if (client == null) return false;
        return client.getTranslations().selected() == com.mentalfrostbyte.jello.lang.ClientLanguage.ZH_CN;
    }

    /** {@code en}, or {@code zh} while the client is in Chinese. */
    public static String t(String en, String zh) {
        return chinese() ? zh : en;
    }

    public static boolean inside(double mx, double my, float x, float y, float w, float h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
}
