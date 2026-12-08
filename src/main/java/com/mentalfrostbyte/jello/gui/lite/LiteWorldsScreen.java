package com.mentalfrostbyte.jello.gui.lite;

import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldSelectionList;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelSummary;
import org.jspecify.annotations.Nullable;

/** A grouped world library. Vanilla owns the entries, search, keyboard navigation and world operations. */
public final class LiteWorldsScreen extends Screen {
    private final Screen parent;
    private @Nullable EditBox search;
    private @Nullable WorldSelectionList worlds;
    private Button play, edit, recreate, delete;
    private boolean rebuildList = true;

    public LiteWorldsScreen(Screen parent) {
        super(Component.translatable("selectWorld.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        LiteUi.Rect frame = LiteMenu.frame(this.width, this.height);
        int left = frame.x() + 12, right = frame.right() - 12;
        int toolbarY = frame.bottom() - 32;
        int searchY = frame.y() + 43;
        this.addRenderableWidget(LiteMenu.back(frame, this::onClose));
        int createW = Math.min(120, (right - left) / 3);
        this.addRenderableWidget(LiteMenu.button(right - createW, searchY, createW, 21,
            Component.translatable("selectWorld.create"), LiteIcons.Icon.PLUS, LiteUi.Style.TINTED,
            () -> CreateWorldScreen.openFresh(this.minecraft, this.worlds::returnToScreen)));

        this.search = this.addRenderableWidget(new EditBox(this.font, left + 21, searchY + 6, right - left - createW - 35, 10,
            this.search, Component.translatable("selectWorld.search")));
        this.search.setBordered(false);
        this.search.setTextShadow(false);
        this.search.setTextColor(Lite.INK);
        this.search.setResponder(value -> {
            if (this.worlds != null) this.worlds.updateFilter(value);
        });

        int listY = searchY + 27;
        if (this.rebuildList) {
            this.rebuildList = false;
            this.worlds = new WorldSelectionList.Builder(this.minecraft, this)
                .width(right - left).height(toolbarY - 6 - listY)
                .oldList(this.worlds).filter(this.search.getValue()).onEntrySelect(this::updateButtons)
                .onEntryInteract(WorldSelectionList.WorldListEntry::joinWorld).build();
        }
        this.worlds.updateSizeAndPosition(right - left, toolbarY - 6 - listY, left, listY);
        this.addRenderableWidget(this.worlds);

        int gap = 5;
        int usable = right - left - 3 * gap;
        int actionW = Math.min(94, usable / 5);
        int playW = usable - 3 * actionW;
        this.play = this.addRenderableWidget(LiteMenu.button(left, toolbarY, playW, 22, LevelSummary.PLAY_WORLD,
            LiteIcons.Icon.PLAY, LiteUi.Style.PRIMARY, () -> selected(WorldSelectionList.WorldListEntry::joinWorld)));
        int x = left + playW + gap;
        this.edit = action(x, toolbarY, actionW, "selectWorld.edit", LiteIcons.Icon.PENCIL,
            LiteUi.Style.PLAIN, WorldSelectionList.WorldListEntry::editWorld);
        this.recreate = action(x + actionW + gap, toolbarY, actionW, "selectWorld.recreate", LiteIcons.Icon.COPY,
            LiteUi.Style.PLAIN, WorldSelectionList.WorldListEntry::recreateWorld);
        this.delete = action(x + 2 * (actionW + gap), toolbarY, actionW, "selectWorld.delete", LiteIcons.Icon.TRASH,
            LiteUi.Style.DANGER, WorldSelectionList.WorldListEntry::deleteWorld);
        updateButtons(this.worlds.getSelectedOpt().map(WorldSelectionList.WorldListEntry::getLevelSummary).orElse(null));
    }

    private Button action(int x, int y, int w, String key, LiteIcons.Icon icon, LiteUi.Style style,
                          Consumer<WorldSelectionList.WorldListEntry> action) {
        return this.addRenderableWidget(LiteMenu.button(x, y, w, 22, Component.translatable(key), icon, style, () -> selected(action)));
    }

    private void selected(Consumer<WorldSelectionList.WorldListEntry> action) {
        if (this.worlds != null) this.worlds.getSelectedOpt().ifPresent(action);
    }

    private void updateButtons(@Nullable LevelSummary summary) {
        if (this.delete == null) return;
        this.play.setMessage(summary == null ? LevelSummary.PLAY_WORLD : summary.primaryActionMessage());
        this.play.active = summary != null && summary.primaryActionActive();
        this.edit.active = summary != null && summary.canEdit();
        this.recreate.active = summary != null && summary.canRecreate();
        this.delete.active = summary != null && summary.canDelete();
        boolean fix = summary != null && summary.requiresFileFixing();
        this.play.setTooltip(fix ? Tooltip.create(Component.translatable("selectWorld.requiresFileFixingTooltip.play")) : null);
        this.edit.setTooltip(fix ? Tooltip.create(Component.translatable("selectWorld.requiresFileFixingTooltip.edit")) : null);
        this.recreate.setTooltip(fix ? Tooltip.create(Component.translatable("selectWorld.requiresFileFixingTooltip.recreate")) : null);
    }

    @Override
    protected void setInitialFocus() {
        if (this.search != null) this.setInitialFocus(this.search);
    }

    @Override
    public void removed() {
        // A child screen may return directly, even without calling the list's reload callback.
        if (this.worlds != null) this.worlds.children().forEach(WorldSelectionList.Entry::close);
        this.rebuildList = true;
    }

    @Override
    public void onClose() {
        this.minecraft.gui.setScreen(this.parent);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float tick) {
        LiteMenu.background(g, this.width, this.height);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float tick) {
        LiteUi.Rect frame = LiteMenu.frame(this.width, this.height);
        LiteMenu.header(g, frame, this.title);
        if (this.worlds == null || this.search == null) return;
        int x = this.worlds.getX(), w = this.worlds.getWidth(), y = frame.y() + 43;
        LiteTheme.Palette p = LiteTheme.p();
        int searchW = this.search.getWidth() + 29;
        LiteShapes.fill(g, x, y, searchW, 21, 7F, p.fill());
        if (this.search.isFocused()) LiteShapes.ring(g, x, y, searchW, 21, 7F, 2, p.accent());
        LiteIcons.centered(g, LiteIcons.Icon.SEARCH, x + 11, y + 10.5F, 10F, p.ink3());
        if (this.search.getValue().isEmpty()) {
            int hintX = this.search.getX() + (this.search.isFocused() ? 9 : 2);
            LiteText.middle(g, LiteText.Face.TEXT, Component.translatable("gui.selectWorld.search").getString(), hintX, y + 10.5F, 8F, p.ink3());
        }
        LiteGlass.group(g, x, this.worlds.getY(), w, this.worlds.getHeight(), 10F);
        if (this.worlds.children().isEmpty()) {
            boolean searching = !this.search.getValue().isEmpty();
            float cx = x + w / 2F, cy = this.worlds.getY() + this.worlds.getHeight() / 2F;
            LiteIcons.centered(g, searching ? LiteIcons.Icon.SEARCH : LiteIcons.Icon.GLOBE_LINES, cx, cy - 8, 20F, p.accent());
            String label = searching ? Lite.t("No matching worlds", "没有匹配的世界") : Lite.t("No saved worlds", "还没有存档");
            LiteText.middleCentered(g, LiteText.Face.TEXT, label, cx, cy + 13, 9F, p.ink2());
        }
        super.extractRenderState(g, mx, my, tick);
    }

    /** Draws the row at the vanilla hit targets. The list adds its join affordance and warning tooltips on top. */
    public void drawRow(GuiGraphicsExtractor g, WorldSelectionList.WorldListEntry entry, String folderAndDate, boolean hovered) {
        int x = entry.getContentX(), y = entry.getContentY(), w = entry.getContentWidth();
        LiteTheme.Palette p = LiteTheme.p();
        boolean selected = this.worlds != null && this.worlds.getSelected() == entry;
        if (selected || hovered) LiteShapes.fill(g, x - 3, y, w + 6, 32, 7F, selected ? p.wash(0.15F) : p.fill());
        if (entry.hasIcon()) {
            LiteShapes.picture(g, entry.iconTexture(), x + 2, y + 2, 28, 28, 6F, 64, 64, 0xFFFFFFFF);
        } else {
            LiteUi.tile(g, LiteIcons.Icon.GLOBE, x + 2, y + 2, 28, Lite.GREEN);
        }

        LevelSummary summary = entry.getLevelSummary();
        String name = summary.getLevelName();
        int textX = x + 39, textW = w - 44;
        LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, name, 9.5F, textW), textX, y + 8, 9.5F, p.ink());
        LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, folderAndDate, 7F, textW), textX, y + 18F, 7F, p.ink3());
        String info = summary.getInfo().getString();
        LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, info, 7F, textW), textX, y + 27F, 7F,
            summary.primaryActionActive() ? p.ink2() : Lite.RED);
        LiteUi.hairline(g, textX, x + w, y + 34);
    }
}
