package com.mentalfrostbyte.jello.module.impl.combat;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.event.EventPriority;
import com.mentalfrostbyte.jello.event.EventTarget;
import com.mentalfrostbyte.jello.event.impl.game.EventLoadWorld;
import com.mentalfrostbyte.jello.event.impl.game.EventTick;
import com.mentalfrostbyte.jello.event.impl.game.network.EventSendPacket;
import com.mentalfrostbyte.jello.event.impl.player.EventAttack;
import com.mentalfrostbyte.jello.event.impl.player.EventStopUsingItem;
import com.mentalfrostbyte.jello.event.impl.player.movement.EventMotion;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.impl.combat.aimassist.AimSteering;
import com.mentalfrostbyte.jello.module.impl.combat.aimassist.AimSteering.Turn;
import com.mentalfrostbyte.jello.module.impl.combat.aimassist.AimStyleModel;
import com.mentalfrostbyte.jello.module.impl.player.AutoPearl;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import com.mentalfrostbyte.jello.setting.ColorSetting;
import com.mentalfrostbyte.jello.setting.EnumSetting;
import com.mentalfrostbyte.jello.setting.NumberSetting;
import com.mentalfrostbyte.jello.setting.TextSetting;
import com.mentalfrostbyte.jello.util.math.HitboxAperture;
import com.mentalfrostbyte.jello.util.math.HitboxAperture.Selection;
import com.mentalfrostbyte.jello.util.math.Rotations;
import com.mentalfrostbyte.jello.util.math.Rotations.Rotation;
import com.mentalfrostbyte.jello.util.movement.MovementCorrection;
import com.mentalfrostbyte.jello.util.movement.MovementCorrector;
import com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import java.util.Comparator;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Attacks the nearest enemy in reach, turning to face it.
 *
 * <p>Written for this client, not ported: it hangs off the client's own events - the tick, the movement report
 * ({@link EventMotion}) and the outgoing packets - and attacks through the same {@code MultiPlayerGameMode.attack} a click goes through, so {@code EventAttack}
 * listeners such as Criticals and SuperKnockback work with it.</p>
 *
 * <p>Each tick, at its start, it picks a target, works out this tick's look direction through any unobstructed hitbox
 * aperture (stairs, slabs, fences or ledges, honouring {@code Hit Position} first and falling back to open gaps when
 * blocked), and - if that look meets the target within reach and an attack is due - attacks, all before the tick's
 * movement report. That is the order a vanilla click keeps: the attack goes out first and the look it was aimed with
 * follows in the same tick's movement packet. Which entities are eligible comes from the shared {@link Target} module.
 * With {@code Silent} the look is only reported to the server; the camera stays with the player, and the walking is
 * kept in step with the reported look by the {@link MovementCorrector} (the {@code Movement Corrector} setting).</p>
 *
 * <p>The rotation and AutoBlock modes span both sides of the line an anticheat draws, for {@code SelfDetection} to be
 * tested with; which of them GrimAC flags, and why, is in {@code SELFCHECK_PORTING.md}. {@code Claude1}, {@code Claude2}
 * and {@code Claude3} (a {@link MovementCorrection}) are experimental modes named after their author for now.</p>
 */
public class KillAura extends Module {

    /** How the target is chosen among those in reach. */
    public enum Priority {
        DISTANCE,
        ANGLE,
        HEALTH
    }

    /** When an attack is due: Auto always obeys the click rate and, on 1.9+, also waits for a full cooldown. */
    public enum Timing {
        AUTO,
        COOLDOWN,
        CPS
    }

    /** Which click scheduler supplies the CPS gate. */
    public enum CpsMode {
        NORMAL,
        SOL,
        ASTRA
    }

    public enum RotationMode {
        /** Never turns; attacks what the player happens to be looking at, or - with Ray Trace off - anything in reach. */
        NONE,
        /** Faces the selected aim point at once, keeping the yaw continuous. */
        SNAP,
        /** Faces the selected aim point at once with atan2's yaw as it comes, wrapped to -180..180. */
        WRAPPED,
        /** Turns towards the selected aim point by at most {@code Turn Speed} a tick. */
        SMOOTH,
        /** Experimental: eases towards the selected aim point in whole mouse steps. */
        CLAUDE1,
        /** Reuses the locally trained AimAssist model, with Smooth as the untrained fallback. */
        LORA,
        /** Turns the real camera and records timed practice hits alongside manual clicks. */
        VISIBLE_TEST;

        @Override
        public String toString() {
            return this == LORA ? "LoRA" : this.name();
        }
    }

    /** Which vertical band of the hitbox to aim at first; falls back to any exposed aperture when blocked or beyond reach. */
    public enum HitPosition {
        BEST,
        HEAD,
        BODY,
        FEET;

        HitboxAperture.Zone toZone() {
            return switch (this) {
                case BEST -> HitboxAperture.Zone.BEST;
                case HEAD -> HitboxAperture.Zone.HEAD;
                case BODY -> HitboxAperture.Zone.BODY;
                case FEET -> HitboxAperture.Zone.FEET;
            };
        }
    }

    public enum AutoBlock {
        NONE,
        /** Keeps the block up and attacks through it. */
        HOLD,
        /** Lowers the block, attacks and raises it again, all in one tick. */
        SAME_TICK,
        /** Experimental: lowers the block one tick, attacks and raises it the next, as a block-hitting player does. */
        CLAUDE2
    }

    public enum MovementCorrectorMode {
        /** Follows the currently selected Mode on the MovementCorrector module. */
        MOVCOR,
        OFF,
        STRICT,
        SILENT,
        CLAUDE3;

        MovementCorrection resolve(final MovementCorrector corrector) {
            return this == MOVCOR ? corrector.mode() : MovementCorrection.valueOf(this.name());
        }

        @Override
        public String toString() {
            return this == MOVCOR ? "MovCor" : this.name();
        }
    }

    private final NumberSetting range = this.register(new NumberSetting("Range",
            "How far away a target can be hit, in blocks. Vanilla's reach is 3.", 3.0F, 1.0F, 6.0F, 0.05F));

