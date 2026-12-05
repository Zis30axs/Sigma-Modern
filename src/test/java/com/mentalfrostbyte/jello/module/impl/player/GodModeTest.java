package com.mentalfrostbyte.jello.module.impl.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mentalfrostbyte.jello.event.EventBus;
import com.mentalfrostbyte.jello.event.impl.game.EventLoadWorld;
import com.mentalfrostbyte.jello.event.impl.game.network.EventReceivePacket;
import com.mentalfrostbyte.jello.event.impl.game.network.EventSendPacket;
import com.mentalfrostbyte.jello.gui.ModuleStyleFilter;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.ModuleManager;
import com.mentalfrostbyte.jello.module.impl.player.GodMode.ConfirmMode;
import com.mentalfrostbyte.jello.module.impl.player.GodMode.TriggerMode;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundStartConfigurationPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class GodModeTest {

    private static final double EPS = 1.0E-6;

    @Test
    void registersInPlayerCategoryAndAppearsAcrossSharedModuleFilters() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        ModuleManager manager = new ModuleManager();
        manager.registerAll();

        GodMode godMode = manager.get(GodMode.class);
        assertNotNull(godMode);
        assertSame(ModuleCategory.PLAYER, godMode.getCategory());
        assertSame(ModuleStyleFilter.SHARED, ModuleStyleFilter.styleOf(godMode));
        assertTrue(ModuleStyleFilter.JELLO.includes(godMode));
        assertTrue(ModuleStyleFilter.MODERN.includes(godMode));
        assertTrue(ModuleStyleFilter.CLASSIC.includes(godMode));

        assertSame(TriggerMode.WORLD_CHANGE, godMode.getTriggerMode());
        assertSame(ConfirmMode.SPOOF_ID, godMode.getConfirmMode());
        assertEquals(0, godMode.getSkipTeleports());
        assertTrue(godMode.isResyncOnDisable());
        assertFalse(godMode.isSuppressIdleReminder());
        assertTrue(godMode.isNotify());
    }

    @Test
    void worldChangeRespawnSplitSpoofsTeleportConfirmByDefaultWhileAllowingGrimPosRot() {
        GodMode godMode = new GodMode();
        godMode.setNotify(false);
        godMode.setResyncOnDisable(false);
        godMode.setEnabled(true);
        try {
            // Before a world change, ordinary setbacks/teleports are untouched in WORLD_CHANGE mode.
            EventBus.call(new EventReceivePacket(positionPacket(5, 10.0, 64.0, 10.0, Collections.emptySet())));
            EventSendPacket preRespawnConfirm = EventBus.call(new EventSendPacket(new ServerboundAcceptTeleportationPacket(5)));
            assertFalse(preRespawnConfirm.isCancelled());
            assertEquals(5, ((ServerboundAcceptTeleportationPacket) preRespawnConfirm.getPacket()).getId());
            assertFalse(godMode.isLatched());

            // Cross-world transfer (Lobby -> Duel World): Respawn with KEEP_ALL_DATA sets isChangingDimension on server.
            EventBus.call(new EventReceivePacket(new ClientboundRespawnPacket(null, ClientboundRespawnPacket.KEEP_ALL_DATA)));
            assertTrue(godMode.isArmed());
            assertTrue(godMode.isDimensionInvulnerable());

            // ClientPacketListener#handleRespawn attaches the new ClientLevel BEFORE handleMovePlayer runs;
            // non-null EventLoadWorld must NOT disarm the pending latch!
            godMode.handleWorldChange(true);
            assertTrue(godMode.isArmed());

            // Spawn teleport at A = (100, 65, 200).
            EventBus.call(new EventReceivePacket(positionPacket(41, 100.0, 65.0, 200.0, Collections.emptySet())));
            assertFalse(godMode.isArmed());
            assertTrue(godMode.isLatched());
            assertEquals(41, godMode.getLastTeleportId());
            assertVecEquals(new Vec3(100.0, 65.0, 200.0), godMode.getAnchorPos());

            // Default ConfirmMode.SPOOF_ID rewrites TeleportConfirm(41) -> TeleportConfirm(40) (un-cancelled!)
            // so ID-agnostic Grim forks receive TELEPORT_CONFIRM on time while Paper ignores 40 != 41.
            EventSendPacket confirm41 = EventBus.call(new EventSendPacket(new ServerboundAcceptTeleportationPacket(41)));
            EventSendPacket grimReply41 = EventBus.call(new EventSendPacket(
                    new ServerboundMovePlayerPacket.PosRot(100.0, 65.0, 200.0, 90.0F, 0.0F, false, false)));
            assertFalse(confirm41.isCancelled());
            assertEquals(40, ((ServerboundAcceptTeleportationPacket) confirm41.getPacket()).getId());
            assertFalse(grimReply41.isCancelled());
            assertEquals(1, godMode.getInterceptedCount());

            // Subsequent resends or arena start teleports keep updating id & anchor while preserving invulnerability.
            EventBus.call(new EventReceivePacket(positionPacket(42, 100.0, 65.0, 200.0, Collections.emptySet())));
            EventSendPacket confirm42 = EventBus.call(new EventSendPacket(new ServerboundAcceptTeleportationPacket(42)));
            assertFalse(confirm42.isCancelled());
            assertEquals(41, ((ServerboundAcceptTeleportationPacket) confirm42.getPacket()).getId());
            assertEquals(42, godMode.getLastTeleportId());

            EventBus.call(new EventReceivePacket(positionPacket(43, 120.0, 64.0, 205.0, Collections.emptySet())));
            EventSendPacket confirm43 = EventBus.call(new EventSendPacket(new ServerboundAcceptTeleportationPacket(43)));
            assertFalse(confirm43.isCancelled());
            assertEquals(42, ((ServerboundAcceptTeleportationPacket) confirm43.getPacket()).getId());
            assertEquals(43, godMode.getLastTeleportId());
            assertTrue(godMode.isDimensionInvulnerable());
            assertVecEquals(new Vec3(120.0, 64.0, 205.0), godMode.getAnchorPos());
            assertEquals(3, godMode.getInterceptedCount());
        } finally {
            godMode.setEnabled(false);
        }
    }

    @Test
    void confirmModesCoverSpoofIdSpoofZeroSpoofNegativeAndCancel() {
        assertEquals(3, GodMode.computeSpoofedTeleportId(ConfirmMode.SPOOF_ID, 4));
        assertEquals(2, GodMode.computeSpoofedTeleportId(ConfirmMode.SPOOF_ID, 1));
        assertEquals(1, GodMode.computeSpoofedTeleportId(ConfirmMode.SPOOF_ID, -99));

        assertEquals(0, GodMode.computeSpoofedTeleportId(ConfirmMode.SPOOF_ZERO, 4));
        assertEquals(1, GodMode.computeSpoofedTeleportId(ConfirmMode.SPOOF_ZERO, 0));

        int negFromPos = GodMode.computeSpoofedTeleportId(ConfirmMode.SPOOF_NEGATIVE, 4);
        assertTrue(negFromPos < 0);
        int negFromNeg = GodMode.computeSpoofedTeleportId(ConfirmMode.SPOOF_NEGATIVE, -5);
        assertTrue(negFromNeg < 0 && negFromNeg != -5);
        int negFromMin = GodMode.computeSpoofedTeleportId(ConfirmMode.SPOOF_NEGATIVE, Integer.MIN_VALUE);
        assertTrue(negFromMin < 0 && negFromMin != Integer.MIN_VALUE);

        GodMode cancelMode = new GodMode();
        cancelMode.setTriggerMode(TriggerMode.ALL_TELEPORTS);
        cancelMode.setConfirmMode(ConfirmMode.CANCEL);
        cancelMode.setNotify(false);
        cancelMode.processInboundPacket(positionPacket(9, 1.0, 64.0, 1.0, Collections.emptySet()), ProtocolVersion.v1_20_5);
        EventSendPacket cancelled = new EventSendPacket(new ServerboundAcceptTeleportationPacket(9));
        cancelMode.processOutboundPacket(cancelled, ProtocolVersion.v1_20_5);
        assertTrue(cancelled.isCancelled());
    }

    @Test
    void passesThroughViaVersionSyntheticRespawnTeleportOn1_20_6BeforeLatchingRealSpawn() {
        GodMode godMode = new GodMode();
        godMode.setNotify(false);

        // Old lobby position (0.50, 65.00, -0.17) before Respawn.
        godMode.processOutboundPacket(
                new EventSendPacket(new ServerboundMovePlayerPacket.Pos(0.50, 65.00, -0.17, true, false)),
                ProtocolVersion.v1_20_5);

        // 1.20.6 Respawn arrives, followed immediately by ViaVersion Protocol1_21To1_21_2's synthetic rotation-reset
        // teleport (random id, dx=dy=dz=0, yaw=-180, pitch=0, relatives={X, Y, Z}).
        godMode.processInboundPacket(
                new ClientboundRespawnPacket(null, ClientboundRespawnPacket.KEEP_ALL_DATA),
                ProtocolVersion.v1_20_5);
        int syntheticId = -84729104;
        ClientboundPlayerPositionPacket viaSynthetic = ClientboundPlayerPositionPacket.of(
                syntheticId,
                new PositionMoveRotation(Vec3.ZERO, Vec3.ZERO, -180.0F, 0.0F),
                EnumSet.of(Relative.X, Relative.Y, Relative.Z));
        godMode.processInboundPacket(viaSynthetic, ProtocolVersion.v1_20_5);

        // Must NOT latch onto ViaVersion's synthetic packet, and MUST let its exact syntheticId reach ViaVersion
        // untouched (not spoofed and not cancelled) so TeleportAckCancelStorage cancels both ack and synthetic PosRot!
        assertTrue(godMode.isArmed());
        assertFalse(godMode.isLatched());
        assertNull(godMode.getAnchorPos());

        EventSendPacket syntheticConfirm = new EventSendPacket(new ServerboundAcceptTeleportationPacket(syntheticId));
        godMode.processOutboundPacket(syntheticConfirm, ProtocolVersion.v1_20_5);
        assertFalse(syntheticConfirm.isCancelled(), "ViaVersion synthetic TeleportConfirm must pass through to TeleportAckCancelStorage");
        assertEquals(syntheticId, ((ServerboundAcceptTeleportationPacket) syntheticConfirm.getPacket()).getId());

        EventSendPacket syntheticPosRot = new EventSendPacket(
                new ServerboundMovePlayerPacket.PosRot(0.0, 0.0, 0.0, -180.0F, 0.0F, false, false));
        godMode.processOutboundPacket(syntheticPosRot, ProtocolVersion.v1_20_5);
        assertFalse(syntheticPosRot.isCancelled());

        // Real server Duel spawn teleport [id=7] at (46.50, 101.00, 47.50) arrives next -> latches cleanly and spoofs 7 -> 6!
        godMode.processInboundPacket(
                positionPacket(7, 46.50, 101.00, 47.50, Collections.emptySet()),
                ProtocolVersion.v1_20_5);
        assertFalse(godMode.isArmed());
        assertTrue(godMode.isLatched());
        assertTrue(godMode.isDimensionInvulnerable());
        assertEquals(7, godMode.getLastTeleportId());
        assertVecEquals(new Vec3(46.50, 101.00, 47.50), godMode.getAnchorPos());

        EventSendPacket realConfirm = new EventSendPacket(new ServerboundAcceptTeleportationPacket(7));
        godMode.processOutboundPacket(realConfirm, ProtocolVersion.v1_20_5);
        assertFalse(realConfirm.isCancelled());
        assertEquals(6, ((ServerboundAcceptTeleportationPacket) realConfirm.getPacket()).getId());

        // Death respawn (keep == 0): ViaVersion does NOT emit a synthetic teleport, so even a zero-delta relative packet latches.
        godMode.processInboundPacket(new ClientboundRespawnPacket(null, (byte) 0), ProtocolVersion.v1_20_5);
        godMode.processInboundPacket(viaSynthetic, ProtocolVersion.v1_20_5);
        assertTrue(godMode.isLatched());
        assertFalse(godMode.isDimensionInvulnerable());
    }

    @Test
    void skipTeleportsSettingConfirmsInitialSpawnAndLatchesNextTeleport() {
        GodMode godMode = new GodMode();
        godMode.setSkipTeleports(1);
        godMode.setNotify(false);

        godMode.processInboundPacket(
                new ClientboundRespawnPacket(null, ClientboundRespawnPacket.KEEP_ALL_DATA),
                ProtocolVersion.v1_20_5);

        // First real teleport (id=7) is confirmed normally (exact id=7) because skipTeleports == 1.
        godMode.processInboundPacket(positionPacket(7, 46.50, 101.00, 47.50, Collections.emptySet()), ProtocolVersion.v1_20_5);
        assertTrue(godMode.isArmed());
        assertFalse(godMode.isLatched());
        EventSendPacket confirm7 = new EventSendPacket(new ServerboundAcceptTeleportationPacket(7));
        godMode.processOutboundPacket(confirm7, ProtocolVersion.v1_20_5);
        assertFalse(confirm7.isCancelled());
        assertEquals(7, ((ServerboundAcceptTeleportationPacket) confirm7.getPacket()).getId());

        // Second real teleport (id=8, arena pedestal) latches and spoofs TeleportConfirm(8 -> 7).
        godMode.processInboundPacket(positionPacket(8, 50.50, 65.00, 47.50, Collections.emptySet()), ProtocolVersion.v1_20_5);
        assertTrue(godMode.isLatched());
        assertEquals(8, godMode.getLastTeleportId());
        EventSendPacket confirm8 = new EventSendPacket(new ServerboundAcceptTeleportationPacket(8));
        godMode.processOutboundPacket(confirm8, ProtocolVersion.v1_20_5);
        assertFalse(confirm8.isCancelled());
        assertEquals(7, ((ServerboundAcceptTeleportationPacket) confirm8.getPacket()).getId());
    }

    @Test
    void bundledRespawnAndPositionPacketLatchesInExactOrder() {
        GodMode godMode = new GodMode();
        godMode.setNotify(false);
        godMode.setResyncOnDisable(false);
        godMode.setEnabled(true);
        try {
            List<Packet<? super ClientGamePacketListener>> subPackets = List.of(
                    new ClientboundRespawnPacket(null, ClientboundRespawnPacket.KEEP_ALL_DATA),
                    positionPacket(99, -24.5, 70.0, 88.25, Collections.emptySet())
            );
            EventBus.call(new EventReceivePacket(new ClientboundBundlePacket(subPackets)));

            assertTrue(godMode.isLatched());
            assertTrue(godMode.isDimensionInvulnerable());
            assertEquals(99, godMode.getLastTeleportId());
            assertVecEquals(new Vec3(-24.5, 70.0, 88.25), godMode.getAnchorPos());

            EventSendPacket confirm = EventBus.call(new EventSendPacket(new ServerboundAcceptTeleportationPacket(99)));
            assertFalse(confirm.isCancelled());
            assertEquals(98, ((ServerboundAcceptTeleportationPacket) confirm.getPacket()).getId());
        } finally {
            godMode.setEnabled(false);
        }
    }

    @Test
    void respawnOnlyIgnoresLoginPacketWhereasWorldChangeArmsOnLogin() {
        ClientboundLoginPacket loginPacket = new ClientboundLoginPacket(
                1, false, Set.of(), 20, 8, 8, false, true, false, null, true, false);

        GodMode respawnOnly = new GodMode();
        respawnOnly.setTriggerMode(TriggerMode.RESPAWN_ONLY);
        respawnOnly.setNotify(false);
        respawnOnly.processInboundPacket(loginPacket, ProtocolVersion.v1_20_5);
        assertFalse(respawnOnly.isArmed());
        respawnOnly.processInboundPacket(positionPacket(7, 0.0, 64.0, 0.0, Collections.emptySet()), ProtocolVersion.v1_20_5);
        assertFalse(respawnOnly.isLatched());

        GodMode worldChange = new GodMode();
        worldChange.setTriggerMode(TriggerMode.WORLD_CHANGE);
        worldChange.setNotify(false);
        worldChange.processInboundPacket(loginPacket, ProtocolVersion.v1_20_5);
        assertTrue(worldChange.isArmed());
        assertFalse(worldChange.isDimensionInvulnerable());
        worldChange.processInboundPacket(positionPacket(7, 0.0, 64.0, 0.0, Collections.emptySet()), ProtocolVersion.v1_20_5);
        assertTrue(worldChange.isLatched());
        assertEquals(7, worldChange.getLastTeleportId());
    }

    @Test
    void allTeleportsModeLatchesImmediatelyAndResolvesRelativeCoordinates() {
        GodMode godMode = new GodMode();
        godMode.setTriggerMode(TriggerMode.ALL_TELEPORTS);
        godMode.setNotify(false);

        // Record current reported position (10, 64, -5).
        godMode.processOutboundPacket(
                new EventSendPacket(new ServerboundMovePlayerPacket.Pos(10.0, 64.0, -5.0, true, false)),
                ProtocolVersion.v1_20_5);

        Set<Relative> relativeXZ = EnumSet.of(Relative.X, Relative.Z);
        godMode.processInboundPacket(positionPacket(15, 2.5, 72.0, -1.5, relativeXZ), ProtocolVersion.v1_20_5);
        assertTrue(godMode.isLatched());
        assertVecEquals(new Vec3(12.5, 72.0, -6.5), godMode.getAnchorPos());

        EventSendPacket confirm = new EventSendPacket(new ServerboundAcceptTeleportationPacket(15));
        godMode.processOutboundPacket(confirm, ProtocolVersion.v1_20_5);
        assertFalse(confirm.isCancelled());
        assertEquals(14, ((ServerboundAcceptTeleportationPacket) confirm.getPacket()).getId());
    }

    @Test
    void releaseLatchDispatchesLatestConfirmWithoutSelfCancellingAndDisconnectClearsState() {
        GodMode godMode = new GodMode();
        godMode.setNotify(false);
        godMode.setEnabled(true);
        try {
            EventBus.call(new EventReceivePacket(new ClientboundRespawnPacket(null, ClientboundRespawnPacket.KEEP_ALL_DATA)));
            EventBus.call(new EventReceivePacket(positionPacket(10, 0.0, 64.0, 0.0, Collections.emptySet())));
            EventBus.call(new EventReceivePacket(positionPacket(11, 0.0, 64.0, 0.0, Collections.emptySet())));

            List<Integer> confirmedIds = new ArrayList<>();
            godMode.releaseLatch(teleportId -> {
                EventSendPacket releaseEvent = EventBus.call(
                        new EventSendPacket(new ServerboundAcceptTeleportationPacket(teleportId)));
                assertFalse(releaseEvent.isCancelled(), "Re-entrancy guard must let the release TeleportConfirm pass");
                confirmedIds.add(teleportId);
            });

            assertEquals(List.of(11), confirmedIds);
            assertFalse(godMode.isLatched());
            assertEquals(GodMode.NO_TELEPORT_ID, godMode.getLastTeleportId());
            assertNull(godMode.getAnchorPos());

            // Disconnect (EventLoadWorld(null)) or StartConfiguration must drop any pending latch so later disable is a no-op.
            EventBus.call(new EventReceivePacket(new ClientboundRespawnPacket(null, ClientboundRespawnPacket.KEEP_ALL_DATA)));
            EventBus.call(new EventReceivePacket(positionPacket(20, 5.0, 64.0, 5.0, Collections.emptySet())));
            assertTrue(godMode.isLatched());

            EventBus.call(new EventLoadWorld(null));
            assertFalse(godMode.isLatched());

            EventBus.call(new EventReceivePacket(new ClientboundRespawnPacket(null, ClientboundRespawnPacket.KEEP_ALL_DATA)));
            assertTrue(godMode.isArmed());
            EventBus.call(new EventReceivePacket(ClientboundStartConfigurationPacket.INSTANCE));
            assertFalse(godMode.isArmed());
        } finally {
            godMode.setResyncOnDisable(false);
            godMode.setEnabled(false);
        }
    }

    @Test
    void protocolThresholdsAttackRangeWarningsAndIdleSuppressionStayWithinGrimBounds() {
        assertFalse(GodMode.supportsTeleportConfirm(ProtocolVersion.v1_8));
        assertTrue(GodMode.supportsTeleportConfirm(ProtocolVersion.v1_9));
        assertTrue(GodMode.supportsTeleportConfirm(ProtocolVersion.v1_20_5));
        assertTrue(GodMode.supportsTeleportConfirm(ProtocolVersion.v1_21_4));

        assertEquals(6.0, GodMode.serverAttackRange(ProtocolVersion.v1_20_3), EPS);
        assertEquals(4.0, GodMode.serverAttackRange(ProtocolVersion.v1_20_5), EPS);
        assertEquals(6.0, GodMode.serverAttackRange(ProtocolVersion.v1_21), EPS);

        assertFalse(GodMode.canSuppressIdleReminder(ProtocolVersion.v1_8));
        assertTrue(GodMode.canSuppressIdleReminder(ProtocolVersion.v1_20_5));
        assertTrue(GodMode.canSuppressIdleReminder(ProtocolVersion.v1_21));
        assertFalse(GodMode.canSuppressIdleReminder(ProtocolVersion.v1_21_2));

        GodMode godMode = new GodMode();
        godMode.setTriggerMode(TriggerMode.ALL_TELEPORTS);
        godMode.setSuppressIdleReminder(true);
        godMode.setNotify(false);

        godMode.processInboundPacket(positionPacket(1, 0.0, 64.0, 0.0, Collections.emptySet()), ProtocolVersion.v1_20_5);
        godMode.processOutboundPacket(
                new EventSendPacket(new ServerboundMovePlayerPacket.PosRot(0.0, 64.0, 0.0, 0.0F, 0.0F, false, false)),
                ProtocolVersion.v1_20_5);

        // Within 4.0m of anchor eye (0, 65.62, 0): no warning; at 5.0m on 1.20.6: warns with cooldown; on 1.21 (6.0m): no warning.
        AABB closeTarget = new AABB(3.2, 64.0, -0.3, 3.8, 65.8, 0.3);
        AABB mediumTarget = new AABB(5.0, 64.0, -0.3, 5.6, 65.8, 0.3);
        assertNull(godMode.evaluateAttackRangeWarning(closeTarget, ProtocolVersion.v1_20_5, 2000L));
        assertNull(godMode.evaluateAttackRangeWarning(mediumTarget, ProtocolVersion.v1_21, 2000L));
        assertNotNull(godMode.evaluateAttackRangeWarning(mediumTarget, ProtocolVersion.v1_20_5, 2000L));
        assertNull(godMode.evaluateAttackRangeWarning(mediumTarget, ProtocolVersion.v1_20_5, 2500L), "Must throttle within 1500ms");
        assertNotNull(godMode.evaluateAttackRangeWarning(mediumTarget, ProtocolVersion.v1_20_5, 3600L));

        // Player walks to B = (2.5, 64, 0) and stands still.
        EventSendPacket walkToB = new EventSendPacket(new ServerboundMovePlayerPacket.Pos(2.5, 64.0, 0.0, true, false));
        godMode.processOutboundPacket(walkToB, ProtocolVersion.v1_20_5);
        assertFalse(walkToB.isCancelled());

        // First stationary 20-tick Pos reminder at B is suppressed; second consecutive reminder is allowed through.
        EventSendPacket idleReminder1 = new EventSendPacket(new ServerboundMovePlayerPacket.Pos(2.5, 64.0, 0.0, true, false));
        godMode.processOutboundPacket(idleReminder1, ProtocolVersion.v1_20_5);
        assertTrue(idleReminder1.isCancelled());

        EventSendPacket idleReminder2 = new EventSendPacket(new ServerboundMovePlayerPacket.Pos(2.5, 64.0, 0.0, true, false));
        godMode.processOutboundPacket(idleReminder2, ProtocolVersion.v1_20_5);
        assertFalse(idleReminder2.isCancelled());
    }

    private static ClientboundPlayerPositionPacket positionPacket(
            final int id,
            final double x,
            final double y,
            final double z,
            final Set<Relative> relatives
    ) {
        return ClientboundPlayerPositionPacket.of(
                id,
                new PositionMoveRotation(new Vec3(x, y, z), Vec3.ZERO, 0.0F, 0.0F),
                relatives
        );
    }

    private static void assertVecEquals(final Vec3 expected, final Vec3 actual) {
        assertNotNull(actual);
        assertEquals(expected.x, actual.x, EPS);
        assertEquals(expected.y, actual.y, EPS);
        assertEquals(expected.z, actual.z, EPS);
    }
}
