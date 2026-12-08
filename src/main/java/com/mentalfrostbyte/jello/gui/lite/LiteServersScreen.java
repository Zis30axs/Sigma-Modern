package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.jello.gui.lite.LiteIcons.Icon;
import com.mentalfrostbyte.jello.gui.lite.LiteUi.Rect;
import com.mentalfrostbyte.jello.gui.lite.LiteUi.Style;
import com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator;
import com.viaversion.viafabricplus.screen.impl.ProtocolSelectionScreen;
import com.viaversion.viafabricplus.settings.impl.GeneralSettings;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.FaviconTexture;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList.CatalogEntry;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList.Entry;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList.NetworkServerEntry;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList.OnlineServerEntry;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;

/** A filtered view of the vanilla server model. Discovery, pings, server actions and navigation stay on the original entries. */
public final class LiteServersScreen extends JoinMultiplayerScreen {
    public static final int ICON_SIZE = 44;
    private static final int GREEN = 0xFF15804B;
    private static final Identifier BANNER = Identifier.withDefaultNamespace("textures/gui/sigma/lite/card.png");
    private Rows rows;
    private Button join, edit, delete, copy, showDetails;
    private EditBox search;
    private String query = "";
    private boolean compactDetails;
    private int visibleServers, onlineServers;

    @Override
    public void tick() {
        super.tick();
        updateCounts();
    }

    private void updateCounts() {
        visibleServers = 0;
        onlineServers = 0;
        for (Entry entry : rows.children()) {
            if (entry instanceof OnlineServerEntry saved) {
                visibleServers++;
                if (answered(saved)) onlineServers++;
            } else if (entry instanceof NetworkServerEntry) {
                visibleServers++;
                onlineServers++;
            } else if (entry instanceof CatalogEntry catalog && catalog.isServer()) {
                visibleServers++;
            }
        }
    }

    public LiteServersScreen(Screen parent) {
        super(parent);
    }

    private static Component label(String key) {
        return Component.translatable("sigma.lite.servers." + key);
    }

    @Override
    protected void init() {
        initServerModel();
        rows = new Rows();
        serverSelectionList = rows;
        rows.updateOnlineServers(getServers());
        buildWidgets();
    }

    @Override
    protected void repositionElements() {
        var focused = getFocused();
        boolean searching = search != null && focused == search;
        clearWidgets();
        buildWidgets();
        if (searching) setFocused(search);
        else if (focused != null && !children().contains(focused)) setFocused(null);
    }

    @Override
    protected void refreshServerList() {
        LiteServersScreen next = new LiteServersScreen(getLastScreen());
        next.query = query;
        minecraft.gui.setScreen(next);
    }

    @Override
    public void onClose() {
        if (compactDetails && !layout().split) {
            compactDetails = false;
            repositionElements();
            setFocused(rows);
            return;
        }
        super.onClose();
    }

    private record Layout(Rect frame, Rect list, Rect details, boolean split, boolean showDetails) {}

    private Layout layout() {
        Rect f = LiteMenu.frame(width, height);
        int x = f.x() + 10, y = f.y() + 72 + (netEaseVisible() ? 21 : 0);
        int w = f.w() - 20, h = Math.max(16, f.bottom() - 32 - y);
        boolean split = w >= 370 && h >= 119;
        int listW = split ? (int)((w - 7) * 0.62F) : w;
        Rect list = new Rect(x, y, listW, h);
        Rect details = split ? new Rect(list.right() + 7, y, w - 7 - listW, h) : list;
        return new Layout(f, list, details, split, split || compactDetails);
    }

