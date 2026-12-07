package com.mentalfrostbyte.jello.module.impl.world;

import com.mentalfrostbyte.jello.selfcheck.host.SelfCheckPing;
import com.mojang.logging.LogUtils;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Block interaction prediction and world-sync pong holder active while {@link Disabler}'s Grim correction hold has an
 * unconfirmed teleport.
 */
final class ReachPredictionHold {
    private static final Logger LOGGER = LogUtils.getLogger();

    private final BooleanSupplier active;
    private final BiConsumer<Connection, Packet<?>> bypassedSender;
    private final Map<BlockPos, GhostBlock> ghostBlocks = new LinkedHashMap<>();
    private final Map<Integer, StackRestore> pendingStacks = new LinkedHashMap<>();
    private final ArrayDeque<ServerboundPongPacket> heldWorldPongs = new ArrayDeque<>();
    private long worldSyncHoldStartedNanos;
    private @Nullable Map<BlockPos, BlockState> changingBlocks;
    private @Nullable ClientLevel ghostLevel;
    private @Nullable ClientPacketListener connection;
    private @Nullable String changingOperation;

    private record GhostBlock(BlockState original, BlockState predicted) {}

    private record StackRestore(LocalPlayer player, ItemStack predicted, ItemStack original) {}

    ReachPredictionHold(final BooleanSupplier active, final BiConsumer<Connection, Packet<?>> bypassedSender) {
        this.active = Objects.requireNonNull(active, "active");
        this.bypassedSender = Objects.requireNonNull(bypassedSender, "bypassedSender");
    }

    static boolean isWorldSyncPing(final @Nullable ClientboundPingPacket ping) {
        if (ping == null || ping instanceof SelfCheckPing) {
            return false;
        }
        int id = ping.getId();
        return id <= 0 && id >= -Short.MAX_VALUE;
    }

