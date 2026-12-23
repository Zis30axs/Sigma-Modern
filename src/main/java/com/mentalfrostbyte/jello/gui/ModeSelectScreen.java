package com.mentalfrostbyte.jello.gui;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.lite.Lite;
import com.mentalfrostbyte.jello.gui.lite.LiteIcons;
import com.mentalfrostbyte.jello.gui.lite.LiteShapes;
import com.mentalfrostbyte.jello.gui.lite.LiteText;
import com.mentalfrostbyte.jello.gui.lite.ModeSelectArt;
import com.mentalfrostbyte.jello.gui.mainmenu.MainMenuRouter;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * The client-mode selector: "SIGMA PROD" over a column of glass cards on a dark night-blue backdrop - No Addons across
 * the top, Classic and Jello side by side, then a collapsible Modern / Lite card - and the social marks at the foot.
 *
 * <p>Laid out in the design's own units (a 1672×941 canvas, the cards 930 wide) and scaled to fit the screen, so it
 * keeps its proportions at any GUI scale. The cards' pictures come from {@link ModeSelectArt}.</p>
 */
public final class ModeSelectScreen extends Screen {
    /** The design's content box: the cards' column and everything above and below it. */
    private static final float CONTENT_W = 930F;
    private static final float CONTENT_TOP = 40F;
    private static final float CONTENT_H = 905F;
    private static final float CENTER_X = 836F;

    /** The modes the cards stand for; each one's index into {@link #hover}. */
    private enum Slot { NO_ADDONS, CLASSIC, JELLO, MODERN, LITE }

    private final @Nullable Screen returnScreen;
    private final boolean selectionRequired;
    private final long openedAt = System.nanoTime();
    private final float[] hover = new float[Slot.values().length];
    private boolean modernLiteExpanded;
    private long expandedAt;
    private float headerHover;
    private long lastFrame = System.nanoTime();

    public ModeSelectScreen(final @Nullable Screen returnScreen) {
        this(returnScreen, false);
    }

