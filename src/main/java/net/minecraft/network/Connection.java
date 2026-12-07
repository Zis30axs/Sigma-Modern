package net.minecraft.network;

import com.google.common.collect.Queues;
import com.mojang.logging.LogUtils;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelException;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandler;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.ChannelOutboundHandler;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.epoll.EpollDatagramChannel;
import io.netty.channel.epoll.EpollSocketChannel;
import io.netty.channel.kqueue.KQueueSocketChannel;
import io.netty.channel.local.LocalChannel;
import io.netty.channel.local.LocalServerChannel;
import io.netty.channel.socket.DatagramChannel;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.flow.FlowControlHandler;
import io.netty.handler.timeout.ReadTimeoutHandler;
import io.netty.handler.timeout.TimeoutException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.SocketException;
import java.nio.channels.ClosedChannelException;
import java.util.Objects;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import javax.crypto.Cipher;
import com.viaversion.viafabricplus.ViaFabricPlusImpl;
import com.viaversion.viafabricplus.injection.access.core.IConnection;
import com.viaversion.viafabricplus.injection.access.core.ILocalSampleLogger;
import com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator;
import com.viaversion.viafabricplus.protocoltranslator.netty.RakNetPingEncapsulationCodec;
import com.viaversion.viafabricplus.save.SaveManager;
import com.viaversion.viafabricplus.settings.impl.DebugSettings;
import com.viaversion.viafabricplus.util.bedrock.NetherNetInetSocketAddress;
import com.viaversion.viafabricplus.util.bedrock.NetherNetJsonRpcAddress;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.platform.ViaChannelInitializer;
import dev.kastle.netty.channel.nethernet.NetherNetChannelFactory;
import dev.kastle.netty.channel.nethernet.signaling.NetherNetXboxRpcSignaling;
import dev.kastle.netty.channel.nethernet.signaling.NetherNetXboxSignaling;
import dev.kastle.webrtc.PeerConnectionFactory;
import net.raphimc.viabedrock.api.BedrockProtocolVersion;
import net.raphimc.viabedrock.netty.PacketCodec;
import net.raphimc.viabedrock.netty.raknet.MessageCodec;
import net.raphimc.viabedrock.protocol.RakNetStatusProtocol;
import net.raphimc.vialegacy.api.LegacyProtocolVersion;
import net.raphimc.vialegacy.netty.PreNettyLengthPrepender;
import net.raphimc.vialegacy.netty.PreNettyLengthRemover;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.BundlerInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
// Sigma: packet events.
import com.mentalfrostbyte.jello.event.EventBus;
import com.mentalfrostbyte.jello.event.impl.game.network.EventReceivePacket;
import com.mentalfrostbyte.jello.event.impl.game.network.EventSendPacket;
import com.mentalfrostbyte.jello.module.impl.world.Disabler;
// Sigma: SelfDetection & Relay.
import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.module.impl.misc.ModuleSelfDetection;
import com.mentalfrostbyte.jello.module.impl.misc.Relay;
import com.mentalfrostbyte.jello.relay.RelayChannelBridge;
import com.mentalfrostbyte.jello.selfcheck.host.SelfCheckPipeline;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.handshake.ClientIntent;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import net.minecraft.network.protocol.handshake.HandshakeProtocols;
import net.minecraft.network.protocol.handshake.ServerHandshakePacketListener;
import net.minecraft.network.protocol.login.ClientLoginPacketListener;
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;
import net.minecraft.network.protocol.login.LoginProtocols;
import net.minecraft.network.protocol.status.ClientStatusPacketListener;
import net.minecraft.network.protocol.status.StatusProtocols;
import net.minecraft.server.RunningOnDifferentThreadException;
import net.minecraft.server.network.EventLoopGroupHolder;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.util.debugchart.LocalSampleLogger;
import org.cloudburstmc.netty.channel.raknet.RakChannelFactory;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.Marker;
import org.slf4j.MarkerFactory;

public class Connection extends SimpleChannelInboundHandler<Packet<?>> implements IConnection {
    // MODIFIED for porting: was VFP MixinConnection @Unique fields
    private UserConnection viaFabricPlus$userConnection;
    private ProtocolVersion viaFabricPlus$serverVersion;
    private Cipher viaFabricPlus$decryptionCipher;
    // Sigma hook: marks a Controller B -> Relay Proxy takeover session so B never overwrites Host A's AuthCl brand/keys.
    private volatile boolean sigma$relayTakeover;

    public boolean sigma$isRelayTakeover() {
        return this.sigma$relayTakeover;
    }