    private final NumberSetting aimRange = this.register(new NumberSetting("Aim Range",
            "How far away it starts turning to a target, in blocks.", 4.0F, 1.0F, 8.0F, 0.1F));

    private final EnumSetting<Priority> priority = this.register(new EnumSetting<>("Priority",
            "Which target to pick: the nearest, the one closest to where you look, or the weakest.", Priority.DISTANCE));

    private final EnumSetting<Timing> timing = this.register(new EnumSetting<>("Timing",
            "Auto always obeys Min/Max CPS; on 1.9+ it also waits for the attack cooldown.", Timing.AUTO));

    private final NumberSetting minCps = this.register(new NumberSetting("Min CPS",
            "The slow end of the base click-rate range. Sol and Astra pauses can make individual intervals slower.", 8.0F, 1.0F, 20.0F, 1.0F));

    private final NumberSetting maxCps = this.register(new NumberSetting("Max CPS",
            "The fast end of the base range. Sol caps each interval; Astra caps clicks in a rolling second.", 12.0F, 1.0F, 20.0F, 1.0F));

    private final EnumSetting<CpsMode> cpsMode = this.register(new EnumSetting<>("CPS Mode",
            "Normal uses a tick budget. Sol uses millisecond delays. Astra varies the pace with occasional pauses.",
            CpsMode.NORMAL));

    private final NumberSetting randomMs = this.register(new NumberSetting("Random MS",
            "Sol: adds 0..N ms of independent random delay to each scheduled click.", 18.0F, 0.0F, 120.0F, 1.0F));

    private final NumberSetting jitterMs = this.register(new NumberSetting("Jitter MS",
            "Sol: maximum remembered timing drift. The drift moves gradually between clicks instead of resetting.", 8.0F, 0.0F, 60.0F, 1.0F));

    private final NumberSetting pauseChance = this.register(new NumberSetting("Pause Chance",
            "Sol: percent chance that a scheduled click receives an extra pause.", 3.0F, 0.0F, 30.0F, 0.5F));

    private final NumberSetting pauseMin = this.register(new NumberSetting("Pause Min",
            "Sol: shortest extra pause in milliseconds.", 60.0F, 0.0F, 500.0F, 5.0F));

    private final NumberSetting pauseMax = this.register(new NumberSetting("Pause Max",
            "Sol: longest extra pause in milliseconds.", 140.0F, 0.0F, 1000.0F, 5.0F));

    private final EnumSetting<RotationMode> rotationMode = this.register(new EnumSetting<>("Rotation",
            "How it turns to the target. LoRA uses AimAssist's local training; Claude1 is experimental. "
                    + "Visible Test automatically hits the local FakePlayer or CCBlueX Aim2 dummy and logs in logs/rotation-test.",
            RotationMode.SNAP));

    private final NumberSetting turnSpeed = this.register(new NumberSetting("Turn Speed",
            "Smooth and LoRA: the most it turns in a tick, in degrees.", 40.0F, 1.0F, 180.0F, 1.0F));

    private final NumberSetting randomness = this.register(new NumberSetting("Randomness",
            "LoRA: smooth variation based on AimAssist's learned movement residual, in percent.", 15.0F, 0.0F, 100.0F, 5.0F));

    private final TextSetting training = this.register(new TextSetting("Training",
            "Open the shared AimAssist training. Untrained LoRA uses Smooth until all scenarios have enough samples.", "Open training"));

    private final EnumSetting<HitPosition> hitPosition = this.register(new EnumSetting<>("Hit Position",
            "Where on the target to aim first; falls back to any open gap when that part is blocked or out of reach.",
            HitPosition.BEST));

    private final BooleanSetting silent = this.register(new BooleanSetting("Silent",
            "Turns only what the server is told; your camera stays where you point it.", true));

    static final int CORRECTOR_PRIORITY = 10;

    private final EnumSetting<MovementCorrectorMode> movementCorrector = this.register(new EnumSetting<>("Movement Corrector",
            "Silent look: how the walking is kept to the facing the server is told. MovCor follows the MovementCorrector "
                    + "module's Mode; Strict, Silent, Claude3 and Off keep their old per-aura behaviour.",
            MovementCorrectorMode.MOVCOR));

    private final BooleanSetting rayTrace = this.register(new BooleanSetting("Ray Trace",
            "Only hits when the look direction actually meets the target.", true));

    private final BooleanSetting throughWalls = this.register(new BooleanSetting("Through Walls",
            "Ray Trace: also hits through blocks.", false));

    private final EnumSetting<AutoBlock> autoBlock = this.register(new EnumSetting<>("AutoBlock",
            "Blocks with a sword (1.8) or an off-hand shield between hits. Claude2 is experimental.", AutoBlock.NONE));

    private final BooleanSetting targetIndicator = this.register(new BooleanSetting("Target Indicator",
            "Modern: marks the currently selected target in the world, including while waiting to attack.", true));

    private final ColorSetting indicatorColor = this.register(new ColorSetting("Indicator Color",
            "Color of the current target's lock-on marker.", 0xFF9DDEFF));

    // Game thread only.
    private final VisibleRotationTest visibleTest = new VisibleRotationTest();
    private @Nullable LivingEntity target;
    /** The look reported this tick, or null to leave the report to vanilla. */
    private @Nullable Rotation rotation;
    private @Nullable Rotation lastLearnedAim, lastLearnedFrom;
    private double learnedNoiseYaw, learnedNoisePitch;
    private int learnedSamples = -1;
    /**
     * The look on the wire and whether an attack still needs its following movement report. The wire record
     * includes teleport confirmations, which vanilla's own last-reported rotation record misses.
     */
    private final AuraAttackCycle attackCycle = new AuraAttackCycle();
    private final HitboxAperture.Scanner aperture = new HitboxAperture.Scanner();
    private @Nullable LivingEntity aimedTarget;
    private @Nullable Vec3 lastAimOffset;
    private boolean lastInPreferredZone;
    private float clickBudget;
    private float cps;
    private long nextSolClickAtMs;
    private float solJitterOffsetMs;
    private final AstraClickScheduler astraClicks = new AstraClickScheduler(ThreadLocalRandom.current());
    private boolean blockingByAura;
    /** Claude2: the block was lowered last tick for an attack this tick. */
    private boolean pendingAttack;
    /** Item interactions this tick still take precedence over lower-priority automated item use. */
    private boolean actedThisTick;
    private @Nullable LocalPlayer activityPlayer;
    private @Nullable ClientLevel activityLevel;

