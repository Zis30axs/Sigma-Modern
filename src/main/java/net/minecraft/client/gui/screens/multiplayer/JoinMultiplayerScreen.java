package net.minecraft.client.gui.screens.multiplayer;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.account.NetEaseServers;
import com.mentalfrostbyte.jello.gui.account.NetEaseText;
import com.mojang.logging.LogUtils;
import com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator; // MODIFIED for porting: ViaFabricPlus
import com.viaversion.viafabricplus.screen.impl.ProtocolSelectionScreen; // MODIFIED for porting: ViaFabricPlus
import com.viaversion.viafabricplus.settings.impl.BedrockSettings; // MODIFIED for porting: ViaFabricPlus
import com.viaversion.viafabricplus.settings.impl.GeneralSettings; // MODIFIED for porting: ViaFabricPlus
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion; // MODIFIED for porting: ViaFabricPlus
import java.util.List;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DirectJoinServerScreen;
import net.minecraft.client.gui.screens.ManageServerScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.server.LanServer;
import net.minecraft.client.server.LanServerDetection;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

@OnlyIn(Dist.CLIENT)
public class JoinMultiplayerScreen extends Screen {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int TOP_ROW_BUTTON_WIDTH = 100;
    private static final int LOWER_ROW_BUTTON_WIDTH = 74;
    private final HeaderAndFooterLayout layout = new HeaderAndFooterLayout(this, 33, 60);
    private final ServerStatusPinger pinger = new ServerStatusPinger();
    private final Screen lastScreen;
    protected ServerSelectionList serverSelectionList;
    private NetEaseServers netEaseServers;
    private EditBox netEaseSearch;
    private ServerList servers;
    private Button editButton;
    private Button selectButton;
    private Button deleteButton;
    private ServerData editingServer;
    private LanServerDetection.LanServerList lanServerList;
    private LanServerDetection.@Nullable LanServerDetector lanServerDetector;
    private Button viaFabricPlus$button; // MODIFIED for porting: ViaFabricPlus core/gui MixinJoinMultiplayerScreen

    public JoinMultiplayerScreen(final Screen lastScreen) {
        super(Component.translatable("multiplayer.title"));
        this.lastScreen = lastScreen;
    }

    @Override
    protected void init() {
        if (netEaseVisible()) this.layout.setHeaderHeight(52);
        this.initServerModel();
        if (netEaseVisible()) {
            this.layout.setHeaderHeight(52);
            LinearLayout header = this.layout.addToHeader(LinearLayout.vertical().spacing(4));
            header.defaultCellSetting().alignHorizontallyCenter();
            header.addChild(new StringWidget(this.title, this.font));
            header.addChild(netEaseSearchField(0, 0, 220));
        } else this.layout.addTitleHeader(this.title, this.font);
        this.serverSelectionList = this.layout
            .addToContents(new ServerSelectionList(this, this.minecraft, this.width, this.layout.getContentHeight(), this.layout.getHeaderHeight(), 36));
        this.serverSelectionList.updateOnlineServers(this.servers);
        LinearLayout footer = this.layout.addToFooter(LinearLayout.vertical().spacing(4));
        footer.defaultCellSetting().alignHorizontallyCenter();
        LinearLayout topFooterButtons = footer.addChild(LinearLayout.horizontal().spacing(4));
        LinearLayout bottomFooterButtons = footer.addChild(LinearLayout.horizontal().spacing(4));
        // MODIFIED for porting: SigmaModern - each button's action moved into a protected method (unchanged
        // bodies) so ModernServersScreen can offer the same actions from its own layout.
        this.selectButton = topFooterButtons.addChild(Button.builder(Component.translatable("selectServer.select"), button -> this.joinSelected()).width(100).build());
        topFooterButtons.addChild(Button.builder(Component.translatable("selectServer.direct"), button -> this.openDirectJoin()).width(100).build());
        topFooterButtons.addChild(Button.builder(Component.translatable("selectServer.add"), button -> this.openAddServer()).width(100).build());
        this.editButton = bottomFooterButtons.addChild(Button.builder(Component.translatable("selectServer.edit"), button -> this.openEditSelected()).width(74).build());
        this.deleteButton = bottomFooterButtons.addChild(Button.builder(Component.translatable("selectServer.delete"), button -> this.confirmDeleteSelected()).width(74).build());
        bottomFooterButtons.addChild(Button.builder(Component.translatable("selectServer.refresh"), button -> this.refreshServerList()).width(74).build());
        bottomFooterButtons.addChild(Button.builder(CommonComponents.GUI_BACK, button -> this.onClose()).width(74).build());
        JoinMultiplayerScreen var4 = this;
        this.layout.visitWidgets(x$0 -> var4.addRenderableWidget(x$0));
        this.repositionElements();
        this.onSelectedChange();
    }