    public void sigma$setRelayTakeover(final boolean relayTakeover) {
        this.sigma$relayTakeover = relayTakeover;
    }
    private static final float AVERAGE_PACKETS_SMOOTHING = 0.75F;
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final Marker ROOT_MARKER = MarkerFactory.getMarker("NETWORK");
    public static final Marker PACKET_MARKER = Util.make(MarkerFactory.getMarker("NETWORK_PACKETS"), m -> m.add(ROOT_MARKER));
    public static final Marker PACKET_RECEIVED_MARKER = Util.make(MarkerFactory.getMarker("PACKET_RECEIVED"), m -> m.add(PACKET_MARKER));
    public static final Marker PACKET_SENT_MARKER = Util.make(MarkerFactory.getMarker("PACKET_SENT"), m -> m.add(PACKET_MARKER));
    private static final ProtocolInfo<ServerHandshakePacketListener> INITIAL_PROTOCOL = HandshakeProtocols.SERVERBOUND;
    private final PacketFlow receiving;
    private volatile boolean sendLoginDisconnect = true;
    public final Queue<Consumer<Connection>> pendingActions = Queues.newConcurrentLinkedQueue();
    public Channel channel;
    private SocketAddress address;
    private volatile @Nullable PacketListener disconnectListener;
    private volatile @Nullable PacketListener packetListener;
    private @Nullable DisconnectionDetails disconnectionDetails;
    private boolean disconnectionHandled;
    private int receivedPackets;
    private int sentPackets;
    private float averageReceivedPackets;
    private float averageSentPackets;
    private int tickCount;
    private boolean handlingFault;
    private volatile @Nullable DisconnectionDetails delayedDisconnect;
    public @Nullable BandwidthDebugMonitor bandwidthDebugMonitor;
    private @Nullable UUID intendedProfileId;

    public Connection(final PacketFlow receiving) {
        this.receiving = receiving;
    }

    // MODIFIED for porting: was VFP core.integration MixinConnection#userEventTriggered (merged override of
    // SimpleChannelInboundHandler#userEventTriggered). Krypton's mixins reorder parts of the network pipeline
    // and expose this event instead of being made compatible, so the compression handlers have to be put back
    // in order when it fires. The event class is matched by name because Krypton is not on this classpath at
    // all - which also means nothing can fire it here today; the branch exists so the behaviour is present if
    // it ever can.
    @Override
    public void userEventTriggered(final ChannelHandlerContext ctx, final Object evt) throws Exception {
        if (evt.getClass().getName().equals("me.steinborn.krypton.mod.shared.misc.KryptonPipelineEvent")
            && "COMPRESSION_ENABLED".equals(evt.toString())) {
            ViaChannelInitializer.reorderPipeline(ctx.pipeline(), HandlerNames.COMPRESS, HandlerNames.DECOMPRESS);
            SelfCheckPipeline.reanchor(ctx.pipeline()); // Sigma hook: SelfDetection's taps stay on the wire side of Via
            RelayChannelBridge.reanchor(ctx.pipeline()); // Sigma hook: Relay's taps stay on the native 26.2 side of Via
            ViaFabricPlusImpl.INSTANCE
                .getLogger()
                .warn(
                    "ViaFabricPlus has detected that the Krypton mod is installed. Please note that Krypton is mostly snake oil on the client side, and it is not recommended to use it."
                );
            return;
        }

        super.userEventTriggered(ctx, evt);
    }

    // MODIFIED for porting: was VFP bedrock MixinConnection#channelRegistered (merged override of
    // SimpleChannelInboundHandler#channelRegistered). RakNet and NetherNet channels never fire channelActive on
    // their own, so on a Bedrock target it is invoked manually as soon as the channel is registered.
    @Override
    public void channelRegistered(final ChannelHandlerContext ctx) throws Exception {
        super.channelRegistered(ctx);
        if (BedrockProtocolVersion.bedrockLatest.equals(this.viaFabricPlus$getTargetVersion())) {
            this.channelActive(ctx);
        }
    }

    @Override
    public void channelActive(final ChannelHandlerContext ctx) throws Exception {
        // MODIFIED for porting: was VFP bedrock MixinConnection#dontCallChannelActiveTwice (@WrapWithCondition on
        // the super.channelActive call) - on a Bedrock target channelRegistered above already made this call.
        if (!BedrockProtocolVersion.bedrockLatest.equals(this.viaFabricPlus$getTargetVersion())) {
            super.channelActive(ctx);
        }

        this.channel = ctx.channel();
        this.address = this.channel.remoteAddress();
        if (this.delayedDisconnect != null) {
            this.disconnect(this.delayedDisconnect);
        }
    }

    @Override
    public void channelInactive(final ChannelHandlerContext ctx) {
        this.disconnect(Component.translatable("disconnect.endOfStream"));
    }

    @Override
    public void exceptionCaught(final ChannelHandlerContext ctx, final Throwable cause) {
        // MODIFIED for porting: was VFP integration MixinConnection#printNetworkingErrors (@Inject HEAD).
        // Diagnostics only and version-independent; SocketException/ConnectException just mean the server is not
        // reachable, so those stay out of the log.
        if (DebugSettings.INSTANCE.printNetworkingErrorsToLogs.getValue()
            && !(cause instanceof SocketException)
            && !(cause instanceof ConnectException)) {
            ViaFabricPlusImpl.INSTANCE.getLogger().error("An exception occurred while handling a packet", cause);
        }

        if (cause instanceof SkipPacketException) {
            LOGGER.debug("Skipping packet due to errors", cause.getCause());
        } else {
            boolean isFirstFault = !this.handlingFault;
            this.handlingFault = true;
            if (this.channel.isOpen()) {
                if (cause instanceof TimeoutException) {
                    LOGGER.debug("Timeout", cause);
                    this.disconnect(Component.translatable("disconnect.timeout"));
                } else {
                    Component reason = Component.translatable("disconnect.genericReason", "Internal Exception: " + cause);
                    PacketListener listener = this.packetListener;
                    DisconnectionDetails details;
                    if (listener != null) {
                        details = listener.createDisconnectionInfo(reason, cause);
                    } else {
                        details = new DisconnectionDetails(reason);
                    }

                    if (isFirstFault) {
                        LOGGER.debug("Failed to sent packet", cause);
                        if (this.getSending() == PacketFlow.CLIENTBOUND) {
                            Packet<?> packet = this.sendLoginDisconnect
                                ? new ClientboundLoginDisconnectPacket(reason)
                                : new ClientboundDisconnectPacket(reason);
                            this.send(packet, PacketSendListener.thenRun(() -> this.disconnect(details)));
                        } else {
                            this.disconnect(details);
                        }

                        this.setReadOnly();
                    } else {
                        LOGGER.debug("Double fault", cause);
                        this.disconnect(details);
                    }
                }
            }
        }
    }