    public KillAura() {
        super(ModuleCategory.COMBAT, "KillAura", "Attacks the nearest enemy in reach, turning to face it.");
        this.cpsMode.onChange(this::resetClickScheduler);
        this.timing.onChange(this::resetClickScheduler);
        this.minCps.onChange(this::resetClickScheduler);
        this.maxCps.onChange(this::resetClickScheduler);
        this.hitPosition.onChange(this::clearAimMemory);
        this.rotationMode.onChange(() -> {
            if (this.isEnabled() && (this.testingVisibility() || this.visibleTest.started())) this.releaseCombat();
        });
        this.minCps.visibleWhen(this::showsCps);
        this.maxCps.visibleWhen(this::showsCps);
        this.cpsMode.visibleWhen(this::showsCps);
        this.randomMs.visibleWhen(this::solSettingsVisible);
        this.jitterMs.visibleWhen(this::solSettingsVisible);
        this.pauseChance.visibleWhen(this::solSettingsVisible);
        this.pauseMin.visibleWhen(() -> this.solSettingsVisible() && this.pauseChance.get() > 0.0F);
        this.pauseMax.visibleWhen(() -> this.solSettingsVisible() && this.pauseChance.get() > 0.0F);
        this.rotationMode.onChange(this::resetLearning);
        this.turnSpeed.visibleWhen(() -> this.rotationMode.is(RotationMode.SMOOTH) || this.rotationMode.is(RotationMode.LORA));
        this.randomness.visibleWhen(() -> this.rotationMode.is(RotationMode.LORA));
        this.training.visibleWhen(() -> this.rotationMode.is(RotationMode.LORA));
        this.hitPosition.visibleWhen(() -> !this.testingVisibility() && !this.rotationMode.is(RotationMode.NONE));
        this.silent.visibleWhen(() -> !this.testingVisibility() && !this.rotationMode.is(RotationMode.NONE));
        this.movementCorrector.visibleWhen(() -> this.silent.isVisible() && this.silent.get());
        this.rayTrace.visibleWhen(() -> !this.testingVisibility());
        this.throughWalls.visibleWhen(() -> !this.testingVisibility() && this.rayTrace.get());
        this.autoBlock.visibleWhen(() -> !this.testingVisibility());
        this.indicatorColor.visibleWhen(this.targetIndicator::get);
    }

    @Override
    protected void onEnable() {
        this.clearActivity();
        this.clearAimMemory();
        this.resetLearning();
        LocalPlayer player = mc.player;
        this.attackCycle.reclaim(player == null ? null : new Rotation(player.getYRot(), player.getXRot()));
        this.rotation = null;
        this.target = null;
        this.resetClickScheduler();
        this.blockingByAura = false;
        this.pendingAttack = false;
    }

    @Override
    protected void onDisable() {
        this.releaseCombat();
    }

    private void releaseCombat() {
        this.visibleTest.close();
        this.clearActivity();
        this.clearAimMemory();
        this.resetLearning();
        LocalPlayer player = mc.player;
        if (player != null && this.blockingByAura && mc.gameMode != null && mc.isInPreMovementTick()) {
            mc.gameMode.releaseUsingItem(player);
        }
        // When toggled off outside the pre-movement tick window, clearing blockingByAura lets
        // Minecraft#handleKeybinds release the item cleanly on the next tick without flagging Post.
        this.blockingByAura = false;
        this.pendingAttack = false;
        this.resetClickScheduler();
        this.rotation = null;
        this.target = null;
        MovementCorrector corrector = MovementCorrector.current();
        MovementCorrection drainMode = this.silent.get() && corrector != null
                ? this.movementCorrector.get().resolve(corrector) : null;
        if (corrector != null) {
            corrector.release(this);
        }
        if (player != null && mc.level != null && player.connection.hasClientLoaded()) {
            // Drain any pending attack report and silent camera handback inside normal EventMotion ticks
            // instead of emitting out-of-tick MovePlayerPacket.Rot packets before/after CLIENT_TICK_END.
            this.attackCycle.drainOnBus(drainMode);
        } else {
            this.attackCycle.reset(null);
        }
    }

    private void clearAimMemory() {
        this.aimedTarget = null;
        this.lastAimOffset = null;
        this.lastInPreferredZone = false;
        this.aperture.clearObstacles();
    }

    public @Nullable LivingEntity getTarget() {
        return this.target;
    }

    public TextSetting getTrainingSetting() {
        return this.training;
    }

    /**
     * True while actually aiming, attacking, blocking or completing a silent-look handback. Merely
     * having the module enabled (or selecting a target with Rotation=None between clicks) is idle.
     * Read after this module's NORMAL-priority EventTick PRE; game thread only.
     */
    public boolean isActivelyWorking() {
        return this.isEnabled() && mc.player != null && mc.level != null && mc.player.isAlive()
                && !mc.player.isSpectator() && this.activityPlayer == mc.player && this.activityLevel == mc.level
                && (this.actedThisTick || this.rotation != null || this.pendingAttack
                    || this.blockingByAura || this.attackCycle.isBusy() || this.visibleTest.tracking());
    }

    private void clearActivity() {
        this.actedThisTick = false;
        this.activityPlayer = null;
        this.activityLevel = null;
    }

    public boolean showsTargetIndicator() {
        return this.targetIndicator.get();
    }

    public int getIndicatorColor() {
        return this.indicatorColor.get() | 0xFF000000;
    }

    /** The silent look supplemental movement packets must preserve, or null to use the player's own look. */
    public @Nullable Rotation getSilentRotation() {
        return this.silent.get() && !AutoPearl.isRescuing() ? this.rotation : null;
    }

