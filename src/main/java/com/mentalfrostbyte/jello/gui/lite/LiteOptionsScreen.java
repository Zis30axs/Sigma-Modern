package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.jello.gui.lite.LiteIcons.Icon;
import com.mentalfrostbyte.jello.gui.lite.LiteUi.Rect;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.CreditsAndAttributionScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.AccessibilityOptionsScreen;
import net.minecraft.client.gui.screens.options.ChatOptionsScreen;
import net.minecraft.client.gui.screens.options.LanguageSelectScreen;
import net.minecraft.client.gui.screens.options.OnlineOptionsScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.options.SkinCustomizationScreen;
import net.minecraft.client.gui.screens.options.SoundOptionsScreen;
import net.minecraft.client.gui.screens.options.WorldOptionsScreen;
import net.minecraft.client.gui.screens.options.controls.ControlsScreen;
import net.minecraft.client.gui.screens.packs.PackSelectionScreen;
import net.minecraft.client.gui.screens.telemetry.TelemetryInfoScreen;
import net.minecraft.network.chat.Component;

/** The game's settings hub, arranged as grouped lists inside the Lite menu sheet. */
public final class LiteOptionsScreen extends OptionsScreen {
    private static final int ROWS_PER_GROUP = 5;
    private final Options options;
    private Rect frame;
    private Rect game;
    private Rect preferences;
    private int shortcutY;

    public LiteOptionsScreen(Screen parent, Options options, boolean inWorld) {
        super(parent, options, inWorld);
        this.options = options;
    }

    private record Entry(String key, Icon icon, int color, Supplier<Screen> destination) {}

    @Override
    protected void init() {
        this.frame = LiteMenu.frame(this.width, this.height);
        this.addRenderableWidget(LiteMenu.back(this.frame, this::onClose));

        int inset = 12;
        int gap = 9;
        int colW = (this.frame.w() - 2 * inset - gap) / 2;
        int left = this.frame.x() + inset;
        int right = left + colW + gap;
        this.shortcutY = this.frame.y() + 46;
        int listY = this.shortcutY + 43;
        int rowH = Math.clamp((this.frame.bottom() - listY - inset) / ROWS_PER_GROUP, 14, 49);
        this.game = new Rect(left, listY, colW, ROWS_PER_GROUP * rowH);
        this.preferences = new Rect(right, listY, colW, ROWS_PER_GROUP * rowH);

        // Keep the real option widget for its range, localized value, keyboard handling and reset action.
        this.addRenderableWidget(this.options.fov().createButton(this.options, left, this.shortcutY, colW));
        Component shortcut = Component.translatable(this.isInWorld() ? "options.worldOptions.button" : "options.online");
        this.addRenderableWidget(LiteMenu.button(right, this.shortcutY, colW, 20, shortcut,
            this.isInWorld() ? Icon.CUBE : Icon.GLOBE, LiteUi.Style.TINTED, () -> this.minecraft.gui.setScreen(this.isInWorld()
                ? new WorldOptionsScreen(this, Objects.requireNonNull(this.minecraft.level))
                : new OnlineOptionsScreen(this, this.options))));

        addRows(this.game, List.of(
            new Entry("options.video", Icon.MONITOR, Lite.BLUE, () -> net.caffeinemc.mods.sodium.client.gui.VideoSettingsScreen.createScreen(this)),
            new Entry("options.sounds", Icon.SPEAKER, Lite.PINK, () -> new SoundOptionsScreen(this, this.options)),
            new Entry("options.controls", Icon.KEYBOARD, Lite.INDIGO, () -> new ControlsScreen(this, this.options)),
            new Entry("options.skinCustomisation", Icon.PERSON, Lite.ORANGE, () -> new SkinCustomizationScreen(this, this.options)),
            new Entry("options.resourcepack", Icon.LAYERS, Lite.TEAL, () -> new PackSelectionScreen(
                this.minecraft.getResourcePackRepository(), repository -> {
                    this.options.updateResourcePacks(repository);
                    this.minecraft.gui.setScreen(this);
                }, this.minecraft.getResourcePackDirectory(), Component.translatable("resourcePack.title")))
        ));
        addRows(this.preferences, List.of(
            new Entry("options.language", Icon.GLOBE, Lite.BLUE, () -> new LanguageSelectScreen(this, this.options, this.minecraft.getLanguageManager())),
            new Entry("options.chat", Icon.TEXT, Lite.GREEN, () -> new ChatOptionsScreen(this, this.options)),
            new Entry("options.accessibility", Icon.HAND, Lite.INDIGO, () -> new AccessibilityOptionsScreen(this, this.options)),
            new Entry("options.telemetry", Icon.CHART, Lite.TEAL, () -> new TelemetryInfoScreen(this, this.options)),
            new Entry("options.credits_and_attribution", Icon.INFO, Lite.GRAY, () -> new CreditsAndAttributionScreen(this))
        ));
    }

