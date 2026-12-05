package com.mentalfrostbyte.jello.module.impl.movement;

import com.mentalfrostbyte.jello.event.EventTarget;
import com.mentalfrostbyte.jello.event.impl.game.EventLoadWorld;
import com.mentalfrostbyte.jello.event.impl.game.EventTick;
import com.mentalfrostbyte.jello.event.impl.game.network.EventReceivePacket;
import com.mentalfrostbyte.jello.event.impl.player.movement.EventMove;
import com.mentalfrostbyte.jello.event.impl.player.movement.EventMovementInput;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import com.mentalfrostbyte.jello.setting.EnumSetting;
import com.mentalfrostbyte.jello.setting.NumberSetting;
import java.util.List;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Flight module featuring {@link Mode#GRIM_BOAT} (GrimAC boat hard-collision uncertainty + setback launch)
 * alongside {@link Mode#VANILLA} motion flight.
 *
 * <p>How {@link Mode#GRIM_BOAT} exploits GrimAC's prediction engine:</p>
 * <ol>
 *     <li>While riding a boat, enabling {@code Fly} sends sneak input so the server dismounts the player
 *     ({@code entity != riding} activates {@code UncertaintyHandler#regularHardCollision}).</li>
 *     <li>While the player's start-of-tick bounding box is within {@code 0.5} blocks of the boat's bounding box
 *     ({@code lastHardCollidingLerpingEntity = 0}) and for {@code 3} ticks after leaving that {@code 0.5}-block
 *     shell ({@code lastInstance = 1, 2, 3}), GrimAC's {@code UncertaintyHandler#reduceOffset} grants
 *     {@code 1.2} blocks/tick of direct offset reduction while {@code PredictionEngine} accumulates
 *     {@code +0.10} boat + {@code +0.08} entity-collision velocity per tick into {@code player.clientVelocity}
 *     and {@code SetbackTeleportUtil#lastKnownGoodPosition}.</li>
 *     <li>Running at a low client timer during those ticks makes the player visually glide slowly forward and
 *     upward on screen.</li>
 *     <li>On the {@code 3 + 1}th tick outside {@code 0.5} blocks ({@code lastInstance = 4}), {@code reduceOffset}
 *     and {@code box.expandToAbsoluteCoordinates(0, 0, 0)} both expire simultaneously; sending one more upward
 *     tick triggers {@code SetbackTeleportUtil#executeViolationSetback()}, which extrapolates forward along the
 *     accumulated trajectory ({@code P_3 + clientVel}) and dispatches {@code ClientboundSetEntityMotionPacket}
 *     to launch the player forward at full speed.</li>
 * </ol>
 */
public class Fly extends Module {

    static final double PLAYER_HALF_WIDTH = 0.3;
    static final double PLAYER_HEIGHT = 1.8;
    /** Kept 0.02 inside Grim's 0.5m box to absorb 0.03 / boat interpolation rounding. */
    static final double HARD_COLLISION_MARGIN = 0.48;
    static final int EXEMPT_OUTSIDE_TICKS = 3;
    static final int TRIGGER_OUTSIDE_TICK = EXEMPT_OUTSIDE_TICKS + 1;

    private static final double AIR_DRAG_XZ = 0.91;
    private static final double AIR_GRAVITY = 0.08;
    private static final double AIR_DRAG_Y = 0.98;
    private static final long SETBACK_VELOCITY_GUARD_MS = 1200L;
    private static final int POST_LAUNCH_AUTO_DISABLE_TICKS = 6;

    private static volatile long acceptSetbackVelocityUntilMs;

    public enum Mode {
        GRIM_BOAT,
        VANILLA
    }

    enum Phase {
        WAITING_FOR_BOAT,
        DISMOUNTING,
        FLYING,
        LAUNCHED
    }

    private final EnumSetting<Mode> mode = this.register(new EnumSetting<>("Mode",
            "GrimBoat uses Grim's 0.5m + 3-tick 1.2b/t boat exemption and 4th-tick setback launch; Vanilla sets raw flight velocity.",
            Mode.GRIM_BOAT));

    private final NumberSetting chargeTimer = this.register(new NumberSetting("Charge Timer",
            "Client tick speed while gliding through the 0.5m boat zone and 3 exempt ticks so movement looks slow before launching.",
            0.20F, 0.10F, 1.00F, 0.05F));

    private final NumberSetting zoneChargeTicks = this.register(new NumberSetting("Zone Charge Ticks",
            "Slow forward-upward ticks spent inside the boat's 0.5m zone to build Grim clientVelocity before bursting out.",
            4.0F, 1.0F, 8.0F, 1.0F));

    private final NumberSetting offsetMargin = this.register(new NumberSetting("Offset Margin",
            "Movement offset per tick during the 1.2 blocks/tick Grim boat exemption window (keep below 1.20).",
            1.12F, 0.60F, 1.19F, 0.01F));

    private final NumberSetting ascendAngle = this.register(new NumberSetting("Ascend Angle",
            "Upward trajectory pitch in degrees during the 3 exempt burst ticks.",
            18.0F, 5.0F, 45.0F, 1.0F));

    private final BooleanSetting autoDisable = this.register(new BooleanSetting("Auto Disable",
            "Automatically disables Fly once the 4th-tick Grim setback launch fires.",
            true));

    private final NumberSetting horizontalSpeed = this.register(new NumberSetting("Speed",
            "Horizontal flight speed in blocks per tick.",
            1.00F, 0.10F, 5.00F, 0.05F));

    private final NumberSetting verticalSpeed = this.register(new NumberSetting("Vertical Speed",
            "Vertical ascent and descent speed in blocks per tick.",
            0.60F, 0.10F, 3.00F, 0.05F));

    private final GrimBoatSession session = new GrimBoatSession();
    private @Nullable Entity trackedBoat;

    public Fly() {
        super(ModuleCategory.MOVEMENT, "Fly",
                "Flies using Grim's boat hard-collision exemption + 4th-tick setback launch, or Vanilla motion.");
        this.chargeTimer.visibleWhen(() -> this.mode.is(Mode.GRIM_BOAT));
        this.zoneChargeTicks.visibleWhen(() -> this.mode.is(Mode.GRIM_BOAT));
        this.offsetMargin.visibleWhen(() -> this.mode.is(Mode.GRIM_BOAT));
        this.ascendAngle.visibleWhen(() -> this.mode.is(Mode.GRIM_BOAT));
        this.autoDisable.visibleWhen(() -> this.mode.is(Mode.GRIM_BOAT));
        this.horizontalSpeed.visibleWhen(() -> this.mode.is(Mode.VANILLA));
        this.verticalSpeed.visibleWhen(() -> this.mode.is(Mode.VANILLA));
    }

    /**
     * True briefly while {@link Mode#GRIM_BOAT} is expecting GrimAC's forward setback
     * {@code ClientboundSetEntityMotionPacket}, so {@code Velocity} does not cancel the launch impulse.
     */
    public static boolean isAcceptingSetbackVelocity() {
        return isAcceptingSetbackVelocity(System.currentTimeMillis());
    }

    static boolean isAcceptingSetbackVelocity(final long nowMs) {
        return nowMs < acceptSetbackVelocityUntilMs;
    }

    static void markAcceptingSetbackVelocity(final long nowMs) {
        acceptSetbackVelocityUntilMs = nowMs + SETBACK_VELOCITY_GUARD_MS;
    }

    static void clearAcceptingSetbackVelocityForTest() {
        acceptSetbackVelocityUntilMs = 0L;
    }

    public float timerMultiplier() {
        if (!this.mode.is(Mode.GRIM_BOAT)) {
            return 1.0F;
        }
        return this.session.shouldUseChargeTimer() ? Math.clamp(this.chargeTimer.get(), 0.10F, 1.00F) : 1.0F;
    }

    @Override
    protected void onEnable() {
        this.trackedBoat = null;
        this.session.reset();
        LocalPlayer player = mc == null ? null : mc.player;
        if (player != null && this.mode.is(Mode.GRIM_BOAT)) {
            this.tryAcquireBoat(player);
        }
    }

    @Override
    protected void onDisable() {
        LocalPlayer player = mc == null ? null : mc.player;
        boolean hadAccumulatedVelocity = this.mode.is(Mode.GRIM_BOAT) && this.session.hasAccumulatedMomentum();
        this.trackedBoat = null;
        this.session.reset();
        if (hadAccumulatedVelocity && player != null && !player.isPassenger()) {
            // Stop horizontal motion locally so once Grim's 3-tick hard-collision window expires,
            // Grim's accumulated clientVelocity (> 0.1 offset) pulls and launches the player forward!
            markAcceptingSetbackVelocity(System.currentTimeMillis());
            Vec3 current = player.getDeltaMovement();
            player.setDeltaMovement(0.0, Math.min(current.y, 0.24), 0.0);
        }
    }

    @EventTarget
    public void onLoadWorld(final EventLoadWorld event) {
        this.trackedBoat = null;
        this.session.reset();
        if (event.getLevel() == null) {
            this.setEnabled(false);
        }
    }

    @EventTarget
    public void onTick(final EventTick event) {
        if (!event.isPost() || !this.mode.is(Mode.GRIM_BOAT)) {
            return;
        }
        if (this.session.tickPostAndCheckAutoDisable(this.autoDisable.get())) {
            this.setEnabled(false);
        }
    }

    @EventTarget
    public void onMovementInput(final EventMovementInput event) {
        LocalPlayer player = mc == null ? null : mc.player;
        if (player == null || !this.mode.is(Mode.GRIM_BOAT)) {
            return;
        }

        this.tryAcquireBoat(player);
        Phase phase = this.session.phase();
        if (phase == Phase.DISMOUNTING && player.isPassenger()) {
            event.setShift(true);
            event.setJump(false);
        } else if (phase == Phase.FLYING && !player.isPassenger()) {
            event.setShift(false);
            event.setJump(false);
            event.setForward(1.0F);
            event.setStrafe(0.0F);
            event.setSprint(true);
        }
    }

    @EventTarget
    public void onMove(final EventMove event) {
        if (event.getMoverType() != MoverType.SELF) {
            return;
        }
        LocalPlayer player = mc == null ? null : mc.player;
        if (player == null || player.isPassenger()) {
            return;
        }

        if (this.mode.is(Mode.VANILLA)) {
            Vec3 vanillaDelta = computeVanillaMotion(
                    player.getYRot(),
                    player.input.keyPresses,
                    this.horizontalSpeed.get(),
                    this.verticalSpeed.get());
            event.setDelta(vanillaDelta);
            player.setDeltaMovement(vanillaDelta);
            player.resetFallDistance();
            return;
        }

        this.tryAcquireBoat(player);
        if (this.session.phase() == Phase.DISMOUNTING) {
            this.session.onDismounted(player.getYRot());
        }
        if (this.session.phase() != Phase.FLYING) {
            return;
        }

        AABB liveBoatBox = this.resolveLiveBoatBox(player);
        Vec3 step = this.session.nextMoveStep(
                player.position(),
                player.getYRot(),
                liveBoatBox,
                Math.round(this.zoneChargeTicks.get()),
                this.offsetMargin.get(),
                this.ascendAngle.get(),
                System.currentTimeMillis());
        if (step != null) {
            event.setDelta(step);
            player.setDeltaMovement(step);
            player.resetFallDistance();
        }
    }

    @EventTarget
    public void onReceivePacket(final EventReceivePacket event) {
        if (event.isCancelled() || !this.mode.is(Mode.GRIM_BOAT)) {
            return;
        }
        this.inspectInboundPacket(event.getPacket(), System.currentTimeMillis());
    }

    void inspectInboundPacket(final @Nullable Packet<?> packet, final long nowMs) {
        if (packet == null) {
            return;
        }
        if (packet instanceof BundlePacket<?> bundle) {
            for (Packet<?> sub : bundle.subPackets()) {
                this.inspectInboundPacket(sub, nowMs);
            }
            return;
        }
        if (packet instanceof ClientboundPlayerPositionPacket) {
            if (this.session.onServerTeleport(nowMs) && this.autoDisable.get() && mc != null) {
                Runnable disableTask = () -> {
                    if (this.isEnabled()) {
                        this.setEnabled(false);
                    }
                };
                if (mc.isSameThread()) {
                    disableTask.run();
                } else {
                    mc.execute(disableTask);
                }
            }
        }
    }

    private void tryAcquireBoat(final LocalPlayer player) {
        Phase current = this.session.phase();
        if (current != Phase.WAITING_FOR_BOAT) {
            if (current == Phase.DISMOUNTING && !player.isPassenger()) {
                this.session.onDismounted(player.getYRot());
            }
            return;
        }

        Entity vehicle = player.getVehicle();
        if (isHardCollisionEntity(vehicle)) {
            this.trackedBoat = vehicle;
            this.session.onRidingBoat(vehicle.getBoundingBox(), player.getYRot());
            return;
        }

        if (mc.level == null) {
            return;
        }
        List<Entity> nearby = mc.level.getEntities(
                player,
                player.getBoundingBox().inflate(HARD_COLLISION_MARGIN),
                Fly::isHardCollisionEntity);
        if (!nearby.isEmpty()) {
            Entity closest = nearby.getFirst();
            this.trackedBoat = closest;
            this.session.onStandingNearBoat(closest.getBoundingBox(), player.getYRot());
        }
    }

    private @Nullable AABB resolveLiveBoatBox(final LocalPlayer player) {
        Entity boat = this.trackedBoat;
        if (boat != null && !boat.isRemoved() && boat.level() == player.level()) {
            return boat.getBoundingBox();
        }
        return null;
    }

    static boolean isHardCollisionEntity(final @Nullable Entity entity) {
        return entity instanceof AbstractBoat || entity instanceof Shulker || entity instanceof HappyGhast;
    }

    static boolean isWithinHardCollisionZone(final Vec3 playerFeetPos, final AABB entityBox, final double margin) {
        AABB expandedPlayerBox = new AABB(
                playerFeetPos.x - PLAYER_HALF_WIDTH - margin,
                playerFeetPos.y - margin,
                playerFeetPos.z - PLAYER_HALF_WIDTH - margin,
                playerFeetPos.x + PLAYER_HALF_WIDTH + margin,
                playerFeetPos.y + PLAYER_HEIGHT + margin,
                playerFeetPos.z + PLAYER_HALF_WIDTH + margin);
        return expandedPlayerBox.intersects(entityBox);
    }

    static Vec3 computeVanillaMotion(
            final float facingYaw,
            final Input input,
            final double horizSpeed,
            final double vertSpeed
    ) {
        Vec3 horizontal = Speed.withStrafe(Vec3.ZERO, horizSpeed, facingYaw, input);
        double vy = 0.0;
        if (input.jump() && !input.shift()) {
            vy = vertSpeed;
        } else if (input.shift() && !input.jump()) {
            vy = -vertSpeed;
        }
        return new Vec3(horizontal.x, vy, horizontal.z);
    }

    // Package-private hooks & state machine for deterministic unit testing

    GrimBoatSession sessionForTest() {
        return this.session;
    }

    Mode getMode() {
        return this.mode.get();
    }

    void setMode(final Mode mode) {
        this.mode.set(mode);
    }

    void setChargeTimer(final float value) {
        this.chargeTimer.set(value);
    }

    void setZoneChargeTicks(final int ticks) {
        this.zoneChargeTicks.set((float) ticks);
    }

    void setOffsetMargin(final float margin) {
        this.offsetMargin.set(margin);
    }

    void setAscendAngle(final float degrees) {
        this.ascendAngle.set(degrees);
    }

    void setAutoDisable(final boolean enabled) {
        this.autoDisable.set(enabled);
    }

    static final class GrimBoatSession {

        private Phase phase = Phase.WAITING_FOR_BOAT;
        private @Nullable AABB lastBoatBox;
        private float lockedYaw;
        private int inZoneTicks;
        private int outsideTicks;
        private int totalFlightTicks;
        private int launchedTicks;
        private Vec3 estimatedGrimVel = Vec3.ZERO;

        synchronized void reset() {
            this.phase = Phase.WAITING_FOR_BOAT;
            this.lastBoatBox = null;
            this.lockedYaw = 0.0F;
            this.inZoneTicks = 0;
            this.outsideTicks = 0;
            this.totalFlightTicks = 0;
            this.launchedTicks = 0;
            this.estimatedGrimVel = Vec3.ZERO;
        }

        synchronized Phase phase() {
            return this.phase;
        }

        synchronized int inZoneTicks() {
            return this.inZoneTicks;
        }

        synchronized int outsideTicks() {
            return this.outsideTicks;
        }

        synchronized Vec3 estimatedGrimVel() {
            return this.estimatedGrimVel;
        }

        synchronized boolean shouldUseChargeTimer() {
            return this.phase == Phase.DISMOUNTING || this.phase == Phase.FLYING;
        }

        synchronized boolean hasAccumulatedMomentum() {
            return this.phase == Phase.FLYING && this.totalFlightTicks > 0;
        }

        synchronized void onRidingBoat(final AABB boatBox, final float initialYaw) {
            this.phase = Phase.DISMOUNTING;
            this.lastBoatBox = boatBox;
            this.lockedYaw = initialYaw;
            this.inZoneTicks = 0;
            this.outsideTicks = 0;
            this.totalFlightTicks = 0;
            this.launchedTicks = 0;
            this.estimatedGrimVel = Vec3.ZERO;
        }

        synchronized void onStandingNearBoat(final AABB boatBox, final float initialYaw) {
            this.phase = Phase.FLYING;
            this.lastBoatBox = boatBox;
            this.lockedYaw = initialYaw;
            this.inZoneTicks = 0;
            this.outsideTicks = 0;
            this.totalFlightTicks = 0;
            this.launchedTicks = 0;
            this.estimatedGrimVel = Vec3.ZERO;
        }

        synchronized void onDismounted(final float currentYaw) {
            if (this.phase == Phase.DISMOUNTING) {
                this.phase = Phase.FLYING;
                this.lockedYaw = currentYaw;
                this.inZoneTicks = 0;
                this.outsideTicks = 0;
                this.totalFlightTicks = 0;
                this.estimatedGrimVel = Vec3.ZERO;
            }
        }

        /**
         * Handles an incoming {@link ClientboundPlayerPositionPacket}.
         *
         * @return {@code true} if this teleport is GrimAC's forward setback launch (ready to auto-disable).
         */
        synchronized boolean onServerTeleport(final long nowMs) {
            if (this.phase == Phase.LAUNCHED) {
                markAcceptingSetbackVelocity(nowMs);
                return true;
            }
            if (this.phase == Phase.FLYING && this.outsideTicks >= EXEMPT_OUTSIDE_TICKS) {
                this.phase = Phase.LAUNCHED;
                this.launchedTicks = 0;
                markAcceptingSetbackVelocity(nowMs);
                return true;
            }
            if (this.phase == Phase.DISMOUNTING || (this.phase == Phase.FLYING && this.outsideTicks == 0)) {
                // Server's normal dismount teleport right beside the boat: reset velocity tracking cleanly.
                this.inZoneTicks = 0;
                this.outsideTicks = 0;
                this.totalFlightTicks = 0;
                this.estimatedGrimVel = Vec3.ZERO;
            }
            return false;
        }

        synchronized boolean tickPostAndCheckAutoDisable(final boolean autoDisableEnabled) {
            if (this.phase != Phase.LAUNCHED || !autoDisableEnabled) {
                return false;
            }
            this.launchedTicks++;
            return this.launchedTicks >= POST_LAUNCH_AUTO_DISABLE_TICKS;
        }

        synchronized @Nullable Vec3 nextMoveStep(
                final Vec3 currentPos,
                final float currentYaw,
                final @Nullable AABB liveBoatBox,
                final int zoneChargeTarget,
                final double offsetMargin,
                final double ascendDegrees,
                final long nowMs
        ) {
            if (this.phase != Phase.FLYING) {
                return null;
            }
            if (liveBoatBox != null) {
                this.lastBoatBox = liveBoatBox;
            }
            if (this.totalFlightTicks == 0) {
                this.lockedYaw = currentYaw;
            } else {
                // Allow gentle steering while keeping trajectory coherent with Grim's accumulated clientVelocity.
                this.lockedYaw = currentYaw;
            }

            boolean inZone = this.lastBoatBox != null
                    && isWithinHardCollisionZone(currentPos, this.lastBoatBox, HARD_COLLISION_MARGIN);
            if (inZone) {
                this.outsideTicks = 0;
                this.inZoneTicks++;
            } else {
                this.outsideTicks++;
            }

            Vec3 startVel = this.totalFlightTicks == 0
                    ? Vec3.ZERO
                    : new Vec3(
                            this.estimatedGrimVel.x * AIR_DRAG_XZ,
                            (this.estimatedGrimVel.y - AIR_GRAVITY) * AIR_DRAG_Y,
                            this.estimatedGrimVel.z * AIR_DRAG_XZ);
            this.totalFlightTicks++;

            // 4th tick outside the 0.5m zone ("飞完3ticks后再飞1tick"):
            // Both reduceOffset(1.2) and expandToAbsoluteCoordinates(0,0,0) expire on this tick!
            // Sending (0, +0.24, 0) keeps us at P_3 horizontally while forcing offset >= 0.1 so GrimAC
            // teleports us forward to (P_3 + clientVel) and sends ClientboundSetEntityMotionPacket(clientVel).
            if (this.outsideTicks >= TRIGGER_OUTSIDE_TICK) {
                this.phase = Phase.LAUNCHED;
                this.launchedTicks = 0;
                markAcceptingSetbackVelocity(nowMs);
                return new Vec3(0.0, 0.24, 0.0);
            }

            double yawRad = Math.toRadians(this.lockedYaw);
            double fx = -Math.sin(yawRad);
            double fz = Math.cos(yawRad);

            int clampedChargeTicks = Math.max(1, zoneChargeTarget);
            if (inZone && this.inZoneTicks <= clampedChargeTicks) {
                // Slow forward + upward charge inside the 0.5m boat zone: zero offset even before reduceOffset,
                // steadily pumping GrimAC's player.clientVelocity along our trajectory.
                double forwardCarry = Math.max(0.0, startVel.x * fx + startVel.z * fz);
                double nextHoriz = Math.min(0.28, forwardCarry + 0.15);
                double nextY = Math.clamp(startVel.y + 0.095, 0.07, 0.15);
                Vec3 chargeStep = new Vec3(fx * nextHoriz, nextY, fz * nextHoriz);
                this.estimatedGrimVel = chargeStep;
                return chargeStep;
            }

            // Exempt burst ticks (exiting 0.5m + 3 ticks outside 0.5m where reduceOffset subtracts 1.2):
            boolean hasHardCollideVelBonus = this.outsideTicks <= 2;
            double horizGain = hasHardCollideVelBonus ? 0.11 : 0.02;
            double vertGain = hasHardCollideVelBonus ? 0.095 : 0.0;
            Vec3 grimPred = new Vec3(
                    startVel.x + fx * horizGain,
                    startVel.y + vertGain,
                    startVel.z + fz * horizGain);

            double clampedMargin = Math.clamp(offsetMargin, 0.40, 1.19);
            double pitchRad = Math.toRadians(Math.clamp(ascendDegrees, 0.0, 60.0));
            double extraHoriz = clampedMargin * Math.cos(pitchRad);
            double extraY = clampedMargin * Math.sin(pitchRad);

            Vec3 burstStep = new Vec3(
                    grimPred.x + fx * extraHoriz,
                    grimPred.y + extraY,
                    grimPred.z + fz * extraHoriz);
            this.estimatedGrimVel = grimPred;
            return burstStep;
        }
    }
}
