package com.mentalfrostbyte.jello.gui.modern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.util.Util;
import org.junit.jupiter.api.Test;

class WorldTransitionTest {
    @Test
    void slowFirstLoginFrameDoesNotConsumeTheReveal() {
        WorldTransition transition = WorldTransition.forLite();
        transition.reveal();
        long firstFrame = Util.getMillis() + 600L;
        assertTrue(transition.isRevealing());
        assertEquals(0F, transition.revealProgress(firstFrame));

        transition.frameRendered(firstFrame);
        assertEquals(0F, transition.revealProgress(firstFrame));
        assertEquals(0.5F, transition.revealProgress(firstFrame + 225L));
        transition.frameRendered(firstFrame + 225L);
        assertEquals(1F, transition.revealProgress(firstFrame + 450L));
    }

    @Test
    void liteDimensionLoadingFramesDoNotStartTheRipple() {
        WorldTransition transition = WorldTransition.forLite();
        long loadingFrame = Util.getMillis();
        transition.frameRendered(loadingFrame);
        assertFalse(transition.isRevealing());
        assertEquals(0F, transition.revealProgress(loadingFrame + 1000L));

        transition.reveal();
        long terrainFrame = loadingFrame + 1500L;
        assertEquals(0F, transition.revealProgress(terrainFrame));
        transition.frameRendered(terrainFrame);
        assertEquals(0.5F, transition.revealProgress(terrainFrame + 225L));
    }

    @Test
    void otherThemesKeepTheirExistingDimensionTiming() {
        WorldTransition transition = new WorldTransition();
        transition.frameRendered(Util.getMillis());
        assertFalse(transition.isRevealing());
        assertFalse(transition.isFinished());

        transition.reveal();
        long later = Util.getMillis() + 600L;
        transition.frameRendered(later);
        assertEquals(1F, transition.revealProgress(later));
    }
}
