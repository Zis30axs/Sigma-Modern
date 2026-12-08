package net.minecraft.client.gui.screens.multiplayer;

import com.google.common.collect.Lists;
import com.google.common.util.concurrent.ThreadFactoryBuilder;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import com.mentalfrostbyte.jello.gui.lite.LiteServersScreen;
import com.mentalfrostbyte.jello.gui.modern.ModernRows;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import net.minecraft.ChatFormatting;
import net.minecraft.DefaultUncaughtExceptionHandler;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.LoadingDotsWidget;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.components.SelectableEntry;
import net.minecraft.client.gui.screens.FaviconTexture;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.server.LanServer;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator; // MODIFIED for porting: ViaFabricPlus
import com.viaversion.viafabricplus.settings.impl.DebugSettings; // MODIFIED for porting: ViaFabricPlus
import com.viaversion.viafabricplus.settings.impl.GeneralSettings; // MODIFIED for porting: ViaFabricPlus
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion; // MODIFIED for porting: ViaFabricPlus
import net.minecraft.server.network.EventLoopGroupHolder;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Util;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

@OnlyIn(Dist.CLIENT)
public class ServerSelectionList extends ObjectSelectionList<ServerSelectionList.Entry> {
    private static final Identifier INCOMPATIBLE_SPRITE = Identifier.withDefaultNamespace("server_list/incompatible");
    private static final Identifier UNREACHABLE_SPRITE = Identifier.withDefaultNamespace("server_list/unreachable");
    private static final Identifier PING_1_SPRITE = Identifier.withDefaultNamespace("server_list/ping_1");
    private static final Identifier PING_2_SPRITE = Identifier.withDefaultNamespace("server_list/ping_2");
    private static final Identifier PING_3_SPRITE = Identifier.withDefaultNamespace("server_list/ping_3");
    private static final Identifier PING_4_SPRITE = Identifier.withDefaultNamespace("server_list/ping_4");
    private static final Identifier PING_5_SPRITE = Identifier.withDefaultNamespace("server_list/ping_5");
    private static final Identifier PINGING_1_SPRITE = Identifier.withDefaultNamespace("server_list/pinging_1");
    private static final Identifier PINGING_2_SPRITE = Identifier.withDefaultNamespace("server_list/pinging_2");
    private static final Identifier PINGING_3_SPRITE = Identifier.withDefaultNamespace("server_list/pinging_3");
    private static final Identifier PINGING_4_SPRITE = Identifier.withDefaultNamespace("server_list/pinging_4");
    private static final Identifier PINGING_5_SPRITE = Identifier.withDefaultNamespace("server_list/pinging_5");
    private static final Identifier JOIN_HIGHLIGHTED_SPRITE = Identifier.withDefaultNamespace("server_list/join_highlighted");
    private static final Identifier JOIN_SPRITE = Identifier.withDefaultNamespace("server_list/join");
    private static final Identifier MOVE_UP_HIGHLIGHTED_SPRITE = Identifier.withDefaultNamespace("server_list/move_up_highlighted");
    private static final Identifier MOVE_UP_SPRITE = Identifier.withDefaultNamespace("server_list/move_up");
    private static final Identifier MOVE_DOWN_HIGHLIGHTED_SPRITE = Identifier.withDefaultNamespace("server_list/move_down_highlighted");
    private static final Identifier MOVE_DOWN_SPRITE = Identifier.withDefaultNamespace("server_list/move_down");
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ThreadPoolExecutor THREAD_POOL = new ScheduledThreadPoolExecutor(
        5,
        new ThreadFactoryBuilder()
            .setNameFormat("Server Pinger #%d")
            .setDaemon(true)
            .setUncaughtExceptionHandler(new DefaultUncaughtExceptionHandler(LOGGER))
            .build()
    );
    private static final Component SCANNING_LABEL = Component.translatable("lanServer.scanning");
    private static final Component CANT_RESOLVE_TEXT = Component.translatable("multiplayer.status.cannot_resolve").withColor(-65536);
    private static final Component CANT_CONNECT_TEXT = Component.translatable("multiplayer.status.cannot_connect").withColor(-65536);
    private static final Component INCOMPATIBLE_STATUS = Component.translatable("multiplayer.status.incompatible");
    private static final Component NO_CONNECTION_STATUS = Component.translatable("multiplayer.status.no_connection");
    private static final Component PINGING_STATUS = Component.translatable("multiplayer.status.pinging");
    private static final Component ONLINE_STATUS = Component.translatable("multiplayer.status.online");
    private final JoinMultiplayerScreen screen;
    private final List<ServerSelectionList.OnlineServerEntry> onlineServers = Lists.newArrayList();
    private List<CatalogEntry> netEaseEntries = List.of();
    private final ServerSelectionList.Entry lanHeader = new ServerSelectionList.LANHeader();
    private final List<ServerSelectionList.NetworkServerEntry> networkServers = Lists.newArrayList();

