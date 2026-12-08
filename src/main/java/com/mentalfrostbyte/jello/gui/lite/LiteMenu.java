package com.mentalfrostbyte.jello.gui.lite;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.InputQuirks;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** Shared window, surfaces and native controls for the Lite game menus. */
final class LiteMenu {
    private static final int INK = 0xFF171C2D;
    private static final int BLUE = 0xFF1779EF;

    private LiteMenu() {}

    static LiteUi.Rect frame(int width, int height) {
        int w = Math.max(1, Math.min(850, width - 2 * Math.clamp(width / 35, 6, 24)));
        int h = Math.max(1, Math.min(550, height - 2 * Math.clamp(height / 31, 6, 16)));
        return new LiteUi.Rect((width - w) / 2, (height - h) / 2, w, h);
    }

    static void background(GuiGraphicsExtractor g, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            g.fillGradient(0, 0, width, height, Lite.a(0xFFBDD4FB), Lite.a(0xFFDCDCF4));
            float span = Math.max(width, height);
            LiteShapes.blob(g, width * 0.12F, height * 0.12F, span, span * 0.76F, 0xAEABC3FB);
            LiteShapes.blob(g, width * 0.48F, height * 0.04F, span * 0.72F, span * 0.48F, 0xD2E3F3FF);
            LiteShapes.blob(g, width * 0.92F, height * 0.41F, span * 0.85F, span * 0.9F, 0xAFACB0EA);
            LiteShapes.blob(g, width * 0.16F, height * 0.94F, span * 0.76F, span * 0.45F, 0x8CB8CBFA);
        } else {
            if (mc.options.getMenuBackgroundBlurriness() >= 1F) g.blurBeforeThisStratum();
            g.fill(0, 0, width, height, 0x402A385A);
        }
        mc.gui.hud.extractDeferredSubtitles();
    }

    private static void window(GuiGraphicsExtractor g, LiteUi.Rect r) {
        LiteShapes.shadow(g, r.x(), r.y(), r.w(), r.h(), 13, 12, 6, 0x33435B94);
        LiteShapes.gradient(g, r.x(), r.y(), r.w(), r.h(), 13, 0xADFAFCFF, 0xC6F0F2FC);
        LiteShapes.rim(g, r.x(), r.y(), r.w(), r.h(), 13, 0xFFFFFFFF, 0xC4FFFFFF, 0xDCFFFFFF);
    }

    static void panel(GuiGraphicsExtractor g, LiteUi.Rect r, int radius) {
        if (r.empty()) return;
        LiteShapes.shadow(g, r.x(), r.y(), r.w(), r.h(), radius, 4, 2, 0x21435483);
        LiteShapes.gradient(g, r.x(), r.y(), r.w(), r.h(), radius, 0xDBFFFFFF, 0xA8F5F6FF);
        LiteShapes.rim(g, r.x(), r.y(), r.w(), r.h(), radius, 0xF5FFFFFF, 0xA8FFFFFF, 0xC9FFFFFF);
    }

    static void rowCard(GuiGraphicsExtractor g, LiteUi.Rect r, boolean selected, boolean hovered) {
        if (r.empty()) return;
        LiteShapes.shadow(g, r.x(), r.y(), r.w(), r.h(), 8, 2, 1, 0x1E455780);
        int top = selected ? 0xFFDAE8FF : hovered ? 0xFFF3F8FF : 0xF8FFFFFF;
        int bottom = selected ? 0xFFD2E2FC : hovered ? 0xFFE8F2FF : 0xE8FBFCFF;
        LiteShapes.gradient(g, r.x(), r.y(), r.w(), r.h(), 8, top, bottom);
        LiteShapes.ring(g, r.x(), r.y(), r.w(), r.h(), 8, selected ? 2 : 1, selected ? 0xFF97BDF3 : 0x55D4DDED);
    }

    /** Draws the brand and returns the horizontal position immediately after the Lite badge. */
    private static float brand(GuiGraphicsExtractor g, float x, float cy, boolean compact) {
        float size = compact ? 9.5F : 13.5F;
        float glyph = compact ? 15F : 22F;
        LiteIcons.centered(g, LiteIcons.Icon.SIGMA, x + glyph * 0.38F, cy, glyph, BLUE);
        float nameX = x + glyph * 0.84F;
        LiteText.middle(g, LiteText.Face.TITLE, "Sigma Modern", nameX, cy, size, INK);
        float badgeX = nameX + LiteText.width(LiteText.Face.TITLE, "Sigma Modern", size) + 4F;
        float badgeSize = compact ? 6.8F : 8.3F;
        int width = (int)Math.ceil(LiteText.width(LiteText.Face.TEXT, "Lite", badgeSize)) + 10;
        int height = compact ? 10 : 13;
        LiteShapes.fill(g, Math.round(badgeX), Math.round(cy - height / 2F), width, height, height / 2F, 0xB8C8D8F7);
        LiteText.middleCentered(g, LiteText.Face.TEXT, "Lite", badgeX + width / 2F, cy, badgeSize, 0xFF475671);
        return badgeX + width;
    }

    static void brandHeader(GuiGraphicsExtractor g, LiteUi.Rect frame, Component title) {
        window(g, frame);
        float cy = frame.y() + 21F;
        boolean compact = frame.w() < 390;
        float end = brand(g, frame.x() + 42F, cy, compact);
        int divider = Math.round(end) + (compact ? 7 : 11);
        LiteUi.vline(g, divider, frame.y() + 14, frame.y() + 28);
        float titleX = divider + (compact ? 7 : 11);
        float size = compact ? 14F : 18F;
        LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, title.getString(),
            size, frame.right() - titleX - 8), titleX, cy, size, INK);
    }

    static void brandBar(GuiGraphicsExtractor g, LiteUi.Rect frame) {
        window(g, frame);
        float end = brand(g, frame.x() + 16, frame.y() + 12F, true);
        int divider = Math.round(end) + 9;
        LiteUi.vline(g, divider, frame.y() + 8, frame.y() + 16);
        LiteText.middle(g, LiteText.Face.TEXT, "MINECRAFT CLIENT", divider + 9, frame.y() + 12F, 6.3F, 0xFF64738E);
        LiteUi.hairline(g, frame.x() + 9, frame.right() - 9, frame.y() + 24);
    }

    static Button back(LiteUi.Rect frame, Runnable action) {
        return iconButton(frame.x() + 10, frame.y() + 10, 22, CommonComponents.GUI_BACK,
            LiteIcons.Icon.CHEVRON_LEFT, LiteUi.Style.TINTED, action);
    }

    static EditBox searchBox(Font font, LiteUi.Rect bounds, @Nullable EditBox previous, Component hint, boolean shortcut) {
        return new SearchBox(font, bounds, previous, hint, shortcut);
    }

    private static final class SearchBox extends EditBox {
        private final boolean shortcut;

        SearchBox(Font font, LiteUi.Rect bounds, @Nullable EditBox previous, Component hint, boolean shortcut) {
            super(font, bounds.x(), bounds.y(), bounds.w(), bounds.h(), hint);
            this.shortcut = shortcut;
            setTextColor(INK);
            setTextShadow(false);
            setMaxLength(128);
            if (previous != null) setValue(previous.getValue());
        }

        @Override
        protected int textInset() {
            return getWidth() < 70 ? 16 : 23;
        }

        private boolean showShortcut() {
            return shortcut && getWidth() >= 126 && getValue().isEmpty() && !isFocused();
        }

        @Override
        public int getInnerWidth() {
            return Math.max(1, getWidth() - textInset() - 6);
        }

        @Override
        protected void extractBorder(GuiGraphicsExtractor g) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            float cy = y + h / 2F;
            LiteShapes.gradient(g, x, y, w, h, 7, 0xDEF9FBFF, 0xD3F2F5FD);
            LiteShapes.ring(g, x, y, w, h, 7, isFocused() ? 2 : 1, isFocused() ? 0xFF71A8F2 : 0x998E9CB7);
            LiteIcons.centered(g, LiteIcons.Icon.SEARCH, x + textInset() * 0.48F, cy, w < 70 ? 9 : 12, 0xFF63718C);
            if (!getValue().isEmpty()) return;
            int right = getRight() - 6;
            if (showShortcut()) {
                String key = InputQuirks.REPLACE_CTRL_KEY_WITH_CMD_KEY ? "⌘ F" : "Ctrl + F";
                int badgeW = Math.round(LiteText.width(LiteText.Face.TEXT, key, 7.5F)) + 8;
                LiteShapes.fill(g, right - badgeW, Math.round(cy - 6), badgeW, 12, 4, 0xA4DCE5F3);
                LiteText.middleCentered(g, LiteText.Face.TEXT, key, right - badgeW / 2F, cy, 7.5F, 0xFF485572);
                right -= badgeW + 4;
            }
            int left = x + textInset() + (isFocused() ? 7 : 0);
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, getMessage().getString(), 8.5F, right - left),
                left, cy, 8.5F, 0xFF67748B);
        }
    }

    static Button button(int x, int y, int w, int h, Component label, LiteIcons.@Nullable Icon icon,
                         LiteUi.Style style, Runnable action) {
        return new MenuButton(x, y, w, h, label, icon, style, false, false, action);
    }

    static Button iconButton(int x, int y, int size, Component label, LiteIcons.Icon icon,
                             LiteUi.Style style, Runnable action) {
        return new MenuButton(x, y, size, size, label, icon, style, true, false, action);
    }

    static Button picker(int x, int y, int w, int h, Component value, LiteIcons.Icon icon, Runnable action) {
        return new MenuButton(x, y, w, h, value, icon, LiteUi.Style.TINTED, false, true, action);
    }

    private static final class MenuButton extends Button {
        private final LiteIcons.@Nullable Icon icon;
        private final LiteUi.Style style;
        private final boolean iconOnly;
        private final boolean picker;

        MenuButton(int x, int y, int w, int h, Component label, LiteIcons.@Nullable Icon icon,
                   LiteUi.Style style, boolean iconOnly, boolean picker, Runnable action) {
            super(x, y, w, h, label, button -> action.run(), DEFAULT_NARRATION);
            this.icon = icon;
            this.style = style;
            this.iconOnly = iconOnly;
            this.picker = picker;
            if (iconOnly) setTooltip(Tooltip.create(label));
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float tick) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            float size = h >= 23 ? 9F : h >= 18 ? 8F : 7F;
            float glyph = h >= 21 ? 12F : 10F;
            String label = iconOnly ? "" : LiteText.fit(LiteText.Face.TEXT, getMessage().getString(),
                size, w - (icon == null ? 8 : glyph + 10) - (picker ? 12 : 0));
            boolean highlighted = isHoveredOrFocused() && active;
            int top, bottom, ink;
            switch (style) {
                case PRIMARY -> { top = 0xFF589FFF; bottom = 0xFF2A80F1; ink = 0xFFFFFFFF; }
                case TINTED -> { top = 0xDBDAE8FC; bottom = 0xDEC6DBFA; ink = 0xFF126BCC; }
                case DANGER -> { top = 0xDDFCE8EC; bottom = 0xDDF5DCE2; ink = 0xFFAA2946; }
                default -> { top = 0xDDF3F6FC; bottom = 0xE2E4EAF5; ink = 0xFF414D66; }
            }
            try (var fade = Lite.fade(getAlpha() * (active ? 1F : 0.53F))) {
                float radius = Math.min(h / 2F, 7);
                LiteShapes.gradient(g, x, y, w, h, radius, top, bottom);
                if (highlighted) LiteShapes.fill(g, x, y, w, h, radius, style == LiteUi.Style.PRIMARY ? 0x170847A8 : 0x194072D5);
                LiteShapes.rim(g, x, y, w, h, radius, 0xE6FFFFFF, 0x91FFFFFF, 0xAFFFFFFF);
                if (isFocused()) LiteShapes.ring(g, x, y, w, h, radius, 2, BLUE);
                float gap = icon != null && !label.isEmpty() ? 4F : 0F;
                float span = LiteText.width(LiteText.Face.TEXT, label, size) + (icon == null ? 0F : glyph + gap);
                float left = x + (w - span - (picker ? 12 : 0)) / 2F, cy = y + h / 2F;
                if (icon != null) {
                    LiteIcons.centered(g, icon, left + glyph / 2F, cy, glyph, ink);
                    left += glyph + gap;
                }
                LiteText.middle(g, LiteText.Face.TEXT, label, left, cy, size, ink);
                if (picker) LiteIcons.centered(g, LiteIcons.Icon.CHEVRON_DOWN, x + w - 9, cy, 7, ink);
            }
        }
    }
}
