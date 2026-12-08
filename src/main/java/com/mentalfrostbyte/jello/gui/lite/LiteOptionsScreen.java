package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.jello.gui.lite.LiteIcons.Icon;
import com.mentalfrostbyte.jello.gui.lite.LiteOptionCategories.Category;
import com.mentalfrostbyte.jello.gui.lite.LiteOptionCategories.Link;
import com.mentalfrostbyte.jello.gui.lite.LiteUi.Rect;
import com.mentalfrostbyte.jello.gui.modern.ModernBlocks;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ScrollableLayout;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.FrameLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** A searchable settings sheet. Each pane uses native scroll and keyboard navigation. */
public final class LiteOptionsScreen extends OptionsScreen {
    private final Options options;
    private final List<AbstractWidget> values = new ArrayList<>();
    private List<Category> categories;
    private int selected;
    private Rect frame;
    private Rect sidebar;
    private Rect panel;
    private EditBox search;
    private AbstractWidget navigation;
    private AbstractWidget details;
    private int previousMipmaps;
    private int previousAnisotropy;
    private TextureFilteringMethod previousFiltering;

    public LiteOptionsScreen(Screen parent, Options options, boolean inWorld) {
        super(parent, options, inWorld);
        this.options = options;
    }

    @Override
    protected void init() {
        flushValues();
        this.categories = LiteOptionCategories.create(this, this.options);
        this.frame = LiteMenu.frame(this.width, this.height);
        int inset = compact() ? 7 : 12;
        int gap = compact() ? 5 : 9;
        int top = this.frame.y() + (compact() ? 56 : 63);
        int sideWidth = Math.round((this.frame.w() - inset * 2 - gap) * 0.27F);
        this.sidebar = new Rect(this.frame.x() + inset, top, sideWidth, this.frame.bottom() - inset - top);
        this.panel = new Rect(this.sidebar.right() + gap, top, this.frame.right() - inset - this.sidebar.right() - gap, this.sidebar.h());
        int buttonY = this.frame.y() + (compact() ? 28 : 32);
        this.addRenderableWidget(LiteMenu.iconButton(this.sidebar.x(), buttonY, 20, net.minecraft.network.chat.CommonComponents.GUI_BACK,
            Icon.CHEVRON_LEFT, LiteUi.Style.PLAIN, this::onClose));
        int searchWidth = Math.clamp(this.frame.w() / 3, 85, 172);
        Rect searchRect = new Rect(this.panel.right() - searchWidth, buttonY, searchWidth, 20);
        this.search = this.addRenderableWidget(LiteMenu.searchBox(this.font, searchRect, this.search, text("search"), true));
        this.search.setResponder(ignored -> updateResults());
        this.navigation = null;
        this.details = null;
        updateResults();
    }

    @Override
    protected void repositionElements() {
        rebuildWidgets();
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("sigma.lite.options." + key, args);
    }

    private boolean compact() {
        return this.frame.w() < 445 || this.frame.h() < 260;
    }

    private String query() {
        return this.search.getValue().strip().toLowerCase(Locale.ROOT);
    }

    private static boolean matches(String value, String query) {
        return value.toLowerCase(Locale.ROOT).contains(query);
    }

    private String optionLabel(OptionInstance<?> option) {
        if (option == this.options.fov()) return text("fov").getString();
        if (option == this.options.graphicsPreset()) return Component.translatable("options.graphics").getString();
        return option.toString();
    }

    private boolean matchesOption(OptionInstance<?> option, String query) {
        return matches(option.toString(), query) || matches(optionLabel(option), query);
    }

    private Icon optionIcon(OptionInstance<?> option) {
        if (option == this.options.fov()) return Icon.EYE;
        if (option == this.options.graphicsPreset()) return Icon.LAYERS;
        if (option == this.options.renderDistance()) return Icon.GLOBE_LINES;
        if (option == this.options.framerateLimit()) return Icon.PULSE;
        if (option == this.options.fullscreen()) return Icon.EXPAND;
        if (option == this.options.enableVsync()) return Icon.REPEAT;
        return null;
    }