    protected void channelRead0(final ChannelHandlerContext ctx, final Packet<?> packet) {
        if (this.channel.isOpen()) {
            PacketListener packetListener = this.packetListener;
            if (packetListener == null) {
                throw new IllegalStateException("Received a packet before the packet listener was initialized");
            }

            // Sigma hook: inbound packets, client side only. In singleplayer the integrated server
            // reuses this class, and letting a module cancel or rewrite its traffic corrupts the local
            // connection - so only the side that receives clientbound packets publishes events.
            Packet<?> incoming = packet;
            if (this.receiving == PacketFlow.CLIENTBOUND) {
                EventReceivePacket event = EventBus.call(new EventReceivePacket(packet));
                if (event.isCancelled()) {
                    return;
                }

                incoming = event.getPacket();
            }

            if (packetListener.shouldHandleMessage(incoming)) {
                try {
                    genericsFtw(incoming, packetListener);
                } catch (RunningOnDifferentThreadException var5) {
                } catch (RejectedExecutionException ignored) {
                    this.disconnect(Component.translatable("multiplayer.disconnect.server_shutdown"));
                } catch (ClassCastException exception) {
                    LOGGER.error("Received {} that couldn't be processed", incoming.getClass(), exception);
                    this.disconnect(Component.translatable("multiplayer.disconnect.invalid_packet"));
                }

                this.receivedPackets++;
            }
        }
    }

    private static <T extends PacketListener> void genericsFtw(final Packet<T> packet, final PacketListener listener) {
        packet.handle((T)listener);
    }

    private void validateListener(final ProtocolInfo<?> protocol, final PacketListener packetListener) {
        Objects.requireNonNull(packetListener, "packetListener");
        PacketFlow listenerFlow = packetListener.flow();
        if (listenerFlow != this.receiving) {
            throw new IllegalStateException("Trying to set listener for wrong side: connection is " + this.receiving + ", but listener is " + listenerFlow);
        }

        ConnectionProtocol listenerProtocol = packetListener.protocol();
        if (protocol.id() != listenerProtocol) {
            throw new IllegalStateException("Listener protocol (" + listenerProtocol + ") does not match requested one " + protocol);
        }
    }

    private static void syncAfterConfigurationChange(final ChannelFuture future) {
        try {
            future.syncUninterruptibly();
        } catch (Exception e) {
            if (e instanceof ClosedChannelException) {
                LOGGER.info("Connection closed during protocol change");
            } else {
                throw e;
            }
        }
    }

    public <T extends PacketListener> void setupInboundProtocol(final ProtocolInfo<T> protocol, final T packetListener) {
        this.validateListener(protocol, packetListener);
        if (protocol.flow() != this.getReceiving()) {
            throw new IllegalStateException("Invalid inbound protocol: " + protocol.id());
        }

        this.packetListener = packetListener;
        this.disconnectListener = null;
        UnconfiguredPipelineHandler.InboundConfigurationTask configMessage = UnconfiguredPipelineHandler.setupInboundProtocol(protocol);
        BundlerInfo bundlerInfo = protocol.bundlerInfo();
        if (bundlerInfo != null) {
            PacketBundlePacker newBundler = new PacketBundlePacker(bundlerInfo);
            configMessage = configMessage.andThen(ctx -> ctx.pipeline().addAfter("decoder", "bundler", newBundler));
        }

        syncAfterConfigurationChange(this.channel.writeAndFlush(configMessage));
    }

    public void setupOutboundProtocol(final ProtocolInfo<?> protocol) {
        if (protocol.flow() != this.getSending()) {
            throw new IllegalStateException("Invalid outbound protocol: " + protocol.id());
        }

        UnconfiguredPipelineHandler.OutboundConfigurationTask configMessage = UnconfiguredPipelineHandler.setupOutboundProtocol(protocol);
        BundlerInfo bundlerInfo = protocol.bundlerInfo();
        if (bundlerInfo != null) {
            PacketBundleUnpacker newUnbundler = new PacketBundleUnpacker(bundlerInfo);
            configMessage = configMessage.andThen(ctx -> ctx.pipeline().addAfter("encoder", "unbundler", newUnbundler));
        }

        boolean isLoginProtocol = protocol.id() == ConnectionProtocol.LOGIN;
        syncAfterConfigurationChange(this.channel.writeAndFlush(configMessage.andThen(ctx -> this.sendLoginDisconnect = isLoginProtocol)));
    }

