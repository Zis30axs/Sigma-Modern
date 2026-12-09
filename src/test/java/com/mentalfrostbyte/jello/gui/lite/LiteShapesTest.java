package com.mentalfrostbyte.jello.gui.lite;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LiteShapesTest {
    @Test
    void centerElisionIncludesEveryTexelReachedByBilinearFiltering() {
        for (int density : new int[]{2, 4, 12}) {
            int corner = 3 * density, size = 2 * corner + 2 * density;
            byte[] mask = new byte[size * size * 4];
            assertTrue(LiteShapes.transparentCenter(mask, size, corner));
            // Move a single barely visible texel through the footprint, including its four diagonal neighbours.
            for (int y = corner - 2; y <= size - corner + 1; y++) {
                for (int x = corner - 2; x <= size - corner + 1; x++) {
                    int alpha = (y * size + x) * 4 + 3;
                    mask[alpha] = 1;
                    boolean sampled = x >= corner - 1 && x <= size - corner && y >= corner - 1 && y <= size - corner;
                    assertEquals(!sampled, LiteShapes.transparentCenter(mask, size, corner));
                    mask[alpha] = 0;
                }
            }
        }
    }
}