    private int sidebarHeaderHeight() {
        return this.sidebar.h() >= 211 ? 16 : 0;
    }

    private void updateResults() {
        String query = query();
        List<Category> matches = this.categories.stream().filter(category ->
            matches(category.label(), query) || category.options().stream().anyMatch(o -> matchesOption(o, query))
                || category.links().stream().anyMatch(link -> matches(link.label(), query))).toList();
        if (this.selected < 0 || !matches.contains(this.categories.get(this.selected))) {
            this.selected = matches.isEmpty() ? -1 : this.categories.indexOf(matches.getFirst());
        }

        if (this.navigation != null) removeWidget(this.navigation);
        LinearLayout list = LinearLayout.vertical().spacing(2);
        int sidebarRoom = this.sidebar.h() - 8 - sidebarHeaderHeight();
        int h = Math.clamp(sidebarRoom / this.categories.size() - 2, 17, 28);
        int w = this.sidebar.w() - 12;
        for (Category category : matches) list.addChild(new CategoryButton(category, w, h));
        this.navigation = scrollPane(list, this.sidebar.x() + 3, this.sidebar.y() + 4 + sidebarHeaderHeight(), sidebarRoom);
        updateDetails(query);
    }

    private void choose(Category category) {
        int index = this.categories.indexOf(category);
        if (index == this.selected) return;
        this.selected = index;
        updateDetails(query());
    }

    private void updateDetails(String query) {
        flushValues();
        if (this.details != null) {
            removeWidget(this.details);
            this.details = null;
        }
        if (this.selected < 0) return;
        Category category = this.categories.get(this.selected);
        boolean all = matches(category.label(), query);
        int inset = compact() ? 7 : 12;
        int w = this.panel.w() - inset * 2 - 6;
        int rowH = Math.clamp((this.panel.h() - 60) / 8, 18, 32);
        LinearLayout list = LinearLayout.vertical();
        for (OptionInstance<?> option : category.options()) {
            if (!all && !matchesOption(option, query)) continue;
            boolean fov = option == this.options.fov();
            int h = fov ? rowH + 8 : rowH;
            FrameLayout row = list.addChild(new FrameLayout(w, h));
            int valueW = fov ? w : Math.max(55, w * 43 / 100);
            if (option == this.options.graphicsPreset() || option == this.options.renderDistance() || option == this.options.framerateLimit()) {
                valueW = Math.min(valueW, compact() ? 70 : 85);
            }
            int labelW = fov ? w / 2 : w - valueW - 4;
            row.addChild(new OptionLabel(option, w, h, labelW, fov));
            AbstractWidget value = LiteOptionValue.create(this.options, option, 0, 0, valueW, fov ? h : Math.min(h - 2, 22));
            this.values.add(value);
            row.addChild(value, settings -> settings.alignHorizontallyRight());
        }
        for (Link link : category.links()) {
            if (!all && !matches(link.label(), query)) continue;
            Button button = new LinkButton(w, rowH, link);
            button.active = link.enabled();
            if (!button.active) button.setTooltip(Tooltip.create(Component.translatable("options.telemetry.disabled")));
            list.addChild(button);
        }
        if (!category.options().isEmpty() && query.isEmpty()) {
            list.addChild(LiteMenu.button(0, 0, Math.min(125, w), 19, text("reset"), Icon.RESET, LiteUi.Style.PLAIN, this::confirmReset),
                settings -> settings.alignHorizontallyLeft().paddingTop(5));
        }
        int top = this.panel.y() + headingHeight();
        this.details = scrollPane(list, this.panel.x() + inset, top, this.panel.bottom() - top - 5);
    }

    private int headingHeight() {
        return compact() ? 33 : 45;
    }

    private AbstractWidget scrollPane(LinearLayout list, int x, int y, int h) {
        ScrollableLayout layout = new ScrollableLayout(this.minecraft, list, Math.max(1, h), ScrollableLayout.ReserveStrategy.RIGHT);
        layout.setScrollbarSpacing(0);
        layout.arrangeElements();
        layout.setX(x);
        layout.setY(y);
        // ScrollableLayout exposes its sole container through the layout API.
        List<AbstractWidget> children = new ArrayList<>(1);
        layout.visitWidgets(children::add);
        return addRenderableWidget(children.getFirst());
    }