    public void setListenerForServerboundHandshake(final PacketListener packetListener) {
        if (this.packetListener != null) {
            throw new IllegalStateException("Listener already set");
        }

        if (this.receiving == PacketFlow.SERVERBOUND && packetListener.flow() == PacketFlow.SERVERBOUND && packetListener.protocol() == INITIAL_PROTOCOL.id()) {
            this.packetListener = packetListener;
        } else {
            throw new IllegalStateException("Invalid initial listener");
        }
    }

    public void initiateServerboundStatusConnection(final String hostName, final int port, final ClientStatusPacketListener listener) {
        this.initiateServerboundConnection(hostName, port, StatusProtocols.SERVERBOUND, StatusProtocols.CLIENTBOUND, listener, ClientIntent.STATUS);
    }

    public void initiateServerboundPlayConnection(final String hostName, final int port, final ClientLoginPacketListener listener) {
        this.initiateServerboundConnection(hostName, port, LoginProtocols.SERVERBOUND, LoginProtocols.CLIENTBOUND, listener, ClientIntent.LOGIN);
    }

    public <S extends ServerboundPacketListener, C extends ClientboundPacketListener> void initiateServerboundPlayConnection(
        final String hostName, final int port, final ProtocolInfo<S> outbound, final ProtocolInfo<C> inbound, final C listener, final boolean transfer
    ) {
        this.initiateServerboundConnection(hostName, port, outbound, inbound, listener, transfer ? ClientIntent.TRANSFER : ClientIntent.LOGIN);
    }

    private <S extends ServerboundPacketListener, C extends ClientboundPacketListener> void initiateServerboundConnection(
        final String hostName, final int port, final ProtocolInfo<S> outbound, final ProtocolInfo<C> inbound, final C listener, final ClientIntent intent
    ) {
        if (outbound.id() != inbound.id()) {
            throw new IllegalStateException("Mismatched initial protocols");
        }

        this.disconnectListener = listener;
        this.runOnceConnected(connection -> {
            this.setupInboundProtocol(inbound, listener);
            connection.sendPacket(new ClientIntentionPacket(SharedConstants.getCurrentVersion().protocolVersion(), hostName, port, intent), null, true);
            this.setupOutboundProtocol(outbound);
        });
    }

    public void send(final Packet<?> packet) {
        this.send(packet, null);
    }

    public void send(final Packet<?> packet, final @Nullable ChannelFutureListener listener) {
        this.send(packet, listener, true);
    }

    public void send(final Packet<?> packet, final @Nullable ChannelFutureListener listener, final boolean flush) {
        // Sigma hook: on a Relay takeover connection, never send B's own CustomPayloads (Brand in CONFIGURATION/PLAY,
        // ClientSpoof, ClientIdSpoofer, channel registrations) or B's ChatSessionUpdate key, preserving Host A's AuthCl identity.
        if (this.receiving == PacketFlow.CLIENTBOUND
            && this.sigma$relayTakeover
            && (packet instanceof net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket
                || packet instanceof net.minecraft.network.protocol.game.ServerboundChatSessionUpdatePacket)) {
            return;
        }
        // Sigma hook: outbound packets. Client side only, for the reason given in channelRead0. Every
        // send overload funnels through here, so this is the one choke point modules need.
        Packet<?> outgoing = packet;
        if (this.receiving == PacketFlow.CLIENTBOUND && !Disabler.consumeBypassedOutgoing(this, packet)) {
            if (Disabler.interceptOutgoingConfirmation(this, packet)) {
                return;
            }
            EventSendPacket event = EventBus.call(new EventSendPacket(packet));
            // Sigma hook: Grim's final packet filter runs after buffering/cancellation and before forwarding.
            Disabler.filterOutgoing(this, event);
            if (event.isCancelled()) {
                return;
            }

            outgoing = event.getPacket();
        }

        if (this.isConnected()) {
            this.flushQueue();
            this.sendPacket(outgoing, listener, flush);
        } else {
            final Packet<?> queued = outgoing;
            this.pendingActions.add(connection -> connection.sendPacket(queued, listener, flush));
        }
    }

    public void runOnceConnected(final Consumer<Connection> action) {
        if (this.isConnected()) {
            this.flushQueue();
            action.accept(this);
        } else {
            this.pendingActions.add(action);
        }
    }

    private void sendPacket(final Packet<?> packet, final @Nullable ChannelFutureListener listener, final boolean flush) {
        this.sentPackets++;
        if (this.channel.eventLoop().inEventLoop()) {
            this.doSendPacket(packet, listener, flush);
        } else {
            this.channel.eventLoop().execute(() -> this.doSendPacket(packet, listener, flush));
        }
    }