    @EventTarget
    public void onLoadWorld(final EventLoadWorld event) {
        if (this.testingVisibility()) {
            this.visibleTest.close();
            this.target = null;
        }
        this.clearActivity();
        this.clearAimMemory();
        this.resetLearning();
        this.attackCycle.reset(null);
        this.astraClicks.reset();
        this.resetClickScheduler();
    }

    @EventTarget(EventPriority.HIGH)
    public void onTick(final EventTick event) {
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        MultiPlayerGameMode gameMode = mc.gameMode;
        if (!event.isPre()) {
            return;
        }
        if (this.activityPlayer != player || this.activityLevel != level) {
            this.clearAimMemory();
            this.resetLearning();
        }
        this.clearActivity();
        if (AutoPearl.isRescuing()) {
            this.releaseCombat();
            return;
        }
        if (player == null || level == null || gameMode == null || !player.isAlive()) {
            this.clearAimMemory();
            this.resetLearning();
            if (this.visibleTest.started()) {
                this.visibleTest.close();
                this.target = null;
            }
            this.resetClickScheduler();
            return;
        }
        this.activityPlayer = player;
        this.activityLevel = level;
        if (this.testingVisibility()) {
            boolean gameplay = this.testHasInput(player);
            if (this.target != null && this.target.level() != level) this.target = null;
            this.target = gameplay ? this.pickTarget(player, level, player.getEyePosition()) : null;
            if (this.target == null) this.resetClickScheduler();
            this.visibleTest.tick(mc, player, level, this.target, this.range.get(), gameplay);
            return;
        }
        // If another listener cancelled the previous tick's report, hold that attack look for this
        // tick's normal movement packet instead of firing an extra mid-tick rotation packet.
        Rotation pendingAttackLook = this.attackCycle.unreportedAttack();
        if (pendingAttackLook != null) {
            this.rotation = pendingAttackLook;
            if (!this.silent.get()) {
                player.setYRot(pendingAttackLook.yaw());
                player.setXRot(pendingAttackLook.pitch());
            }
            this.correctMovement();
            return;
        }
        Rotation lastSent = this.attackCycle.lastSent();
        Rotation from = lastSent != null ? lastSent : new Rotation(player.getYRot(), player.getXRot());
        Vec3 eye = player.getEyePosition();
        LivingEntity nextTarget = mc.gui.screen() == null && !player.isSpectator() ? this.pickTarget(player, level, eye) : null;
        if (nextTarget != this.target) {
            this.resetLearning();
        }
        this.target = nextTarget;

        if (this.target == null) {
            this.clearAimMemory();
            this.resetLearning();
            this.rotation = this.returning(from, new Rotation(player.getYRot(), player.getXRot()));
            this.correctMovement();
            this.lowerBlock(player, gameMode);
            this.pendingAttack = false;
            this.resetClickScheduler();
            return;
        }

        if (this.target != this.aimedTarget) {
            this.clearAimMemory();
            this.aimedTarget = this.target;
        }

        Rotation wanted = this.aimAt(player, level, eye, from, this.target);
        this.rotation = this.step(player, level, eye, from, wanted, this.target);
        if (this.rotation != null && !this.silent.get()) {
            player.setYRot(this.rotation.yaw());
            player.setXRot(this.rotation.pitch());
        }
        this.correctMovement();
        Rotation look = this.rotation != null ? this.rotation : new Rotation(player.getYRot(), player.getXRot());
        Optional<Vec3> hit = this.reach(player, level, eye, look, this.target);
        boolean due = this.tickClick(player);
        this.fight(player, gameMode, this.target, hit, due);
    }

    private boolean testingVisibility() {
        return this.rotationMode.is(RotationMode.VISIBLE_TEST);
    }

    private boolean testHasInput(LocalPlayer player) {
        return player.isAlive() && mc.gameMode != null && !mc.gameMode.isSpectator()
                && mc.gui.screen() == null && mc.gui.overlay() == null && !mc.isPaused() && mc.isWindowActive()
                && mc.mouseHandler.isMouseGrabbed() && mc.getCameraEntity() == player && !player.isSpectator();
    }

    /** Called in the native input phase, after the real key queue has had its turn. */
    public void runVisibleTestInput(int missTime, Supplier<HitResult> refreshPick, Runnable nativeClick) {
        LocalPlayer player = mc.player;
        if (!this.testingVisibility() || player == null || this.target == null || !this.testHasInput(player)
                || !this.visibleTest.claimInput(player, mc.level)) return;
        boolean due = this.tickClick(player);
        boolean cooldown = !due && player.getAttackStrengthScale(0.5F) < 1F
                && (this.timing.is(Timing.COOLDOWN) || this.timing.is(Timing.AUTO) && !legacyCombat());
        String timing = due ? "ready" : cooldown ? "cooldown" : "click_interval";
        if (this.visibleTest.autoClick(player, refreshPick.get(), this.isPracticeDummy(this.target), missTime, timing, nativeClick)) {
            this.actedThisTick = true;
            this.consumeScheduledClick();
        }
    }

    private boolean isPracticeDummy(LivingEntity candidate) {
        Target filter = Target.current();
        if (filter != null && filter.isKnownBot(candidate)) return true;
        var server = mc.getCurrentServer();
        return VisibleRotationTest.namedDummy(candidate.getName().getString(), mc.hasSingleplayerServer(),
                server == null ? null : server.ip);
    }

    /** Brackets only an original attack-key invocation, including a click on a block or a miss. */
    public boolean beginVisibleTestClick(@Nullable HitResult crosshair) {
        return this.testingVisibility() && mc.player != null && this.visibleTest.beginClick(mc.player, crosshair);
    }

    public void endVisibleTestClick() {
        this.visibleTest.endClick();
    }

    @EventTarget(EventPriority.LOWEST)
    public void onTestAttack(final EventAttack event) {
        this.visibleTest.attackEvent(event.getTarget(), event.isCancelled());
    }