    private void buildWidgets() {
        Layout l = layout();
        Rect f = l.frame;
        addRenderableWidget(LiteMenu.back(f, this::onClose));
        int x = f.x() + 10, right = f.right() - 10, y = f.y() + 45;
        boolean protocol = GeneralSettings.INSTANCE.multiplayerScreenButtonOrientation.getIndex() != 0;
        boolean narrow = f.w() < 405;
        int addW = narrow ? 22 : actionWidth("selectServer.add");
        int directW = narrow ? 22 : actionWidth("selectServer.direct");
        int versionW = protocol ? (narrow ? 66 : 82) : 0;
        int fieldW = Math.max(24, right - x - addW - directW - 22 - 15 - (protocol ? versionW + 5 : 0));
        search = addRenderableWidget(LiteMenu.searchBox(font, new Rect(x, y, fieldW, 22), search, label("search"), false));
        if (!search.getValue().strip().toLowerCase(Locale.ROOT).equals(query)) search.setValue(query);
        search.setResponder(value -> {
            query = value.strip().toLowerCase(Locale.ROOT);
            rows.refreshEntries();
            rows.setScrollAmount(0);
        });
        x += fieldW + 5;
        toolbar(x, y, addW, "selectServer.add", Icon.PLUS, this::openAddServer);
        x += addW + 5;
        toolbar(x, y, directW, "selectServer.direct", Icon.SIGN_IN, this::openDirectJoin);
        if (protocol) {
            Button chip = LiteMenu.picker(right - 27 - versionW, y, versionW, 22, Component.literal(ProtocolTranslator.getTargetVersion().getName()),
                Icon.CUBE, () -> ProtocolSelectionScreen.INSTANCE.open(this));
            chip.setTooltip(Tooltip.create(Component.translatable("base.viafabricplus.viafabricplus")));
            addRenderableWidget(chip);
        }
        toolbar(right - 22, y, 22, "selectServer.refresh", Icon.RESET, this::refreshServerList);
        if (netEaseVisible()) {
            EditBox catalogSearch = netEaseSearchField(f.x() + 13, l.list.y() - 20, f.w() - 26);
            catalogSearch.setTextColor(Lite.INK);
            addRenderableWidget(catalogSearch);
        }
        rows.updateSizeAndPosition(l.list.w() - 4, l.list.h() - 6, l.list.x() + 2, l.list.y() + 3);
        rows.visible = l.split || !l.showDetails;
        if (rows.visible) addRenderableWidget(rows);

        int footerY = f.bottom() - 26;
        int actionW = f.w() < 400 ? 22 : 67;
        int footX = right;
        if (!l.showDetails) {
            footX -= 63;
            join = addRenderableWidget(LiteMenu.button(footX, footerY, 63, 20, Component.translatable("selectServer.select"),
                Icon.PLAY, Style.PRIMARY, this::joinSelected));
            footX -= 4;
        } else {
            Rect d = l.details;
            join = addRenderableWidget(LiteMenu.button(d.x() + 9, d.bottom() - 26, d.w() - 18, 21,
                Component.translatable("selectServer.select"), Icon.PLAY, Style.PRIMARY, this::joinSelected));
        }
        delete = manageButton(footX - actionW, footerY, actionW, "selectServer.delete", Icon.TRASH, Style.DANGER, this::confirmDeleteSelected);
        footX -= actionW + 4;
        edit = manageButton(footX - actionW, footerY, actionW, "selectServer.edit", Icon.PENCIL, Style.PLAIN, this::openEditSelected);
        showDetails = null;
        if (!l.split) {
            showDetails = addRenderableWidget(LiteMenu.iconButton(footX - actionW - 25, footerY, 20,
                compactDetails ? Component.translatable("gui.back") : label("details"), compactDetails ? Icon.CHEVRON_LEFT : Icon.INFO,
                Style.TINTED, () -> { compactDetails = !compactDetails; repositionElements(); }));
        }
        copy = null;
        if (l.showDetails) {
            Rect d = l.details;
            int identityTop = d.y() + bannerHeight(d) + 7;
            copy = addRenderableWidget(LiteMenu.iconButton(d.right() - 25, identityTop + 5, 17, label("copy"), Icon.COPY, Style.PLAIN,
                () -> { String address = address(rows.getSelected()); if (!address.isEmpty()) minecraft.keyboardHandler.setClipboard(address); }));
        }
        onSelectedChange();
    }

    private static int actionWidth(String key) {
        float text = LiteText.width(LiteText.Face.TEXT, Component.translatable(key).getString(), 8F);
        return Math.clamp(26 + Math.round(text), 62, 112);
    }

