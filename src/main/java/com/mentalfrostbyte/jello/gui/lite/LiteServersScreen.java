package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.jello.gui.lite.LiteIcons.Icon;
import com.mentalfrostbyte.jello.gui.lite.LiteUi.Rect;
import com.mentalfrostbyte.jello.gui.lite.LiteUi.Style;
import com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator;
import com.viaversion.viafabricplus.screen.impl.ProtocolSelectionScreen;
import com.viaversion.viafabricplus.settings.impl.GeneralSettings;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.FaviconTexture;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/** Lite's grouped server browser. Vanilla owns discovery, pings, selection, keyboard navigation and connections. */
public final class LiteServersScreen extends JoinMultiplayerScreen {
    private Button join, edit, delete;

    public LiteServersScreen(Screen parent) {
        super(parent);
    }

    @Override
    protected void init() {
        initServerModel();
        serverSelectionList = new Rows();
        serverSelectionList.updateOnlineServers(getServers());
        buildWidgets();
    }

    @Override
    protected void repositionElements() {
        var focused = getFocused();
        clearWidgets();
        buildWidgets();
        if (focused != null && !children().contains(focused)) setFocused(null);
    }

    @Override
    protected void refreshServerList() {
        minecraft.gui.setScreen(new LiteServersScreen(getLastScreen()));
    }

    private Rect listBounds(Rect frame) {
        int y = frame.y() + 71 + (netEaseVisible() ? 22 : 0);
        return new Rect(frame.x() + 12, y, frame.w() - 24, Math.max(8, frame.bottom() - 42 - y));
    }

    private void buildWidgets() {
        Rect f = LiteMenu.frame(width, height);
        addRenderableWidget(LiteMenu.back(f, this::onClose));
        Rect list = listBounds(f);
        int x = list.x(), y = f.y() + 45, right = list.right();
        int addW = list.w() < 210 ? 22 : 80;
        int directW = list.w() < 290 ? 22 : Math.min(120,
            24 + (int)Math.ceil(LiteText.width(LiteText.Face.TEXT, Component.translatable("selectServer.direct").getString(), 7.5F)));
        toolbar(x, y, addW, "selectServer.add", Icon.PLUS, this::openAddServer);
        toolbar(x + addW + 4, y, directW, "selectServer.direct", Icon.SIGN_IN, this::openDirectJoin);
        toolbar(right - 22, y, 22, "selectServer.refresh", Icon.RESET, this::refreshServerList);
        if (GeneralSettings.INSTANCE.multiplayerScreenButtonOrientation.getIndex() != 0) {
            int chipW = Math.max(1, Math.min(96, list.w() - addW - directW - 38));
            Component protocol = Component.literal(ProtocolTranslator.getTargetVersion().getName());
            Button chip = LiteMenu.button(right - 26 - chipW, y, chipW, 22, protocol, Icon.LAYERS,
                Style.TINTED, () -> ProtocolSelectionScreen.INSTANCE.open(this));
            chip.setTooltip(Tooltip.create(Component.translatable("base.viafabricplus.viafabricplus")));
            addRenderableWidget(chip);
        }
        if (netEaseVisible()) {
            EditBox search = netEaseSearchField(x + 3, list.y() - 20, list.w() - 6);
            search.setTextColor(Lite.INK);
            addRenderableWidget(search);
        }
        serverSelectionList.updateSizeAndPosition(list.w() - 4, list.h() - 4, x + 2, list.y() + 2);
        addRenderableWidget(serverSelectionList);

        int by = f.bottom() - 33;
        int editW = Math.min(78, (list.w() - 12) / 3);
        edit = addRenderableWidget(LiteMenu.button(x, by, editW, 22, Component.translatable("selectServer.edit"), Icon.PENCIL,
            Style.PLAIN, this::openEditSelected));
        delete = addRenderableWidget(LiteMenu.button(x + editW + 5, by, editW, 22, Component.translatable("selectServer.delete"), Icon.TRASH,
            Style.DANGER, this::confirmDeleteSelected));
        int joinW = Math.min(108, list.w() - 2 * editW - 10);
        join = addRenderableWidget(LiteMenu.button(right - joinW, by, joinW, 22, Component.translatable("selectServer.select"), Icon.PLAY,
            Style.PRIMARY, this::joinSelected));
        onSelectedChange();
    }

    private void toolbar(int x, int y, int w, String key, Icon icon, Runnable action) {
        Component label = Component.translatable(key);
        addRenderableWidget(w == 22 ? LiteMenu.iconButton(x, y, w, label, icon, Style.TINTED, action)
            : LiteMenu.button(x, y, w, 22, label, icon, Style.TINTED, action));
    }

    @Override
    protected void onSelectedChange() {
        if (join == null) return;
        var selected = serverSelectionList.getSelected();
        join.active = selected != null && selected.canJoin();
        edit.active = delete.active = selected instanceof ServerSelectionList.OnlineServerEntry;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float tick) {
        LiteMenu.background(g, width, height);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float tick) {
        Rect frame = LiteMenu.frame(width, height);
        LiteMenu.header(g, frame, title);
        LiteUi.card(g, listBounds(frame), 10F);
        super.extractRenderState(g, mx, my, tick);
    }

    public enum Hit { NONE, PING, PLAYERS, ICON_ACTION }

