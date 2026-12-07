package com.mentalfrostbyte.jello.module.impl.world;

import com.mentalfrostbyte.jello.event.EventTarget;
import com.mentalfrostbyte.jello.event.impl.game.EventLoadWorld;
import com.mentalfrostbyte.jello.event.impl.game.EventTick;
import com.mentalfrostbyte.jello.event.impl.game.network.EventSendPacket;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.selfcheck.host.SelfCheckPing;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import com.mentalfrostbyte.jello.util.text.ChatUtil;
import com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ServerGamePacketListener;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Combines Sigma's Grim packet filters ({@code BadPacketA/F}, {@code AimModulo360}, {@code DuplicateRotPlace}) with
 * sin30's real-correction acknowledgement holder + ghost-block/world-sync reach disabler ({@code GrimDisabler}).
 */
public final class Disabler extends Module {
    private static final Set<Relative> RELATIVE_POSITION_AXES = Set.of(Relative.X, Relative.Y, Relative.Z);
    private static final Set<Packet<?>> BYPASSED_PACKETS = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final AtomicInteger BYPASSED_COUNT = new AtomicInteger();

    private final BooleanSetting badPacketA = register(new BooleanSetting("DisBadPacketA",
            "Grim: filters repeated outgoing hotbar selections.", true));
    private final BooleanSetting badPacketF = register(new BooleanSetting("DisBadPacketF",
            "Grim: filters repeated start/stop sprint commands.", true));
    private final BooleanSetting aimModulo360 = register(new BooleanSetting("DisAimModulo360",
            "Legacy Grim option: adds cycling full turns to reported yaw without turning the camera.", true));
    private final BooleanSetting duplicateRotPlace = register(new BooleanSetting("DisDuplicateRotPlace",
            "Legacy Grim option: nudges yaw when a turn repeats the last placement's turn size.", true));

    private final BooleanSetting grimDisabler = register(new BooleanSetting("GrimDisabler",
            "Holds real server TeleportConfirm (id >= 0) after corrections to desync server position/reach checks until disabled.", true));
    private final BooleanSetting ignoreSubsequentPositions = register(new BooleanSetting("Ignore Subsequent Positions",
            "Once GrimDisabler is triggered, ignores and queues subsequent server Position packets until turned off or disabled.", false));
    private final BooleanSetting ghostPredictions = register(new BooleanSetting("Ghost Predictions",
            "Retains client-predicted block placements/breaks and holds Grim world-sync pings while a correction is held.", true));
    private final BooleanSetting notify = register(new BooleanSetting("Notify",
            "Prints local chat status when GrimDisabler latches onto a server correction or releases held confirmations.", true));

    private final GrimDisablerState state = new GrimDisablerState();
    private final AtomicBoolean invalidated = new AtomicBoolean();
    private @Nullable LocalPlayer owner;
    private @Nullable ClientLevel level;
    private volatile @Nullable Connection connection;

    private final ConfirmationHold confirmations = new ConfirmationHold();
    private final ReachPredictionHold predictions = new ReachPredictionHold(
            () -> this.isEnabled() && this.grimDisabler.get() && this.ghostPredictions.get() && this.confirmations.heldId() != null,
            Disabler::sendBypassed);
    /** Blocks that changed from air to a non-air block on the server after GrimDisabler latched. */
    private final Set<BlockPos> addedBlocks = new LinkedHashSet<>();
    private @Nullable ClientLevel addedBlocksLevel;
    private boolean trackingAddedBlocks;
    private @Nullable Vec3 correctionPosition;
    private @Nullable Connection correctionConnection;
    private boolean expectingViaSyntheticRespawnTeleport;

    public record Status(boolean triggered, double originDistance) {}