    synchronized boolean placeGhost(final LocalPlayer player, final InteractionHand hand, final Runnable action) {
        Minecraft mc = Minecraft.getInstance();
        if (!this.canPredict(mc, player)) {
            return false;
        }
        ItemStack stack = player.getItemInHand(hand);
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem)) {
            return false;
        }

        int slot = hand == InteractionHand.MAIN_HAND ? player.getInventory().getSelectedSlot() : Inventory.SLOT_OFFHAND;
        ItemStack before = stack.copy();
        this.predictBlocks(mc, "placement", () -> {
            try {
                action.run();
            } finally {
                if (stack.getCount() < before.getCount()) {
                    this.pendingStacks.putIfAbsent(slot, new StackRestore(player, stack, before));
                }
            }
        });
        return true;
    }

    synchronized boolean breakGhost(final Runnable action) {
        Minecraft mc = Minecraft.getInstance();
        if (!this.canPredict(mc, mc == null ? null : mc.player)) {
            return false;
        }
        this.predictBlocks(mc, "mining", action);
        return true;
    }

    private boolean canPredict(final @Nullable Minecraft mc, final @Nullable LocalPlayer player) {
        return this.active.getAsBoolean()
                && mc != null
                && mc.isSameThread()
                && mc.level != null
                && player != null
                && player == mc.player
                && player.level() == mc.level;
    }

    private void predictBlocks(final Minecraft mc, final String operation, final Runnable action) {
        boolean outermost = this.changingBlocks == null;
        if (outermost) {
            this.ghostLevel = mc.level;
            this.connection = mc.getConnection();
            this.changingBlocks = new LinkedHashMap<>();
            this.changingOperation = operation;
        }
        ClientLevel level = this.ghostLevel;
        Map<BlockPos, BlockState> changed = this.changingBlocks;
        try {
            // Preserve vanilla's interaction packets, mining progress and prediction sequence.
            action.run();
        } finally {
            if (outermost) {
                this.changingBlocks = null;
                this.changingOperation = null;
                if (level != null && changed != null && this.ghostLevel == level) {
                    for (Map.Entry<BlockPos, BlockState> entry : changed.entrySet()) {
                        GhostBlock previous = this.ghostBlocks.get(entry.getKey());
                        BlockState original = previous == null ? entry.getValue() : previous.original();
                        BlockState predicted = level.getBlockState(entry.getKey());
                        if (predicted == original) {
                            this.ghostBlocks.remove(entry.getKey());
                        } else {
                            this.ghostBlocks.put(entry.getKey(), new GhostBlock(original, predicted));
                        }
                    }
                    LOGGER.debug("GrimDisabler {} predicted: changed={}, retained={}",
                            operation, changed.size(), this.ghostBlocks.size());
                    if (!this.active.getAsBoolean()) {
                        this.restoreGhostBlocks(mc);
                    }
                }
            }
        }
    }

    private boolean isGhostSession(final @Nullable Minecraft mc, final @Nullable ClientLevel level) {
        return this.active.getAsBoolean()
                && mc != null
                && level != null
                && level == this.ghostLevel
                && mc.getConnection() == this.connection;
    }

    private void restorePendingStacks(final @Nullable Minecraft mc) {
        if (mc != null && mc.player != null && mc.level == this.ghostLevel && mc.getConnection() == this.connection) {
            for (Map.Entry<Integer, StackRestore> entry : this.pendingStacks.entrySet()) {
                StackRestore restore = entry.getValue();
                if (mc.player == restore.player()) {
                    ItemStack current = mc.player.getInventory().getItem(entry.getKey());
                    if (current == restore.predicted() || (restore.predicted().isEmpty() && current.isEmpty())) {
                        mc.player.getInventory().setItem(entry.getKey(), restore.original());
                    }
                }
            }
        }
        this.pendingStacks.clear();
    }

    synchronized void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (this.ghostBlocks.isEmpty() || mc == null || !this.isGhostSession(mc, mc.level)) {
            this.releaseWorldSync(true);
        }
        this.restorePendingStacks(mc);
    }

    synchronized void recordGhostBlockChange(final ClientLevel level, final BlockPos pos, final BlockState state) {
        Minecraft mc = Minecraft.getInstance();
        if (this.changingBlocks != null && level == this.ghostLevel) {
            this.changingBlocks.putIfAbsent(pos.immutable(), level.getBlockState(pos));
        } else if (this.isGhostSession(mc, level)) {
            GhostBlock ghost = this.ghostBlocks.get(pos);
            if (ghost != null && state != ghost.predicted()) {
                this.ghostBlocks.remove(pos);
            }
        }
    }

    /** True while the local placement wrapper is applying its predicted block. */
    synchronized boolean isPredictingPlacement(final ClientLevel level) {
        return this.changingBlocks != null
                && this.ghostLevel == level
                && "placement".equals(this.changingOperation);
    }

    synchronized boolean updateGhostServerState(final ClientLevel level, final BlockPos pos, final BlockState state) {
        Minecraft mc = Minecraft.getInstance();
        if (!this.isGhostSession(mc, level)) {
            return false;
        }
        GhostBlock ghost = this.ghostBlocks.get(pos);
        if (ghost == null) {
            return false;
        }
        if (state == ghost.predicted()) {
            this.ghostBlocks.remove(pos);
            LOGGER.debug("GrimDisabler block prediction accepted by server: pos={}", pos);
            return false;
        }
        this.ghostBlocks.put(pos.immutable(), new GhostBlock(state, ghost.predicted()));
        LOGGER.debug("GrimDisabler deferred server block update: pos={}, server={}, predicted={}",
                pos, state, ghost.predicted());
        return true;
    }

    synchronized boolean holdGhostPrediction(final ClientLevel level, final BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        if (!this.isGhostSession(mc, level) || !this.ghostBlocks.containsKey(pos)) {
            return false;
        }
        LOGGER.debug("GrimDisabler deferred prediction rollback: pos={}", pos);
        return true;
    }

    synchronized boolean captureWorldSyncPing(final ClientboundPingPacket ping) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || !this.isGhostSession(mc, mc.level) || this.ghostBlocks.isEmpty()) {
            this.releaseWorldSync(true);
            return false;
        }
        if (!isWorldSyncPing(ping)) {
            return false;
        }
        int id = ping.getId();
        if (this.heldWorldPongs.isEmpty()) {
            this.worldSyncHoldStartedNanos = System.nanoTime();
            LOGGER.debug("GrimDisabler world prediction sync held: first ping={}, blocks={}", id, this.ghostBlocks.size());
        }
        this.heldWorldPongs.addLast(new ServerboundPongPacket(id));
        return true;
    }

    synchronized void releaseWorldSync(final boolean send) {
        if (this.heldWorldPongs.isEmpty()) {
            return;
        }
        ArrayDeque<ServerboundPongPacket> releasing = new ArrayDeque<>(this.heldWorldPongs);
        this.heldWorldPongs.clear();
        long elapsedMs = (System.nanoTime() - this.worldSyncHoldStartedNanos) / 1_000_000L;
        this.worldSyncHoldStartedNanos = 0L;

        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener listener = mc == null ? null : mc.getConnection();
        boolean connected = send
                && mc != null
                && listener != null
                && listener == this.connection
                && mc.level == this.ghostLevel
                && listener.getConnection().isConnected();
        if (connected) {
            Connection netConnection = listener.getConnection();
            // All earlier responses must precede the next live one in FIFO order.
            for (ServerboundPongPacket pong : releasing) {
                this.bypassedSender.accept(netConnection, pong);
            }
        }
        LOGGER.debug("GrimDisabler world prediction sync {}: responses={}, duration={}ms",
                connected ? "released" : "discarded", releasing.size(), elapsedMs);
    }

    synchronized void forgetGhostChunk(final ClientLevel level, final ChunkPos chunk) {
        if (level == this.ghostLevel) {
            this.ghostBlocks.keySet().removeIf(pos -> (pos.getX() >> 4) == chunk.x() && (pos.getZ() >> 4) == chunk.z());
        }
    }

    synchronized void onPositionApplied() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null || !this.isGhostSession(mc, mc.level)) {
            return;
        }
        AABB playerBounds = mc.player.getBoundingBox();
        CollisionContext context = CollisionContext.of(mc.player);
        for (Map.Entry<BlockPos, GhostBlock> entry : this.ghostBlocks.entrySet()) {
            BlockPos pos = entry.getKey();
            for (AABB box : entry.getValue().predicted().getCollisionShape(mc.level, pos, context).toAabbs()) {
                if (box.move(pos).intersects(playerBounds)) {
                    LOGGER.debug("GrimDisabler server correction intersects retained block: pos={}, player={}",
                            pos, mc.player.position());
                    break;
                }
            }
        }
    }

    private void restoreGhostBlocks(final @Nullable Minecraft mc) {
        // A disable inside an interaction callback is cleaned by its finally block.
        if (this.changingBlocks != null) {
            return;
        }
        this.restorePendingStacks(mc);
        Map<BlockPos, GhostBlock> restoring = new LinkedHashMap<>(this.ghostBlocks);
        ClientLevel level = this.ghostLevel;
        ClientPacketListener ownerConnection = this.connection;
        this.ghostBlocks.clear();
        this.ghostLevel = null;
        this.connection = null;
        if (mc != null && mc.level != null && mc.level == level && mc.getConnection() == ownerConnection) {
            for (Map.Entry<BlockPos, GhostBlock> entry : restoring.entrySet()) {
                if (mc.level.getBlockState(entry.getKey()) == entry.getValue().predicted()) {
                    mc.level.setServerVerifiedBlockState(entry.getKey(), entry.getValue().original(), 19);
                    mc.level.setBlock(entry.getKey(), entry.getValue().original(), 19);
                }
            }
        }
    }

    synchronized void finish(final boolean release) {
        this.releaseWorldSync(release);
        if (release) {
            this.restoreGhostBlocks(Minecraft.getInstance());
        } else {
            this.ghostBlocks.clear();
            this.pendingStacks.clear();
            this.changingBlocks = null;
            this.changingOperation = null;
            this.ghostLevel = null;
            this.connection = null;
        }
    }
}