    private void confirmReset() {
        Category category = this.categories.get(this.selected);
        Component message = text(this.selected == 0 ? "reset_graphics_confirm" : "reset_confirm", category.label());
        this.minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) {
                boolean graphics = category.options().contains(this.options.graphicsPreset());
                for (OptionInstance<?> option : category.options()) {
                    if (graphics && (option == this.options.graphicsPreset() || option == this.options.renderDistance())) continue;
                    option.resetToDefault();
                }
                if (graphics) {
                    // Let the preset restore its own render distance and all of its dependent graphics settings.
                    var preset = this.options.graphicsPreset();
                    var previous = preset.get();
                    preset.resetToDefault();
                    if (preset.get() == previous) this.options.applyGraphicsPreset(previous);
                    refreshTextureSettings();
                }
                this.options.save();
            }
            this.minecraft.gui.setScreen(this);
        }, text("reset"), message));
    }

    private void flushValues() {
        this.values.forEach(LiteOptionValue::flush);
        this.values.clear();
    }

    @Override
    public void added() {
        super.added();
        rememberTextureSettings();
    }

    private void rememberTextureSettings() {
        this.previousMipmaps = this.options.mipmapLevels().get();
        this.previousAnisotropy = this.options.maxAnisotropyBit().get();
        this.previousFiltering = this.options.textureFiltering().get();
    }

    private void refreshTextureSettings() {
        if (this.options.mipmapLevels().get() != this.previousMipmaps || this.options.maxAnisotropyBit().get() != this.previousAnisotropy
                || this.options.textureFiltering().get() != this.previousFiltering) {
            this.minecraft.updateMaxMipLevel(this.options.mipmapLevels().get());
            this.minecraft.delayTextureReload();
            rememberTextureSettings();
        }
    }

    @Override
    public void removed() {
        flushValues();
        refreshTextureSettings();
        super.removed();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_F && (event.hasControlDownWithQuirk() || event.hasControlDown())) {
            this.setFocused(this.search);
            this.search.moveCursorToEnd(false);
            this.search.setHighlightPos(0);
            return true;
        }
        if (event.isEscape() && this.search.isFocused() && !this.search.getValue().isEmpty()) {
            this.search.setValue("");
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float tick) {
        LiteMenu.background(g, this.width, this.height);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float tick) {
        LiteMenu.brandBar(g, this.frame);
        int ink = LiteTheme.p().ink();
        float titleSize = compact() ? 14F : 18F;
        int titleX = this.sidebar.x() + 26;
        String title = LiteText.fit(LiteText.Face.TITLE, text("title").getString(), titleSize, this.search.getX() - titleX - 4);
        LiteText.middle(g, LiteText.Face.TITLE, title, titleX, this.search.getY() + 10, titleSize, ink);
        LiteMenu.panel(g, this.sidebar, 9);
        LiteMenu.panel(g, this.panel, 9);
        if (sidebarHeaderHeight() > 0) {
            LiteUi.caption(g, Component.translatable("createWorld.tab.game.title").getString(), this.sidebar.x() + 8, this.sidebar.y() + 10);
        }
        if (this.selected < 0) {
            LiteText.middleCentered(g, LiteText.Face.TEXT, text("no_results").getString(), this.panel.cx(), this.panel.cy(), 9, Lite.INK_3);
        } else {
            Category category = this.categories.get(this.selected);
            int x = this.panel.x() + (compact() ? 7 : 12);
            float cy = this.panel.y() + headingHeight() / 2F;
            int tile = compact() ? 21 : 30;
            LiteShapes.fill(g, x, Math.round(cy - tile / 2F), tile, tile, 6, 0x9BE8EFF8);
            if (this.selected == 0) {
                int block = tile - 4;
                ModernBlocks.draw(g, ModernBlocks.Block.GRASS, x + 2, cy - block / 2F, block, Lite.a(0xFFFFFFFF));
            } else {
                LiteIcons.centered(g, category.icon(), x + tile / 2F, cy, tile * 0.6F, category.color());
            }
            float size = compact() ? 11F : 16F;
            float captionSize = compact() ? 7F : 8F;
            int headingX = x + tile + 7, available = this.panel.right() - headingX - 6;
            LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, category.label(), size, available), headingX, cy - 4, size, ink);
            LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, category.description(), captionSize, available),
                headingX, cy + 9, captionSize, Lite.INK_3);
            LiteUi.hairline(g, x, this.panel.right() - 8, this.panel.y() + headingHeight());
        }
        super.extractRenderState(g, mouseX, mouseY, tick);
    }

    private final class CategoryButton extends Button {
        private final Category category;
        private final String label;
        private final float size;
        CategoryButton(Category category, int w, int h) {
            super(0, 0, w, h, Component.literal(category.label()), ignored -> choose(category), DEFAULT_NARRATION);
            this.category = category;
            this.size = compact() ? 7.5F : 9F;
            this.label = LiteText.fit(LiteText.Face.TEXT, category.label(), this.size, w - 23);
            if (!this.label.equals(category.label())) setTooltip(Tooltip.create(getMessage()));
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float tick) {
            boolean chosen = selected >= 0 && categories.get(selected) == this.category;
            int ink = chosen ? 0xFF1666B9 : Lite.INK_2;
            float cy = getY() + getHeight() / 2F;
            if (chosen || isHoveredOrFocused()) LiteShapes.fill(g, getX(), getY(), getWidth(), getHeight(), 5,
                chosen ? 0xC9BDDDFF : Lite.FILL);
            if (isFocused()) LiteShapes.ring(g, getX(), getY(), getWidth(), getHeight(), 5, 2, Lite.BLUE);
            LiteIcons.centered(g, this.category.icon(), getX() + 9, cy, 10, ink);
            LiteText.middle(g, LiteText.Face.TEXT, this.label, getX() + 17, cy, this.size, ink);
        }
    }

    /** Inactive labels allow the option control layered on top to receive mouse events. */
    private final class OptionLabel extends StringWidget {
        private final boolean fov;
        private final String label;
        private final Icon icon;
        OptionLabel(OptionInstance<?> option, int w, int h, int labelW, boolean fov) {
            super(w, h, Component.literal(LiteOptionsScreen.this.optionLabel(option)), LiteOptionsScreen.this.font);
            this.fov = fov;
            this.icon = optionIcon(option);
            this.label = LiteText.fit(LiteText.Face.TEXT, getMessage().getString(), 9, labelW - (this.icon == null ? 0 : 14));
        }

        @Override
        public void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float tick) {
            float cy = getY() + (this.fov ? 7 : getHeight() / 2F);
            int x = getX() + 1;
            if (this.icon != null) {
                LiteIcons.centered(g, this.icon, x + 5, cy, 9, Lite.INK_2);
                x += 15;
            }
            LiteText.middle(g, LiteText.Face.TEXT, this.label, x, cy, 9, Lite.INK);
            LiteUi.hairline(g, getX(), getRight(), getBottom());
        }
    }

    private static final class LinkButton extends Button {
        private final String label;
        LinkButton(int w, int h, Link link) {
            super(0, 0, w, h, Component.literal(link.label()), ignored -> link.open().run(), DEFAULT_NARRATION);
            this.label = LiteText.fit(LiteText.Face.TEXT, link.label(), 9, w - 16);
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float tick) {
            float cy = getY() + getHeight() / 2F;
            if (isHoveredOrFocused()) LiteShapes.fill(g, getX(), getY() + 1, getWidth(), getHeight() - 2, 5, Lite.FILL);
            int color = this.active ? Lite.BLUE : Lite.INK_3;
            LiteText.middle(g, LiteText.Face.TEXT, this.label, getX() + 1, cy, 9, color);
            LiteIcons.centered(g, Icon.CHEVRON_RIGHT, getRight() - 5, cy, 7, color);
        }
    }
}
