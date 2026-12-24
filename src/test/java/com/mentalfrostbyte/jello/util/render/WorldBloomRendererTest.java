package com.mentalfrostbyte.jello.util.render;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class WorldBloomRendererTest {
    @Test
    void softLodTargets128PixelsAndInterpolatesBetweenMips() {
        assertEquals(0F, WorldBloomRenderer.softLod(64));
        assertEquals(0F, WorldBloomRenderer.softLod(128));
        assertEquals(1F, WorldBloomRenderer.softLod(256));
        assertEquals(3F, WorldBloomRenderer.softLod(1024));
        assertEquals(3.0768156F, WorldBloomRenderer.softLod(1080), 0.00001F);
    }

    @Test
    void exposureAdaptsByElapsedTimeAndResetsAfterPauses() {
        float retained = 1F - WorldBloomRenderer.exposureWeight(8_000_000L);
        assertEquals(retained * retained, 1F - WorldBloomRenderer.exposureWeight(16_000_000L), 0.000001F);
        assertEquals(1F, WorldBloomRenderer.exposureWeight(500_000_000L));
    }
}