    private Button manageButton(int x, int y, int w, String key, Icon icon, Style style, Runnable action) {
        Component label = Component.translatable(key);
        Button button = new Button(x, y, w, 20, label, ignored -> action.run(), narration -> narration.get()) {
            @Override
            protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float tick) {
                int x = getX(), y = getY();
                int ink = style == Style.DANGER ? 0xFFA34B58 : Lite.INK_2;
                if (isHoveredOrFocused() && active) LiteShapes.fill(g, x, y, w, 20, 6, Lite.FILL);
                if (isFocused()) LiteShapes.ring(g, x, y, w, 20, 6, 2, Lite.BLUE);
                String caption = w == 22 ? "" : LiteText.fit(LiteText.Face.TEXT, label.getString(), 8, w - 18);
                try (var fade = Lite.fade(active ? 1F : 0.45F)) {
                    float left = x + (w - 10 - (caption.isEmpty() ? 0 : 4 + LiteText.width(LiteText.Face.TEXT, caption, 8))) / 2F;
                    LiteIcons.centered(g, icon, left + 5, y + 10, 10, ink);
                    LiteText.middle(g, LiteText.Face.TEXT, caption, left + 14, y + 10, 8, ink);
                }
            }
        };
        if (w == 22) button.setTooltip(Tooltip.create(label));
        return addRenderableWidget(button);
    }

    private void toolbar(int x, int y, int w, String key, Icon icon, Runnable action) {
        Component label = Component.translatable(key);
        addRenderableWidget(w == 22 ? LiteMenu.iconButton(x, y, w, label, icon, Style.TINTED, action)
            : LiteMenu.button(x, y, w, 22, label, icon, Style.TINTED, action));
    }

    @Override
    protected void onSelectedChange() {
        if (join == null) return;
        Entry selected = rows.getSelected();
        join.active = selected != null && selected.canJoin();
        edit.active = delete.active = selected instanceof OnlineServerEntry;
        if (copy != null) copy.visible = !address(selected).isEmpty();
        if (showDetails != null) showDetails.active = compactDetails || selected != null;
    }

    private String address(@Nullable Entry entry) {
        if (minecraft.options.hideServerAddress) return "";
        if (entry instanceof OnlineServerEntry online) return online.getServerData().ip;
        if (entry instanceof NetworkServerEntry lan) return lan.getLanServer().getAddress();
        return "";
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float tick) {
        LiteMenu.background(g, width, height);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float tick) {
        Layout l = layout();
        LiteMenu.brandHeader(g, l.frame, Component.translatable("menu.multiplayer"));
        if (rows.visible) {
            LiteMenu.panel(g, l.list, 11);
            if (rows.children().isEmpty()) LiteText.middleCentered(g, LiteText.Face.TEXT, label("no_matches").getString(),
                l.list.cx(), l.list.cy(), 8F, Lite.INK_2);
        }
        if (l.showDetails) drawDetails(g, l.details, rows.getSelected());
        LiteShapes.fill(g, l.frame.x() + 6, l.frame.bottom() - 29, l.frame.w() - 12, 25, 8, 0x77F4F6FC);
        float cy = l.frame.bottom() - 16F;
        LiteShapes.circle(g, l.frame.x() + 12, Math.round(cy - 2), 4, onlineServers > 0 ? Lite.GREEN : Lite.GRAY);
        Component summary = visibleServers == 1 ? Component.translatable("sigma.lite.servers.summary_one", onlineServers)
            : Component.translatable("sigma.lite.servers.summary", visibleServers, onlineServers);
        text(g, summary.getString(), l.frame.x() + 21, cy, l.frame.w() >= 480 ? 8.5F : 7F,
            Math.max(8, (showDetails == null ? edit : showDetails).getX() - l.frame.x() - 30), Lite.INK_2);
        super.extractRenderState(g, mx, my, tick);
    }

    private static int bannerHeight(Rect d) {
        return Math.clamp(d.h() - 111, 13, Math.max(13, Math.min(d.h() / 3, (d.w() - 6) / 3)));
    }

    private void drawDetails(GuiGraphicsExtractor g, Rect d, @Nullable Entry entry) {
        LiteMenu.panel(g, d, 11);
        int bh = bannerHeight(d);
        LiteShapes.picture(g, BANNER, d.x() + 3, d.y() + 3, d.w() - 6, bh, 8, 1280, 720, 0xFFFFFFFF);
        int x = d.x() + 9, w = d.w() - 18;
        int y = d.y() + bh + 7;
        if (entry == null || entry instanceof ServerSelectionList.LANHeader) {
            text(g, label("choose").getString(), x, y + 14, 10F, w, Lite.INK_2);
            return;
        }
        int iconSize = d.h() < 170 ? 22 : 32;
        drawIcon(g, entry, x, y, iconSize);
        int tx = x + iconSize + 6, nameW = d.right() - 31 - tx;
        title(g, name(entry), tx, y + iconSize * 0.28F, d.w() < 160 ? 9F : 13F, nameW);
        String ip = address(entry);
        if (ip.isEmpty() && minecraft.options.hideServerAddress && !(entry instanceof CatalogEntry)) {
            ip = Component.translatable("selectServer.hiddenAddress").getString();
        }
        text(g, ip, tx, y + iconSize * 0.80F, 7F, nameW, Lite.INK_2);
        int top = y + iconSize + 4;
        LiteUi.hairline(g, x, x + w, top);
        if (entry instanceof CatalogEntry catalog) {
            text(g, catalog.detail.getString(), x, top + 10, 8F, w, Lite.INK_2);
            return;
        }
        int step = Math.min(33, (d.bottom() - 29 - top) / 4);
        OnlineServerEntry server = entry instanceof OnlineServerEntry saved ? saved : null;
        String version = server != null && (answered(server) || server.isPingingDisabled()) ? server.getServerData().version.getString() : "—";
        if (step < 9) {
            int col = w / 2 - 3;
            metric(g, x, col, top + 4, Icon.PULSE, "latency", server == null ? "—" : ping(server), Lite.INK);
            metric(g, x + col + 6, col, top + 4, Icon.PEOPLE, "players", server == null ? "—" : players(server), Lite.INK);
            metric(g, x, col, top + 15, Icon.LAYERS, "version", version, Lite.INK);
            metric(g, x + col + 6, col, top + 15, Icon.GLOBE, "status", status(entry), statusColor(entry));
            return;
        }
        metric(g, x, w, top + step * 0.5F, Icon.PULSE, "latency", server == null ? "—" : ping(server), Lite.INK);
        metric(g, x, w, top + step * 1.5F, Icon.PEOPLE, "players", server == null ? "—" : players(server), Lite.INK);
        metric(g, x, w, top + step * 2.5F, Icon.LAYERS, "version", version, Lite.INK);
        metric(g, x, w, top + step * 3.5F, Icon.GLOBE, "status", status(entry), statusColor(entry));
    }

    private static void metric(GuiGraphicsExtractor g, int x, int w, float cy, Icon icon, String key, String value, int color) {
        boolean wide = w >= 171;
        float size = wide ? 9.5F : 7.5F;
        LiteIcons.centered(g, icon, x + 4F, cy, wide ? 10F : 8F, Lite.INK_2);
        text(g, label(key).getString(), x + 14, cy, wide ? 9F : 7F, w * 0.44F - 13, Lite.INK_2);
        String fit = LiteText.fit(LiteText.Face.TEXT, value, size, w * 0.54F);
        LiteText.middleRight(g, LiteText.Face.TEXT, fit, x + w, cy, size, color);
    }

    private static String name(Entry entry) {
        if (entry instanceof OnlineServerEntry e) return e.getServerData().name;
        if (entry instanceof NetworkServerEntry e) return e.getLanServer().getMotd();
        if (entry instanceof CatalogEntry e) return e.title.getString();
        return entry.getNarration().getString();
    }

    private static boolean answered(OnlineServerEntry entry) {
        var state = entry.getServerData().state();
        return !entry.isPingingDisabled() && (state == ServerData.State.SUCCESSFUL || state == ServerData.State.INCOMPATIBLE);
    }

    private static String ping(OnlineServerEntry entry) {
        return answered(entry) ? Component.translatable("multiplayer.status.ping", entry.getServerData().ping).getString() : "—";
    }

    private static String players(OnlineServerEntry entry) {
        var p = entry.getServerData().players;
        return answered(entry) && p != null ? p.online() + " / " + p.max() : "—";
    }

    private static String status(Entry entry) {
        if (!(entry instanceof OnlineServerEntry row)) return Component.translatable("lanServer.title").getString();
        if (row.isPingingDisabled()) return label("not_pinged").getString();
        return Component.translatable(switch (row.getServerData().state()) {
            case SUCCESSFUL -> "multiplayer.status.online";
            case INCOMPATIBLE -> "multiplayer.status.incompatible";
            case UNREACHABLE -> "sigma.lite.servers.offline";
            default -> "multiplayer.status.pinging";
        }).getString();
    }

    private static int statusColor(Entry entry) {
        if (entry instanceof OnlineServerEntry online) {
            if (online.isPingingDisabled()) return Lite.INK_2;
            return switch (online.getServerData().state()) {
                case SUCCESSFUL -> GREEN;
                case INCOMPATIBLE -> Lite.ORANGE;
                case UNREACHABLE -> Lite.RED;
                default -> Lite.INK_2;
            };
        }
        return GREEN;
    }

    public enum Hit { NONE, PING, PLAYERS, ICON_ACTION }

    /** Called after the original row resolves the status, favicon and ViaFabricPlus protocol overrides. */
    public Hit onlineRow(GuiGraphicsExtractor g, OnlineServerEntry row, Component motd, int index, boolean hovered, int mx, int my) {
        int x = row.getContentX(), y = row.getContentY(), right = row.getContentRight(), tx = x + ICON_SIZE + 7;
        drawIcon(g, row, x, y, ICON_SIZE);
        boolean pingVisible = !row.isPingingDisabled();
        int statsW = row.getContentWidth() >= 175 ? 65 : 23;
        if (pingVisible) LiteSkin.serverSignal(g, row.getServerData(), right, y + 13);
        if (statsW > 23) {
            String value = ping(row);
            LiteText.middleRight(g, LiteText.Face.TEXT, value, right - (pingVisible ? 18 : 0), y + 9, 7.5F, statusColor(row));
            LiteText.middleRight(g, LiteText.Face.TEXT, players(row), right, y + 30, 7F, Lite.INK_2);
        }
        title(g, name(row), tx, y + 8, row.getContentWidth() >= 235 ? 12F : 10.5F, right - statsW - tx);
        Component description = row.isPingingDisabled() && minecraft.options.hideServerAddress
            ? Component.translatable("selectServer.hiddenAddress") : motd;
        if (description != null) {
            int line = 0;
            for (FormattedCharSequence part : minecraft.font.split(description, Math.max(1, right - tx - statsW))) {
                g.text(minecraft.font, part, tx, y + 18 + line * 9, Lite.a(Lite.INK_2), false);
                if (++line == 2) break;
            }
        }
        if (!hovered) return Hit.NONE;
        if (Lite.inside(mx, my, x, y, ICON_SIZE, ICON_SIZE)) {
            boolean up = index > 0, down = index + 1 < rows.children().size() && rows.children().get(index + 1) instanceof OnlineServerEntry;
            int half = ICON_SIZE / 2;
            LiteShapes.fill(g, x, y, ICON_SIZE, ICON_SIZE, 8F, 0xBB1D1D1F);
            LiteIcons.centered(g, Icon.PLAY, x + half * 1.5F, y + half, 13F, 0xFFFFFFFF);
            if (up) LiteIcons.centered(g, Icon.UPLOAD, x + half * 0.5F, y + half * 0.5F, 10, 0xFFFFFFFF);
            if (down) LiteIcons.centered(g, Icon.DOWNLOAD, x + half * 0.5F, y + half * 1.5F, 10, 0xFFFFFFFF);
            if (mx >= x + half || (my < y + half ? up : down)) return Hit.ICON_ACTION;
        }
        if (mx >= right - statsW) {
            if (my < y + 18 && pingVisible) return Hit.PING;
            if (my >= y + 22 && my < y + 40 && statsW > 23) return Hit.PLAYERS;
        }
        return Hit.NONE;
    }

    private static void drawIcon(GuiGraphicsExtractor g, Entry entry, int x, int y, int size) {
        if (entry instanceof OnlineServerEntry saved && !FaviconTexture.MISSING_LOCATION.equals(saved.iconTexture())) {
            LiteShapes.picture(g, saved.iconTexture(), x, y, size, size, size * 0.19F, 64, 64, 0xFFFFFFFF);
            return;
        }
        Icon icon = entry instanceof CatalogEntry ? Icon.NETEASE : entry instanceof NetworkServerEntry ? Icon.RADIO : Icon.GLOBE;
        int tint = entry instanceof CatalogEntry ? Lite.RED : entry instanceof NetworkServerEntry ? Lite.TEAL : Lite.BLUE;
        LiteShapes.gradient(g, x, y, size, size, size * 0.19F, Lite.mix(tint, 0xFFFFFFFF, 0.22F), tint);
        LiteIcons.centered(g, icon, x + size / 2F, y + size / 2F, size * 0.56F, 0xFFFFFFFF);
    }

    private static void title(GuiGraphicsExtractor g, String name, int x, float cy, float size, float room) {
        LiteText.middle(g, LiteText.Face.TITLE, LiteText.fit(LiteText.Face.TITLE, name, size, room), x, cy, size, Lite.INK);
    }

    private static void text(GuiGraphicsExtractor g, String value, int x, float cy, float size, float room, int color) {
        LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, value, size, room), x, cy, size, color);
    }

    private class Rows extends ServerSelectionList {
        Rows() {
            super(LiteServersScreen.this, LiteServersScreen.this.minecraft, 1, 1, 0, ICON_SIZE + 13);
        }

        @Override
        protected boolean includeEntry(Entry entry) {
            if (query.isEmpty()) return true;
            if (entry instanceof LANHeader) return false;
            if (name(entry).toLowerCase(Locale.ROOT).contains(query) || address(entry).toLowerCase(Locale.ROOT).contains(query)) return true;
            return entry instanceof CatalogEntry catalog && catalog.detail.getString().toLowerCase(Locale.ROOT).contains(query);
        }

        @Override
        protected void refreshEntries() {
            super.refreshEntries();
            if (getSelected() == null) setSelected(children().stream().filter(Entry::canJoin).findFirst().orElse(null));
            if (getFocused() != null && !children().contains(getFocused())) setFocused(getSelected());
            refreshScrollAmount();
            updateCounts();
        }

        @Override
        public int getRowWidth() {
            return Math.max(1, getWidth() - 26);
        }

        @Override
        protected int scrollBarX() {
            return getRight() - scrollbarWidth() - 1;
        }

        @Override
        protected void extractItem(GuiGraphicsExtractor g, int mx, int my, float tick, Entry entry) {
            int x = entry.getContentX(), y = entry.getContentY(), w = entry.getContentWidth();
            boolean hovered = getHovered() == entry;
            if (entry instanceof LANHeader) {
                LiteIcons.centered(g, Icon.RADIO, x + 13, y + 17, 18F, Lite.INK_2);
                text(g, name(entry), x + 31, y + 17, 8F, w - 31, Lite.INK_2);
                return;
            }
            LiteMenu.rowCard(g, new Rect(x - 5, y - 3, w + 10, ICON_SIZE + 7), entry == getSelected(), hovered);
            if (entry instanceof OnlineServerEntry) {
                entry.extractContent(g, mx, my, hovered, tick);
                return;
            }
            drawIcon(g, entry, x, y, ICON_SIZE);
            int tx = x + ICON_SIZE + 7;
            title(g, name(entry), tx, y + 13, w >= 235 ? 12F : 10.5F, w - ICON_SIZE - 8);
            String detail = entry instanceof CatalogEntry e ? e.detail.getString() : address(entry);
            if (entry instanceof NetworkServerEntry && minecraft.options.hideServerAddress) detail = Component.translatable("selectServer.hiddenAddress").getString();
            text(g, detail, tx, y + 31, 8F, w - ICON_SIZE - 8, Lite.INK_2);
        }
    }
}