    private void doSendPacket(final Packet<?> packet, final @Nullable ChannelFutureListener listener, final boolean flush) {
        // Sigma hook: final uncancelled movement packets, in the channel's actual write order. Queued and
        // module-created packets pass here too; the earlier EventSendPacket is still cancellable/replaceable.
        if (this.receiving == PacketFlow.CLIENTBOUND && this.isConnected()
            && packet instanceof net.minecraft.network.protocol.game.ServerboundMovePlayerPacket move && move.hasRotation()) {
            net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
            net.minecraft.client.player.LocalPlayer player = minecraft == null ? null : minecraft.player;
            if (player != null && player.connection.getConnection() == this) {
                player.getReportedRotations().record(move.getYRot(0.0F), move.getXRot(0.0F));
            }
        }
        if (listener != null) {
            ChannelFuture future = flush ? this.channel.writeAndFlush(packet) : this.channel.write(packet);
            future.addListener(listener);
        } else if (flush) {
            this.channel.writeAndFlush(packet, this.channel.voidPromise());
        } else {
            this.channel.write(packet, this.channel.voidPromise());
        }
    }

    public void flushChannel() {
        if (this.isConnected()) {
            this.flush();
        } else {
            this.pendingActions.add(Connection::flush);
        }
    }

    private void flush() {
        if (this.channel.eventLoop().inEventLoop()) {
            this.channel.flush();
        } else {
            this.channel.eventLoop().execute(() -> this.channel.flush());
        }
    }

    private void flushQueue() {
        if (this.channel != null && this.channel.isOpen()) {
            synchronized (this.pendingActions) {
                Consumer<Connection> pendingAction;
                while ((pendingAction = this.pendingActions.poll()) != null) {
                    pendingAction.accept(this);
                }
            }
        }
    }

    public void tick() {
        this.flushQueue();
        if (this.packetListener instanceof TickablePacketListener tickable) {
            tickable.tick();
        }

        if (!this.isConnected() && !this.disconnectionHandled) {
            this.handleDisconnection();
        }

        if (this.channel != null) {
            this.channel.flush();
        }

        if (this.tickCount++ % 20 == 0) {
            this.tickSecond();
        }

        if (this.bandwidthDebugMonitor != null) {
            this.bandwidthDebugMonitor.tick();
        }
    }

    protected void tickSecond() {
        this.averageSentPackets = Mth.lerp(0.75F, this.sentPackets, this.averageSentPackets);
        this.averageReceivedPackets = Mth.lerp(0.75F, this.receivedPackets, this.averageReceivedPackets);
        this.sentPackets = 0;
        this.receivedPackets = 0;
    }

    public SocketAddress getRemoteAddress() {
        return this.address;
    }

    public String getLoggableAddress(final boolean logIPs) {
        if (this.address == null) {
            return "local";
        } else {
            return logIPs ? this.address.toString() : "IP hidden";
        }
    }

    public void disconnect(final Component reason) {
        this.disconnect(new DisconnectionDetails(reason));
    }

    public void disconnect(final DisconnectionDetails details) {
        if (this.channel == null) {
            this.delayedDisconnect = details;
        }

        if (this.isConnected()) {
            this.channel.close().awaitUninterruptibly();
            this.disconnectionDetails = details;
        }
    }

    public boolean isMemoryConnection() {
        return this.channel instanceof LocalChannel || this.channel instanceof LocalServerChannel;
    }

    public PacketFlow getReceiving() {
        return this.receiving;
    }

    public PacketFlow getSending() {
        return this.receiving.getOpposite();
    }

    public static Connection connectToServer(
        final InetSocketAddress address, final EventLoopGroupHolder eventLoopGroupHolder, final @Nullable LocalSampleLogger bandwidthLogger
    ) {
        Connection connection = new Connection(PacketFlow.CLIENTBOUND);
        // MODIFIED for porting: was VFP MixinConnection setTargetVersion(@Inject INVOKE) + dontSetPerformanceLog(@WrapWithCondition)
        // - the bandwidth logger doubles as carrier for a forced target version
        if (bandwidthLogger instanceof ILocalSampleLogger localSampleLogger && localSampleLogger.viaFabricPlus$getForcedVersion() != null) {
            ((IConnection) connection).viaFabricPlus$setTargetVersion(localSampleLogger.viaFabricPlus$getForcedVersion());
        } else if (bandwidthLogger != null) {
            connection.setBandwidthLogger(bandwidthLogger);
        }

        ChannelFuture connect = connect(address, eventLoopGroupHolder, connection);
        connect.syncUninterruptibly();
        return connection;
    }