    public Disabler() {
        super(ModuleCategory.WORLD, "Disabler",
                "Combines Grim packet filters with sin30's real-correction acknowledgement and ghost-prediction GrimDisabler.");

        this.ignoreSubsequentPositions.visibleWhen(this.grimDisabler::get);
        this.ghostPredictions.visibleWhen(this.grimDisabler::get);
        this.notify.visibleWhen(this.grimDisabler::get);

        this.grimDisabler.onChange(() -> {
            if (!this.grimDisabler.get() && this.isEnabled()) {
                this.runOnGameThreadOrClear(this::releaseCorrectionHold);
            }
        });
        this.ignoreSubsequentPositions.onChange(() -> {
            if (!this.ignoreSubsequentPositions.get() && this.isEnabled()) {
                this.runOnGameThread(this::flushIgnoredPositionConfirmations);
            }
        });
        this.ghostPredictions.onChange(() -> {
            if (!this.ghostPredictions.get() && this.isEnabled()) {
                this.runOnGameThreadOrClear(() -> this.predictions.finish(true));
            }
        });
    }

    public ConfirmationHold getConfirmationHold() {
        return this.confirmations;
    }

    public synchronized @Nullable Status statusCard() {
        if (!this.isEnabled() || !this.grimDisabler.get() || mc == null || mc.player == null || mc.level == null) {
            return null;
        }
        boolean triggered = this.confirmations.heldId() != null && this.correctionPosition != null;
        return new Status(triggered, triggered ? mc.player.position().distanceTo(this.correctionPosition) : 0.0);
    }

    /** Snapshot of blocks added by the server since {@code GrimDisabler} latched. */
    public synchronized List<BlockPos> addedBlocks() {
        if (!this.trackingAddedBlocks || this.addedBlocksLevel == null || mc == null || mc.level != this.addedBlocksLevel) {
            return List.of();
        }
        return List.copyOf(this.addedBlocks);
    }

    public static List<BlockPos> restrictedBlocks() {
        Disabler module = Modules.enabled(Disabler.class);
        return module == null ? List.of() : module.addedBlocks();
    }

    /**
     * Returns {@code true} if {@code packet} is a queued resync packet released by {@code Disabler} that must bypass
     * {@link EventSendPacket} listeners and {@link #filterOutgoing}.
     */
    public static boolean consumeBypassedOutgoing(final Connection source, final Packet<?> packet) {
        if (BYPASSED_COUNT.get() <= 0 || source == null || packet == null) {
            return false;
        }
        synchronized (BYPASSED_PACKETS) {
            if (BYPASSED_PACKETS.remove(packet)) {
                BYPASSED_COUNT.decrementAndGet();
                return true;
            }
            return false;
        }
    }

    private static void sendBypassed(final Connection target, final Packet<?> packet) {
        if (target == null || packet == null || !target.isConnected()) {
            return;
        }
        synchronized (BYPASSED_PACKETS) {
            if (BYPASSED_PACKETS.add(packet)) {
                BYPASSED_COUNT.incrementAndGet();
            }
        }
        try {
            target.send(packet);
        } finally {
            synchronized (BYPASSED_PACKETS) {
                if (BYPASSED_PACKETS.remove(packet)) {
                    BYPASSED_COUNT.decrementAndGet();
                }
            }
        }
    }

    /**
     * Called by {@link Connection#send} before {@link EventSendPacket} so {@code GrimDisabler} captures the exact
     * {@link ServerboundAcceptTeleportationPacket} emitted for an observed server correction before other listeners
     * buffer or rewrite its ID.
     */
    public static boolean interceptOutgoingConfirmation(final Connection source, final Packet<?> packet) {
        if (!(packet instanceof ServerboundAcceptTeleportationPacket)) {
            return false;
        }
        Disabler module = Modules.enabled(Disabler.class);
        return module != null && module.interceptConfirmation(source, packet);
    }

