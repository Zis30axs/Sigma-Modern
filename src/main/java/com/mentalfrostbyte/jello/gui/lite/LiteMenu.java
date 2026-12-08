package com.mentalfrostbyte.jello.gui.lite;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/** The navigation bar and sheet shared by Lite's worlds, servers and game settings. */
final class LiteMenu {
    private LiteMenu() {}

    static LiteUi.Rect frame(int width, int height) {
        int margin = Math.clamp(width / 32, 6, 20);
        int w = Math.max(1, Math.min(650, width - 2 * margin));
        int h = Math.max(1, Math.min(470, height - 2 * Math.clamp(height / 32, 6, 16)));
        return new LiteUi.Rect((width - w) / 2, (height - h) / 2, w, h);
    }

    static void background(GuiGraphicsExtractor g, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            LiteWallpaper.render(g, width, height, 0F, 0F, 1F);
        } else {
            if (mc.options.getMenuBackgroundBlurriness() >= 1F) g.blurBeforeThisStratum();
            g.fill(0, 0, width, height, 0x36101520);
        }
        mc.gui.hud.extractDeferredSubtitles();
    }

    static void header(GuiGraphicsExtractor g, LiteUi.Rect frame, Component title) {
        LiteGlass.sheet(g, frame.x(), frame.y(), frame.w(), frame.h(), 16F);
        String label = LiteText.fit(LiteText.Face.TITLE, title.getString(), 19F, frame.w() - 58);
        LiteText.middle(g, LiteText.Face.TITLE, label, frame.x() + 44, frame.y() + 22, 19F, LiteTheme.p().ink());
        LiteUi.hairline(g, frame.x() + 12, frame.right() - 12, frame.y() + 40);
    }

    static Button back(LiteUi.Rect frame, Runnable action) {
        return iconButton(frame.x() + 10, frame.y() + 11, 23, CommonComponents.GUI_BACK,
            LiteIcons.Icon.CHEVRON_LEFT, LiteUi.Style.TINTED, action);
    }

    static Button button(int x, int y, int w, int h, Component label, LiteIcons.@Nullable Icon icon,
                         LiteUi.Style style, Runnable action) {
        return new MenuButton(x, y, w, h, label, icon, style, false, action);
    }

    static Button iconButton(int x, int y, int size, Component label, LiteIcons.Icon icon,
                             LiteUi.Style style, Runnable action) {
        return new MenuButton(x, y, size, size, label, icon, style, true, action);
    }

    private static final class MenuButton extends Button {
        private final LiteIcons.@Nullable Icon icon;
        private final LiteUi.Style style;
        private final boolean iconOnly;

        MenuButton(int x, int y, int w, int h, Component label, LiteIcons.@Nullable Icon icon,
                   LiteUi.Style style, boolean iconOnly, Runnable action) {
            super(x, y, w, h, label, button -> action.run(), DEFAULT_NARRATION);
            this.icon = icon;
            this.style = style;
            this.iconOnly = iconOnly;
            if (iconOnly) setTooltip(Tooltip.create(label));
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float tick) {
            LiteUi.Rect bounds = new LiteUi.Rect(getX(), getY(), getWidth(), getHeight());
            float size = bounds.h() >= 18 ? 7.5F : 7F;
            String label = this.iconOnly ? "" : LiteText.fit(LiteText.Face.TEXT, getMessage().getString(),
                size, bounds.w() - (this.icon == null ? 8 : 22));
            try (var fade = Lite.fade(getAlpha())) {
                LiteUi.button(g, bounds, label, this.icon, this.style, isHoveredOrFocused(), this.active);
                if (isFocused()) {
                    LiteShapes.ring(g, bounds.x() - 1, bounds.y() - 1, bounds.w() + 2, bounds.h() + 2,
                        8F, 2, LiteTheme.p().accent());
                }
            }
        }
    }
}
