package com.mentalfrostbyte.jello.gui.modern;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class WorldLyricsTest {
    /** A one-line card without a translation, and a long line wrapped in two: the sizes placement sees most. */
    private static final float HALF_W = 66F, HALF_H = 12.75F, WIDE_W = 121F, WIDE_H = 19.5F;
    /** A 16:9 view with Minecraft's default 70 degree field of view. */
    private static final double TAN_Y = Math.tan(Math.toRadians(35)), TAN_X = TAN_Y * 16 / 9;
    /** The crosshair's keep-clear box, in fractions of the half-view. */
    private static final double ZX = Math.tan(Math.toRadians(7)) / TAN_X, ZY = Math.tan(Math.toRadians(5)) / TAN_Y;

    private static final WorldLyrics.Sightline OPEN = (from, to) -> null;

    /** Flat ground whose top is at {@code y}. */
    private static WorldLyrics.Sightline ground(double y) {
        return (from, to) -> {
            if (to.y >= y) return null;
            return from.lerp(to, (from.y - y) / (from.y - to.y));
        };
    }

    private static WorldLyrics.View view(Vec3 eye, float yaw, float pitch) {
        return new WorldLyrics.View(eye, yaw, pitch, TAN_X, TAN_Y);
    }

    /** Asserts the card at {@code spot} is on screen, in the allowed part of it, and clear of the crosshair's box. */
    private static double[] assertWellPlaced(WorldLyrics.View view, Vec3 spot, float halfW, float halfH) {
        double[] at = view.screen(spot);
        assertNotNull(at, "in front of the camera");
        double hw = halfW * WorldLyrics.unitSize(6.0) / 6.0 / TAN_X, hh = halfH * WorldLyrics.unitSize(6.0) / 6.0 / TAN_Y;
        double eps = 1e-6;
        assertTrue(Math.abs(at[0]) + hw <= 0.86 + eps, "clear of the screen's sides: " + at[0]);
        assertTrue(at[1] + hh <= 0.62 + eps && at[1] - hh >= -0.74 - eps, "clear of the top strip and the hotbar: " + at[1]);
        assertTrue(Math.abs(at[0]) >= ZX + hw - eps || Math.abs(at[1]) >= ZY + hh - eps,
                "off the crosshair: " + at[0] + ", " + at[1]);
        Vec3 d = spot.subtract(view.eye());
        assertFalse(WorldLyrics.coversCrosshair(d.dot(view.right()), d.dot(view.up()), d.dot(view.forward()), halfW, halfH));
        return at;
    }

    @Test void directionFollowsYawAndPitch() {
        assertEquals(0, new Vec3(0, 0, 1).distanceTo(WorldLyrics.direction(0, 0)), 1e-9);
        assertEquals(0, new Vec3(-1, 0, 0).distanceTo(WorldLyrics.direction(90, 0)), 1e-9);
        assertEquals(0, new Vec3(0, 1, 0).distanceTo(WorldLyrics.direction(0, -90)), 1e-9);
        assertEquals(-0.5, WorldLyrics.direction(0, 30).y, 1e-9);
    }

    @Test void theViewMapsScreenPointsToDirectionsAndBack() {
        var eye = new Vec3(3, 70, -2);
        WorldLyrics.View south = view(eye, 0, 0);
        assertEquals(0, south.through(0, 0).distanceTo(new Vec3(0, 0, 1)), 1e-9);
        assertTrue(south.through(0.5, 0).x < 0, "facing south, the screen's right is -x");
        assertTrue(south.through(0, 0.5).y > 0);
        WorldLyrics.View tilted = view(eye, 40, 25);
        double[] at = tilted.screen(eye.add(tilted.through(0.5, -0.3).scale(6)));
        assertEquals(0.5, at[0], 1e-9);
        assertEquals(-0.3, at[1], 1e-9);
        assertNull(tilted.screen(eye.subtract(tilted.forward())), "behind the eye");
    }

    @Test void linesSpreadAroundTheViewEachAwayFromTheLastAndNoneOnTheCrosshair() {
        var eye = new Vec3(70, 91, -36);
        WorldLyrics.View view = view(eye, 20, -5);
        for (float[] size : new float[][]{{HALF_W, HALF_H}, {WIDE_W, WIDE_H}}) {
            int previous = -1, left = 0, right = 0, high = 0, low = 0;
            java.util.Set<Integer> slots = new java.util.HashSet<>();
            double near = Double.MAX_VALUE, far = 0;
            for (int line = 0; line < 40; line++) {
                WorldLyrics.Placement placed = WorldLyrics.place(OPEN, view, List.of(), line * 1013, previous, 6.0, size[0], size[1]);
                assertNotNull(placed);
                assertNotEquals(previous, placed.slot(), "a line never takes the slot of the line before it");
                double[] at = assertWellPlaced(view, placed.spot(), size[0], size[1]);
                if (at[0] < -0.05) left++;
                if (at[0] > 0.05) right++;
                if (at[1] > 0.05) high++;
                if (at[1] < -0.05) low++;
                slots.add(placed.slot());
                double distance = placed.spot().distanceTo(eye);
                near = Math.min(near, distance);
                far = Math.max(far, distance);
                previous = placed.slot();
            }
            assertTrue(left > 5 && right > 5 && high > 5 && low > 5, "all around: " + left + "/" + right + "/" + high + "/" + low);
            assertTrue(slots.size() >= 7, "most slots get used: " + slots);
            assertTrue(far - near > 0.8, "at different depths: " + near + ".." + far);
        }
    }

    @Test void cardsKeepClearOfTheHud() {
        // A clock panel on the left, the module list top right and the music island top centre, as in the default layout.
        List<WorldLyrics.ScreenBox> hud = List.of(
                new WorldLyrics.ScreenBox(-0.97, -0.20, -0.55, 0.20),
                new WorldLyrics.ScreenBox(0.62, 0.40, 0.99, 0.98),
                new WorldLyrics.ScreenBox(-0.37, 0.78, 0.37, 0.98));
        var eye = new Vec3(0, 80, 0);
        WorldLyrics.View view = view(eye, 0, 0);
        double hw = HALF_W * WorldLyrics.unitSize(6.0) / 6.0 / TAN_X, hh = HALF_H * WorldLyrics.unitSize(6.0) / 6.0 / TAN_Y;
        int previous = -1;
        for (int line = 0; line < 40; line++) {
            WorldLyrics.Placement placed = WorldLyrics.place(OPEN, view, hud, line * 1013, previous, 6.0, HALF_W, HALF_H);
            assertNotNull(placed);
            double[] at = assertWellPlaced(view, placed.spot(), HALF_W, HALF_H);
            for (WorldLyrics.ScreenBox box : hud) {
                assertFalse(box.overlaps(at[0], at[1], hw - 1e-6, hh - 1e-6), "behind a HUD widget: " + at[0] + ", " + at[1]);
            }
            previous = placed.slot();
        }
    }

    @Test void lookingUpPutsTheLyricInTheSky() {
        var eye = new Vec3(0, 65.62, 0);
        WorldLyrics.View view = view(eye, 30, -60);
        WorldLyrics.Placement placed = WorldLyrics.place(ground(64), view, List.of(), 7, -1, 6.0, HALF_W, HALF_H);
        assertNotNull(placed);
        assertTrue(placed.spot().y > eye.y + 2, "up in the sky: " + placed.spot());
        assertWellPlaced(view, placed.spot(), HALF_W, HALF_H);
    }

    @Test void groundNeverSwallowsACard() {
        var eye = new Vec3(0, 65.62, 0);
        for (float pitch : new float[]{0F, 15F}) {
            WorldLyrics.View view = view(eye, 0, pitch);
            for (int line = 0; line < 20; line++) {
                WorldLyrics.Placement placed = WorldLyrics.place(ground(64), view, List.of(), line * 1013, -1, 6.0, HALF_W, HALF_H);
                assertNotNull(placed, "pitch " + pitch);
                double unit = WorldLyrics.unitSize(placed.spot().distanceTo(eye));
                Vec3 bottom = placed.spot().subtract(view.up().scale(HALF_H * unit));
                assertTrue(bottom.y > 64, "the card's bottom edge stands above the ground: " + placed.spot());
                assertWellPlaced(view, placed.spot(), HALF_W, HALF_H);
            }
        }
    }

    @Test void aCardOffTheCrosshairBoxIsMovedOutTheShorterWay() {
        double[] at = WorldLyrics.fit(0.05, 0.02, 0.2, 0.07, 0.1, 0.12);
        assertNotNull(at);
        assertEquals(0.05, at[0], 1e-9);
        assertEquals(0.19, at[1], 1e-9);
        at = WorldLyrics.fit(-0.08, -0.1, 0.05, 0.3, 0.1, 0.12);
        assertNotNull(at);
        assertEquals(-0.15, at[0], 1e-9, "sideways, the shorter way here");
        assertNull(WorldLyrics.fit(0, 0, 0.9, 0.1, 0.1, 0.12), "wider than the view allows");
    }

    @Test void theCardFadesOnlyWhileTheCrosshairIsOnIt() {
        assertTrue(WorldLyrics.coversCrosshair(0, -0.1, 6, HALF_W, HALF_H));
        assertTrue(WorldLyrics.coversCrosshair(1.2, 0, 6, HALF_W, HALF_H));
        assertFalse(WorldLyrics.coversCrosshair(3, 0, 6, HALF_W, HALF_H));
        assertFalse(WorldLyrics.coversCrosshair(0, 1.0, 6, HALF_W, HALF_H));
        assertFalse(WorldLyrics.coversCrosshair(0, 0, -6, HALF_W, HALF_H), "behind the camera");
    }

    @Test void walledInThereIsNowhereToPutIt() {
        WorldLyrics.Sightline box = (from, to) -> to.distanceTo(from) <= 1.0 ? null : from.add(to.subtract(from).normalize());
        assertNull(WorldLyrics.place(box, view(new Vec3(0, 70, 0), 0, 0), List.of(), 0, -1, 6.0, HALF_W, HALF_H));
    }

    @Test void aWallAheadBringsTheCardInFrontOfIt() {
        var eye = new Vec3(0, 70, 0);
        WorldLyrics.Sightline wall = (from, to) -> to.z <= 4.5 ? null : from.lerp(to, (4.5 - from.z) / (to.z - from.z));
        for (int line = 0; line < 10; line++) {
            WorldLyrics.Placement placed = WorldLyrics.place(wall, view(eye, 0, 0), List.of(), line * 1013, -1, 6.0, HALF_W, HALF_H);
            assertNotNull(placed);
            assertTrue(placed.spot().z < 4.45, "in front of the wall: " + placed.spot());
        }
    }

    @Test void singingAnAstralCharacterNeverSplitsTheSurrogatePair() {
        String text = "夢🌙光";
        assertEquals(1, WorldLyrics.boundary(text, .5F));
        assertEquals(3, WorldLyrics.boundary(text, .75F));
        assertEquals(4, WorldLyrics.boundary(text, 1F));
    }

    @Test void wrappedLineProgressSweepsSequentiallyAcrossLines() {
        assertEquals(0.5F, WorldLyrics.lineProgress(0.25F, 0F, 100F, 200F), 1e-5F);
        assertEquals(0F, WorldLyrics.lineProgress(0.25F, 100F, 100F, 200F), 1e-5F);
        assertEquals(1F, WorldLyrics.lineProgress(0.75F, 0F, 100F, 200F), 1e-5F);
        assertEquals(0.5F, WorldLyrics.lineProgress(0.75F, 100F, 100F, 200F), 1e-5F);
    }

    @Test void theSweepStopsAtTheSungGlyphNotAtTheSameShareOfTheWidth() {
        // Wide and narrow letters: "W" is 30 wide, "i" 5, a space 4.
        java.util.function.ToDoubleFunction<String> measure = s -> s.chars()
                .mapToDouble(c -> c == 'W' ? 30 : c == ' ' ? 4 : 5).sum();
        String text = "WW ii";
        float[] stops = WorldLyrics.sweepStops(text, List.of("WW", "ii"), new float[]{60F, 10F}, measure);
        assertArrayEquals(new float[]{0F, 30F, 60F, 60F, 65F, 70F}, stops, 1e-5F);
        // Two of five characters sung: both W's are lit, which is 60 of 70 units, not 2/5 of the width.
        assertEquals(60F, WorldLyrics.advance(stops, 0.4F), 1e-5F);
        assertEquals(62.5F, WorldLyrics.advance(stops, 0.7F), 1e-5F);
        assertEquals(70F, WorldLyrics.advance(stops, 1F), 1e-5F);
        assertEquals(0F, WorldLyrics.advance(stops, 0F), 1e-5F);
    }

    @Test void textCutWithAnEllipsisSpreadsOverTheRestOfTheLine() {
        java.util.function.ToDoubleFunction<String> measure = s -> s.length() * 10.0;
        float[] stops = WorldLyrics.sweepStops("abcdef", List.of("ab..."), new float[]{50F}, measure);
        assertArrayEquals(new float[]{0F, 10F, 20F, 27.5F, 35F, 42.5F, 50F}, stops, 1e-5F);
    }

    @Test void astralGlyphsSweepAsOneGlyph() {
        java.util.function.ToDoubleFunction<String> measure = s -> s.codePointCount(0, s.length()) * 10.0;
        String text = "a🌙b";
        float[] stops = WorldLyrics.sweepStops(text, List.of(text), new float[]{30F}, measure);
        assertArrayEquals(new float[]{0F, 10F, 10F, 20F, 30F}, stops, 1e-5F);
    }

    @Test void retiringCaptionRecedesAwayFromCamera() {
        var cam = new Vec3(0, 64, 0);
        var anchor = new Vec3(0, 64, 3);
        Vec3 moved = WorldLyrics.recedeFrom(anchor, cam, 0.34F);
        assertEquals(3.34, moved.z, 1e-5);
        assertEquals(cam, WorldLyrics.recedeFrom(cam, cam, 0.34F), "a caption at the camera stays where it is");
    }

    @Test void movementExtendsTheGenerationDistanceWithoutExceedingTenBlocks() {
        assertEquals(6.0, WorldLyrics.generationDistance(0.0), 1e-6);
        assertEquals(8.8, WorldLyrics.generationDistance(5.6), 1e-6);
        assertEquals(10.0, WorldLyrics.generationDistance(20.0), 1e-6);
        assertEquals(6.0, WorldLyrics.generationDistance(-1.0), 1e-6);
        assertEquals(6.0, WorldLyrics.generationDistance(Double.NaN), 1e-6);
    }

    @Test void nearbyWallsNeverPlaceALyricInsideTheSafetyDistance() {
        var eye = new Vec3(10, 64, 20);
        assertNull(WorldLyrics.beforeObstacle(eye, eye));
        assertNull(WorldLyrics.beforeObstacle(eye, eye.add(0, 0, 1)));
        assertNull(WorldLyrics.beforeObstacle(eye, eye.add(0, 0, 2.74)));
        assertEquals(eye.add(0, 0, 2.5), WorldLyrics.beforeObstacle(eye, eye.add(0, 0, 2.75)));
        assertEquals(eye.add(0, 0, 6.75), WorldLyrics.beforeObstacle(eye, eye.add(0, 0, 7)));
    }

    @Test void slowFramesDoNotLookLikeSeekingDuringContinuousPlayback() {
        assertFalse(WorldLyrics.playbackJumped(1_000L, 3_000L, 2_000_000_000L));
        assertFalse(WorldLyrics.playbackJumped(1_000L, 1_016L, 16_000_000L));
        assertTrue(WorldLyrics.playbackJumped(1_000L, 5_000L, 16_000_000L));
        assertTrue(WorldLyrics.playbackJumped(1_000L, 900L, 16_000_000L));
    }
}