    /** Called after the entry has resolved its ping data, icon and ViaFabricPlus overrides. */
    public Hit onlineRow(GuiGraphicsExtractor g, ServerSelectionList.OnlineServerEntry row, Component motd, Component status,
                         int index, boolean hovered, int mx, int my) {
        int x = row.getContentX(), y = row.getContentY(), right = row.getContentRight();
        ServerData server = row.getServerData();
        Identifier icon = row.iconTexture();
        if (FaviconTexture.MISSING_LOCATION.equals(icon)) {
            tile(g, x, y, Icon.GLOBE, Lite.BLUE);
        } else {
            LiteShapes.picture(g, icon, x, y, 32, 32, 7F, 64, 64, 0xFFFFFFFF);
        }
        boolean hasPing = !row.isPingingDisabled();
        if (hasPing) LiteSkin.serverSignal(g, server, right - 2, y + 13);
        float statusRight = right - (hasPing ? 24F : 2F);
        String statusText = LiteText.fit(LiteText.Face.TEXT, status == null ? "" : status.getString(), 7F, row.getContentWidth() * 0.32F);
        float statusX = statusRight - LiteText.width(LiteText.Face.TEXT, statusText, 7F);
        LiteText.middle(g, LiteText.Face.TEXT, statusText, statusX, y + 7F, 7F,
            server.state() == ServerData.State.INCOMPATIBLE ? Lite.RED : Lite.INK_2);
        int tx = x + 39;
        text(g, server.name, tx, y + 7F, 9F, statusX - tx - 6F, Lite.INK);
        Component description = row.isPingingDisabled() && minecraft.options.hideServerAddress
            ? Component.translatable("selectServer.hiddenAddress") : motd;
        if (description != null) {
            int line = 0;
            for (FormattedCharSequence part : minecraft.font.split(description, Math.max(1, right - tx))) {
                g.text(minecraft.font, part, tx, y + 13 + line * 9, Lite.a(Lite.INK_2), false);
                if (++line == 2) break;
            }
        }
        if (!hovered) return Hit.NONE;
        boolean up = index > 0, down = index < getServers().size() - 1;
        LiteShapes.fill(g, x, y, 32, 32, 5F, 0xBD1D1D1F);
        LiteIcons.centered(g, Icon.PLAY, x + 24, y + 16, 12F, 0xFFFFFFFF);
        if (up) LiteIcons.centered(g, Icon.UPLOAD, x + 8, y + 8, 9F, 0xFFFFFFFF);
        if (down) LiteIcons.centered(g, Icon.DOWNLOAD, x + 8, y + 24, 9F, 0xFFFFFFFF);
        if (Lite.inside(mx, my, x, y, 32, 32) && (mx >= x + 16 || (my < y + 16 ? up : down))) return Hit.ICON_ACTION;
        if (my >= y && my < y + 15) {
            if (hasPing && mx >= right - 18 && mx <= right) return Hit.PING;
            if (mx >= statusX && mx < statusRight) return Hit.PLAYERS;
        }
        return Hit.NONE;
    }

    private static void tile(GuiGraphicsExtractor g, int x, int y, Icon icon, int tint) {
        LiteShapes.fill(g, x, y, 32, 32, 7F, Lite.withAlpha(tint, 0.12F));
        LiteIcons.centered(g, icon, x + 16, y + 16, 18F, tint);
    }

    private static void text(GuiGraphicsExtractor g, String value, int x, float cy, float size, float room, int color) {
        LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, value, size, room), x, cy, size, color);
    }

    private class Rows extends ServerSelectionList {
        Rows() {
            super(LiteServersScreen.this, LiteServersScreen.this.minecraft, 1, 1, 0, 36);
        }

        @Override
        public int getRowWidth() {
            return Math.max(1, getWidth() - 22);
        }

        @Override
        protected int scrollBarX() {
            return getRight() - scrollbarWidth() - 1;
        }

        @Override
        protected void extractItem(GuiGraphicsExtractor g, int mx, int my, float tick, Entry entry) {
            int x = entry.getContentX(), y = entry.getContentY(), w = entry.getContentWidth();
            boolean hovered = isMouseOver(mx, my) && entry.isMouseOver(mx, my);
            if (entry == getSelected() || hovered) LiteShapes.fill(g, entry.getX() - 3, entry.getY(), entry.getWidth() + 6,
                entry.getHeight(), 6F, entry == getSelected() ? LiteTheme.p().wash(isFocused() ? 0.17F : 0.12F) : Lite.FILL);
            if (entry instanceof CatalogEntry catalog) {
                tile(g, x, y, Icon.NETEASE, Lite.RED);
                text(g, catalog.title.getString(), x + 39, y + 9, 9F, w - 39, Lite.INK);
                text(g, catalog.detail.getString(), x + 39, y + 23, 7F, w - 39, Lite.INK_2);
            } else if (entry instanceof NetworkServerEntry lan) {
                tile(g, x, y, Icon.RADIO, Lite.TEAL);
                text(g, lan.getLanServer().getMotd(), x + 39, y + 9, 9F, w - 39, Lite.INK);
                String address = minecraft.options.hideServerAddress ? Component.translatable("selectServer.hiddenAddress").getString()
                    : lan.getLanServer().getAddress();
                text(g, address, x + 39, y + 23, 7F, w - 39, Lite.INK_2);
            } else if (entry instanceof LANHeader) {
                LiteIcons.centered(g, Icon.RADIO, x + 16, y + 16, 13F, Lite.INK_2);
                text(g, entry.getNarration().getString(), x + 39, y + 16, 8F, w - 39, Lite.INK_2);
            } else {
                entry.extractContent(g, mx, my, hovered, tick);
            }
            LiteUi.hairline(g, x + 39, x + w, entry.getContentBottom() + 2);
        }
    }
}
