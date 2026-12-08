package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.jello.gui.lite.LiteUi.Rect;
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

    private record Layout(Rect list, Rect search, Rect create, Rect detail, int footerY) {
        static Layout in(Rect frame) {
            int left = frame.x() + 12, width = frame.w() - 24;
            int footerY = frame.bottom() - 34;
            int listY = frame.y() + 70;
            int detailW = width >= 500 && frame.h() >= 235 ? Math.min(232, width * 2 / 5) : 0;
            int listW = detailW > 0 ? width - detailW - 9 : width;
            Rect list = new Rect(left, listY, listW, Math.max(16, footerY - 6 - listY));
            int createW = Math.min(120, width / 3);
            Rect search = new Rect(left, frame.y() + 43, width - createW - 6, 21);
            Rect create = new Rect(search.right() + 6, search.y(), createW, search.h());
            Rect detail = new Rect(list.right() + 9, list.y(), detailW, list.h());
            return new Layout(list, search, create, detail, footerY);
        }
    }

    public LiteWorldsScreen(Screen parent) {
        super(Component.translatable("selectWorld.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        Rect frame = LiteMenu.frame(this.width, this.height);
        Layout layout = Layout.in(frame);
        Rect field = layout.search(), create = layout.create(), list = layout.list();
        this.addRenderableWidget(LiteMenu.back(frame, this::onClose));
        this.addRenderableWidget(LiteMenu.button(create.x(), create.y(), create.w(), create.h(),
            Component.translatable("selectWorld.create"), LiteIcons.Icon.PLUS, LiteUi.Style.TINTED,
            () -> CreateWorldScreen.openFresh(this.minecraft, this.worlds::returnToScreen)));

        this.search = this.addRenderableWidget(LiteMenu.searchBox(this.font, field, this.search,
            Component.translatable("gui.selectWorld.search"), false));
        this.search.setResponder(value -> {
            if (this.worlds != null) this.worlds.updateFilter(value);
        });

        if (this.rebuildList) {
            this.rebuildList = false;
            this.worlds = new WorldSelectionList.Builder(this.minecraft, this)
                .width(list.w()).height(list.h())
                .oldList(this.worlds).filter(this.search.getValue()).onEntrySelect(this::updateButtons)
                .onEntryInteract(WorldSelectionList.WorldListEntry::joinWorld).build();
        }
        this.worlds.updateSizeAndPosition(list.w(), list.h(), list.x(), list.y());
        this.addRenderableWidget(this.worlds);

        int gap = 5, footerY = layout.footerY();
        int left = list.x(), right = create.right();
        int usable = right - left - 3 * gap;
        int actionW = Math.min(85, usable / 5);
        int playW = Math.min(140, usable - 3 * actionW);
        this.edit = action(left, footerY, actionW, "selectWorld.edit", LiteIcons.Icon.PENCIL,
            LiteUi.Style.PLAIN, WorldSelectionList.WorldListEntry::editWorld);
        this.recreate = action(left + actionW + gap, footerY, actionW, "selectWorld.recreate", LiteIcons.Icon.COPY,
            LiteUi.Style.PLAIN, WorldSelectionList.WorldListEntry::recreateWorld);
        this.delete = action(left + 2 * (actionW + gap), footerY, actionW, "selectWorld.delete", LiteIcons.Icon.TRASH,
            LiteUi.Style.DANGER, WorldSelectionList.WorldListEntry::deleteWorld);
        this.play = this.addRenderableWidget(LiteMenu.button(right - playW, footerY, playW, 22, LevelSummary.PLAY_WORLD,
            LiteIcons.Icon.PLAY, LiteUi.Style.PRIMARY, () -> selected(WorldSelectionList.WorldListEntry::joinWorld)));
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
        Rect frame = LiteMenu.frame(this.width, this.height);
        Layout layout = Layout.in(frame);
        LiteMenu.brandHeader(g, frame, this.title);
        if (this.worlds == null || this.search == null) return;
        LiteTheme.Palette p = LiteTheme.p();
        Rect list = layout.list();
        LiteMenu.panel(g, list, 12);
        if (this.worlds.children().isEmpty()) {
            boolean searching = !this.search.getValue().isEmpty();
            LiteIcons.centered(g, searching ? LiteIcons.Icon.SEARCH : LiteIcons.Icon.GLOBE_LINES, list.cx(), list.cy() - 8, 20F, p.accent());
            String label = Component.translatable(searching ? "sigma.lite.worlds.no_matches" : "mco.upload.select.world.none").getString();
            LiteText.middleCentered(g, LiteText.Face.TEXT, label, list.cx(), list.cy() + 13, 9F, p.ink2());
        }
        if (layout.detail().w() > 0) drawDetail(g, layout.detail());
        super.extractRenderState(g, mx, my, tick);
    }

    private void drawDetail(GuiGraphicsExtractor g, Rect bounds) {
        LiteMenu.panel(g, bounds, 12);
        WorldSelectionList.WorldListEntry entry = this.worlds.getSelectedOpt().orElse(null);
        if (entry == null) {
            LiteIcons.centered(g, LiteIcons.Icon.GLOBE_LINES, bounds.cx(), bounds.cy() - 8, 24F, Lite.BLUE);
            LiteText.middleCentered(g, LiteText.Face.TEXT, this.title.getString(), bounds.cx(), bounds.cy() + 15, 9F, Lite.INK_2);
            return;
        }
        LevelSummary summary = entry.getLevelSummary();
        int x = bounds.x() + 12, y = bounds.y() + 12, w = bounds.w() - 24;
        int icon = bounds.h() >= 165 ? 56 : 36;
        worldIcon(g, entry, x, y, icon);
        int textX = x + icon + 9, room = w - icon - 9;
        LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, summary.getLevelName(), 12F, room),
            textX, y + icon / 2F - 6, 12F, Lite.INK);
        LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, summary.getLevelId(), 8F, room),
            textX, y + icon / 2F + 8, 8F, Lite.INK_2);
        int infoY = y + icon + 15;
        LiteUi.hairline(g, x, x + w, infoY - 4);
        for (String line : LiteText.wrap(LiteText.Face.TEXT, summary.getInfo().getString(), 8F, w, 2)) {
            LiteText.middle(g, LiteText.Face.TEXT, line, x, infoY + 7, 8F, summary.primaryActionActive() ? Lite.INK_2 : Lite.RED);
            infoY += 12;
        }
        if (summary.getSettings() != null && infoY + 26 < bounds.bottom()) {
            String caption = Component.translatable("options.difficulty").getString();
            LiteUi.caption(g, caption, x, infoY + 10);
            LiteText.middle(g, LiteText.Face.TEXT, summary.getSettings().difficultySettings().difficulty().getDisplayName().getString(),
                x, infoY + 21, 8.5F, Lite.INK);
        }
    }

    private static void worldIcon(GuiGraphicsExtractor g, WorldSelectionList.WorldListEntry entry, int x, int y, int size) {
        if (entry.hasIcon()) {
            LiteShapes.picture(g, entry.iconTexture(), x, y, size, size, size * 0.2F, 64, 64, 0xFFFFFFFF);
        } else {
            LiteUi.tile(g, LiteIcons.Icon.GLOBE, x, y, size, Lite.GREEN);
        }
    }

    /** Draws the row at the vanilla hit targets. The list adds its join affordance and warning tooltips on top. */
    public void drawRow(GuiGraphicsExtractor g, WorldSelectionList.WorldListEntry entry, String folderAndDate, boolean hovered) {
        int x = entry.getContentX(), y = entry.getContentY(), w = entry.getContentWidth();
        LiteTheme.Palette p = LiteTheme.p();
        boolean selected = this.worlds != null && this.worlds.getSelected() == entry;
        LiteMenu.rowCard(g, new Rect(x - 6, y - 1, w + 12, 36), selected, hovered);
        worldIcon(g, entry, x + 1, y + 1, 30);

        LevelSummary summary = entry.getLevelSummary();
        String name = summary.getLevelName();
        int textX = x + 39, textW = w - 44;
        LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, name, 9.5F, textW), textX, y + 8, 9.5F, p.ink());
        LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, folderAndDate, 7F, textW), textX, y + 18F, 7F, p.ink3());
        String info = summary.getInfo().getString();
        LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, info, 7F, textW), textX, y + 27F, 7F,
            summary.primaryActionActive() ? p.ink2() : Lite.RED);
    }
}