    public static ChannelFuture connect(final InetSocketAddress address, final EventLoopGroupHolder eventLoopGroupHolder, final Connection connection) {
        // MODIFIED for porting: resolve target protocol version (was VFP MixinConnection#setTargetVersion @Inject HEAD)
        ProtocolVersion targetVersion = ((IConnection) connection).viaFabricPlus$getTargetVersion();
        if (targetVersion == null) {
            targetVersion = ProtocolTranslator.getTargetVersion();
        }
        if (targetVersion == ProtocolTranslator.AUTO_DETECT_PROTOCOL) {
            targetVersion = ProtocolTranslator.NATIVE_VERSION;
        }
        ((IConnection) connection).viaFabricPlus$setTargetVersion(targetVersion);
        // MODIFIED for porting: was VFP bedrock MixinConnection#setTargetVersion (@Inject connect HEAD, rebinding the
        // eventLoopGroupHolder parameter through a LocalRef). It sits below the version resolution above because
        // upstream's bedrock mixin has priority 1001 and reads the version that hook stores. RakNet has no KQueue
        // transport and NetherNet requires NIO, so the holder is swapped for the NIO one; the connecting flag is
        // carried over because remote(boolean) resets it on every return.
        EventLoopGroupHolder vfpEventLoopGroupHolder = eventLoopGroupHolder;
        if (BedrockProtocolVersion.bedrockLatest.equals(targetVersion)
            && (eventLoopGroupHolder.channelCls() == KQueueSocketChannel.class || address instanceof NetherNetInetSocketAddress)) {
            final EventLoopGroupHolder newEventLoopGroupHolder = EventLoopGroupHolder.remote(false);
            newEventLoopGroupHolder.viaFabricPlus$setConnecting(eventLoopGroupHolder.viaFabricPlus$isConnecting());
            vfpEventLoopGroupHolder = newEventLoopGroupHolder;
        }

        // Sigma hook: SelfDetection only watches the connection ConnectScreen opens to play on, not server-list pings.
        final boolean sigma$playConnection = eventLoopGroupHolder.viaFabricPlus$isConnecting();
        final ProtocolVersion sigma$targetVersion = targetVersion;
        final Bootstrap vfpBootstrap = new Bootstrap().group(vfpEventLoopGroupHolder.eventLoopGroup()).handler(new ChannelInitializer<Channel>() {
            @Override
            protected void initChannel(final Channel channel) {
                try {
                    channel.config().setOption(ChannelOption.TCP_NODELAY, true);
                } catch (ChannelException var3) {
                }

                ChannelPipeline pipeline = channel.pipeline().addLast("timeout", new ReadTimeoutHandler(30));
                Connection.configureSerialization(pipeline, PacketFlow.CLIENTBOUND, false, connection.bandwidthDebugMonitor);
                connection.configurePacketHandler(pipeline);
                // MODIFIED for porting: was VFP MixinConnection_1#injectViaIntoPipeline (@Inject RETURN)
                ProtocolTranslator.injectViaPipeline(connection, channel);
                // Sigma hook: SelfDetection puts its taps in beside the Via handlers that were just added.
                if (sigma$playConnection) {
                    ModuleSelfDetection selfDetection = Modules.enabled(ModuleSelfDetection.class);
                    if (selfDetection != null) {
                        selfDetection.attach(channel, sigma$targetVersion, address);
                    }
                    Relay.onPlayChannelInit(channel);
                }
            }
        });
        // MODIFIED for porting: was VFP bedrock MixinConnection#useRakNetChannelFactory (@WrapOperation on
        // Bootstrap#channel). Bedrock talks RakNet over UDP, or NetherNet over WebRTC, so the TCP socket channel
        // class vanilla would install is replaced by the matching channel factory.
        if (BedrockProtocolVersion.bedrockLatest.equals(targetVersion)) {
            if (address instanceof NetherNetInetSocketAddress netherNetAddress) {
                final String authorizationHeader = SaveManager.INSTANCE
                    .getAccountsSave()
                    .getBedrockAccount()
                    .getMinecraftSession()
                    .getUpToDateUnchecked()
                    .getAuthorizationHeader();
                if (netherNetAddress.getNetherNetAddress() instanceof NetherNetJsonRpcAddress) {
                    vfpBootstrap.channelFactory(NetherNetChannelFactory.client(new PeerConnectionFactory(), new NetherNetXboxRpcSignaling(authorizationHeader)));
                } else {
                    vfpBootstrap.channelFactory(NetherNetChannelFactory.client(new PeerConnectionFactory(), new NetherNetXboxSignaling(authorizationHeader)));
                }
            } else { // RakNet
                Class<? extends Channel> vfpChannelType = vfpEventLoopGroupHolder.channelCls();
                if (vfpChannelType == NioSocketChannel.class) {
                    vfpChannelType = NioDatagramChannel.class;
                } else if (vfpChannelType == EpollSocketChannel.class) {
                    vfpChannelType = EpollDatagramChannel.class;
                } else {
                    throw new IllegalStateException("Unsupported channel type for RakNet: " + vfpChannelType);
                }

                vfpBootstrap.channelFactory(RakChannelFactory.client((Class<? extends DatagramChannel>) vfpChannelType));
            }
        } else {
            vfpBootstrap.channel(vfpEventLoopGroupHolder.channelCls());
        }

        // MODIFIED for porting: was VFP bedrock MixinConnection#useRakNetPingHandlers (@WrapOperation on
        // Bootstrap#connect). NetherNet connects to the signalling address instead of an IP endpoint, and a RakNet
        // ping (the holder is not marked connecting) uses a bound, unconnected datagram channel with the ping
        // encapsulation codec and the RakNet status protocol in place of the play pipeline.
        if (BedrockProtocolVersion.bedrockLatest.equals(targetVersion)) {
            if (address instanceof NetherNetInetSocketAddress netherNetAddress) {
                return vfpBootstrap.connect(netherNetAddress.getNetherNetAddress())
                    .addListeners(ChannelFutureListener.FIRE_EXCEPTION_ON_FAILURE, (ChannelFutureListener) f -> {
                        if (f.isSuccess()) {
                            f.channel().pipeline().remove(MessageCodec.NAME);
                        }
                    });
            } else if (!vfpEventLoopGroupHolder.viaFabricPlus$isConnecting()) {
                // Bedrock edition / RakNet has different handlers for pinging a server
                return vfpBootstrap.register().syncUninterruptibly().channel().bind(new InetSocketAddress(0))
                    .addListeners(ChannelFutureListener.FIRE_EXCEPTION_ON_FAILURE, (ChannelFutureListener) f -> {
                        if (f.isSuccess()) {
                            f.channel()
                                .pipeline()
                                .replace(
                                    MessageCodec.NAME,
                                    RakNetPingEncapsulationCodec.NAME,
                                    new RakNetPingEncapsulationCodec(new InetSocketAddress(address.getAddress(), address.getPort()))
                                );
                            f.channel().pipeline().remove(PacketCodec.NAME);
                            f.channel().pipeline().remove(HandlerNames.SPLITTER);

                            UserConnection user = ((IConnection) connection).viaFabricPlus$getUserConnection();
                            user.getProtocolInfo().getPipeline().add(RakNetStatusProtocol.INSTANCE);
                        }
                    });
            }
        }

        return vfpBootstrap.connect(address.getAddress(), address.getPort());
    }