    private void addRows(Rect group, List<Entry> entries) {
        int h = group.h() / entries.size();
        int y = group.y();
        for (Entry entry : entries) {
            Row row = new Row(group.x(), y, group.w(), h, entry);
            if (entry.key().equals("options.telemetry") && !this.minecraft.allowsTelemetry()) {
                row.active = false;
                row.setTooltip(Tooltip.create(Component.translatable("options.telemetry.disabled")));
            }
            this.addRenderableWidget(row);
            y += h;
        }
    }

    @Override
    protected void repositionElements() {
        this.rebuildWidgets();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float tick) {
        LiteMenu.background(g, this.width, this.height);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float tick) {
        LiteMenu.header(g, this.frame, this.title);
        // Vanilla draws the slider's current value in white. Give it a contrasting track on the light sheet.
        LiteShapes.fill(g, this.game.x(), this.shortcutY, this.game.w(), 20, 10, 0xFF41658A);
        drawGroup(g, this.game, Component.translatable("createWorld.tab.game.title").getString());
        drawGroup(g, this.preferences, Component.translatable("options.video.preferences.header").getString());
        super.extractRenderState(g, mouseX, mouseY, tick);
    }

    private static void drawGroup(GuiGraphicsExtractor g, Rect group, String label) {
        LiteUi.caption(g, label, group.x() + 6, group.y() - 8);
        LiteUi.card(g, group, 9);
        for (int i = 1; i < ROWS_PER_GROUP; i++) {
            LiteUi.hairline(g, group.x() + 26, group.right() - 5, group.y() + i * group.h() / ROWS_PER_GROUP);
        }
    }

    private final class Row extends Button {
        private final Entry entry;
        private final int tile;
        private final float textSize;
        private final String label;

        Row(int x, int y, int w, int h, Entry entry) {
            super(x, y, w, h, Component.translatable(entry.key()),
                button -> LiteOptionsScreen.this.minecraft.gui.setScreen(entry.destination().get()), DEFAULT_NARRATION);
            this.entry = entry;
            this.tile = Math.clamp(h - 6, 10, 19);
            this.textSize = w < 165 ? 8F : 9F;
            String full = this.getMessage().getString().replaceFirst("(\\.\\.\\.|…)$", "");
            this.label = LiteText.fit(LiteText.Face.TEXT, full, this.textSize, w - 25 - this.tile);
            if (!this.label.equals(full)) this.setTooltip(Tooltip.create(this.getMessage()));
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float tick) {
            int x = this.getX(), y = this.getY(), w = this.getWidth(), h = this.getHeight();
            LiteTheme.Palette p = LiteTheme.p();
            float cy = y + h / 2F;
            try (var fade = Lite.fade(this.getAlpha() * (this.active ? 1F : 0.48F))) {
                if (this.active && this.isHoveredOrFocused()) LiteShapes.fill(g, x + 2, y + 1, w - 4, h - 2, 7, p.wash(0.13F));
                if (this.isFocused()) LiteShapes.ring(g, x + 2, y + 1, w - 4, h - 2, 7, 2, p.accent());
                LiteUi.tile(g, this.entry.icon(), x + 6, Math.round(cy - this.tile / 2F), this.tile, this.entry.color());
                LiteText.middle(g, LiteText.Face.TEXT, this.label, x + 11 + this.tile, cy, this.textSize, p.ink());
                LiteIcons.centered(g, Icon.CHEVRON_RIGHT, x + w - 8F, cy, 6.5F, p.ink3());
            }
        }
    }
}
