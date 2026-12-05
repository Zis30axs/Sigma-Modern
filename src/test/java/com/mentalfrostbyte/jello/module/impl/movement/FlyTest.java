package com.mentalfrostbyte.jello.module.impl.movement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mentalfrostbyte.jello.gui.ModuleStyleFilter;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.ModuleManager;
import com.mentalfrostbyte.jello.module.impl.movement.Fly.GrimBoatSession;
import com.mentalfrostbyte.jello.module.impl.movement.Fly.Mode;
import com.mentalfrostbyte.jello.module.impl.movement.Fly.Phase;
import java.util.Collections;
import net.minecraft.SharedConstants;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class FlyTest {

    private static final double EPS = 1.0E-6;
    /** Standard vanilla Boat bounding box (1.375w x 0.5625h) centered at origin. */
    private static final AABB BOAT_BOX = new AABB(-0.6875, 0.0, -0.6875, 0.6875, 0.5625, 0.6875);

    @AfterEach
    void cleanupVelocityGuard() {
        Fly.clearAcceptingSetbackVelocityForTest();
    }

    @Test
    void registersInMovementCategoryAcrossAllSharedGuiStyles() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        ModuleManager manager = new ModuleManager();
        manager.registerAll();

        Fly fly = manager.get(Fly.class);
        assertNotNull(fly);
        assertSame(ModuleCategory.MOVEMENT, fly.getCategory());
        assertSame(ModuleStyleFilter.SHARED, ModuleStyleFilter.styleOf(fly));
        assertTrue(ModuleStyleFilter.JELLO.includes(fly));
        assertTrue(ModuleStyleFilter.MODERN.includes(fly));
        assertTrue(ModuleStyleFilter.CLASSIC.includes(fly));
        assertSame(Mode.GRIM_BOAT, fly.getMode());
        assertEquals(1.0F, fly.timerMultiplier(), EPS);
    }

    @Test
    void grimBoatTrajectoryPassesZeroSimulationOffsetForInZonePlusThreeTicksThenTriggersForwardSetbackLaunch() {
        Fly fly = new Fly();
        fly.setChargeTimer(0.20F);
        fly.setZoneChargeTicks(4);
        fly.setOffsetMargin(1.12F);
        fly.setAscendAngle(18.0F);

        GrimBoatSession session = fly.sessionForTest();
        session.onRidingBoat(BOAT_BOX, 0.0F);
        assertSame(Phase.DISMOUNTING, session.phase());
        assertEquals(0.20F, fly.timerMultiplier(), EPS);

        // Server dismounts player onto boat at (0, 0, 0), facing +Z (yaw = 0).
        session.onDismounted(0.0F);
        assertSame(Phase.FLYING, session.phase());
        assertEquals(0.20F, fly.timerMultiplier(), EPS);

        // Exact miniature model of GrimAC's UncertaintyHandler + PredictionEngine + SetbackTeleportUtil
        // using conservative 0.50m hard-collision expansion (Grim 2.3.4x) so it is valid on both 0.5m and 1.0m Grim versions.
        Vec3 playerPos = Vec3.ZERO;
        Vec3 grimClientVel = Vec3.ZERO;
        Vec3 lastKnownGoodPos = Vec3.ZERO;
        Vec3 lastKnownGoodVec = Vec3.ZERO;
        int lastHardCollidingInstance = 100;

        boolean triggeredForwardLaunch = false;
        for (int safety = 0; safety < 20; safety++) {
            boolean grimHasHardCollision = Fly.isWithinHardCollisionZone(playerPos, BOAT_BOX, 0.50);
            if (grimHasHardCollision) {
                lastHardCollidingInstance = 0;
            }

            Vec3 actualMovement = session.nextMoveStep(
                    playerPos,
                    0.0F,
                    BOAT_BOX,
                    4,
                    1.12,
                    18.0,
                    10_000L);
            assertNotNull(actualMovement, "Should produce movement step until launched");

            // GrimAC PredictionEngine#handleStartingVelocityUncertainty along +Z (yaw = 0):
            double sprintAirInput = 0.026;
            double collidingBonus = Fly.isWithinHardCollisionZone(playerPos, BOAT_BOX, 0.20) ? 0.08 : 0.0;
            double hardCollideBonus = lastHardCollidingInstance <= 2 ? 0.10 : 0.0;
            double addHoriz = sprintAirInput + collidingBonus + hardCollideBonus;
            double bonusY = lastHardCollidingInstance <= 2 ? 0.10 : 0.0;

            double minX = grimClientVel.x - addHoriz;
            double maxX = grimClientVel.x + addHoriz;
            double minY = grimClientVel.y - bonusY;
            double maxY = grimClientVel.y + bonusY;
            double minZ = grimClientVel.z - addHoriz;
            double maxZ = grimClientVel.z + addHoriz;

            if (lastHardCollidingInstance <= 3) {
                // PredictionEngine.java:677: box.expandToAbsoluteCoordinates(0, 0, 0)
                minX = Math.min(minX, 0.0);
                maxX = Math.max(maxX, 0.0);
                minY = Math.min(minY, 0.0);
                maxY = Math.max(maxY, 0.0);
                minZ = Math.min(minZ, 0.0);
                maxZ = Math.max(maxZ, 0.0);
            }

            Vec3 cutVec = new Vec3(
                    Math.clamp(actualMovement.x, minX, maxX),
                    Math.clamp(actualMovement.y, minY, maxY),
                    Math.clamp(actualMovement.z, minZ, maxZ));

            double rawOffset = cutVec.distanceTo(actualMovement);
            double reducedOffset = lastHardCollidingInstance <= 3 ? Math.max(0.0, rawOffset - 1.2) : rawOffset;

            playerPos = playerPos.add(actualMovement);

            if (lastHardCollidingInstance <= 3) {
                assertEquals(0.0, reducedOffset, EPS,
                        "Every tick inside 0.5m and during the 3 ticks after leaving 0.5m must have 0 Grim offset (raw=" + rawOffset + ")");
                grimClientVel = new Vec3(
                        cutVec.x * 0.91,
                        (cutVec.y - 0.08) * 0.98,
                        cutVec.z * 0.91);
                lastKnownGoodPos = playerPos;
                lastKnownGoodVec = grimClientVel;
                lastHardCollidingInstance++;
            } else {
                // 4th tick outside 0.5m ("飞完3ticks后再飞1tick"):
                assertEquals(4, lastHardCollidingInstance);
                assertSame(Phase.LAUNCHED, session.phase());
                assertEquals(1.0F, fly.timerMultiplier(), EPS, "Timer must immediately snap back to 1.0x on launch");
                assertTrue(Fly.isAcceptingSetbackVelocity(10_000L));
                assertFalse(Fly.isAcceptingSetbackVelocity(12_000L));
                assertTrue(reducedOffset >= 0.10,
                        "4th outside tick must exceed Grim immediateSetbackThreshold (0.10), got " + reducedOffset);

                // SetbackTeleportUtil#blockMovementsUntilResync(simulateNextTickPosition = true):
                Vec3 setbackPos = lastKnownGoodPos.add(lastKnownGoodVec);
                Vec3 launchedVelocity = new Vec3(
                        lastKnownGoodVec.x * 0.91,
                        (lastKnownGoodVec.y - 0.08) * 0.98,
                        lastKnownGoodVec.z * 0.91);

                assertTrue(lastKnownGoodPos.z > 6.0, "Must already have traversed >6 blocks forward during exempt window");
                assertTrue(setbackPos.z > playerPos.z + 0.40,
                        "Grim setback must pull the player strictly FORWARD ahead of current position");
                assertTrue(launchedVelocity.z > 0.40,
                        "Grim setback EntityVelocity must carry strong forward momentum along the trajectory");
                assertNull(session.nextMoveStep(playerPos, 0.0F, BOAT_BOX, 4, 1.12, 18.0, 10_050L),
                        "Once launched, Fly must stop overriding deltaMovement so Grim's EntityVelocity is respected");
                triggeredForwardLaunch = true;
                break;
            }
        }

        assertTrue(triggeredForwardLaunch, "Should reach the 4th-tick forward setback launch");
    }

    @Test
    void dismountTeleportResetsCleanlyWhileLaunchSetbackTriggersAutoDisable() {
        Fly fly = new Fly();
        fly.setAutoDisable(true);
        fly.setEnabled(true);
        try {
            GrimBoatSession session = fly.sessionForTest();
            session.onRidingBoat(BOAT_BOX, 90.0F);
            session.onDismounted(90.0F);

            // Early server dismount teleport while still inside 0.5m must NOT disable Fly.
            ClientboundPlayerPositionPacket dismountTp = ClientboundPlayerPositionPacket.of(
                    1,
                    new PositionMoveRotation(new Vec3(0.0, 0.5625, 0.0), Vec3.ZERO, 90.0F, 0.0F),
                    Collections.emptySet());
            fly.inspectInboundPacket(dismountTp, 5_000L);
            assertTrue(fly.isEnabled());
            assertSame(Phase.FLYING, session.phase());

            // Advance past the 3 exempt outside ticks into LAUNCHED, then verify post-tick timeout auto-disables cleanly.
            Vec3 pos = new Vec3(-5.0, 2.0, 0.0); // already outside BOAT_BOX + 0.5m
            for (int i = 0; i < 4; i++) {
                Vec3 step = session.nextMoveStep(pos, 90.0F, BOAT_BOX, 1, 1.12, 18.0, 6_000L);
                assertNotNull(step);
                pos = pos.add(step);
            }
            assertSame(Phase.LAUNCHED, session.phase());
            for (int t = 0; t < 5; t++) {
                assertFalse(session.tickPostAndCheckAutoDisable(true));
            }
            assertTrue(session.tickPostAndCheckAutoDisable(true));
        } finally {
            fly.setEnabled(false);
        }
    }

    @Test
    void vanillaModeComputesDirectionalAndVerticalVelocityWithoutSlowTimer() {
        Fly fly = new Fly();
        fly.setMode(Mode.VANILLA);
        assertEquals(1.0F, fly.timerMultiplier(), EPS);

        Input forwardJump = new Input(true, false, false, false, true, false, true);
        Vec3 upForward = Fly.computeVanillaMotion(0.0F, forwardJump, 1.5, 0.7);
        assertEquals(0.0, upForward.x, EPS);
        assertEquals(0.7, upForward.y, EPS);
        assertEquals(1.5, upForward.z, EPS);

        Input idleDescend = new Input(false, false, false, false, false, true, false);
        Vec3 down = Fly.computeVanillaMotion(0.0F, idleDescend, 1.5, 0.7);
        assertEquals(0.0, down.x, EPS);
        assertEquals(-0.7, down.y, EPS);
        assertEquals(0.0, down.z, EPS);
    }
}