    private static String outboundHandlerName(final boolean configureOutbound) {
        return configureOutbound ? "encoder" : "outbound_config";
    }

    private static String inboundHandlerName(final boolean configureInbound) {
        return configureInbound ? "decoder" : "inbound_config";
    }

    public void configurePacketHandler(final ChannelPipeline pipeline) {
        pipeline.addLast("hackfix", new ChannelOutboundHandlerAdapter() {
            @Override
            public void write(final ChannelHandlerContext ctx, final Object msg, final ChannelPromise promise) throws Exception {
                super.write(ctx, msg, promise);
            }
        }).addLast("packet_handler", this);
    }

    public static void configureSerialization(
        final ChannelPipeline pipeline, final PacketFlow inboundDirection, final boolean local, final @Nullable BandwidthDebugMonitor monitor
    ) {
        PacketFlow outboundDirection = inboundDirection.getOpposite();
        boolean configureInbound = inboundDirection == PacketFlow.SERVERBOUND;
        boolean configureOutbound = outboundDirection == PacketFlow.SERVERBOUND;
        pipeline.addLast("splitter", createFrameDecoder(monitor, local))
            .addLast(new FlowControlHandler())
            .addLast(inboundHandlerName(configureInbound), configureInbound ? new PacketDecoder<>(INITIAL_PROTOCOL) : new UnconfiguredPipelineHandler.Inbound())
            .addLast("prepender", createFrameEncoder(local))
            .addLast(
                outboundHandlerName(configureOutbound), configureOutbound ? new PacketEncoder<>(INITIAL_PROTOCOL) : new UnconfiguredPipelineHandler.Outbound()
            );
    }

    private static ChannelOutboundHandler createFrameEncoder(final boolean local) {
        return local ? new LocalFrameEncoder() : new Varint21LengthFieldPrepender();
    }

    private static ChannelInboundHandler createFrameDecoder(final @Nullable BandwidthDebugMonitor monitor, final boolean local) {
        if (!local) {
            return new Varint21FrameDecoder(monitor);
        } else {
            return monitor != null ? new MonitoredLocalFrameDecoder(monitor) : new LocalFrameDecoder();
        }
    }

    public static void configureInMemoryPipeline(final ChannelPipeline pipeline, final PacketFlow packetFlow) {
        configureSerialization(pipeline, packetFlow, true, null);
    }

    public static Connection connectToLocalServer(final SocketAddress address) {
        final Connection connection = new Connection(PacketFlow.CLIENTBOUND);
        new Bootstrap().group(EventLoopGroupHolder.local().eventLoopGroup()).handler(new ChannelInitializer<Channel>() {
            @Override
            protected void initChannel(final Channel channel) {
                ChannelPipeline pipeline = channel.pipeline();
                Connection.configureInMemoryPipeline(pipeline, PacketFlow.CLIENTBOUND);
                connection.configurePacketHandler(pipeline);
                Relay.onPlayChannelInit(channel);
            }
        }).channel(EventLoopGroupHolder.local().channelCls()).connect(address).syncUninterruptibly();
        return connection;
    }

    public static Connection fromChannel(final Channel channel, final PacketFlow flow, final @Nullable LocalSampleLogger bandwidthLogger) {
        Connection connection = new Connection(flow);
        if (bandwidthLogger != null) {
            connection.setBandwidthLogger(bandwidthLogger);
        }

        ChannelPipeline pipeline = channel.pipeline().addLast("timeout", new ReadTimeoutHandler(30));
        configureSerialization(pipeline, flow, false, connection.bandwidthDebugMonitor);
        connection.configurePacketHandler(pipeline);
        EventLoopGroupHolder.local().eventLoopGroup().register(channel).syncUninterruptibly();
        return connection;
    }