    // MODIFIED for porting: SigmaModern - the saved-server list and LAN discovery setup, split out of init()
    // so ModernServersScreen shares it exactly.
    protected final void initServerModel() {
        this.netEaseServers = new NetEaseServers(this, Client.getInstance().getAccountManager().netEase(), this.minecraft);
        this.servers = new ServerList(this.minecraft);
        this.servers.load();
        this.lanServerList = new LanServerDetection.LanServerList();
        this.startLanDiscovery();
    }

    @Override
    public void added() {
        super.added();
        // Returning from a server dialog reuses this screen; its model outlives the detector stopped by removed().
        if (this.lanServerList != null && this.lanServerDetector == null) this.startLanDiscovery();
    }

    private void startLanDiscovery() {
        try {
            this.lanServerDetector = new LanServerDetection.LanServerDetector(this.lanServerList);
            this.lanServerDetector.start();
        } catch (Exception e) {
            LOGGER.warn("Unable to start LAN server detection: {}", e.getMessage());
        }
    }

    protected void joinSelected() {
        ServerSelectionList.Entry entry = this.serverSelectionList.getSelected();
        if (entry != null) {
            entry.join();
        }
    }

    protected final boolean netEaseVisible() {
        return Client.getInstance().getAccountManager().netEase().enabled();
    }

    protected final EditBox netEaseSearchField(int x, int y, int w) {
        String draft = netEaseSearch == null ? netEaseServers.query() : netEaseSearch.getValue();
        Component hint = NetEaseText.label("search_hint");
        netEaseSearch = new EditBox(font, x, y, w, 17, hint);
        netEaseSearch.setMaxLength(128);
        netEaseSearch.setValue(draft);
        netEaseSearch.setHint(hint.copy().withStyle(EditBox.SEARCH_HINT_STYLE));
        return netEaseSearch;
    }

    public void setNetEaseRows(List<ServerSelectionList.CatalogEntry> rows) {
        if (serverSelectionList == null) return;
        serverSelectionList.updateNetEase(rows);
        onSelectedChange();
    }

    protected void openDirectJoin() {
        this.editingServer = new ServerData(I18n.get("selectServer.defaultName"), "", ServerData.Type.OTHER);
        this.minecraft.gui.setScreen(new DirectJoinServerScreen(this, this::directJoinCallback, this.editingServer));
    }

    protected void openAddServer() {
        this.editingServer = new ServerData("", "", ServerData.Type.OTHER);
        this.minecraft
            .gui
            .setScreen(new ManageServerScreen(this, Component.translatable("manageServer.add.title"), this::addServerCallback, this.editingServer));
    }

    protected void openEditSelected() {
        ServerSelectionList.Entry entry = this.serverSelectionList.getSelected();
        if (entry instanceof ServerSelectionList.OnlineServerEntry onlineServerEntry) {
            ServerData current = onlineServerEntry.getServerData();
            this.editingServer = new ServerData(current.name, current.ip, ServerData.Type.OTHER);
            this.editingServer.copyFrom(current);
            this.minecraft
                .gui
                .setScreen(new ManageServerScreen(this, Component.translatable("manageServer.edit.title"), this::editServerCallback, this.editingServer));
        }
    }

    protected void confirmDeleteSelected() {
        ServerSelectionList.Entry entry = this.serverSelectionList.getSelected();
        if (entry instanceof ServerSelectionList.OnlineServerEntry onlineServerEntry) {
            String serverName = onlineServerEntry.getServerData().name;
            if (serverName != null) {
                Component title = Component.translatable("selectServer.deleteQuestion");
                Component warning = Component.translatable("selectServer.deleteWarning", serverName);
                Component yes = Component.translatable("selectServer.deleteButton");
                Component no = CommonComponents.GUI_CANCEL;
                this.minecraft.gui.setScreen(new ConfirmScreen(this::deleteCallback, title, warning, yes, no));
            }
        }
    }

    @Override
    protected void repositionElements() {
        this.layout.arrangeElements();
        if (this.serverSelectionList != null) {
            this.serverSelectionList.updateSize(this.width, this.layout);
        }
        this.placeViaFabricPlusButton();
    }

    // MODIFIED for porting: SigmaModern - the ViaFabricPlus block below was split out of repositionElements()
    // unchanged, so ModernServersScreen can lay out its own list without inheriting the vanilla layout.
    protected void placeViaFabricPlusButton() {
        // MODIFIED for porting: ViaFabricPlus core/gui MixinJoinMultiplayerScreen#addProtocolSelectionButton (@Inject RETURN)
        final int viaFabricPlus$buttonPosition = GeneralSettings.INSTANCE.multiplayerScreenButtonOrientation.getIndex();
        if (viaFabricPlus$buttonPosition != 0) { // Off
            if (this.viaFabricPlus$button == null) {
                this.viaFabricPlus$button = Button
                    .builder(Component.translatable("base.viafabricplus.viafabricplus"), button -> ProtocolSelectionScreen.INSTANCE.open(this))
                    .size(98, 20)
                    .build();
                this.addRenderableWidget(this.viaFabricPlus$button);
            }
            GeneralSettings.setOrientation(this.viaFabricPlus$button::setPosition, viaFabricPlus$buttonPosition, width, height);
        }
    }