    /**
     * A block the aura raised stays up until the aura lowers it, as if the player held the use key: without this the
     * game would lower it again in the same tick, and the server would see it flicker instead of stay.
     */
    @EventTarget
    public void onStopUsing(final EventStopUsingItem event) {
        if (this.blockingByAura && this.target != null && !AutoPearl.isRescuing()) {
            event.cancel();
        }
    }

    /**
     * A silent look is only reported, so the server predicts the walking from it while the client works it out from the
     * camera. Asked for each tick the look is reported, for that tick: the corrector brings the two together.
     */
    private void correctMovement() {
        MovementCorrector corrector = MovementCorrector.current();
        if (corrector != null && this.rotation != null && this.silent.get()) {
            corrector.request(this, this.rotation, this.movementCorrector.get().resolve(corrector), CORRECTOR_PRIORITY);
        }
    }

    @EventTarget
    public void onMotion(final EventMotion event) {
        if (AutoPearl.isRescuing()) return;
        MovementCorrector corrector = MovementCorrector.current();
        if (corrector != null && corrector.active() != null && corrector.active().priority() > CORRECTOR_PRIORITY) {
            return;
        }
        this.attackCycle.motion(event, this.rotation, this.silent.get());
    }

    /**
     * Since 1.19 the use-item packet carries the look it was aimed with, and the server holds it to the tick's movement
     * report; with a silent look that must be the reported one, not the camera's. Every movement packet that carries a
     * look is noted as what the server now holds.
     */
    @EventTarget(EventPriority.LOWEST)
    public void onSend(final EventSendPacket event) {
        if (!mc.isSameThread() || event.isCancelled()) {
            return;
        }
        Rotation reported = this.rotation;
        if (reported != null && this.silent.get() && !AutoPearl.isRescuing() && event.getPacket() instanceof ServerboundUseItemPacket use) {
            event.setPacket(new ServerboundUseItemPacket(use.getHand(), use.getSequence(), reported.yaw(), reported.pitch()));
        } else if (event.getPacket() instanceof ServerboundMovePlayerPacket move) {
            this.attackCycle.reported(move);
        }
    }

    // ------------------------------------------------------------------------------------------------ targets

    private @Nullable LivingEntity pickTarget(final LocalPlayer player, final ClientLevel level, final Vec3 eye) {
        double reach = this.aimRange.get();
        double hitReach = this.range.get();
        // The visible test hides Ray Trace and aims with the real camera, so it never filters on wall cover.
        boolean mustSee = !this.testingVisibility() && this.rayTrace.get() && !this.throughWalls.get();
        // Stay on the current target while it still offers a valid aperture; drop it immediately if fully behind a wall.
        boolean keep = this.target != null && this.valid(player, this.target) && distance(eye, this.target) <= reach
                && (!mustSee || this.aperture.hasVisibleAperture(level, player, this.target, eye, hitReach, reach));
        if (keep && (!this.testingVisibility() || this.isPracticeDummy(this.target))) {
            return this.target;
        }
        Comparator<LivingEntity> order = switch (this.priority.get()) {
            case DISTANCE -> Comparator.comparingDouble(entity -> distance(eye, entity));
            case ANGLE -> Comparator.comparingDouble(entity -> Math.abs(
                    Rotations.continuous(player.getYRot(), Rotations.towards(eye, entity.getBoundingBox().getCenter()).yaw()) - player.getYRot()));
            case HEALTH -> Comparator.comparingDouble(LivingEntity::getHealth);
        };
        if (this.testingVisibility()) {
            order = Comparator.<LivingEntity, Boolean>comparing(entity -> !this.isPracticeDummy(entity)).thenComparing(order);
        }
        LivingEntity best = keep ? this.target : null;
        for (Entity entity : level.entitiesForRendering()) {
            if (entity instanceof LivingEntity living && this.valid(player, living) && distance(eye, living) <= reach
                    && (!mustSee || this.aperture.hasVisibleAperture(level, player, living, eye, hitReach, reach))
                    && (best == null || order.compare(living, best) < 0)) {
                best = living;
            }
        }
        return best;
    }

    private boolean valid(final LocalPlayer player, final LivingEntity entity) {
        Target targets = Target.current();
        return targets != null && targets.accepts(player, entity);
    }

    private static double distance(final Vec3 eye, final Entity entity) {
        return Math.sqrt(entity.getBoundingBox().inflate(entity.getPickRadius()).distanceToSqr(eye));
    }

    // ---------------------------------------------------------------------------------------------- rotations

    private Rotation aimAt(final LocalPlayer player, final ClientLevel level, final Vec3 eye,
                           final Rotation from, final LivingEntity entity) {
        boolean ignoreBlocks = !this.rayTrace.get() || this.throughWalls.get();
        Selection selection = this.aperture.selectInWorld(
                level, player, entity, eye, from,
                this.range.get(), this.aimRange.get(),
                this.hitPosition.get().toZone(),
                this.lastAimOffset, this.lastInPreferredZone,
                ignoreBlocks);
        if (selection != null) {
            this.lastAimOffset = selection.offsetFromCenter();
            this.lastInPreferredZone = selection.inPreferredZone();
            return Rotations.towards(eye, selection.point());
        }
        Vec3 fallback = this.hitPosition.get().toZone().preferredAnchor(eye, entity.getBoundingBox().inflate(entity.getPickRadius()));
        return Rotations.towards(eye, fallback);
    }

