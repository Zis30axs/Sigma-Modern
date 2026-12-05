package com.mentalfrostbyte.jello.gui.modern;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class WorldLyricsTest {
    /** A one-line card without a translation: the size placement sees for most lines. */
    private static final float HALF_W = 66F, HALF_H = 12.75F;

    private static final WorldLyrics.Sightline OPEN = (from, to) -> null;

    /** Flat ground whose top is at {@code y}. */
    private static WorldLyrics.Sightline ground(double y) {
        return (from, to) -> {
            if (to.y >= y) return null;
            return from.lerp(to, (from.y - y) / (from.y - to.y));
        };
    }

    /** Degrees between where the camera looks and the direction of {@code spot}. */
    private static double offAxis(Vec3 eye, float yaw, float pitch, Vec3 spot) {
        Vec3 look = WorldLyrics.direction(yaw, pitch);
        return Math.toDegrees(Math.acos(Math.clamp(look.dot(spot.subtract(eye).normalize()), -1.0, 1.0)));
    }

    @Test void directionFollowsYawAndPitch() {
        assertEquals(0, new Vec3(0, 0, 1).distanceTo(WorldLyrics.direction(0, 0)), 1e-9);
        assertEquals(0, new Vec3(-1, 0, 0).distanceTo(WorldLyrics.direction(90, 0)), 1e-9);
        assertEquals(0, new Vec3(0, 1, 0).distanceTo(WorldLyrics.direction(0, -90)), 1e-9);
        assertEquals(-0.5, WorldLyrics.direction(0, 30).y, 1e-9);
    }

    @Test void inOpenAirTheCardSitsBelowTheCrosshairOnAlternatingSides() {
        var eye = new Vec3(70, 91, -36);
        Vec3 right = WorldLyrics.place(OPEN, eye, 0, 0, 0, 6.0, HALF_W, HALF_H);
        Vec3 left = WorldLyrics.place(OPEN, eye, 0, 0, 1, 6.0, HALF_W, HALF_H);
        assertNotNull(right);
        assertNotNull(left);
        assertEquals(6.0, right.distanceTo(eye), 1e-6);
        assertTrue(right.x < eye.x && left.x > eye.x, "facing south, right is -x: " + right + " / " + left);
        assertEquals(eye.x - right.x, left.x - eye.x, 1e-6);
        assertTrue(right.y < eye.y, "below the crosshair");

        // The card's top edge keeps clear of the crosshair.
        double edge = Math.toDegrees(Math.atan(HALF_H * WorldLyrics.unitSize(6.0) / 6.0));
        assertTrue(Math.toDegrees(Math.asin((eye.y - right.y) / 6.0)) - edge >= 2.9);
    }

    @Test void lookingUpPutsTheLyricInTheSkyInsteadOfBelowTheView() {
        var eye = new Vec3(0, 65.62, 0);
        Vec3 spot = WorldLyrics.place(ground(64), eye, 30, -60, 0, 6.0, HALF_W, HALF_H);
        assertNotNull(spot);
        assertTrue(spot.y > eye.y + 3, "up in the sky: " + spot);
        assertTrue(offAxis(eye, 30, -60, spot) < 15, "in the middle of the view");
    }

    @Test void groundJustBelowTheViewMovesTheCardAboveTheCrosshair() {
        var eye = new Vec3(0, 65.62, 0);
        float pitch = 15F;
        Vec3 spot = WorldLyrics.place(ground(64), eye, 0, pitch, 0, 6.0, HALF_W, HALF_H);
        assertNotNull(spot);
        double spotPitch = -Math.toDegrees(Math.asin((spot.y - eye.y) / spot.distanceTo(eye)));
        assertTrue(spotPitch < pitch, "above the crosshair, not sunk into the ground: " + spot);
        double bottom = spot.y - HALF_H * WorldLyrics.unitSize(spot.distanceTo(eye));
        assertTrue(bottom > 64, "the card's bottom edge stands above the ground");
    }

    @Test void lookingAcrossFlatGroundStillLeavesRoomBelowTheCrosshair() {
        var eye = new Vec3(0, 65.62, 0);
        Vec3 spot = WorldLyrics.place(ground(64), eye, 0, 0, 0, 6.0, HALF_W, HALF_H);
        assertNotNull(spot);
        assertTrue(spot.y < eye.y);
        assertTrue(spot.y - HALF_H * WorldLyrics.unitSize(6.0) > 64);
    }

    @Test void theCardFadesOnlyWhileTheCrosshairIsOnIt() {
        // Six blocks ahead and below the crosshair, where place() puts it: the crosshair is clear of it.
        double drop = Math.toRadians(WorldLyrics.dropDegrees(HALF_H));
        assertFalse(WorldLyrics.coversCrosshair(0, -6 * Math.sin(drop), 6 * Math.cos(drop), HALF_W, HALF_H));
        // Looking down onto it, or across it, the crosshair is on it.
        assertTrue(WorldLyrics.coversCrosshair(0, -0.1, 6, HALF_W, HALF_H));
        assertTrue(WorldLyrics.coversCrosshair(1.2, 0, 6, HALF_W, HALF_H));
        assertFalse(WorldLyrics.coversCrosshair(3, 0, 6, HALF_W, HALF_H));
        assertFalse(WorldLyrics.coversCrosshair(0, 0, -6, HALF_W, HALF_H), "behind the camera");
    }

    @Test void walledInThereIsNowhereToPutIt() {
        WorldLyrics.Sightline box = (from, to) -> to.distanceTo(from) <= 1.0 ? null : from.add(to.subtract(from).normalize());
        assertNull(WorldLyrics.place(box, new Vec3(0, 70, 0), 0, 0, 0, 6.0, HALF_W, HALF_H));
    }

    @Test void aWallAheadBringsTheCardInFrontOfIt() {
        var eye = new Vec3(0, 70, 0);
        WorldLyrics.Sightline wall = (from, to) -> to.z <= 4.5 ? null : from.lerp(to, (4.5 - from.z) / (to.z - from.z));
        Vec3 spot = WorldLyrics.place(wall, eye, 0, 0, 0, 6.0, HALF_W, HALF_H);
        assertNotNull(spot);
        assertTrue(spot.z < 4.5 - 0.2, "in front of the wall: " + spot);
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