    public ModeSelectScreen(final @Nullable Screen returnScreen, final boolean selectionRequired) {
        super(Component.literal("Select Client Mode"));
        this.returnScreen = returnScreen;
        this.selectionRequired = selectionRequired;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // --- layout -----------------------------------------------------------------------------------------

    private record Box(int x, int y, int w, int h, float r) {
        boolean contains(final double px, final double py) {
            return px >= this.x && px < this.x + this.w && py >= this.y && py < this.y + this.h;
        }
    }

    private record Layout(float s, float ox, float oy, Box noAddons, Box classic, Box jello, Box header, Box split) {
        float x(final float design) {
            return this.ox + design * this.s;
        }

        float y(final float design) {
            return this.oy + design * this.s;
        }
    }

    private Layout layout() {
        // Reserve room for the expanded choices so the header stays under the pointer when toggled.
        float s = Math.min(this.width * 0.62F / CONTENT_W, this.height * 0.93F / CONTENT_H);
        float ox = this.width / 2F - CENTER_X * s;
        float oy = (this.height - CONTENT_H * s) / 2F - CONTENT_TOP * s;
        return new Layout(s, ox, oy,
            box(ox, oy, s, 373, 220, 926, 141, 14),
            box(ox, oy, s, 373, 383, 456, 121, 12),
            box(ox, oy, s, 849, 383, 450, 121, 12),
            box(ox, oy, s, 371, 530, 930, 104, 14),
            box(ox, oy, s, 371, 646, 930, 206, 20));
    }

    private static Box box(final float ox, final float oy, final float s, final float x, final float y, final float w,
                           final float h, final float r) {
        int left = Math.round(ox + x * s), top = Math.round(oy + y * s);
        int right = Math.round(ox + (x + w) * s), bottom = Math.round(oy + (y + h) * s);
        return new Box(left, top, Math.max(1, right - left), Math.max(1, bottom - top), r * s);
    }

    /** Which mode's card is under the pointer, or {@code null}; the wide card answers by the side of its diagonal. */
    private @Nullable Slot slotAt(final Layout l, final double x, final double y) {
        if (l.noAddons.contains(x, y)) return Slot.NO_ADDONS;
        if (l.classic.contains(x, y)) return Slot.CLASSIC;
        if (l.jello.contains(x, y)) return Slot.JELLO;
        if (this.modernLiteExpanded && l.split.contains(x, y)) {
            float t = (float) ((y - l.split.y) / l.split.h);
            return x < l.split.x + l.split.w * ModeSelectArt.splitAt(t) ? Slot.MODERN : Slot.LITE;
        }
        return null;
    }

    private static ClientMode mode(final Slot slot) {
        return switch (slot) {
            case NO_ADDONS -> ClientMode.NO_ADDONS;
            case CLASSIC -> ClientMode.CLASSIC;
            case JELLO -> ClientMode.JELLO;
            case MODERN -> ClientMode.SIGMA_MODERN;
            case LITE -> ClientMode.SIGMA_LITE;
        };
    }

    private boolean current(final Slot slot) {
        return !this.selectionRequired && Client.getInstance().getClientModeManager().get() == mode(slot);
    }

    // --- drawing ----------------------------------------------------------------------------------------

    @Override
    public void extractBackground(final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY, final float a) {
        // The selector paints its own backdrop: no vanilla panorama or blur behind it.
    }

    @Override
    public void extractRenderState(final GuiGraphicsExtractor g, final int mouseX, final int mouseY, final float a) {
        long now = System.nanoTime();
        float dt = Math.min(0.1F, (now - this.lastFrame) / 1_000_000_000F);
        this.lastFrame = now;
        float t = Lite.since(this.openedAt);

        ModeSelectArt.background(g, this.width, this.height, t);
        Layout l = this.layout();
        this.headerHover = Lite.approach(this.headerHover, l.header.contains(mouseX, mouseY) ? 1F : 0F, dt, 14F);
        Slot hovered = this.slotAt(l, mouseX, mouseY);
        for (Slot slot : Slot.values()) {
            this.hover[slot.ordinal()] = Lite.approach(this.hover[slot.ordinal()], slot == hovered ? 1F : 0F, dt, 14F);
        }

        this.rise(g, t, 0, () -> this.title(g, l));
        this.rise(g, t, 1, () -> this.plainCard(g, l, ModeSelectArt.Card.NO_ADDONS, l.noAddons, Slot.NO_ADDONS));
        this.rise(g, t, 2, () -> this.plainCard(g, l, ModeSelectArt.Card.CLASSIC, l.classic, Slot.CLASSIC));
        this.rise(g, t, 2, () -> this.plainCard(g, l, ModeSelectArt.Card.JELLO, l.jello, Slot.JELLO));
        this.rise(g, t, 3, () -> this.modernLiteHeader(g, l));
        if (this.modernLiteExpanded) {
            this.rise(g, Lite.since(this.expandedAt), 0, () -> this.splitCard(g, l));
        }
        this.rise(g, t, 4, () -> this.social(g, l));
    }

    /** Fades and springs element {@code order} up into place, a beat after the one before it. */
    private void rise(final GuiGraphicsExtractor g, final float t, final int order, final Runnable draw) {
        float local = t - order * 0.055F;
        if (local <= 0F) return;
        float drop = (1F - Lite.springOut(local, 0.12F)) * 10F;
        try (Lite.Fade ignored = Lite.fade(Lite.clamp01(local / 0.3F))) {
            g.pose().pushMatrix();
            try {
                g.pose().translate(0F, drop);
                draw.run();
            } finally {
                g.pose().popMatrix();
            }
        }
    }

    private void title(final GuiGraphicsExtractor g, final Layout l) {
        float big = 95F * l.s / 0.71F, small = 42F * l.s / 0.71F, gap = 6F * l.s;
        String name = Client.NAME.toUpperCase(java.util.Locale.ROOT);
        float nameW = LiteText.width(LiteText.Face.TEXT, name, big);
        float tagW = LiteText.width(LiteText.Face.TEXT, "PROD", small);
        float x = this.width / 2F - (nameW + gap + tagW) / 2F;
        LiteText.draw(g, LiteText.Face.TEXT, name, x, l.y(52F), big, 0xFFFFFFFF);
        LiteText.draw(g, LiteText.Face.TEXT, "PROD", x + nameW + gap, l.y(48F), small, 0xFFFFFFFF);
    }

    private int lift(final Layout l, final Slot slot) {
        return Math.round(this.hover[slot.ordinal()] * Math.max(1F, 6F * l.s));
    }

    private void plainCard(final GuiGraphicsExtractor g, final Layout l, final ModeSelectArt.Card card, final Box b, final Slot slot) {
        float h = this.hover[slot.ordinal()];
        int y = b.y - this.lift(l, slot);
        LiteShapes.shadow(g, b.x, y, b.w, b.h, b.r, 8F * l.s + 4F * h, 2, Lite.withAlpha(0x000000, 0.35F + 0.15F * h));
        ModeSelectArt.card(g, card, b.x, y, b.w, b.h, b.r);
        if (h > 0.01F) {
            LiteShapes.fill(g, b.x, y, b.w, b.h, b.r, Lite.withAlpha(0xFFFFFF, 0.06F * h));
            LiteShapes.ring(g, b.x, y, b.w, b.h, b.r, 1, Lite.withAlpha(0xFFFFFF, 0.4F * h));
        }
        ModeSelectArt.labels(g, card, b.x, y, b.w, b.h);
        if (this.current(slot)) {
            this.inUse(g, l, b.x + b.w - 14F * l.s, y + 12F * l.s, true);
        }
    }

    private void modernLiteHeader(final GuiGraphicsExtractor g, final Layout l) {
        Box b = l.header;
        float cy = b.y + b.h / 2F;
        float highlight = this.modernLiteExpanded ? 1F : this.headerHover;
        LiteShapes.shadow(g, b.x, b.y, b.w, b.h, b.r, 14F * l.s, 0, Lite.withAlpha(0x7B5CFF, 0.35F + 0.2F * highlight));
        LiteShapes.fill(g, b.x, b.y, b.w, b.h, b.r, Lite.mix(0xFF1B1933, 0xFF302952, this.headerHover));
        LiteShapes.ring(g, b.x, b.y, b.w, b.h, b.r, 1, Lite.withAlpha(0xDCD0FF, 0.5F + 0.4F * highlight));
        LiteIcons.centered(g, LiteIcons.Icon.SIGMA, b.x + 54F * l.s, cy, 46F * l.s, 0xFFDCD0FF);
        LiteText.middle(g, LiteText.Face.TEXT, "Modern / Lite", b.x + 100F * l.s, cy, 42F * l.s, 0xFFFFFFFF);
        LiteIcons.centered(g, this.modernLiteExpanded ? LiteIcons.Icon.CHEVRON_DOWN : LiteIcons.Icon.CHEVRON_RIGHT,
            b.x + b.w - 50F * l.s, cy, 42F * l.s, 0xFFFFFFFF);

        float right = b.x + b.w - 96F * l.s;
        String name = this.current(Slot.MODERN) ? "Modern" : this.current(Slot.LITE) ? "Lite" : null;
        if (!this.modernLiteExpanded && name != null) {
            this.inUse(g, l, right, cy - 13F * l.s, true, name + " · " + Lite.t("In use", "使用中"));
        } else {
            LiteText.middleRight(g, LiteText.Face.LIGHT, ModeSelectArt.VERSIONS, right, cy, 28F * l.s, 0xFFA3A4B8);
        }
    }

    private void splitCard(final GuiGraphicsExtractor g, final Layout l) {
        Box b = l.split;
        float hm = this.hover[Slot.MODERN.ordinal()], hl = this.hover[Slot.LITE.ordinal()];
        float h = Math.max(hm, hl);
        int y = b.y - Math.max(this.lift(l, Slot.MODERN), this.lift(l, Slot.LITE));
        // The design's violet glow around the wide card, a little stronger under the pointer.
        LiteShapes.shadow(g, b.x, y, b.w, b.h, b.r, 14F * l.s + 4F * h, 0, Lite.withAlpha(0x7B5CFF, 0.55F + 0.2F * h));
        ModeSelectArt.card(g, ModeSelectArt.Card.SPLIT, b.x, y, b.w, b.h, b.r);
        if (hm > 0.01F) ModeSelectArt.half(g, true, b.x, y, b.w, b.h, b.r, Lite.withAlpha(0xFFFFFF, 0.08F * hm));
        if (hl > 0.01F) ModeSelectArt.half(g, false, b.x, y, b.w, b.h, b.r, Lite.withAlpha(0xFFFFFF, 0.08F * hl));
        ModeSelectArt.labels(g, ModeSelectArt.Card.SPLIT, b.x, y, b.w, b.h);
        if (this.current(Slot.MODERN)) {
            this.inUse(g, l, b.x + 20F * l.s, y + 18F * l.s, false);
        } else if (this.current(Slot.LITE)) {
            this.inUse(g, l, b.x + b.w - 20F * l.s, y + 18F * l.s, true);
        }
    }

    /** A small dark capsule with a green dot: the mode in use. {@code fromRight} anchors it by its right edge. */
    private void inUse(final GuiGraphicsExtractor g, final Layout l, final float anchorX, final float top, final boolean fromRight) {
        this.inUse(g, l, anchorX, top, fromRight, Lite.t("In use", "使用中"));
    }

    private void inUse(final GuiGraphicsExtractor g, final Layout l, final float anchorX, final float top,
                       final boolean fromRight, final String label) {
        float size = 13F * l.s / 0.71F;
        float pad = 10F * l.s, dot = 8F * l.s;
        int h = Math.max(6, Math.round(26F * l.s));
        int w = Math.round(pad * 2F + dot + 6F * l.s + LiteText.width(LiteText.Face.TEXT, label, size));
        int x = Math.round(fromRight ? anchorX - w : anchorX), y = Math.round(top);
        LiteShapes.fill(g, x, y, w, h, h, 0x99000000);
        LiteShapes.ring(g, x, y, w, h, h, 1, 0x40FFFFFF);
        float cy = y + h / 2F;
        LiteShapes.circle(g, Math.round(x + pad), Math.round(cy - dot / 2F), Math.max(2, Math.round(dot)), Lite.GREEN);
        LiteText.middle(g, LiteText.Face.TEXT, label, x + pad + dot + 6F * l.s, cy, size, 0xFFFFFFFF);
    }

    /** The social marks: decoration only, as on the old selector - the client has no links to open from them. */
    private void social(final GuiGraphicsExtractor g, final Layout l) {
        float cy = l.y(this.modernLiteExpanded ? 920F : 740F), icon = 44F * l.s;
        int ink = 0xF2FFFFFF;
        LiteIcons.centered(g, LiteIcons.Icon.YOUTUBE, l.x(720F), cy, icon, ink);
        LiteIcons.centered(g, LiteIcons.Icon.REDDIT, l.x(836F), cy, icon, ink);
        LiteIcons.centered(g, LiteIcons.Icon.DISCORD, l.x(950F), cy, icon, ink);
        int top = Math.round(cy - 16F * l.s), bottom = Math.round(cy + 16F * l.s);
        for (float sx : new float[]{777F, 894F}) {
            int x = Math.round(l.x(sx));
            g.fill(x, top, x + 1, bottom, Lite.a(0x4DFFFFFF));
        }
    }

    // --- input ------------------------------------------------------------------------------------------

    @Override
    public boolean mouseClicked(final MouseButtonEvent event, final boolean doubleClick) {
        if (event.button() != 0) {
            return super.mouseClicked(event, doubleClick);
        }
        Layout l = this.layout();
        if (l.header.contains(event.x(), event.y())) {
            this.modernLiteExpanded = !this.modernLiteExpanded;
            if (this.modernLiteExpanded) this.expandedAt = System.nanoTime();
            return true;
        }
        Slot slot = this.slotAt(l, event.x(), event.y());
        if (slot == null) {
            return super.mouseClicked(event, doubleClick);
        }
        Client.getInstance().getClientModeManager().set(mode(slot));
        Client.getInstance().saveConfig();
        MainMenuRouter.openSelected();
        return true;
    }

    @Override
    public boolean keyPressed(final KeyEvent event) {
        if (event.isEscape()) {
            if (this.modernLiteExpanded) {
                this.modernLiteExpanded = false;
            } else if (!this.selectionRequired) {
                this.onClose();
            }
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        if (this.selectionRequired) {
            return;
        }
        if (this.returnScreen != null) {
            this.minecraft.gui.setScreen(this.returnScreen);
        } else {
            MainMenuRouter.openSelected();
        }
    }
}