    /**
     * Called by {@link ClientPacketListener#handleMovePlayer} on the game thread immediately after
     * {@code ensureRunningOnSameThread}. Returns {@code true} when {@code Ignore Subsequent Positions} cancels the
     * incoming position packet.
     */
    public static boolean onBeforeMovePlayer(final Connection source, final ClientboundPlayerPositionPacket packet) {
        Disabler module = Modules.enabled(Disabler.class);
        if (module == null || mc == null || !mc.isSameThread()) {
            return false;
        }
        LocalPlayer player = mc.player;
        if (player == null || player.connection.getConnection() != source) {
            return false;
        }
        return module.observeOrIgnoreIncomingPosition(
                source, packet, player.position(), player.getYRot(), player.getXRot(), currentTargetVersion());
    }

    /** Called at the tail of {@link ClientPacketListener#handleMovePlayer} on the game thread. */
    public static void onAfterMovePlayer(final Connection source) {
        Disabler module = Modules.enabled(Disabler.class);
        if (module != null && mc != null && mc.isSameThread()
                && mc.player != null && mc.player.connection.getConnection() == source) {
            module.predictions.onPositionApplied();
        }
    }

    /**
     * Called at the tail of {@link ClientPacketListener#handleRespawn} on the game thread so same-dimension respawns
     * clear stale state and ViaVersion's {@code <= 1.21.1} synthetic {@code Respawn} teleport passes through untouched.
     */
    public static void onRespawn(final Connection source, final ClientboundRespawnPacket packet) {
        Disabler module = Modules.enabled(Disabler.class);
        if (module != null && mc != null && mc.isSameThread()) {
            module.handleRespawn(source, packet, currentTargetVersion());
        }
    }

    public static boolean tryPlaceGhost(final LocalPlayer player, final InteractionHand hand, final Runnable action) {
        Disabler module = Modules.enabled(Disabler.class);
        return module != null && module.predictions.placeGhost(player, hand, action);
    }

    public static boolean tryBreakGhost(final Runnable action) {
        Disabler module = Modules.enabled(Disabler.class);
        return module != null && module.predictions.breakGhost(action);
    }

    public static void recordGhostBlockChange(final ClientLevel level, final BlockPos pos, final BlockState state) {
        Disabler module = Modules.enabled(Disabler.class);
        if (module != null && mc != null && mc.isSameThread()) {
            module.recordAddedBlock(level, pos, state);
            module.predictions.recordGhostBlockChange(level, pos, state);
        }
    }

    public static boolean updateGhostServerState(final ClientLevel level, final BlockPos pos, final BlockState state) {
        Disabler module = Modules.enabled(Disabler.class);
        if (module == null || mc == null || !mc.isSameThread()) {
            return false;
        }
        module.recordAddedBlock(level, pos, state);
        return module.predictions.updateGhostServerState(level, pos, state);
    }

    public static boolean holdGhostPrediction(final ClientLevel level, final BlockPos pos) {
        Disabler module = Modules.enabled(Disabler.class);
        return module != null && mc != null && mc.isSameThread() && module.predictions.holdGhostPrediction(level, pos);
    }

    public static void forgetGhostChunk(final ClientLevel level, final ChunkPos chunk) {
        Disabler module = Modules.enabled(Disabler.class);
        if (module != null && mc != null && mc.isSameThread()) {
            module.forgetAddedChunk(level, chunk);
            module.predictions.forgetGhostChunk(level, chunk);
        }
    }

    public static boolean holdWorldSyncPing(final Connection source, final ClientboundPingPacket packet) {
        if (packet == null || packet instanceof SelfCheckPing) {
            return false;
        }
        Disabler module = Modules.enabled(Disabler.class);
        return module != null
                && mc != null
                && mc.isSameThread()
                && mc.player != null
                && mc.player.connection.getConnection() == source
                && module.predictions.captureWorldSyncPing(packet);
    }

    public static boolean canPositionTrigger(final @Nullable ClientboundPlayerPositionPacket packet) {
        return packet != null && packet.id() >= 0;
    }