    // MODIFIED for porting: SigmaModern - lets ModernScreens rebuild this screen around the same parent.
    public Screen getLastScreen() {
        return this.lastScreen;
    }

    @Override
    public void onClose() {
        this.minecraft.gui.setScreen(this.lastScreen);
    }

    @Override
    public void tick() {
        super.tick();
        this.netEaseServers.tick();
        List<LanServer> lanServers = this.lanServerList.takeDirtyServers();
        if (lanServers != null) {
            this.serverSelectionList.updateNetworkServers(lanServers);
        }

        this.pinger.tick();
    }

    @Override
    public void removed() {
        if (netEaseServers != null) netEaseServers.leave();
        if (this.lanServerDetector != null) {
            this.lanServerDetector.interrupt();
            this.lanServerDetector = null;
        }

        this.pinger.removeAll();
        this.serverSelectionList.removed();
    }

    protected void refreshServerList() {
        this.minecraft.gui.setScreen(new JoinMultiplayerScreen(this.lastScreen));
    }

    private void deleteCallback(final boolean result) {
        ServerSelectionList.Entry entry = this.serverSelectionList.getSelected();
        if (result && entry instanceof ServerSelectionList.OnlineServerEntry onlineServerEntry) {
            this.servers.remove(onlineServerEntry.getServerData());
            this.servers.save();
            this.serverSelectionList.setSelected((ServerSelectionList.Entry)null);
            this.serverSelectionList.updateOnlineServers(this.servers);
        }

        this.minecraft.gui.setScreen(this);
    }

    private void editServerCallback(final boolean result) {
        ServerSelectionList.Entry entry = this.serverSelectionList.getSelected();
        if (result && entry instanceof ServerSelectionList.OnlineServerEntry onlineServerEntry) {
            ServerData current = onlineServerEntry.getServerData();
            current.name = this.editingServer.name;
            current.ip = this.editingServer.ip;
            current.copyFrom(this.editingServer);
            this.servers.save();
            this.serverSelectionList.updateOnlineServers(this.servers);
        }

        this.minecraft.gui.setScreen(this);
    }

    private void addServerCallback(final boolean result) {
        if (result) {
            ServerData serverData = this.servers.unhide(this.editingServer.ip);
            if (serverData != null) {
                serverData.copyNameIconFrom(this.editingServer);
                this.servers.save();
            } else {
                this.servers.add(this.editingServer, false);
                this.servers.save();
            }

            this.serverSelectionList.setSelected((ServerSelectionList.Entry)null);
            this.serverSelectionList.updateOnlineServers(this.servers);
        }

        this.minecraft.gui.setScreen(this);
    }

    private void directJoinCallback(final boolean result) {
        if (result) {
            ServerData serverData = this.servers.get(this.editingServer.ip);
            if (serverData == null) {
                this.servers.add(this.editingServer, true);
                this.servers.save();
                // MODIFIED for porting: ViaFabricPlus core/integration MixinJoinMultiplayerScreen#storeDirectConnectionPhase
                this.editingServer.viaFabricPlus$passDirectConnectScreen(true);
                this.join(this.editingServer);
            } else {
                // MODIFIED for porting: ViaFabricPlus core/integration MixinJoinMultiplayerScreen#storeDirectConnectionPhase
                serverData.viaFabricPlus$passDirectConnectScreen(true);
                this.join(serverData);
            }
        } else {
            this.minecraft.gui.setScreen(this);
        }
    }

    @Override
    public boolean keyPressed(final KeyEvent event) {
        if (netEaseSearch != null && netEaseSearch.isFocused() && event.isConfirmation()) {
            netEaseServers.search(netEaseSearch.getValue());
            return true;
        }
        if (super.keyPressed(event)) {
            return true;
        } else if (event.key() == 294) {
            this.refreshServerList();
            return true;
        } else {
            return false;
        }
    }

    public void join(final ServerData data) {
        // MODIFIED for porting: ViaFabricPlus core/integration MixinJoinMultiplayerScreen#replaceDefaultPort (@WrapOperation)
        final ProtocolVersion viaFabricPlus$version = data.viaFabricPlus$passedDirectConnectScreen()
            ? ProtocolTranslator.getTargetVersion()
            : data.viaFabricPlus$forcedVersion();
        ConnectScreen.startConnecting(
            this, this.minecraft, ServerAddress.parseString(BedrockSettings.replaceDefaultPort(data.ip, viaFabricPlus$version)), data, false, null
        );
    }

    protected void onSelectedChange() {
        this.selectButton.active = false;
        this.editButton.active = false;
        this.deleteButton.active = false;
        ServerSelectionList.Entry entry = this.serverSelectionList.getSelected();
        if (entry != null && entry.canJoin()) {
            this.selectButton.active = true;
            if (entry instanceof ServerSelectionList.OnlineServerEntry) {
                this.editButton.active = true;
                this.deleteButton.active = true;
            }
        }
    }

    public ServerStatusPinger getPinger() {
        return this.pinger;
    }

    public ServerList getServers() {
        return this.servers;
    }
}