    public ServerSelectionList(
        final JoinMultiplayerScreen screen, final Minecraft minecraft, final int width, final int height, final int y, final int itemHeight
    ) {
        super(minecraft, width, height, y, itemHeight);
        this.screen = screen;
    }

    protected boolean includeEntry(Entry entry) {
        return true;
    }

    protected void refreshEntries() {
        ServerSelectionList.Entry previouslySelected = this.getSelected();
        List<ServerSelectionList.Entry> entriesToAdd = new ArrayList<>(this.onlineServers);
        entriesToAdd.addAll(this.netEaseEntries);
        entriesToAdd.add(this.lanHeader);
        entriesToAdd.addAll(this.networkServers);
        entriesToAdd.removeIf(entry -> !this.includeEntry(entry));
        this.replaceEntries(entriesToAdd);
        if (previouslySelected != null) {
            for (ServerSelectionList.Entry entry : entriesToAdd) {
                if (entry.matches(previouslySelected)) {
                    this.setSelected(entry);
                    break;
                }
            }
        }
    }

    public void setSelected(final ServerSelectionList.@Nullable Entry selected) {
        super.setSelected(selected);
        this.screen.onSelectedChange();
    }

    public void updateOnlineServers(final ServerList servers) {
        this.onlineServers.clear();

        for (int i = 0; i < servers.size(); i++) {
            this.onlineServers.add(new ServerSelectionList.OnlineServerEntry(this.screen, servers.get(i)));
        }

        this.refreshEntries();
    }

    public void updateNetEase(List<CatalogEntry> entries) {
        this.netEaseEntries = List.copyOf(entries);
        this.refreshEntries();
        this.refreshScrollAmount();
    }

    public void updateNetworkServers(final List<LanServer> servers) {
        int newServerCount = servers.size() - this.networkServers.size();
        this.networkServers.clear();

        for (LanServer server : servers) {
            this.networkServers.add(new ServerSelectionList.NetworkServerEntry(this.screen, server));
        }

        this.refreshEntries();

        for (int i = this.networkServers.size() - newServerCount; i < this.networkServers.size(); i++) {
            ServerSelectionList.NetworkServerEntry newServer = this.networkServers.get(i);
            int entryIndex = this.children().indexOf(newServer);
            if (entryIndex < 0) continue;
            int rowTop = this.getRowTop(entryIndex);
            int rowBottom = this.getRowBottom(entryIndex);
            if (rowBottom >= this.getY() && rowTop <= this.getBottom()) {
                this.minecraft.getNarrator().saySystemQueued(Component.translatable("multiplayer.lan.server_found", newServer.getServerNarration()));
            }
        }
    }

    @Override
    public int getRowWidth() {
        return 305;
    }

    public void removed() {
    }

    @OnlyIn(Dist.CLIENT)
    public abstract static class Entry extends ObjectSelectionList.Entry<ServerSelectionList.Entry> implements AutoCloseable {
        @Override
        public void close() {
        }

        protected abstract boolean matches(final ServerSelectionList.Entry other);

        public boolean canJoin() { return true; }

        public abstract void join();
    }

    public static final class CatalogEntry extends Entry {
        private final String key;
        public final Component title;
        public final Component detail;
        private final @Nullable Runnable activate;

        public CatalogEntry(String key, Component title, Component detail, @Nullable Runnable activate) {
            this.key = key;
            this.title = title;
            this.detail = detail;
            this.activate = activate;
        }

        @Override
        public void extractContent(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float delta) {
            if (ModernRows.active()) {
                ModernRows.catalog(g, title, detail, getContentX(), getContentY(), getContentWidth(), getContentHeight(), hovered);
                return;
            }
            var font = Minecraft.getInstance().font;
            int w = Math.max(1, this.getContentWidth() - 12);
            g.text(font, font.substrByWidth(title, w).getString(), getContentX() + 6, getContentY() + 5, -1);
            g.text(font, font.substrByWidth(detail, w).getString(), getContentX() + 6, getContentY() + 18, 0xFF99B6C8);
        }