    /** This tick's look, stepping from what the server was last told; null when this mode does not turn. */
    private @Nullable Rotation step(final LocalPlayer player, final ClientLevel level, final Vec3 eye,
                                    final Rotation from, final Rotation wanted, final LivingEntity entity) {
        return switch (this.rotationMode.get()) {
            case NONE, VISIBLE_TEST -> null;
            case WRAPPED -> wanted;
            case SNAP -> Rotations.continuous(from, wanted);
            case SMOOTH -> Rotations.limit(from, Rotations.continuous(from, wanted), this.turnSpeed.get(), this.turnSpeed.get());
            case CLAUDE1 -> {
                double mouseStep = Rotations.mouseStep(mc.options.sensitivity().get());
                Rotation continuousWanted = Rotations.continuous(from, wanted);
                Rotation quantized = claude1(from, continuousWanted, mouseStep);
                if (this.rayTrace.get()) {
                    quantized = HitboxAperture.refineQuantized(from, continuousWanted, quantized, mouseStep,
                            candidate -> this.reach(player, level, eye, candidate, entity).isPresent());
                }
                yield quantized;
            }
            case LORA -> {
                double mouseStep = Rotations.mouseStep(mc.options.sensitivity().get());
                Rotation quantized = this.learnedRotation(from, wanted,
                        Client.getInstance().getModuleManager().get(AimAssist.class).getStyleModel(),
                        mouseStep);
                if (this.rayTrace.get()) {
                    Rotation continuousWanted = Rotations.continuous(from, wanted);
                    quantized = HitboxAperture.refineQuantized(from, continuousWanted, quantized, mouseStep,
                            candidate -> this.reach(player, level, eye, candidate, entity).isPresent());
                }
                yield quantized;
            }
        };
    }

    /**
     * With no target, gradual modes ease back to the player's own look and hand the report back to vanilla
     * once they are there. LoRA uses Smooth for this handback after clearing its target-specific history.
     */
    private @Nullable Rotation returning(final Rotation from, final Rotation own) {
        if (this.rotation == null || !this.silent.get()) {
            return null;
        }
        Rotation back = Rotations.continuous(from, own);
        Rotation next = switch (this.rotationMode.get()) {
            case SMOOTH, LORA -> Rotations.limit(from, back, this.turnSpeed.get(), this.turnSpeed.get());
            case CLAUDE1 -> claude1(from, back, Rotations.mouseStep(mc.options.sensitivity().get()));
            default -> null;
        };
        if (next == null || Math.abs(next.yaw() - back.yaw()) < 1.0F && Math.abs(next.pitch() - back.pitch()) < 1.0F) {
            return null;
        }
        return next;
    }

    /** Uses the shared model read-only; prediction and smooth noise history belong to this aura alone. */
    Rotation learnedRotation(final Rotation from, final Rotation wanted, final AimStyleModel model, final double mouseStep) {
        Rotation goal = Rotations.continuous(from, wanted);
        if (!model.isReady()) {
            this.resetLearning();
            return Rotations.limit(from, goal, this.turnSpeed.get(), this.turnSpeed.get());
        }
        int samples = model.sampleCount();
        if (this.learnedSamples != samples) {
            this.resetLearning();
            this.learnedSamples = samples;
        }

        // Training velocities are degrees per second; the aura advances once per 20 Hz game tick.
        double seconds = 1.0 / 20.0;
        double yawError = AimSteering.wrap(goal.yaw() - from.yaw());
        double pitchError = goal.pitch() - from.pitch();
        double targetYawVelocity = this.lastLearnedAim == null ? 0.0
                : AimSteering.wrap(goal.yaw() - this.lastLearnedAim.yaw()) / seconds;
        double targetPitchVelocity = this.lastLearnedAim == null ? 0.0
                : (goal.pitch() - this.lastLearnedAim.pitch()) / seconds;
        double previousYawVelocity = this.lastLearnedFrom == null ? 0.0
                : AimSteering.wrap(from.yaw() - this.lastLearnedFrom.yaw()) / seconds;
        double previousPitchVelocity = this.lastLearnedFrom == null ? 0.0
                : (from.pitch() - this.lastLearnedFrom.pitch()) / seconds;
        AimStyleModel.Velocity prediction = model.predict(new AimStyleModel.Input(
                yawError, pitchError, targetYawVelocity, targetPitchVelocity, previousYawVelocity, previousPitchVelocity));
        AimStyleModel.Velocity deviation = model.residualDeviation();

        double retention = Math.exp(-seconds / 0.12);
        double innovation = Math.sqrt(1.0 - retention * retention);
        ThreadLocalRandom random = ThreadLocalRandom.current();
        this.learnedNoiseYaw = AimSteering.clamp(retention * this.learnedNoiseYaw + innovation * random.nextGaussian(), -2.0, 2.0);
        this.learnedNoisePitch = AimSteering.clamp(retention * this.learnedNoisePitch + innovation * random.nextGaussian(), -2.0, 2.0);
        double variation = this.randomness.get() / 100.0;
        Turn turn = AimSteering.learned(yawError, pitchError,
                prediction.yaw() + this.learnedNoiseYaw * deviation.yaw() * variation,
                prediction.pitch() + this.learnedNoisePitch * deviation.pitch() * variation,
                this.turnSpeed.get() / seconds, seconds);
        this.lastLearnedAim = goal;
        this.lastLearnedFrom = from;
        return Rotations.quantize(from, new Rotation((float)(from.yaw() + turn.yaw()),
                (float)(from.pitch() + turn.pitch())), mouseStep);
    }

    private void resetLearning() {
        this.lastLearnedAim = this.lastLearnedFrom = null;
        this.learnedNoiseYaw = this.learnedNoisePitch = 0.0;
        this.learnedSamples = -1;
    }

    /**
     * Claude1's step: covers 60% of the turn left each tick - at least 3 degrees, at most 55 sideways and 30 up or down -
     * so it starts fast and settles, then rounds the turn to whole mouse steps as a real mouse would have made it.
     */
    static Rotation claude1(final Rotation from, final Rotation to, final double mouseStep) {
        float yaw = ease(to.yaw() - from.yaw(), 55.0F);
        float pitch = ease(to.pitch() - from.pitch(), 30.0F);
        return Rotations.quantize(from, new Rotation(from.yaw() + yaw, from.pitch() + pitch), mouseStep);
    }

    static float ease(final float left, final float max) {
        float abs = Math.abs(left);
        float move = Math.min(abs, Math.max(3.0F, abs * 0.6F));
        return Math.copySign(Math.min(move, max), left);
    }

    // ------------------------------------------------------------------------------------------------ hitting

