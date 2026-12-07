package com.mentalfrostbyte.jello.module.impl.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.selfcheck.host.SelfCheckPing;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import com.mentalfrostbyte.jello.setting.Setting;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ServerGamePacketListener;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class DisablerTest {

    @Test
    void exposesPacketFilterAndGrimDisablerSettingsWithExpectedDefaultsAndVisibility() {
        Disabler module = new Disabler();

        Map<String, Boolean> values = module.settings().stream()
                .collect(Collectors.toMap(Setting::getName, s -> assertInstanceOf(BooleanSetting.class, s).get()));
        assertEquals(Map.of(
                "DisBadPacketA", true,
                "DisBadPacketF", true,
                "DisAimModulo360", true,
                "DisDuplicateRotPlace", true,
                "GrimDisabler", true,
                "Ignore Subsequent Positions", false,
                "Ghost Predictions", true,
                "Notify", true), values);

        Map<String, Setting<?>> byName = module.settings().stream()
                .collect(Collectors.toMap(Setting::getName, s -> s));
        assertTrue(byName.get("Ignore Subsequent Positions").isVisible());
        assertTrue(byName.get("Ghost Predictions").isVisible());
        assertTrue(byName.get("Notify").isVisible());

        module.setGrimDisablerEnabled(false);
        assertFalse(byName.get("Ignore Subsequent Positions").isVisible());
        assertFalse(byName.get("Ghost Predictions").isVisible());
        assertFalse(byName.get("Notify").isVisible());
    }

    @Test
    void packetRewritingRequiresExplicitlyEnablingTheWorldModule() {
        Disabler module = new Disabler();

        assertEquals("Disabler", module.getName());
        assertEquals(ModuleCategory.WORLD, module.getCategory());
        assertFalse(module.isEnabled());
        assertFalse(module.isEnabledByDefault());
    }

    @Test
    void confirmationHoldCapturesNonNegativeTeleportsAndExcludesNegativeGrimSetbacks() {
        Disabler.ConfirmationHold hold = new Disabler.ConfirmationHold();
        long baseline = hold.serial();

        // GrimAC negative setback IDs must NOT arm ConfirmationHold.
        ClientboundPlayerPositionPacket setback = positionPacket(-12, new Vec3(10.0, 64.0, 10.0), 90.0F, 15.0F, Set.of());
        assertFalse(Disabler.canPositionTrigger(setback));
        hold.observe(setback, Vec3.ZERO, 0.0F, 0.0F, ProtocolVersion.v1_20_5);
        assertNull(hold.pendingId());
        assertFalse(hold.capture(new ServerboundAcceptTeleportationPacket(-12)));
        assertNull(hold.heldId());

        // Real server correction (id >= 0) arms pending and captures the matching TeleportConfirm.
        ClientboundPlayerPositionPacket realTp = positionPacket(7, new Vec3(100.5, 70.0, -40.25), 45.0F, 10.0F, Set.of());
        assertTrue(Disabler.canPositionTrigger(realTp));
        hold.observe(realTp, new Vec3(1.0, 64.0, 1.0), 0.0F, 0.0F, ProtocolVersion.v1_20_5);
        assertEquals(7, hold.pendingId());
        assertFalse(hold.capture(new ServerboundAcceptTeleportationPacket(8)));
        assertTrue(hold.capture(new ServerboundAcceptTeleportationPacket(7)));
        assertNull(hold.pendingId());
        assertEquals(7, hold.heldId());
        assertTrue(hold.hasFresh(7, baseline));

        // Releasing held confirmation sends TeleportConfirm(7) + final stay PosRot without replaying stale TP origin.
        List<Packet<ServerGamePacketListener>> released = hold.releaseReplies(
                true, new Vec3(104.0, 70.0, -38.0), 120.0F, -5.0F);
        assertEquals(2, released.size());
        assertEquals(7, assertInstanceOf(ServerboundAcceptTeleportationPacket.class, released.get(0)).getId());
        ServerboundMovePlayerPacket.PosRot finalMove = assertInstanceOf(ServerboundMovePlayerPacket.PosRot.class, released.get(1));
        assertEquals(104.0, finalMove.getX(0.0), 1.0E-6);
        assertEquals(70.0, finalMove.getY(0.0), 1.0E-6);
        assertEquals(-38.0, finalMove.getZ(0.0), 1.0E-6);
        assertEquals(120.0F, finalMove.getYRot(0.0F), 1.0E-4F);
        assertEquals(-5.0F, finalMove.getXRot(0.0F), 1.0E-4F);
    }

    @Test
    void ignoreSubsequentPositionsQueuesRelativeRepliesAndDeduplicatesRepeatedPositiveAcks() {
        Disabler module = new Disabler();
        module.setIgnoreSubsequentPositions(true);
        module.setEnabled(true);
        try {
            ClientboundPlayerPositionPacket initial = positionPacket(4, new Vec3(50.0, 65.0, 50.0), 0.0F, 0.0F, Set.of());
            assertFalse(module.observeOrIgnoreIncomingPosition(
                    null, initial, new Vec3(48.0, 65.0, 48.0), 0.0F, 0.0F, ProtocolVersion.v1_20_5));
            assertTrue(module.interceptConfirmation(null, new ServerboundAcceptTeleportationPacket(4)));
            assertEquals(4, module.getConfirmationHold().heldId());

            // Server resends id=4 (e.g. updateAwaitingTeleport) and Grim emits a negative setback id=-3 with relative XYZ.
            ClientboundPlayerPositionPacket resend = positionPacket(4, new Vec3(50.0, 65.0, 50.0), 0.0F, 0.0F, Set.of());
            ClientboundPlayerPositionPacket relativeSetback = positionPacket(
                    -3,
                    new Vec3(1.5, 0.5, -2.0),
                    10.0F,
                    -15.0F,
                    EnumSet.of(Relative.X, Relative.Y, Relative.Z, Relative.Y_ROT, Relative.X_ROT));

            assertTrue(module.observeOrIgnoreIncomingPosition(
                    null, resend, new Vec3(52.0, 65.0, 52.0), 30.0F, 20.0F, ProtocolVersion.v1_20_5));
            assertTrue(module.observeOrIgnoreIncomingPosition(
                    null, relativeSetback, new Vec3(52.0, 65.0, 52.0), 30.0F, 20.0F, ProtocolVersion.v1_20_5));
            assertEquals(2, module.getConfirmationHold().ignoredCount());

            // Flushing ignored replies first (includeHeld=false) acknowledges id=4 once; a later full release must NOT
            // re-emit AcceptTeleportation(4) (which would kick vanilla after awaitingPositionFromClient cleared).
            List<Packet<ServerGamePacketListener>> flushedIgnored = module.getConfirmationHold().releaseReplies(
                    false, new Vec3(55.0, 65.0, 55.0), 90.0F, 0.0F);
            // Expect: ACK(4), PosRot(50,65,50), ACK(-3), PosRot(53.5,65.5,50,40,5), stay PosRot(55,65,55,90,0)
            assertEquals(5, flushedIgnored.size());
            assertEquals(4, assertInstanceOf(ServerboundAcceptTeleportationPacket.class, flushedIgnored.get(0)).getId());
            assertInstanceOf(ServerboundMovePlayerPacket.PosRot.class, flushedIgnored.get(1));
            assertEquals(-3, assertInstanceOf(ServerboundAcceptTeleportationPacket.class, flushedIgnored.get(2)).getId());
            ServerboundMovePlayerPacket.PosRot relEcho = assertInstanceOf(ServerboundMovePlayerPacket.PosRot.class, flushedIgnored.get(3));
            assertEquals(53.5, relEcho.getX(0.0), 1.0E-6);
            assertEquals(65.5, relEcho.getY(0.0), 1.0E-6);
            assertEquals(50.0, relEcho.getZ(0.0), 1.0E-6);
            assertEquals(40.0F, relEcho.getYRot(0.0F), 1.0E-4F);
            assertEquals(5.0F, relEcho.getXRot(0.0F), 1.0E-4F);

            List<Packet<ServerGamePacketListener>> finalRelease = module.getConfirmationHold().releaseReplies(
                    true, new Vec3(55.0, 65.0, 55.0), 90.0F, 0.0F);
            assertTrue(finalRelease.isEmpty());
        } finally {
            module.setEnabled(false);
        }
    }

    @Test
    void viaSyntheticRespawnTeleportPassesThroughBeforeLatchingRealSpawnCorrection() {
        Disabler module = new Disabler();
        module.setEnabled(true);
        try {
            module.handleRespawn(null, new ClientboundRespawnPacket(null, ClientboundRespawnPacket.KEEP_ALL_DATA), ProtocolVersion.v1_20_5);

            // ViaVersion Protocol1_21To1_21_2 synthetic Respawn teleport: dx=dy=dz=0, yaw=-180, pitch=0, relatives={X,Y,Z}.
            ClientboundPlayerPositionPacket viaSynthetic = positionPacket(
                    999, Vec3.ZERO, -180.0F, 0.0F, EnumSet.of(Relative.X, Relative.Y, Relative.Z));
            assertFalse(module.observeOrIgnoreIncomingPosition(
                    null, viaSynthetic, new Vec3(0.0, 64.0, 0.0), 0.0F, 0.0F, ProtocolVersion.v1_20_5));
            assertNull(module.getConfirmationHold().pendingId());
            assertFalse(module.interceptConfirmation(null, new ServerboundAcceptTeleportationPacket(999)));

            // Real server spawn teleport immediately following Respawn IS observed and latched.
            ClientboundPlayerPositionPacket realSpawn = positionPacket(
                    4, new Vec3(1026.5, 108.0, 14.5), 90.0F, 0.0F, Set.of());
            assertFalse(module.observeOrIgnoreIncomingPosition(
                    null, realSpawn, new Vec3(0.0, 64.0, 0.0), 0.0F, 0.0F, ProtocolVersion.v1_20_5));
            assertEquals(4, module.getConfirmationHold().pendingId());
            assertTrue(module.interceptConfirmation(null, new ServerboundAcceptTeleportationPacket(4)));
            assertEquals(4, module.getConfirmationHold().heldId());
        } finally {
            module.setEnabled(false);
        }
    }

    @Test
    void worldSyncPingFilterCapturesOnlyRealNegativeShortPingsAndNeverSelfCheckPings() {
        assertTrue(ReachPredictionHold.isWorldSyncPing(new ClientboundPingPacket(0)));
        assertTrue(ReachPredictionHold.isWorldSyncPing(new ClientboundPingPacket(-1)));
        assertTrue(ReachPredictionHold.isWorldSyncPing(new ClientboundPingPacket(-Short.MAX_VALUE)));

        assertFalse(ReachPredictionHold.isWorldSyncPing(null));
        assertFalse(ReachPredictionHold.isWorldSyncPing(new ClientboundPingPacket(1)));
        assertFalse(ReachPredictionHold.isWorldSyncPing(new ClientboundPingPacket(0x6000)));
        assertFalse(ReachPredictionHold.isWorldSyncPing(new ClientboundPingPacket(-Short.MAX_VALUE - 1)));
        assertFalse(ReachPredictionHold.isWorldSyncPing(new SelfCheckPing(0x6000)));
        assertFalse(ReachPredictionHold.isWorldSyncPing(new SelfCheckPing(-100)));
    }

    private static ClientboundPlayerPositionPacket positionPacket(
            int id, Vec3 pos, float yaw, float pitch, Set<Relative> relatives) {
        return new ClientboundPlayerPositionPacket(
                id, new PositionMoveRotation(pos, Vec3.ZERO, yaw, pitch), relatives);
    }
}