        @Override public Component getNarration() { return title.copy().append(". ").append(detail); }
        @Override protected boolean matches(Entry other) { return other instanceof CatalogEntry e && key.equals(e.key); }
        public boolean isServer() { return key.startsWith("server/"); }
        @Override public boolean canJoin() { return activate != null; }
        @Override public void join() { if (activate != null) activate.run(); }

        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            if (doubleClick && event.button() == 0) join();
            return super.mouseClicked(event, doubleClick);
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (canJoin() && event.isSelection()) {
                join();
                return true;
            }
            return super.keyPressed(event);
        }
    }

    @OnlyIn(Dist.CLIENT)
    public static class LANHeader extends ServerSelectionList.Entry {
        @Override public boolean canJoin() { return false; }
        private final Minecraft minecraft = Minecraft.getInstance();
        private final LoadingDotsWidget loadingDotsWidget = new LoadingDotsWidget(this.minecraft.font, ServerSelectionList.SCANNING_LABEL);

        @Override
        public void extractContent(final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY, final boolean hovered, final float a) {
            // MODIFIED for porting: SigmaModern draws its own "scanning" divider.
            if (com.mentalfrostbyte.jello.gui.modern.ModernRows.active()) {
                com.mentalfrostbyte.jello.gui.modern.ModernRows.lanHeader(
                    graphics, ServerSelectionList.SCANNING_LABEL, this.getContentX(), this.getContentY(), this.getContentWidth(), this.getContentHeight()
                );
                return;
            }

            this.loadingDotsWidget
                .setPosition(this.getContentXMiddle() - this.minecraft.font.width(ServerSelectionList.SCANNING_LABEL) / 2, this.getContentY());
            this.loadingDotsWidget.extractRenderState(graphics, mouseX, mouseY, a);
        }

        @Override
        public Component getNarration() {
            return ServerSelectionList.SCANNING_LABEL;
        }

        @Override
        protected boolean matches(final ServerSelectionList.Entry other) {
            return other instanceof ServerSelectionList.LANHeader;
        }

        @Override
        public void join() {
        }
    }

    @OnlyIn(Dist.CLIENT)
    public static class NetworkServerEntry extends ServerSelectionList.Entry {
        private static final int ICON_WIDTH = 32;
        private static final Component LAN_SERVER_HEADER = Component.translatable("lanServer.title");
        private static final Component HIDDEN_ADDRESS_TEXT = Component.translatable("selectServer.hiddenAddress");
        private final JoinMultiplayerScreen screen;
        protected final Minecraft minecraft;
        protected final LanServer serverData;

        protected NetworkServerEntry(final JoinMultiplayerScreen screen, final LanServer serverData) {
            this.screen = screen;
            this.serverData = serverData;
            this.minecraft = Minecraft.getInstance();
        }

        @Override
        public void extractContent(final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY, final boolean hovered, final float a) {
            // MODIFIED for porting: SigmaModern draws its own LAN rows (same texts, same hidden-address option).
            if (com.mentalfrostbyte.jello.gui.modern.ModernRows.active()) {
                com.mentalfrostbyte.jello.gui.modern.ModernRows.lanServer(
                    graphics, LAN_SERVER_HEADER, this.serverData.getMotd(),
                    this.minecraft.options.hideServerAddress ? HIDDEN_ADDRESS_TEXT : Component.literal(this.serverData.getAddress()),
                    this.getContentX(), this.getContentY(), this.getContentWidth(), this.getContentHeight(), hovered
                );
                return;
            }

            graphics.text(this.minecraft.font, LAN_SERVER_HEADER, this.getContentX() + 32 + 3, this.getContentY() + 1, -1);
            graphics.text(this.minecraft.font, this.serverData.getMotd(), this.getContentX() + 32 + 3, this.getContentY() + 12, -8355712);
            if (this.minecraft.options.hideServerAddress) {
                graphics.text(this.minecraft.font, HIDDEN_ADDRESS_TEXT, this.getContentX() + 32 + 3, this.getContentY() + 12 + 11, -8355712);
            } else {
                graphics.text(this.minecraft.font, this.serverData.getAddress(), this.getContentX() + 32 + 3, this.getContentY() + 12 + 11, -8355712);
            }
        }

        @Override
        public boolean mouseClicked(final MouseButtonEvent event, final boolean doubleClick) {
            if (doubleClick) {
                this.join();
            }

            return super.mouseClicked(event, doubleClick);
        }

        @Override
        public boolean keyPressed(final KeyEvent event) {
            if (event.isSelection()) {
                this.join();
                return true;
            } else {
                return super.keyPressed(event);
            }
        }

        @Override
        public void join() {
            ServerData data = new ServerData(this.serverData.getMotd(), this.serverData.getAddress(), ServerData.Type.LAN);
            // Sigma hook: Sigma Relay speaks native 26.2; hot-injected external MC-Relay Proxy speaks Host A's version.
            if (com.mentalfrostbyte.jello.relay.RelayLanBroadcast.isSigmaRelayMotd(this.serverData.getMotd())) {
                data.sigma$setRelayTakeover(true);
                ((com.viaversion.viafabricplus.injection.access.core.IServerData) data)
                    .viaFabricPlus$forceVersion(com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator.NATIVE_VERSION);
            } else if (com.mentalfrostbyte.jello.relay.RelayLanBroadcast.isInjectedAgentRelayMotd(this.serverData.getMotd())) {
                data.sigma$setRelayTakeover(true);
                ((com.viaversion.viafabricplus.injection.access.core.IServerData) data)
                    .viaFabricPlus$forceVersion(com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator.AUTO_DETECT_PROTOCOL);
            }
            this.screen.join(data);
        }

        @Override
        public Component getNarration() {
            return Component.translatable("narrator.select", this.getServerNarration());
        }

        // MODIFIED for porting: SigmaModern - the LAN game this row stands for, for the detail panel.
        public LanServer getLanServer() {
            return this.serverData;
        }

        public Component getServerNarration() {
            return Component.empty().append(LAN_SERVER_HEADER).append(CommonComponents.SPACE).append(this.serverData.getMotd());
        }

        @Override
        protected boolean matches(final ServerSelectionList.Entry other) {
            return other instanceof ServerSelectionList.NetworkServerEntry networkServerEntry && networkServerEntry.serverData == this.serverData;
        }
    }

    @OnlyIn(Dist.CLIENT)
    public class OnlineServerEntry extends ServerSelectionList.Entry implements SelectableEntry {
        private static final int ICON_SIZE = 32;
        private static final int SPACING = 5;
        private static final int STATUS_ICON_WIDTH = 10;
        private static final int STATUS_ICON_HEIGHT = 8;
        private final JoinMultiplayerScreen screen;
        private final Minecraft minecraft;
        private final ServerData serverData;
        private final FaviconTexture icon;
        private byte @Nullable [] lastIconBytes;
        private @Nullable List<Component> onlinePlayersTooltip;
        private @Nullable Identifier statusIcon;
        private @Nullable Component statusIconTooltip;
        // MODIFIED for porting: was VFP features/networking/server_pinging
        // MixinServerSelectionList_OnlineServerEntry#viaFabricPlus$disableServerPinging (@Unique). Set on the single
        // extractContent pass that would have started the ping and read by the eight render hooks below.
        private boolean vfpDisableServerPinging = false;

        protected OnlineServerEntry(final JoinMultiplayerScreen screen, final ServerData serverData) {
            this.screen = screen;
            this.serverData = serverData;
            this.minecraft = Minecraft.getInstance();
            this.icon = FaviconTexture.forServer(this.minecraft.getTextureManager(), serverData.ip);
            this.refreshStatus();
        }

        @Override
        public void extractContent(final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY, final boolean hovered, final float a) {
            if (this.serverData.state() == ServerData.State.INITIAL) {
                this.serverData.setState(ServerData.State.PINGING);
                this.serverData.motd = CommonComponents.EMPTY;
                this.serverData.status = CommonComponents.EMPTY;
                // MODIFIED for porting: was VFP features/networking/server_pinging
                // MixinServerSelectionList_OnlineServerEntry#disableServerPinging (@WrapOperation around
                // ThreadPoolExecutor#submit). b1.7.3 and older cannot answer a status ping at all, so the entry is
                // never pinged and shows the forced or target version instead. Upstream returns null instead of a
                // Future and leaves the entry in PINGING, which is what the state redirect further down relies on.
                ProtocolVersion viaFabricPlus$version = this.serverData.viaFabricPlus$forcedVersion();
                if (viaFabricPlus$version == null) {
                    viaFabricPlus$version = ProtocolTranslator.getTargetVersion();
                }

                this.vfpDisableServerPinging = DebugSettings.INSTANCE.disableServerPinging.isEnabled(viaFabricPlus$version);
                if (this.vfpDisableServerPinging) {
                    this.serverData.version = Component.nullToEmpty(viaFabricPlus$version.getName()); // Show target version
                } else {
                    ServerSelectionList.THREAD_POOL
                        .submit(
                            () -> {
                                try {
                                    this.screen
                                        .getPinger()
                                        .pingServer(
                                            this.serverData,
                                            () -> this.minecraft.execute(this::updateServerList),
                                            () -> {
                                                this.serverData
                                                    .setState(
                                                        this.serverData.protocol == SharedConstants.getCurrentVersion().protocolVersion()
                                                            ? ServerData.State.SUCCESSFUL
                                                            : ServerData.State.INCOMPATIBLE
                                                    );
                                                this.minecraft.execute(this::refreshStatus);
                                            },
                                            EventLoopGroupHolder.remote(this.minecraft.options.useNativeTransport())
                                        );
                                } catch (UnknownHostException ignored) {
                                    this.serverData.setState(ServerData.State.UNREACHABLE);
                                    this.serverData.motd = ServerSelectionList.CANT_RESOLVE_TEXT;
                                    this.minecraft.execute(this::refreshStatus);
                                } catch (Exception ignored) {
                                    this.serverData.setState(ServerData.State.UNREACHABLE);
                                    this.serverData.motd = ServerSelectionList.CANT_CONNECT_TEXT;
                                    this.minecraft.execute(this::refreshStatus);
                                }
                            }
                        );
                }
            }

            // MODIFIED for porting: SigmaModern - the values below (the ViaFabricPlus-aware MOTD, icon and status, the
            // pinging animation frame and the icon upload) used to be interleaved with the drawing. They are computed
            // first, unchanged, so both the vanilla drawing and SigmaModern's row read the same values. The icon upload
            // now runs before the icon is drawn rather than after, so a new icon shows the same frame it arrives.
            byte[] currentIconBytes = this.serverData.getIconBytes();
            if (!Arrays.equals(currentIconBytes, this.lastIconBytes)) {
                if (this.uploadServerIcon(currentIconBytes)) {
                    this.lastIconBytes = currentIconBytes;
                } else {
                    this.serverData.setIconBytes(null);
                    this.updateServerList();
                }
            }

            // MODIFIED for porting: was VFP features/networking/server_pinging
            // MixinServerSelectionList_OnlineServerEntry#disableServerPinging (@Redirect on Font#split). Without a
            // ping there is no MOTD, so the MOTD area shows the server address instead.
            final Component viaFabricPlus$motd = this.vfpDisableServerPinging ? Component.nullToEmpty(this.serverData.ip) : this.serverData.motd;
            // MODIFIED for porting: was VFP features/networking/server_pinging
            // MixinServerSelectionList_OnlineServerEntry#disableServerPinging (@Redirect on
            // FaviconTexture#textureLocation). Without a ping there is no server icon either.
            final Identifier viaFabricPlus$icon = this.vfpDisableServerPinging ? FaviconTexture.MISSING_LOCATION : this.icon.textureLocation();
            int index = ServerSelectionList.this.children().indexOf(this);
            if (this.serverData.state() == ServerData.State.PINGING) {
                int iconIndex = (int)(Util.getMillis() / 100L + index * 2 & 7L);
                if (iconIndex > 4) {
                    iconIndex = 8 - iconIndex;
                }
                this.statusIcon = switch (iconIndex) {
                    case 1 -> ServerSelectionList.PINGING_2_SPRITE;
                    case 2 -> ServerSelectionList.PINGING_3_SPRITE;
                    case 3 -> ServerSelectionList.PINGING_4_SPRITE;
                    case 4 -> ServerSelectionList.PINGING_5_SPRITE;
                    default -> ServerSelectionList.PINGING_1_SPRITE;
                };
            }

            if (this.serverData.state() == ServerData.State.UNREACHABLE && this.statusIcon != UNREACHABLE_SPRITE) {
                this.refreshStatus();
            }

            // MODIFIED for porting: was VFP features/networking/server_pinging
            // MixinServerSelectionList_OnlineServerEntry#disableServerPinging (@Redirect on the GETSTATIC of
            // ServerData$State.INCOMPATIBLE). With pinging disabled the entry stays in PINGING, and upstream
            // redirects the constant to serverData.state() so this comparison always holds and the status column
            // shows the forced or target version in red instead of a player count.
            Component status = this.vfpDisableServerPinging || this.serverData.state() == ServerData.State.INCOMPATIBLE
                ? this.serverData.version.copy().withStyle(ChatFormatting.RED)
                : this.serverData.status;

            if (this.screen instanceof LiteServersScreen lite) {
                switch (lite.onlineRow(graphics, this, viaFabricPlus$motd, index, hovered, mouseX, mouseY)) {
                    case PING -> this.extractStatusIconTooltip(graphics, mouseX, mouseY);
                    case PLAYERS -> this.extractPlayersTooltip(graphics, mouseX, mouseY);
                    case ICON_ACTION -> ServerSelectionList.this.handleCursor(graphics);
                    case NONE -> {}
                }
                return;
            }

            // MODIFIED for porting: SigmaModern draws its own row from the values above. Clicks keep vanilla's icon
            // geometry (right half joins, left quarters reorder), which the row shows on hover.
            if (com.mentalfrostbyte.jello.gui.modern.ModernRows.active()) {
                int region = com.mentalfrostbyte.jello.gui.modern.ModernRows.server(
                    graphics, this.serverData, viaFabricPlus$motd, viaFabricPlus$icon, viaFabricPlus$icon != FaviconTexture.MISSING_LOCATION, status,
                    this.vfpDisableServerPinging, index > 0, index < this.screen.getServers().size() - 1,
                    this.getContentX(), this.getContentY(), this.getContentWidth(), this.getContentHeight(), hovered, mouseX, mouseY
                );
                if (region == com.mentalfrostbyte.jello.gui.modern.ModernRows.REGION_PING) {
                    this.extractStatusIconTooltip(graphics, mouseX, mouseY);
                } else if (region == com.mentalfrostbyte.jello.gui.modern.ModernRows.REGION_PLAYERS) {
                    this.extractPlayersTooltip(graphics, mouseX, mouseY);
                } else if (region == com.mentalfrostbyte.jello.gui.modern.ModernRows.REGION_ICON_ACTION) {
                    ServerSelectionList.this.handleCursor(graphics);
                }
                return;
            }

            graphics.text(this.minecraft.font, this.serverData.name, this.getContentX() + 32 + 3, this.getContentY() + 1, -1);
            List<FormattedCharSequence> lines = this.minecraft.font.split(viaFabricPlus$motd, this.getContentWidth() - 32 - 2);

            for (int i = 0; i < Math.min(lines.size(), 2); i++) {
                graphics.text(this.minecraft.font, lines.get(i), this.getContentX() + 32 + 3, this.getContentY() + 12 + 9 * i, -8355712);
            }

            this.extractIcon(graphics, this.getContentX(), this.getContentY(), viaFabricPlus$icon);
            int statusIconX = this.getContentRight() - 10 - 5;
            // MODIFIED for porting: was VFP features/networking/server_pinging
            // MixinServerSelectionList_OnlineServerEntry#disableServerPinging (@WrapWithCondition on the first
            // GuiGraphicsExtractor#blitSprite). Removes the ping bar.
            if (this.statusIcon != null && !this.vfpDisableServerPinging) {
                // MODIFIED for porting: SigmaModern Lite draws its own signal, with the loading wave while pinging.
                if (com.mentalfrostbyte.jello.gui.lite.LiteSkin.active()) {
                    com.mentalfrostbyte.jello.gui.lite.LiteSkin.serverSignal(graphics, this.serverData, statusIconX + 10, this.getContentY() + 9);
                } else {
                    graphics.blitSprite(RenderPipelines.GUI_TEXTURED, this.statusIcon, statusIconX, this.getContentY(), 10, 8);
                }
            }

            int statusWidth = this.minecraft.font.width(status);
            int statusX = statusIconX - statusWidth - 5;
            // MODIFIED for porting: was VFP features/networking/server_pinging
            // MixinServerSelectionList_OnlineServerEntry#disableServerPinging (@ModifyArg on
            // GuiGraphicsExtractor#text(Font, Component, int, int, int), index 2). Shifts the status label right by
            // the removed ping bar's 15px width minus a 3px offset; statusX itself is left alone, so the hover box
            // below keeps its vanilla position.
            final int viaFabricPlus$statusX = this.vfpDisableServerPinging ? statusX + 15 - 3 : statusX;
            graphics.text(this.minecraft.font, status, viaFabricPlus$statusX, this.getContentY() + 1, -8355712);
            if (this.statusIconTooltip != null
                && mouseX >= statusIconX
                && mouseX <= statusIconX + 10
                && mouseY >= this.getContentY()
                && mouseY <= this.getContentY() + 8) {
                this.extractStatusIconTooltip(graphics, mouseX, mouseY);
            } else if (this.onlinePlayersTooltip != null
                && mouseX >= statusX
                && mouseX <= statusX + statusWidth
                && mouseY >= this.getContentY()
                && mouseY <= this.getContentY() - 1 + 9) {
                this.extractPlayersTooltip(graphics, mouseX, mouseY);
            }

            if (hovered) {
                graphics.fill(this.getContentX(), this.getContentY(), this.getContentX() + 32, this.getContentY() + 32, -1601138544);
                int relX = mouseX - this.getContentX();
                int relY = mouseY - this.getContentY();
                if (this.mouseOverRightHalf(relX, relY, 32)) {
                    graphics.blitSprite(
                        RenderPipelines.GUI_TEXTURED, ServerSelectionList.JOIN_HIGHLIGHTED_SPRITE, this.getContentX(), this.getContentY(), 32, 32
                    );
                    ServerSelectionList.this.handleCursor(graphics);
                } else {
                    graphics.blitSprite(RenderPipelines.GUI_TEXTURED, ServerSelectionList.JOIN_SPRITE, this.getContentX(), this.getContentY(), 32, 32);
                }

                if (index > 0) {
                    if (this.mouseOverTopLeftQuarter(relX, relY, 32)) {
                        graphics.blitSprite(
                            RenderPipelines.GUI_TEXTURED, ServerSelectionList.MOVE_UP_HIGHLIGHTED_SPRITE, this.getContentX(), this.getContentY(), 32, 32
                        );
                        ServerSelectionList.this.handleCursor(graphics);
                    } else {
                        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, ServerSelectionList.MOVE_UP_SPRITE, this.getContentX(), this.getContentY(), 32, 32);
                    }
                }

                if (index < this.screen.getServers().size() - 1) {
                    if (this.mouseOverBottomLeftQuarter(relX, relY, 32)) {
                        graphics.blitSprite(
                            RenderPipelines.GUI_TEXTURED, ServerSelectionList.MOVE_DOWN_HIGHLIGHTED_SPRITE, this.getContentX(), this.getContentY(), 32, 32
                        );
                        ServerSelectionList.this.handleCursor(graphics);
                    } else {
                        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, ServerSelectionList.MOVE_DOWN_SPRITE, this.getContentX(), this.getContentY(), 32, 32);
                    }
                }
            }
        }

        // MODIFIED for porting: SigmaModern - the two tooltip bodies below were split out of extractContent unchanged,
        // so SigmaModern's row shows exactly the same tooltips (including ViaFabricPlus's) over its own layout.
        private void extractStatusIconTooltip(final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY) {
            if (this.statusIconTooltip == null) {
                return;
            }

            // MODIFIED for porting: ViaFabricPlus core/gui MixinServerSelectionList_OnlineServerEntry#drawTranslatingState (@WrapOperation)
            if (GeneralSettings.INSTANCE.showAdvertisedServerVersion.getValue()) {
                final List<Component> viaFabricPlus$tooltips = new ArrayList<>();
                viaFabricPlus$tooltips.add(this.statusIconTooltip);
                viaFabricPlus$tooltips.add(Component.translatable("base.viafabricplus.target_version", this.serverData.viaFabricPlus$translatingVersion()));
                viaFabricPlus$tooltips.add(
                    Component.translatable("base.viafabricplus.server_version", this.serverData.version.getString() + " (" + this.serverData.protocol + ")")
                );
                // MODIFIED for porting: was VFP features/networking/server_pinging
                // MixinServerSelectionList_OnlineServerEntry#disableServerPinging (@WrapWithCondition on
                // GuiGraphicsExtractor#setTooltipForNextFrame(Component, int, int)). Removes the ping-bar
                // tooltip: upstream applies that condition on top of the core/gui @WrapOperation above (same
                // call site, and server_pinging is the later mixin in the config), so it suppresses the whole
                // handler - both the version tooltip here and the plain one in the else branch.
                if (!this.vfpDisableServerPinging) {
                    graphics.setTooltipForNextFrame(Lists.transform(viaFabricPlus$tooltips, Component::getVisualOrderText), mouseX, mouseY);
                }
            } else if (!this.vfpDisableServerPinging) {
                graphics.setTooltipForNextFrame(this.statusIconTooltip, mouseX, mouseY);
            }
        }

        private void extractPlayersTooltip(final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY) {
            if (this.onlinePlayersTooltip == null) {
                return;
            }

            // MODIFIED for porting: was VFP features/networking/server_pinging
            // MixinServerSelectionList_OnlineServerEntry#disableServerPinging (@WrapWithCondition on
            // GuiGraphicsExtractor#setTooltipForNextFrame(List, int, int)). Removes the player-list tooltip.
            if (!this.vfpDisableServerPinging) {
                graphics.setTooltipForNextFrame(Lists.transform(this.onlinePlayersTooltip, Component::getVisualOrderText), mouseX, mouseY);
            }
        }

        private void refreshStatus() {
            this.onlinePlayersTooltip = null;
            switch (this.serverData.state()) {
                case INITIAL:
                case PINGING:
                    this.statusIcon = ServerSelectionList.PING_1_SPRITE;
                    this.statusIconTooltip = ServerSelectionList.PINGING_STATUS;
                    break;
                case INCOMPATIBLE:
                    this.statusIcon = ServerSelectionList.INCOMPATIBLE_SPRITE;
                    this.statusIconTooltip = ServerSelectionList.INCOMPATIBLE_STATUS;
                    this.onlinePlayersTooltip = this.serverData.playerList;
                    break;
                case UNREACHABLE:
                    this.statusIcon = ServerSelectionList.UNREACHABLE_SPRITE;
                    this.statusIconTooltip = ServerSelectionList.NO_CONNECTION_STATUS;
                    break;
                case SUCCESSFUL:
                    if (this.serverData.ping < 150L) {
                        this.statusIcon = ServerSelectionList.PING_5_SPRITE;
                    } else if (this.serverData.ping < 300L) {
                        this.statusIcon = ServerSelectionList.PING_4_SPRITE;
                    } else if (this.serverData.ping < 600L) {
                        this.statusIcon = ServerSelectionList.PING_3_SPRITE;
                    } else if (this.serverData.ping < 1000L) {
                        this.statusIcon = ServerSelectionList.PING_2_SPRITE;
                    } else {
                        this.statusIcon = ServerSelectionList.PING_1_SPRITE;
                    }

                    this.statusIconTooltip = Component.translatable("multiplayer.status.ping", this.serverData.ping);
                    this.onlinePlayersTooltip = this.serverData.playerList;
            }
        }

        public void updateServerList() {
            this.screen.getServers().save();
        }

        protected void extractIcon(final GuiGraphicsExtractor graphics, final int rowLeft, final int rowTop, final Identifier location) {
            graphics.blit(RenderPipelines.GUI_TEXTURED, location, rowLeft, rowTop, 0.0F, 0.0F, 32, 32, 32, 32);
        }

        private boolean uploadServerIcon(final byte @Nullable [] serverIconBytes) {
            if (serverIconBytes == null) {
                this.icon.clear();
            } else {
                try {
                    this.icon.upload(NativeImage.read(serverIconBytes));
                } catch (Throwable t) {
                    ServerSelectionList.LOGGER.error("Invalid icon for server {} ({})", this.serverData.name, this.serverData.ip, t);
                    return false;
                }
            }

            return true;
        }

        @Override
        public boolean keyPressed(final KeyEvent event) {
            if (event.isSelection()) {
                this.join();
                return true;
            }

            if (event.hasShiftDown()) {
                ServerSelectionList list = this.screen.serverSelectionList;
                int currentIndex = list.children().indexOf(this);
                if (currentIndex == -1) {
                    return true;
                }

                if ((event.isDown() && this.canMoveTo(currentIndex + 1)) || (event.isUp() && this.canMoveTo(currentIndex - 1))) {
                    this.swap(currentIndex, event.isDown() ? currentIndex + 1 : currentIndex - 1);
                    return true;
                }
            }

            return super.keyPressed(event);
        }

        @Override
        public void join() {
            this.screen.join(this.serverData);
        }

        private boolean canMoveTo(int index) {
            List<Entry> visible = ServerSelectionList.this.children();
            return index >= 0 && index < visible.size() && visible.get(index) instanceof OnlineServerEntry;
        }

        private void swap(final int currentIndex, final int newIndex) {
            // Filtered rows retain their positions in the saved list. Swap the two visible servers by identity.
            int from = ServerSelectionList.this.onlineServers.indexOf(this);
            int to = ServerSelectionList.this.onlineServers.indexOf(ServerSelectionList.this.children().get(newIndex));
            this.screen.getServers().swap(from, to);
            java.util.Collections.swap(ServerSelectionList.this.onlineServers, from, to);
            this.screen.serverSelectionList.swap(currentIndex, newIndex);
        }

        @Override
        public boolean mouseClicked(final MouseButtonEvent event, final boolean doubleClick) {
            int relX = (int)event.x() - this.getContentX();
            int relY = (int)event.y() - this.getContentY();
            int iconSize = this.screen instanceof LiteServersScreen ? LiteServersScreen.ICON_SIZE : 32;
            if (this.mouseOverRightHalf(relX, relY, iconSize)) {
                this.join();
                return true;
            }

            int currentIndex = this.screen.serverSelectionList.children().indexOf(this);
            if (this.canMoveTo(currentIndex - 1) && this.mouseOverTopLeftQuarter(relX, relY, iconSize)) {
                this.swap(currentIndex, currentIndex - 1);
                return true;
            }

            if (this.canMoveTo(currentIndex + 1) && this.mouseOverBottomLeftQuarter(relX, relY, iconSize)) {
                this.swap(currentIndex, currentIndex + 1);
                return true;
            }

            if (doubleClick) {
                this.join();
            }

            return super.mouseClicked(event, doubleClick);
        }

        public ServerData getServerData() {
            return this.serverData;
        }

        // MODIFIED for porting: SigmaModern - the same (ViaFabricPlus-aware) icon the row draws, for the detail panel.
        public Identifier iconTexture() {
            return this.vfpDisableServerPinging ? FaviconTexture.MISSING_LOCATION : this.icon.textureLocation();
        }

        public boolean isPingingDisabled() {
            return this.vfpDisableServerPinging;
        }

        @Override
        public Component getNarration() {
            MutableComponent narrationComponent = Component.empty();
            narrationComponent.append(Component.translatable("narrator.select", this.serverData.name));
            narrationComponent.append(CommonComponents.NARRATION_SEPARATOR);
            switch (this.serverData.state()) {
                case PINGING:
                    narrationComponent.append(ServerSelectionList.PINGING_STATUS);
                    break;
                case INCOMPATIBLE:
                    narrationComponent.append(ServerSelectionList.INCOMPATIBLE_STATUS);
                    narrationComponent.append(CommonComponents.NARRATION_SEPARATOR);
                    narrationComponent.append(Component.translatable("multiplayer.status.version.narration", this.serverData.version));
                    narrationComponent.append(CommonComponents.NARRATION_SEPARATOR);
                    narrationComponent.append(Component.translatable("multiplayer.status.motd.narration", this.serverData.motd));
                    break;
                case UNREACHABLE:
                    narrationComponent.append(ServerSelectionList.NO_CONNECTION_STATUS);
                    break;
                default:
                    narrationComponent.append(ServerSelectionList.ONLINE_STATUS);
                    narrationComponent.append(CommonComponents.NARRATION_SEPARATOR);
                    narrationComponent.append(Component.translatable("multiplayer.status.ping.narration", this.serverData.ping));
                    narrationComponent.append(CommonComponents.NARRATION_SEPARATOR);
                    narrationComponent.append(Component.translatable("multiplayer.status.motd.narration", this.serverData.motd));
                    if (this.serverData.players != null) {
                        narrationComponent.append(CommonComponents.NARRATION_SEPARATOR);
                        narrationComponent.append(
                            Component.translatable("multiplayer.status.player_count.narration", this.serverData.players.online(), this.serverData.players.max())
                        );
                        narrationComponent.append(CommonComponents.NARRATION_SEPARATOR);
                        narrationComponent.append(ComponentUtils.formatList(this.serverData.playerList, Component.literal(", ")));
                    }
            }

            return narrationComponent;
        }

        @Override
        public void close() {
            this.icon.close();
        }

        @Override
        protected boolean matches(final ServerSelectionList.Entry other) {
            return other instanceof ServerSelectionList.OnlineServerEntry onlineServerEntry && onlineServerEntry.serverData == this.serverData;
        }
    }
}
