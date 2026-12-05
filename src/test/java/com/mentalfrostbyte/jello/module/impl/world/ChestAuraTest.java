package com.mentalfrostbyte.jello.module.impl.world;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mentalfrostbyte.jello.util.math.HitboxAperture;
import com.mentalfrostbyte.jello.util.math.HitboxAperture.Selection;
import com.mentalfrostbyte.jello.util.math.HitboxAperture.Zone;
import com.mentalfrostbyte.jello.util.math.Rotations;
import com.mentalfrostbyte.jello.util.math.Rotations.Rotation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/**
 * ChestAura's aim on chests half hidden by stairs and slabs, through the same solver it uses in game (the block's own
 * outline left out of the obstacles, as {@code Scanner.selectBlock} does). The chest stands at block (0, 0, 0); the
 * player stands three blocks north of it, eye at y = 1.62, looking south. The layouts are the ones checked in game.
 */
class ChestAuraTest {

    /** A single chest's outline: 1/16 in from each side, 14/16 tall. */
    private static final AABB CHEST = new AABB(1 / 16.0, 0.0, 1 / 16.0, 15 / 16.0, 14 / 16.0, 15 / 16.0);
    private static final Vec3 NORTH_EYE = new Vec3(0.5, 1.62, -2.5);
    private static final Rotation SOUTH = new Rotation(0.0F, 30.0F);
    private static final double REACH = 4.5;

    private static Selection aim(final HitboxAperture.Scanner scanner, final Vec3 eye, final AABB target) {
        return scanner.selectFromObstacles(eye, SOUTH, target, REACH, REACH, Zone.BEST, null, false, false);
    }

    private static void assertReaches(final HitboxAperture.Scanner scanner, final Vec3 eye, final AABB target, final Selection found) {
        assertNotNull(found);
        assertTrue(scanner.verifiesRotation(eye, Rotations.towards(eye, found.point()), target, REACH),
                "the chosen look meets the chest before any obstacle and within reach");
    }

    /** A stair's shape: a bottom slab and, on the side it faces, a raised quarter. */
    private static void stairFacingSouth(final HitboxAperture.Scanner scanner, final int x, final int y, final int z) {
        scanner.addObstacle(x, y, z, x + 1, y + 0.5, z + 1);
        scanner.addObstacle(x, y + 0.5, z + 0.5, x + 1, y + 1, z + 1);
    }

    @Test
    void topSlabInFrontHidesTheFrontSoItAimsOverItAtTheLid() {
        HitboxAperture.Scanner scanner = new HitboxAperture.Scanner();
        scanner.addObstacle(0, 0.5, -1, 1, 1, 0); // top slab directly in front of the chest

        assertFalse(scanner.verifiesRotation(NORTH_EYE, Rotations.towards(NORTH_EYE, CHEST.getCenter()), CHEST, REACH),
                "the centre ray (LiquidBounce's and the old opener's) runs into the slab");
        Selection found = aim(scanner, NORTH_EYE, CHEST);
        assertReaches(scanner, NORTH_EYE, CHEST, found);
        assertTrue(found.point().y > 0.8, "the reachable part is the lid, behind the slab's edge: " + found.point());
    }

    @Test
    void slabSandwichLeavesAGapToAimThrough() {
        HitboxAperture.Scanner scanner = new HitboxAperture.Scanner();
        scanner.addObstacle(0, 0, -1, 1, 0.5, 0);   // bottom slab in front
        scanner.addObstacle(0, 1.5, -1, 1, 2, 0);   // top slab one block up in front
        scanner.addObstacle(0, 1, 0, 1, 1.5, 1);    // bottom slab on top of the chest: vanilla still opens it

        Selection found = aim(scanner, NORTH_EYE, CHEST);
        assertReaches(scanner, NORTH_EYE, CHEST, found);
    }

    @Test
    void stairInFrontAndSlabOnTopHideItFromTheFrontButNotFromTheSide() {
        HitboxAperture.Scanner scanner = new HitboxAperture.Scanner();
        stairFacingSouth(scanner, 0, 0, -1);
        scanner.addObstacle(0, 1, 0, 1, 1.5, 1);    // bottom slab on top of the chest

        assertNull(aim(scanner, NORTH_EYE, CHEST), "no look from straight in front reaches the chest");
        assertNull(aim(scanner, NORTH_EYE.add(0, 1, 0), CHEST), "nor from a block higher");

        Vec3 west = new Vec3(-1.5, 1.62, -2.5);
        Selection side = aim(scanner, west, CHEST);
        assertReaches(scanner, west, CHEST, side);
        assertTrue(side.point().x < 0.1, "two blocks west it aims at the open west side: " + side.point());
    }

    @Test
    void fullyBoxedInChestHasNoAim() {
        HitboxAperture.Scanner scanner = new HitboxAperture.Scanner();
        stairFacingSouth(scanner, 0, 0, -1);
        scanner.addObstacle(0, 1, -1, 1, 2, 2);     // a roof of full blocks over chest and stair
        scanner.addObstacle(-1, 0, -1, 0, 2, 2);    // walls on both sides
        scanner.addObstacle(1, 0, -1, 2, 2, 2);

        assertNull(aim(scanner, NORTH_EYE, CHEST));
        assertNull(aim(scanner, new Vec3(-1.5, 1.62, -2.5), CHEST));
    }

    @Test
    void doubleChestIsAimedAtThroughWhicheverHalfShows() {
        // Both halves as one outline (x from 1/16 to 31/16); a full block hides the west half's front and lid.
        AABB both = new AABB(1 / 16.0, 0.0, 1 / 16.0, 31 / 16.0, 14 / 16.0, 15 / 16.0);
        HitboxAperture.Scanner scanner = new HitboxAperture.Scanner();
        scanner.addObstacle(0, 0, -1, 1, 1, 0);
        scanner.addObstacle(0, 1, -1, 1, 2, 0);
        scanner.addObstacle(-1, 0, -1, 0, 2, 2);
        scanner.addObstacle(0, 1, 0, 1, 2, 1);

        Selection found = aim(scanner, NORTH_EYE, both);
        assertReaches(scanner, NORTH_EYE, both, found);
        assertTrue(found.point().x > 1.0, "it aims at the east half: " + found.point());
    }

    @Test
    void containerIsBothHalvesOfADoubleChest() {
        ChestAura.Container container = new ChestAura.Container(new BlockPos(0, 0, 0), new BlockPos(1, 0, 0), CHEST);
        assertTrue(container.contains(new BlockPos(0, 0, 0)));
        assertTrue(container.contains(new BlockPos(1, 0, 0)));
        assertFalse(container.contains(new BlockPos(0, 0, 1)));
        ChestAura.Container single = new ChestAura.Container(new BlockPos(0, 0, 0), null, CHEST);
        assertFalse(single.contains(new BlockPos(1, 0, 0)));
    }

    @Test
    void refillTitlesAreRecognised() {
        assertTrue(ChestAura.announcesRefill("All chests have been REFILLED!"));
        assertTrue(ChestAura.announcesRefill("Os baús foram reabastecidos"));
        assertFalse(ChestAura.announcesRefill("Cages open in 5 seconds"));
    }
}