    public void setEncryptionKey(final Cipher decryptCipher, final Cipher encryptCipher) {
        // MODIFIED for porting: legacy <=1.6.4 handling (was VFP MixinConnection#storeDecryptionCipher @Inject cancellable)
        final ProtocolVersion viaTargetVersion = this.viaFabricPlus$getTargetVersion();
        if (viaTargetVersion != null && viaTargetVersion.olderThanOrEqualTo(LegacyProtocolVersion.r1_6_4)) {
            this.viaFabricPlus$decryptionCipher = decryptCipher;
            if (encryptCipher == null) {
                throw new IllegalStateException("Encryption cipher is null");
            }
            this.channel.pipeline().addBefore(PreNettyLengthRemover.NAME, HandlerNames.ENCRYPT, new CipherEncoder(encryptCipher));
            return;
        }

        this.channel.pipeline().addBefore("splitter", "decrypt", new CipherDecoder(decryptCipher));
        this.channel.pipeline().addBefore("prepender", "encrypt", new CipherEncoder(encryptCipher));
    }

    @Override
    public void viaFabricPlus$setupPreNettyDecryption() {
        if (this.viaFabricPlus$decryptionCipher == null) {
            throw new IllegalStateException("Decryption cipher is null");
        }
        this.channel.pipeline().addBefore(PreNettyLengthPrepender.NAME, HandlerNames.DECRYPT, new CipherDecoder(this.viaFabricPlus$decryptionCipher));
    }

    @Override
    public UserConnection viaFabricPlus$getUserConnection() {
        return this.viaFabricPlus$userConnection;
    }

    @Override
    public void viaFabricPlus$setUserConnection(final UserConnection connection) {
        this.viaFabricPlus$userConnection = connection;
    }

    @Override
    public ProtocolVersion viaFabricPlus$getTargetVersion() {
        return this.viaFabricPlus$serverVersion;
    }

    @Override
    public void viaFabricPlus$setTargetVersion(final ProtocolVersion serverVersion) {
        this.viaFabricPlus$serverVersion = serverVersion;
    }

    public boolean isConnected() {
        return this.channel != null && this.channel.isOpen();
    }

    public boolean isConnecting() {
        return this.channel == null;
    }

    public @Nullable PacketListener getPacketListener() {
        return this.packetListener;
    }

    public @Nullable DisconnectionDetails getDisconnectionDetails() {
        return this.disconnectionDetails;
    }

    public void setReadOnly() {
        if (this.channel != null) {
            this.channel.config().setAutoRead(false);
        }
    }

    public void setupCompression(final int threshold, final boolean validateDecompressed) {
        if (threshold >= 0) {
            if (this.channel.pipeline().get("decompress") instanceof CompressionDecoder compressionDecoder) {
                compressionDecoder.setThreshold(threshold, validateDecompressed);
            } else {
                this.channel.pipeline().addAfter("splitter", "decompress", new CompressionDecoder(threshold, validateDecompressed));
            }

            if (this.channel.pipeline().get("compress") instanceof CompressionEncoder compressionEncoder) {
                compressionEncoder.setThreshold(threshold);
            } else {
                this.channel.pipeline().addAfter("prepender", "compress", new CompressionEncoder(threshold));
            }
        } else {
            if (this.channel.pipeline().get("decompress") instanceof CompressionDecoder) {
                this.channel.pipeline().remove("decompress");
            }

            if (this.channel.pipeline().get("compress") instanceof CompressionEncoder) {
                this.channel.pipeline().remove("compress");
            }
        }

        // MODIFIED for porting: compression enabled and handlers placed, keep Via handlers ordered (was VFP MixinConnection#reorderCompression)
        ViaChannelInitializer.reorderPipeline(this.channel.pipeline(), HandlerNames.COMPRESS, HandlerNames.DECOMPRESS);
        SelfCheckPipeline.reanchor(this.channel.pipeline()); // Sigma hook: SelfDetection's taps stay on the wire side of Via
        RelayChannelBridge.reanchor(this.channel.pipeline()); // Sigma hook: Relay's taps stay on the native 26.2 side of Via
    }

    public void handleDisconnection() {
        if (this.channel != null && !this.channel.isOpen()) {
            if (this.disconnectionHandled) {
                LOGGER.warn("handleDisconnection() called twice");
            } else {
                this.disconnectionHandled = true;
                PacketListener packetListener = this.getPacketListener();
                PacketListener disconnectListener = packetListener != null ? packetListener : this.disconnectListener;
                if (disconnectListener != null) {
                    DisconnectionDetails details = Objects.requireNonNullElseGet(
                        this.getDisconnectionDetails(), () -> new DisconnectionDetails(Component.translatable("multiplayer.disconnect.generic"))
                    );
                    disconnectListener.onDisconnect(details);
                }
            }
        }
    }

    public float getAverageReceivedPackets() {
        return this.averageReceivedPackets;
    }

    public float getAverageSentPackets() {
        return this.averageSentPackets;
    }

    public void setBandwidthLogger(final LocalSampleLogger bandwidthLogger) {
        this.bandwidthDebugMonitor = new BandwidthDebugMonitor(bandwidthLogger);
    }

    public void setIntendedProfileId(final UUID profileId) {
        this.intendedProfileId = profileId;
    }

    public @Nullable UUID getIntendedProfileId() {
        return this.intendedProfileId;
    }
}
