package net.caffeinemc.mods.sodium.client.render.chunk.terrain.material.parameters;

public class MaterialParameters {
    public static final int OFFSET_USE_MIP = 0;
    public static final int OFFSET_ALPHA_CUTOFF = 1;

    // The compact terrain vertex reserves a byte for material flags; bits 0–2 are Sodium's.
    public static final int WATER_SURFACE = 1 << 3;
    public static final int RAIN_SURFACE = 1 << 4;

    public static int pack(AlphaCutoffParameter alphaCutoff, boolean useMipmaps) {
        return (((useMipmaps ? 1 : 0) << OFFSET_USE_MIP) |
                ((alphaCutoff.ordinal()) << OFFSET_ALPHA_CUTOFF));
    }
}