    /**
     * Called by Connection after all cancellable listeners. A buffered packet is processed only when actually
     * resubmitted, and observers retaining the event see the final packet without depending on enable order.
     */
    public static void filterOutgoing(final Connection source, final EventSendPacket event) {
        if (event.isCancelled() || !relevant(event.getPacket())) return;
        Disabler module = Modules.enabled(Disabler.class);
        if (module != null) module.filter(source, event);
    }

    private void filter(final Connection source, final EventSendPacket event) {
        if (!mc.isSameThread()) {
            // No world reads or mutable history from a network-thread sender. The next game-thread packet starts fresh.
            if (connection == source) invalidated.set(true);
            return;
        }
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null || player.connection.getConnection() != source || !source.isConnected()) return;
        boolean externalChange = invalidated.getAndSet(false);
        if (owner != player || level != mc.level || connection != source || externalChange) {
            resetFilterState();
            owner = player;
            level = mc.level;
            connection = source;
        }
        state.apply(event, player.getId(), new GrimDisablerState.Options(badPacketA.get(), badPacketF.get(),
                aimModulo360.get(), duplicateRotPlace.get()));
    }

    /**
     * Vanilla invokes this only after applying the thread guard, immediately before a server correction or held-slot
     * change. Resetting here keeps correction replies unchanged even if other tasks ran since packet receipt.
     */
    public static void serverChangedState(final Connection source) {
        Disabler module = Modules.enabled(Disabler.class);
        if (module != null && mc.isSameThread() && mc.player != null && mc.player.connection.getConnection() == source) {
            module.resetFilterState();
        }
    }

    /** Accept only our own bounded wire transformation when an automation verifies that its look was reported. */
    public static boolean matchesTransformedRotation(final float yaw, final float pitch,
                                                     final float expectedYaw, final float expectedPitch) {
        Disabler module = Modules.enabled(Disabler.class);
        return module != null && mc.isSameThread() && module.owner != null && module.owner == mc.player
                && module.level == mc.level && module.connection != null && module.connection == mc.player.connection.getConnection()
                && !module.invalidated.get() && module.connection.isConnected()
                && module.state.matchesTransformedLook(yaw, pitch, expectedYaw, expectedPitch);
    }

    private static boolean relevant(final Packet<?> packet) {
        return packet instanceof ServerboundSetCarriedItemPacket || packet instanceof ServerboundPlayerCommandPacket
                || packet instanceof ServerboundMovePlayerPacket || packet instanceof ServerboundUseItemOnPacket
                || packet instanceof ServerboundUseItemPacket;
    }

    @EventTarget
    public void onTick(final EventTick event) {
        if (!event.isPre()) {
            return;
        }
        if (owner != mc.player || level != mc.level || connection != null && !connection.isConnected()) {
            resetFilterState();
        }
        if (mc.player == null || mc.level == null) {
            clearConnectionState();
            return;
        }
        Connection activeConnection = mc.player.connection.getConnection();
        boolean staleCorrection;
        synchronized (this) {
            staleCorrection = this.correctionConnection != null
                    && (this.correctionConnection != activeConnection || !this.correctionConnection.isConnected());
        }
        if (staleCorrection) {
            clearConnectionState();
            return;
        }
        this.predictions.tick();
        this.flushIgnoredPositionConfirmations();
    }

    @EventTarget
    public void onLoadWorld(final EventLoadWorld event) {
        resetFilterState();
        clearConnectionState();
    }

    @Override
    protected void onEnable() {
        resetFilterState();
        clearConnectionState();
    }

    @Override
    protected void onDisable() {
        resetFilterState();
        this.runOnGameThreadOrClear(this::releaseCorrectionHold);
    }

    synchronized boolean observeOrIgnoreIncomingPosition(
            final @Nullable Connection source,
            final @Nullable ClientboundPlayerPositionPacket packet,
            final Vec3 playerPos,
            final float yaw,
            final float pitch,
            final @Nullable ProtocolVersion version) {
        if (packet == null || !this.grimDisabler.get() || !supportsTeleportConfirm(version)) {
            this.expectingViaSyntheticRespawnTeleport = false;
            return false;
        }
        if (this.expectingViaSyntheticRespawnTeleport) {
            this.expectingViaSyntheticRespawnTeleport = false;
            if (isViaSyntheticRespawnTeleport(packet)) {
                return false;
            }
        }
        if (this.shouldIgnorePositionLocked(packet)) {
            this.confirmations.rememberIgnored(packet, playerPos, yaw, pitch, version);
            return true;
        }
        if (!canPositionTrigger(packet)) {
            return false;
        }
        this.correctionConnection = source;
        this.confirmations.observe(packet, playerPos, yaw, pitch, version);
        return false;
    }

    private boolean shouldIgnorePositionLocked(final ClientboundPlayerPositionPacket packet) {
        return packet != null
                && this.grimDisabler.get()
                && this.ignoreSubsequentPositions.get()
                && this.confirmations.heldId() != null;
    }

    synchronized boolean interceptConfirmation(final @Nullable Connection source, final Packet<?> packet) {
        if (!this.grimDisabler.get()) {
            return false;
        }
        if (source != null && this.correctionConnection != null && source != this.correctionConnection) {
            return false;
        }
        if (!this.confirmations.capture(packet)) {
            return false;
        }
        Integer heldId = this.confirmations.heldId();
        if (mc != null && mc.player != null) {
            this.correctionPosition = mc.player.position();
        }
        this.correctionConnection = source;
        this.startAddedBlockTrackingLocked();
        if (heldId != null) {
            this.notifyLocal(String.format(Locale.ROOT,
                    "[Disabler] GrimDisabler latched [id=%d] - holding TeleportConfirm until disabled.", heldId));
        }
        return true;
    }

    synchronized void handleRespawn(
            final @Nullable Connection source,
            final ClientboundRespawnPacket packet,
            final @Nullable ProtocolVersion version) {
        this.resetFilterState();
        this.clearConnectionState();
        if (packet.shouldKeep(ClientboundRespawnPacket.KEEP_ENTITY_DATA) && requiresViaRespawnSyntheticFilter(version)) {
            this.expectingViaSyntheticRespawnTeleport = true;
            this.correctionConnection = source;
        }
    }

    private synchronized void releaseCorrectionHold() {
        Integer releasedId = this.confirmations.heldId();
        int ignoredCount = this.confirmations.ignoredCount();
        List<Packet<ServerGamePacketListener>> replies = List.of();
        Connection targetConnection = null;
        if (mc != null && mc.player != null && mc.getConnection() != null) {
            ClientPacketListener listener = mc.getConnection();
            Connection active = listener.getConnection();
            if (active.isConnected() && (this.correctionConnection == null || this.correctionConnection == active)) {
                replies = this.confirmations.releaseReplies(
                        true, mc.player.position(), mc.player.getYRot(), mc.player.getXRot());
                targetConnection = active;
            }
        }
        this.confirmations.clear();
        this.correctionPosition = null;
        this.correctionConnection = null;
        this.expectingViaSyntheticRespawnTeleport = false;
        this.clearAddedBlocksLocked();

        if (targetConnection != null && !replies.isEmpty()) {
            this.sendPositionReplies(targetConnection, replies);
            this.resetFilterState();
            if (releasedId != null) {
                this.notifyLocal(String.format(Locale.ROOT,
                        "[Disabler] GrimDisabler released [id=%d, queued=%d].", releasedId, ignoredCount));
            }
        }
        this.predictions.finish(true);
    }

    private synchronized void flushIgnoredPositionConfirmations() {
        if (!this.isEnabled() || !this.grimDisabler.get() || this.ignoreSubsequentPositions.get()
                || mc == null || mc.player == null || mc.getConnection() == null) {
            return;
        }
        Connection active = mc.getConnection().getConnection();
        if (!active.isConnected() || (this.correctionConnection != null && this.correctionConnection != active)) {
            return;
        }
        List<Packet<ServerGamePacketListener>> replies = this.confirmations.releaseReplies(
                false, mc.player.position(), mc.player.getYRot(), mc.player.getXRot());
        if (!replies.isEmpty()) {
            this.sendPositionReplies(active, replies);
            this.resetFilterState();
        }
    }

    private void sendPositionReplies(final Connection target, final List<Packet<ServerGamePacketListener>> replies) {
        for (Packet<ServerGamePacketListener> reply : replies) {
            sendBypassed(target, reply);
        }
    }

    public synchronized void clearConnectionState() {
        this.predictions.finish(false);
        this.confirmations.clear();
        this.correctionPosition = null;
        this.correctionConnection = null;
        this.expectingViaSyntheticRespawnTeleport = false;
        this.clearAddedBlocksLocked();
    }

    private void resetFilterState() {
        state.reset();
        // Leave a concurrent network-thread invalidation intact; the next final filter consumes it.
        owner = null;
        level = null;
        connection = null;
    }

    private void startAddedBlockTrackingLocked() {
        this.addedBlocks.clear();
        this.addedBlocksLevel = mc == null ? null : mc.level;
        this.trackingAddedBlocks = this.addedBlocksLevel != null;
    }

    private void clearAddedBlocksLocked() {
        this.addedBlocks.clear();
        this.addedBlocksLevel = null;
        this.trackingAddedBlocks = false;
    }

    private synchronized void recordAddedBlock(final ClientLevel targetLevel, final BlockPos pos, final BlockState newState) {
        if (!this.trackingAddedBlocks || !this.isEnabled() || !this.grimDisabler.get()
                || targetLevel == null || targetLevel != this.addedBlocksLevel || pos == null || newState == null) {
            return;
        }
        // Predicted blocks placed locally are owned by the player and must not become warning markers.
        if (this.predictions.isPredictingPlacement(targetLevel)) {
            return;
        }
        BlockPos immutable = pos.immutable();
        if (newState.isAir()) {
            this.addedBlocks.remove(immutable);
            return;
        }
        if (targetLevel.getBlockState(pos).isAir()) {
            this.addedBlocks.add(immutable);
        }
    }

    private synchronized void forgetAddedChunk(final ClientLevel targetLevel, final ChunkPos chunk) {
        if (!this.trackingAddedBlocks || targetLevel != this.addedBlocksLevel || chunk == null) {
            return;
        }
        this.addedBlocks.removeIf(pos -> (pos.getX() >> 4) == chunk.x() && (pos.getZ() >> 4) == chunk.z());
    }

    private void runOnGameThread(final Runnable action) {
        if (mc == null) {
            return;
        }
        if (mc.isSameThread()) {
            action.run();
        } else {
            mc.execute(action);
        }
    }

    private void runOnGameThreadOrClear(final Runnable action) {
        if (mc == null) {
            this.clearConnectionState();
            return;
        }
        if (mc.isSameThread()) {
            action.run();
        } else {
            mc.execute(action);
        }
    }

    private void notifyLocal(final String message) {
        if (!this.notify.get() || mc == null) {
            return;
        }
        Runnable task = () -> {
            if (mc.gui != null && mc.gui.hud != null) {
                ChatUtil.print(message);
            }
        };
        if (mc.isSameThread()) {
            task.run();
        } else {
            mc.execute(task);
        }
    }

    static boolean supportsTeleportConfirm(final @Nullable ProtocolVersion version) {
        return version == null || version.newerThanOrEqualTo(ProtocolVersion.v1_9);
    }

    static boolean requiresViaRespawnSyntheticFilter(final @Nullable ProtocolVersion version) {
        return version != null
                && version.newerThanOrEqualTo(ProtocolVersion.v1_9)
                && version.olderThan(ProtocolVersion.v1_21_2);
    }

    static boolean isViaSyntheticRespawnTeleport(final ClientboundPlayerPositionPacket packet) {
        return packet.relatives().equals(RELATIVE_POSITION_AXES)
                && packet.change().position().equals(Vec3.ZERO)
                && packet.change().deltaMovement().equals(Vec3.ZERO)
                && packet.change().yRot() == -180.0F
                && packet.change().xRot() == 0.0F;
    }

    private static @Nullable ProtocolVersion currentTargetVersion() {
        try {
            return ProtocolTranslator.getTargetVersion();
        } catch (final Throwable ignored) {
            return null;
        }
    }

    // Package-private helpers for unit tests

    boolean isGrimDisablerEnabled() {
        return this.grimDisabler.get();
    }

    void setGrimDisablerEnabled(final boolean enabled) {
        this.grimDisabler.set(enabled);
    }

    boolean isIgnoreSubsequentPositions() {
        return this.ignoreSubsequentPositions.get();
    }

    void setIgnoreSubsequentPositions(final boolean enabled) {
        this.ignoreSubsequentPositions.set(enabled);
    }

    boolean isGhostPredictions() {
        return this.ghostPredictions.get();
    }

    void setGhostPredictions(final boolean enabled) {
        this.ghostPredictions.set(enabled);
    }

    /** Real-correction acknowledgement holder ported from sin30's {@code GrimDisabler.ConfirmationHold}. */
    public static final class ConfirmationHold {
        private @Nullable Integer pending;
        private @Nullable PositionReply pendingReply;
        private @Nullable ServerboundAcceptTeleportationPacket held;
        private @Nullable PositionReply heldReply;
        private final ArrayDeque<PositionReply> ignored = new ArrayDeque<>();
        private final Set<Integer> acknowledgedPositiveIds = new HashSet<>();
        private long serial;

        public synchronized void observe(final ClientboundPlayerPositionPacket correction) {
            this.observe(correction, Vec3.ZERO, 0.0F, 0.0F, currentTargetVersion());
        }

        public synchronized void observe(
                final ClientboundPlayerPositionPacket correction,
                final Vec3 position,
                final float yaw,
                final float pitch) {
            this.observe(correction, position, yaw, pitch, currentTargetVersion());
        }

        synchronized void observe(
                final ClientboundPlayerPositionPacket correction,
                final Vec3 position,
                final float yaw,
                final float pitch,
                final @Nullable ProtocolVersion version) {
            if (correction != null && correction.id() >= 0) {
                this.pending = correction.id();
                this.pendingReply = PositionReply.from(correction, position, yaw, pitch, version);
            }
        }

        public synchronized boolean capture(final Packet<?> packet) {
            if (!(packet instanceof ServerboundAcceptTeleportationPacket confirmation)
                    || this.pending == null
                    || confirmation.getId() != this.pending) {
                return false;
            }
            this.held = confirmation;
            this.heldReply = this.pendingReply;
            this.acknowledgedPositiveIds.remove(confirmation.getId());
            this.pending = null;
            this.pendingReply = null;
            this.serial++;
            return true;
        }

        public synchronized void rememberIgnored(final ClientboundPlayerPositionPacket correction) {
            this.rememberIgnored(correction, Vec3.ZERO, 0.0F, 0.0F, currentTargetVersion());
        }

        public synchronized void rememberIgnored(
                final ClientboundPlayerPositionPacket correction,
                final Vec3 position,
                final float yaw,
                final float pitch) {
            this.rememberIgnored(correction, position, yaw, pitch, currentTargetVersion());
        }

        synchronized void rememberIgnored(
                final ClientboundPlayerPositionPacket correction,
                final Vec3 position,
                final float yaw,
                final float pitch,
                final @Nullable ProtocolVersion version) {
            // ReachD eligibility excludes negative setback IDs, but vanilla still acknowledges every Position packet by ID.
            if (correction != null) {
                this.ignored.addLast(PositionReply.from(correction, position, yaw, pitch, version));
            }
        }

        public synchronized List<Packet<ServerGamePacketListener>> releaseReplies(
                final boolean includeHeld,
                final Vec3 stayPosition,
                final float yaw,
                final float pitch) {
            List<Packet<ServerGamePacketListener>> result = new ArrayList<>();
            if (includeHeld && this.heldReply != null && !this.acknowledgedPositiveIds.contains(this.heldReply.id())) {
                // Vanilla already applied this correction before its ACK was held.
                // Replaying the origin here would submit a stale movement after TP.
                this.appendReply(result, this.heldReply, false);
            }
            while (!this.ignored.isEmpty()) {
                this.appendReply(result, this.ignored.removeFirst(), true);
            }
            if (!result.isEmpty()) {
                // LocalPlayer may have already advanced its sent-position cache while the server ignored movement pending TP.
                result.add(new ServerboundMovePlayerPacket.PosRot(
                        stayPosition.x, stayPosition.y, stayPosition.z, yaw, pitch, false, false));
            }
            return result;
        }

        private void appendReply(
                final List<Packet<ServerGamePacketListener>> packets,
                final PositionReply reply,
                final boolean echo) {
            // A duplicate of the latest positive ACK disconnects vanilla after awaitingPositionFromClient was cleared.
            if (reply.id() < 0 || this.acknowledgedPositiveIds.add(reply.id())) {
                packets.add(new ServerboundAcceptTeleportationPacket(reply.id()));
            }
            if (echo) {
                packets.add(new ServerboundMovePlayerPacket.PosRot(
                        reply.position().x, reply.position().y, reply.position().z,
                        reply.yaw(), reply.pitch(), false, false));
            }
        }

        public synchronized int ignoredCount() {
            return this.ignored.size();
        }

        public synchronized @Nullable Integer pendingId() {
            return this.pending;
        }

        public synchronized @Nullable Integer heldId() {
            return this.held == null ? null : this.held.getId();
        }

        public synchronized long serial() {
            return this.serial;
        }

        public synchronized boolean hasFresh(final int id, final long baseline) {
            return this.serial > baseline && Integer.valueOf(id).equals(this.heldId());
        }

        public synchronized @Nullable ServerboundAcceptTeleportationPacket release() {
            ServerboundAcceptTeleportationPacket result = this.held;
            this.clear();
            return result;
        }

        public synchronized void clear() {
            this.pending = null;
            this.pendingReply = null;
            this.held = null;
            this.heldReply = null;
            this.ignored.clear();
            this.acknowledgedPositiveIds.clear();
        }

        private record PositionReply(int id, Vec3 position, float yaw, float pitch) {
            static PositionReply from(
                    final ClientboundPlayerPositionPacket packet,
                    final Vec3 position,
                    final float yaw,
                    final float pitch,
                    final @Nullable ProtocolVersion version) {
                Set<Relative> relatives = packet.relatives();
                Vec3 delta = packet.change().position();
                Vec3 resolvedPos = new Vec3(
                        delta.x + (relatives.contains(Relative.X) ? position.x : 0.0),
                        delta.y + (relatives.contains(Relative.Y) ? position.y : 0.0),
                        delta.z + (relatives.contains(Relative.Z) ? position.z : 0.0));
                float resolvedYaw = packet.change().yRot() + (relatives.contains(Relative.Y_ROT) ? yaw : 0.0F);
                float rawPitch = packet.change().xRot() + (relatives.contains(Relative.X_ROT) ? pitch : 0.0F);
                float resolvedPitch = (version != null && version.olderThanOrEqualTo(ProtocolVersion.v1_21_4))
                        ? rawPitch
                        : Mth.clamp(rawPitch, -90.0F, 90.0F);
                return new PositionReply(packet.id(), resolvedPos, resolvedYaw, resolvedPitch);
            }
        }
    }
}