    /** Where {@code look} from the eye meets the target within Range, or anywhere in Range with Ray Trace off. */
    private Optional<Vec3> reach(final LocalPlayer player, final ClientLevel level, final Vec3 eye, final Rotation look,
                                 final LivingEntity entity) {
        double reach = this.range.get();
        AABB box = entity.getBoundingBox().inflate(entity.getPickRadius());
        if (!this.rayTrace.get()) {
            return distance(eye, entity) <= reach ? Optional.of(box.getCenter()) : Optional.empty();
        }
        Optional<Vec3> hit = Rotations.hit(eye, look, box, reach);
        if (hit.isEmpty() || this.throughWalls.get()) {
            return hit;
        }
        // Match LocalPlayer.pick's OUTLINE block semantics (fences 1.0m, stair/slab notches open) and stop an epsilon
        // before the surface hit so flush floor/wall contact behind the entry face does not masquerade as an obstacle.
        Vec3 stop = eye.lerp(hit.get(), 1.0 - HitboxAperture.EXIT_EPSILON);
        HitResult wall = level.clip(new ClipContext(eye, stop, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        return wall.getType() == HitResult.Type.MISS ? hit : Optional.empty();
    }

    /** Whether an attack is due this tick; a click rate only builds up while there is a target. */
    private boolean tickClick(final LocalPlayer player) {
        Timing selected = this.timing.get();
        boolean cooldownReady = player.getAttackStrengthScale(0.5F) >= 1.0F;
        if (selected == Timing.COOLDOWN) {
            return cooldownReady;
        }

        boolean cpsReady = switch (this.cpsMode.get()) {
            case NORMAL -> this.normalClickReady();
            case SOL -> this.solClickReady(nowMs());
            case ASTRA -> this.astraClicks.ready(nowMs(), this.minCps.get(), this.maxCps.get());
        };
        return timingDue(selected, legacyCombat(), cooldownReady, cpsReady);
    }

    private boolean normalClickReady() {
        this.nextSolClickAtMs = 0L;
        this.solJitterOffsetMs = 0.0F;
        if (this.cps <= 0.0F) {
            this.rollCps();
        }
        this.clickBudget = accrue(this.clickBudget, this.cps);
        return this.clickBudget >= 1.0F;
    }

    private boolean solClickReady(final long nowMs) {
        if (this.nextSolClickAtMs <= 0L) {
            this.scheduleNextSolClick(nowMs);
            return false;
        }
        return nowMs >= this.nextSolClickAtMs;
    }

    /**
     * A tick's worth of clicks added to what is owed. The part of a click left over after an attack is kept, so the
     * rate averages out to {@code cps}; capping the total at one click instead threw it away, which made every rate
     * between 10 and 19 hit at 10 and only 20 hit faster. What is owed is held to one click plus this tick's share, so
     * a long wait with nothing in reach is not paid back as a burst.
     */
    static float accrue(final float budget, final float cps) {
        float perTick = cps / 20.0F;
        return Math.min(budget + perTick, 1.0F + perTick);
    }

    /** What is owed after one click went out. */
    static float spend(final float budget) {
        return Math.max(0.0F, budget - 1.0F);
    }

    /**
     * AUTO keeps the CPS limiter on every protocol. Modern combat adds the vanilla cooldown as a second gate;
     * legacy combat has no attack cooldown, so AUTO is the same timing gate as CPS there.
     */
    static boolean timingDue(final Timing timing, final boolean legacy, final boolean cooldownReady, final boolean cpsReady) {
        return switch (timing) {
            case COOLDOWN -> cooldownReady;
            case CPS -> cpsReady;
            case AUTO -> cpsReady && (legacy || cooldownReady);
        };
    }

    private void rollCps() {
        float low = Math.min(this.minCps.get(), this.maxCps.get());
        float high = Math.max(this.minCps.get(), this.maxCps.get());
        this.cps = low + ThreadLocalRandom.current().nextFloat() * (high - low);
    }

    private boolean showsCps() {
        return !this.timing.is(Timing.COOLDOWN);
    }

    private boolean solSettingsVisible() {
        return this.showsCps() && this.cpsMode.is(CpsMode.SOL);
    }

    /** Sol replaces the tick budget with its own millisecond schedule, whatever the connection is. */
    private boolean useSolScheduler() {
        return this.cpsMode.is(CpsMode.SOL) && this.timing.get() != Timing.COOLDOWN;
    }

    private void scheduleNextSolClick(final long nowMs) {
        this.rollCps();
        ThreadLocalRandom random = ThreadLocalRandom.current();

        float randomDelay = random.nextFloat() * this.randomMs.get();
        float jitterLimit = this.jitterMs.get();
        float jitterStep = (random.nextFloat() * 2.0F - 1.0F) * jitterLimit;
        this.solJitterOffsetMs = Math.max(-jitterLimit, Math.min(jitterLimit, this.solJitterOffsetMs + jitterStep));

        float pauseDelay = 0.0F;
        if (random.nextFloat() * 100.0F < this.pauseChance.get()) {
            float low = Math.min(this.pauseMin.get(), this.pauseMax.get());
            float high = Math.max(this.pauseMin.get(), this.pauseMax.get());
            pauseDelay = low + random.nextFloat() * (high - low);
        }

        float fastestCps = Math.max(this.minCps.get(), this.maxCps.get());
        long interval = solIntervalMs(this.cps, fastestCps, randomDelay, this.solJitterOffsetMs, pauseDelay);
        this.nextSolClickAtMs = nowMs + interval;
    }

    static long solIntervalMs(final float cps, final float fastestCps, final float randomDelayMs,
                              final float jitterOffsetMs, final float pauseDelayMs) {
        double safeCps = Math.max(1.0F, cps);
        double safeFastest = Math.max(1.0F, fastestCps);
        long fastestInterval = (long)Math.ceil(1000.0D / safeFastest);
        long candidate = Math.round(1000.0D / safeCps
                + Math.max(0.0F, randomDelayMs)
                + jitterOffsetMs
                + Math.max(0.0F, pauseDelayMs));
        return Math.max(fastestInterval, candidate);
    }

    private static long nowMs() {
        return System.nanoTime() / 1_000_000L;
    }

    private void resetClickScheduler() {
        this.clickBudget = 0.0F;
        this.cps = 0.0F;
        this.nextSolClickAtMs = 0L;
        this.solJitterOffsetMs = 0.0F;
        this.astraClicks.restart();
        // Do not carry a Claude2 attack reserved under the old timing into the new schedule.
        this.pendingAttack = false;
    }

    /** 1.8 and older: no cooldown, and the swing goes out before the attack. */
    private static boolean legacyCombat() {
        return ProtocolTranslator.getTargetVersion().olderThanOrEqualTo(ProtocolVersion.v1_8);
    }

    private void fight(final LocalPlayer player, final MultiPlayerGameMode gameMode, final LivingEntity entity,
                       final Optional<Vec3> hit, final boolean due) {
        InteractionHand hand = blockingHand(player);
        AutoBlock mode = hand == null ? AutoBlock.NONE : this.autoBlock.get();
        boolean blocking = hand != null && player.isUsingItem() && player.getUsedItemHand() == hand;
        if (player.isUsingItem() && !blocking) {
            // Eating, drawing a bow...: a click does nothing then, so neither does the aura.
            return;
        }
        boolean attack = hit.isPresent() && due;
        switch (mode) {
            case NONE -> {
                if (attack) {
                    this.attack(player, gameMode, entity);
                }
            }
            case HOLD -> {
                if (attack) {
                    this.attack(player, gameMode, entity);
                }
                if (!blocking) {
                    this.raiseBlock(player, gameMode, hand);
                }
            }
            case SAME_TICK -> {
                if (attack) {
                    if (blocking) {
                        this.lowerBlock(player, gameMode);
                    }
                    this.attack(player, gameMode, entity);
                    this.raiseBlock(player, gameMode, hand);
                } else if (!blocking) {
                    this.raiseBlock(player, gameMode, hand);
                }
            }
            case CLAUDE2 -> {
                if (this.pendingAttack) {
                    // Lowered last tick: hit now if it still reaches, then block again the way a right click would.
                    this.pendingAttack = false;
                    if (hit.isPresent()) {
                        this.attack(player, gameMode, entity);
                    }
                    this.raiseBlockByClick(player, gameMode, entity, hit);
                } else if (attack && blocking) {
                    // A player has to let go of the block before a click hits; the hit comes next tick.
                    this.lowerBlock(player, gameMode);
                    this.pendingAttack = true;
                } else if (attack) {
                    this.attack(player, gameMode, entity);
                    this.raiseBlockByClick(player, gameMode, entity, hit);
                } else if (!blocking) {
                    this.raiseBlockByClick(player, gameMode, entity, hit);
                }
            }
        }
    }

    /** A click on the target, the way {@code Minecraft.startAttack} makes one, swing included. */
    private void attack(final LocalPlayer player, final MultiPlayerGameMode gameMode, final LivingEntity entity) {
        this.actedThisTick = true;
        Rotation look = this.rotation != null ? this.rotation : new Rotation(player.getYRot(), player.getXRot());
        boolean legacy = legacyCombat();
        if (legacy) {
            player.swing(InteractionHand.MAIN_HAND);
        }
        gameMode.attack(player, entity);
        // A movement with this look must follow the attack even when its angles did not change. Modern
        // vanilla otherwise suppresses idle reports, leaving server-side ray checks queued until a turn.
        this.attackCycle.attacked(look, this.rotation != null && this.silent.get());
        if (!legacy) {
            player.swing(InteractionHand.MAIN_HAND);
        }
        this.consumeScheduledClick();
    }

    private void consumeScheduledClick() {
        if (this.cpsMode.is(CpsMode.ASTRA) && !this.timing.is(Timing.COOLDOWN)) {
            this.astraClicks.clicked(nowMs(), this.minCps.get(), this.maxCps.get());
            return;
        }
        if (this.useSolScheduler()) {
            // Schedule from the actual click time. A lag spike therefore never turns into a burst of catch-up clicks.
            this.scheduleNextSolClick(nowMs());
            return;
        }

        this.clickBudget = spend(this.clickBudget);
        this.rollCps();
    }

    /** The hand that holds something to block with: a sword on 1.8 (ViaFabricPlus lets it block), else a shield. */
    static @Nullable InteractionHand blockingHand(final LocalPlayer player) {
        for (InteractionHand hand : InteractionHand.values()) {
            if (player.getItemInHand(hand).getUseAnimation() == ItemUseAnimation.BLOCK) {
                return hand;
            }
        }
        return null;
    }

    /**
     * Raises the block straight away with a use-item packet. Whether it went up is read off the player, not the result:
     * on 1.8 a sword's use reports PASS (the stack did not change) although the block is up.
     */
    private void raiseBlock(final LocalPlayer player, final MultiPlayerGameMode gameMode, final InteractionHand hand) {
        this.actedThisTick = true;
        gameMode.useItem(player, hand);
        this.blockingByAura = player.isUsingItem();
    }

    /**
     * Raises the block the way a right click on the target does ({@code Minecraft.startUseItem}): for each hand, first
     * an interaction with the entity under the crosshair, and only if that does nothing, the item.
     */
    private void raiseBlockByClick(final LocalPlayer player, final MultiPlayerGameMode gameMode, final LivingEntity entity,
                                   final Optional<Vec3> hit) {
        if (player.isUsingItem()) {
            return;
        }
        this.actedThisTick = true;
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack held = player.getItemInHand(hand);
            if (hit.isPresent() && player.isWithinEntityInteractionRange(entity, 0.0)
                    && gameMode.interact(player, entity, new EntityHitResult(entity, hit.get()), hand) instanceof InteractionResult.Success) {
                return;
            }
            if (!held.isEmpty() && gameMode.useItem(player, hand) instanceof InteractionResult.Success) {
                break;
            }
        }
        this.blockingByAura = player.isUsingItem();
    }

    private void lowerBlock(final LocalPlayer player, final MultiPlayerGameMode gameMode) {
        if (this.blockingByAura && player.isUsingItem()) {
            this.actedThisTick = true;
            gameMode.releaseUsingItem(player);
        }
        this.blockingByAura = false;
    }
}
