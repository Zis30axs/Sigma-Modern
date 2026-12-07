package com.mentalfrostbyte.jello.module.impl.combat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mentalfrostbyte.jello.module.impl.combat.aimassist.AimStyleModel;
import com.mentalfrostbyte.jello.setting.EnumSetting;
import com.mentalfrostbyte.jello.setting.NumberSetting;
import com.mentalfrostbyte.jello.setting.Setting;
import com.mentalfrostbyte.jello.util.math.HitboxAperture;
import com.mentalfrostbyte.jello.util.math.Rotations;
import com.mentalfrostbyte.jello.util.math.Rotations.Rotation;
import com.mentalfrostbyte.jello.util.movement.MovementCorrection;
import com.mentalfrostbyte.jello.util.movement.MovementCorrector;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class KillAuraTest {

    private static final double STEP = Rotations.mouseStep(0.5);

    /** GrimAC's AimModulo360, as a rule over the yaws a client reports in turn. */
    private static int modulo360Flags(final List<Float> yaws) {
        int flags = 0;
        float lastDelta = 0.0F;
        for (int i = 1; i < yaws.size(); i++) {
            float yaw = yaws.get(i);
            float delta = yaw - yaws.get(i - 1);
            if (yaw < 360 && yaw > -360 && Math.abs(delta) > 320 && Math.abs(lastDelta) < 30) {
                flags++;
            }
            lastDelta = delta;
        }
        return flags;
    }

    /**
     * A target north of the player, stepping from one side of the -180/180 seam to the other and back, and staying a
     * few ticks each time (the rule wants a quiet tick before a snap, as the lab's target gives it).
     */
    private static List<Rotation> acrossTheSeam() {
        Vec3 eye = new Vec3(0.5, 1.62, 0.5);
        List<Rotation> wanted = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            double x = i % 2 == 0 ? 0.15 : 0.85;
            for (int tick = 0; tick < 3; tick++) {
                wanted.add(Rotations.towards(eye, new Vec3(x, 1.0, -2.0)));
            }
        }
        return wanted;
    }

    @Test
    void aWrappedYawSnapsRoundTheSeamAndAContinuousOneDoesNot() {
        List<Float> wrapped = new ArrayList<>(List.of(180.0F));
        List<Float> continuous = new ArrayList<>(List.of(180.0F));
        for (Rotation wanted : acrossTheSeam()) {
            wrapped.add(wanted.yaw());
            continuous.add(Rotations.continuous(continuous.getLast(), wanted.yaw()));
        }
        assertEquals(5, modulo360Flags(wrapped), "atan2's yaw jumps ~344 degrees at each of the five crossings: " + wrapped);
        assertEquals(0, modulo360Flags(continuous), "the same looks kept continuous turn ~16 degrees: " + continuous);
    }

    @Test
    void claude1SettlesInWholeMouseSteps() {
        Rotation at = new Rotation(0.0F, 0.0F);
        Rotation goal = new Rotation(100.0F, 20.0F);
        List<Float> deltas = new ArrayList<>();
        for (int tick = 0; tick < 20; tick++) {
            Rotation next = KillAura.claude1(at, goal, STEP);
            deltas.add(next.yaw() - at.yaw());
            double steps = (next.yaw() - at.yaw()) / STEP;
            assertEquals(Math.round(steps), steps, 1e-3, "tick " + tick + " turned a whole number of mouse steps");
            at = next;
        }
        assertEquals(100.0F, at.yaw(), STEP, "within a mouse step of the goal");
        assertEquals(20.0F, at.pitch(), STEP);
        assertTrue(deltas.get(0) <= 55.0F + STEP && deltas.get(0) > 50.0F, "fast at first, capped at 55: " + deltas.get(0));
        assertTrue(deltas.get(0) > deltas.get(1) && deltas.get(1) > deltas.get(2), "then easing out: " + deltas);
    }

    @Test
    void easeMovesAtLeastThreeDegreesAndAtMostTheCap() {
        assertEquals(3.0F, KillAura.ease(4.0F, 55.0F), 1e-6);
        assertEquals(2.0F, KillAura.ease(2.0F, 55.0F), 1e-6, "never past the goal");
        assertEquals(-30.0F, KillAura.ease(-90.0F, 30.0F), 1e-6);
        assertEquals(12.0F, KillAura.ease(20.0F, 55.0F), 1e-6, "60% of what is left");
    }

    @Test
    void incompleteTrainingUsesTheExistingSmoothRotation() {
        KillAura aura = new KillAura();
        this.number(aura, "Turn Speed", 3.0F);
        AimStyleModel model = new AimStyleModel();
        AimStyleModel.Input input = new AimStyleModel.Input(20, 0, 0, 0, 0, 0);
        for (int i = 0; i < AimStyleModel.MIN_SAMPLES; i++) {
            model.observe(input, new AimStyleModel.Velocity(100, 0), 0);
        }
        assertFalse(model.isReady(), "All scenarios must be practiced, not just the total sample count");
        assertEquals(new Rotation(181.0F, 8.0F),
                aura.learnedRotation(new Rotation(179.0F, 5.0F), new Rotation(-179.0F, 10.0F), model, STEP));
    }

    @Test
    void sharedDemonstrationsChangeAuraTurningWithoutCollectingCombatSamples() {
        AimStyleModel slow = this.trainedStyle(30.0);
        AimStyleModel fast = this.trainedStyle(240.0);
        KillAura slowAura = new KillAura();
        KillAura fastAura = new KillAura();
        this.number(slowAura, "Randomness", 0.0F);
        this.number(fastAura, "Randomness", 0.0F);
        Rotation from = new Rotation(0.0F, 0.0F), goal = new Rotation(20.0F, 0.0F);
        int samples = slow.sampleCount();
        Rotation slowTurn = slowAura.learnedRotation(from, goal, slow, STEP);
        Rotation fastTurn = fastAura.learnedRotation(from, goal, fast, STEP);
        assertTrue(slowTurn.yaw() > 0.0F && slowTurn.yaw() < fastTurn.yaw(),
                "The learned movement style must affect the actual aura turn");
        assertTrue(fastTurn.yaw() <= goal.yaw() + STEP);
        slowAura.learnedRotation(slowTurn, goal, slow, STEP);
        assertEquals(samples, slow.sampleCount(), "Combat must only read the same training model");
    }

    @Test
    void rotationModeAndSharedProfileUpdatesDiscardOldMotionHistory() {
        AimStyleModel model = this.trainedStyle(100.0);
        KillAura aura = new KillAura();
        KillAura fresh = new KillAura();
        this.number(aura, "Randomness", 0.0F);
        this.number(fresh, "Randomness", 0.0F);
        this.choose(aura, "Rotation", KillAura.RotationMode.LORA);
        aura.learnedRotation(new Rotation(0.0F, 0.0F), new Rotation(-20.0F, 10.0F), model, STEP);
        this.choose(aura, "Rotation", KillAura.RotationMode.NONE);
        this.choose(aura, "Rotation", KillAura.RotationMode.LORA);
        Rotation from = new Rotation(1.0F, 1.0F), goal = new Rotation(20.0F, 0.0F);
        assertEquals(fresh.learnedRotation(from, goal, model, STEP), aura.learnedRotation(from, goal, model, STEP));

        aura.learnedRotation(new Rotation(10.0F, 4.0F), new Rotation(-40.0F, 10.0F), model, STEP);
        model.observe(new AimStyleModel.Input(20, 0, 0, 0, 0, 0), new AimStyleModel.Velocity(150, 0), 0);
        KillAura afterTraining = new KillAura();
        this.number(afterTraining, "Randomness", 0.0F);
        assertEquals(afterTraining.learnedRotation(from, goal, model, STEP), aura.learnedRotation(from, goal, model, STEP),
                "Saving more practice must not retain the previous profile's motion history");
    }

    private AimStyleModel trainedStyle(double yawVelocity) {
        AimStyleModel model = new AimStyleModel();
        AimStyleModel.Input input = new AimStyleModel.Input(20, 0, 0, 0, 0, 0);
        for (int i = 0; i < AimStyleModel.MIN_SAMPLES; i++) {
            model.observe(input, new AimStyleModel.Velocity(yawVelocity, 0), i % AimStyleModel.SCENARIO_COUNT);
        }
        assertTrue(model.isReady());
        return model;
    }

    @Test
    void autoTimingKeepsTheCpsLimiterOnEveryProtocol() {
        assertFalse(KillAura.timingDue(KillAura.Timing.AUTO, false, true, false),
                "modern Auto must not attack just because the cooldown is full");
        assertFalse(KillAura.timingDue(KillAura.Timing.AUTO, false, false, true),
                "modern Auto also waits for the vanilla cooldown");
        assertTrue(KillAura.timingDue(KillAura.Timing.AUTO, false, true, true),
                "modern Auto attacks only when both gates are ready");

        assertFalse(KillAura.timingDue(KillAura.Timing.AUTO, true, false, false));
        assertTrue(KillAura.timingDue(KillAura.Timing.AUTO, true, false, true),
                "1.8 Auto has no cooldown gate, but still obeys CPS");
        assertTrue(KillAura.timingDue(KillAura.Timing.CPS, false, false, true));
        assertTrue(KillAura.timingDue(KillAura.Timing.COOLDOWN, false, true, false));
    }

    @Test
    void solIntervalNeverBreaksTheConfiguredFastestCps() {
        assertEquals(50L, KillAura.solIntervalMs(20.0F, 20.0F, 0.0F, -40.0F, 0.0F),
                "negative jitter is clamped by the 20 CPS / 50 ms hard floor");
        assertEquals(200L, KillAura.solIntervalMs(10.0F, 20.0F, 20.0F, 10.0F, 70.0F));
        assertEquals(100L, KillAura.solIntervalMs(10.0F, 20.0F, -50.0F, 0.0F, -50.0F),
                "negative random/pause inputs are ignored");
    }

    @Test
    void movCorCanFollowTheModuleWithoutChangingTheOldChoices() {
        MovementCorrector corrector = new MovementCorrector();
        assertEquals(MovementCorrection.STRICT, KillAura.MovementCorrectorMode.MOVCOR.resolve(corrector));
        assertEquals(MovementCorrection.CLAUDE3, KillAura.MovementCorrectorMode.CLAUDE3.resolve(corrector));

        @SuppressWarnings("unchecked")
        EnumSetting<MovementCorrection> mode = (EnumSetting<MovementCorrection>) corrector.setting("Mode").orElseThrow();
        mode.set(MovementCorrection.SILENT);
        assertEquals(MovementCorrection.SILENT, KillAura.MovementCorrectorMode.MOVCOR.resolve(corrector));
    }

    @Test
    void hitPositionMapsEveryChoiceAndHidesWhenNotTurning() {
        KillAura aura = new KillAura();
        assertTrue(this.visible(aura, "Hit Position"));
        assertEquals("BEST", aura.setting("Hit Position").orElseThrow().toJson().getAsString());
        assertEquals("Best", EnumSetting.label(KillAura.HitPosition.BEST));
        assertEquals("Head", EnumSetting.label(KillAura.HitPosition.HEAD));
        assertEquals("Body", EnumSetting.label(KillAura.HitPosition.BODY));
        assertEquals("Feet", EnumSetting.label(KillAura.HitPosition.FEET));

        assertEquals(HitboxAperture.Zone.BEST, KillAura.HitPosition.BEST.toZone());
        assertEquals(HitboxAperture.Zone.HEAD, KillAura.HitPosition.HEAD.toZone());
        assertEquals(HitboxAperture.Zone.BODY, KillAura.HitPosition.BODY.toZone());
        assertEquals(HitboxAperture.Zone.FEET, KillAura.HitPosition.FEET.toZone());

        this.choose(aura, "Rotation", KillAura.RotationMode.NONE);
        assertFalse(this.visible(aura, "Hit Position"));
    }

    @Test
    void onlyTheSettingsInUseAreShown() {
        KillAura aura = new KillAura();
        assertFalse(this.visible(aura, "Turn Speed"));
        assertFalse(this.visible(aura, "Randomness"));
        assertFalse(this.visible(aura, "Training"));
        this.choose(aura, "Rotation", KillAura.RotationMode.SMOOTH);
        assertTrue(this.visible(aura, "Turn Speed"));
        assertTrue(this.visible(aura, "Hit Position"));
        assertTrue(this.visible(aura, "Movement Corrector"), "a silent look is what needs correcting");
        this.choose(aura, "Rotation", KillAura.RotationMode.LORA);
        assertEquals("LoRA", EnumSetting.label(KillAura.RotationMode.LORA));
        assertEquals("LORA", aura.setting("Rotation").orElseThrow().toJson().getAsString());
        assertTrue(this.visible(aura, "Turn Speed"));
        assertTrue(this.visible(aura, "Randomness"));
        assertTrue(this.visible(aura, "Training"));
        assertTrue(this.visible(aura, "Hit Position"));
        this.choose(aura, "Rotation", KillAura.RotationMode.NONE);
        assertFalse(this.visible(aura, "Randomness"));
        assertFalse(this.visible(aura, "Training"));
        assertFalse(this.visible(aura, "Hit Position"));
        assertFalse(this.visible(aura, "Silent"), "nothing to hide when it doesn't turn");
        assertFalse(this.visible(aura, "Movement Corrector"));
        this.choose(aura, "CPS Mode", KillAura.CpsMode.SOL);
        assertTrue(this.visible(aura, "Random MS"));
        assertTrue(this.visible(aura, "Jitter MS"));
        assertTrue(this.visible(aura, "Pause Chance"));
        this.number(aura, "Pause Chance", 0.0F);
        assertFalse(this.visible(aura, "Pause Min"));
        assertFalse(this.visible(aura, "Pause Max"));

        this.choose(aura, "CPS Mode", KillAura.CpsMode.ASTRA);
        assertEquals("Astra", EnumSetting.label(KillAura.CpsMode.ASTRA));
        assertEquals("ASTRA", aura.setting("CPS Mode").orElseThrow().toJson().getAsString());
        assertTrue(this.visible(aura, "Min CPS"));
        assertTrue(this.visible(aura, "Max CPS"));
        assertFalse(this.visible(aura, "Random MS"));
        assertFalse(this.visible(aura, "Jitter MS"));
        assertFalse(this.visible(aura, "Pause Chance"));

        this.choose(aura, "Timing", KillAura.Timing.COOLDOWN);
        assertFalse(this.visible(aura, "Min CPS"));
        assertFalse(this.visible(aura, "CPS Mode"));
        assertFalse(this.visible(aura, "Random MS"));
    }

    /** Clicks in {@code seconds} of ticks at a fixed rate, as the aura counts them: owed clicks build up, one goes out when due. */
    private static int clicks(final float cps, final int seconds) {
        float budget = 0.0F;
        int clicks = 0;
        for (int tick = 0; tick < seconds * 20; tick++) {
            budget = KillAura.accrue(budget, cps);
            if (budget >= 1.0F) {
                clicks++;
                budget = KillAura.spend(budget);
            }
        }
        return clicks;
    }

    @Test
    void theClickRateFollowsTheSettingInsteadOfSnappingToWholeTicks() {
        for (int cps = 1; cps <= 20; cps++) {
            // 100 seconds: a rate is off by at most the one click still owed at the end.
            assertEquals(cps * 100, clicks(cps, 100), 1, cps + " CPS");
        }
        assertEquals(1500, clicks(15.0F, 100), 1, "15 CPS used to come out at 10, the nearest whole number of ticks");
    }

    @Test
    void aWaitWithNothingInReachIsNotPaidBackAsABurst() {
        float budget = 0.0F;
        for (int tick = 0; tick < 200; tick++) {
            budget = KillAura.accrue(budget, 12.0F);
        }
        int burst = 0;
        while (budget >= 1.0F && burst < 10) {
            budget = KillAura.spend(budget);
            burst++;
            budget = KillAura.accrue(budget, 12.0F);
        }
        assertTrue(burst <= 2, "owed clicks stay at one plus a tick's share: " + burst);
    }

    private boolean visible(final KillAura aura, final String name) {
        return aura.setting(name).map(Setting::isVisible).orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private <E extends Enum<E>> void choose(final KillAura aura, final String name, final E value) {
        ((EnumSetting<E>) aura.setting(name).orElseThrow()).set(value);
    }

    private void number(final KillAura aura, final String name, final float value) {
        ((NumberSetting) aura.setting(name).orElseThrow()).set(value);
    }
}
