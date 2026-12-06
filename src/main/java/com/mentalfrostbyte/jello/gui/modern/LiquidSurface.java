package com.mentalfrostbyte.jello.gui.modern;

import com.mojang.blaze3d.buffers.Std140Builder;
import java.util.Arrays;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/** Half-block samples just above and below the plane that supports the arriving player. */
final class LiquidSurface {
    private static final int SIZE = 64;
    static final int UNIFORM_BYTES = SIZE * 4 * Integer.BYTES;
    private static final double EPSILON = 0.0001;
    private static final long REFRESH_MS = 100L;

    private final long[] supports = new long[SIZE];
    private final long[] air = new long[SIZE];
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private @Nullable ClientLevel lastLevel;
    private int seedY;
    private long refreshAt;
    private int minBlockX;
    private int minBlockZ;
    private double height = Double.NaN;

    public void update(ClientLevel level, Vec3 feet, long now) {
        int minX = Mth.floor(feet.x) - SIZE / 4;
        int minZ = Mth.floor(feet.z) - SIZE / 4;
        int yCell = Mth.floor(feet.y * 2.0);
        if (level == this.lastLevel && this.minBlockX == minX && this.minBlockZ == minZ
            && this.seedY == yCell && now < this.refreshAt) return;

        this.lastLevel = level;
        this.seedY = yCell;
        this.refreshAt = now + REFRESH_MS;
        this.minBlockX = minX;
        this.minBlockZ = minZ;
        Arrays.fill(this.supports, 0L);
        Arrays.fill(this.air, 0L);
        this.height = this.floorBelow(level, feet);
        if (!this.hasSurface()) return;

        int belowY = Mth.floor(this.height - EPSILON);
        int aboveY = Mth.floor(this.height + EPSILON);
        for (int z = this.minBlockZ; z < this.minBlockZ + SIZE / 2; z++) {
            for (int x = this.minBlockX; x < this.minBlockX + SIZE / 2; x++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                if (chunk == null) continue;
                for (int dz = 0; dz < 2; dz++) {
                    for (int dx = 0; dx < 2; dx++) {
                        double localX = 0.25 + dx * 0.5;
                        double localZ = 0.25 + dz * 0.5;
                        Material above = this.sample(level, chunk, x, aboveY, z, localX, this.height + EPSILON, localZ);
                        if (above == Material.SOLID || above == Material.FLUID) continue;
                        Material below = this.sample(level, chunk, x, belowY, z, localX, this.height - EPSILON, localZ);
                        int row = (z - this.minBlockZ) * 2 + dz;
                        long bit = 1L << ((x - this.minBlockX) * 2 + dx);
                        if (below == Material.SOLID) this.supports[row] |= bit;
                        if (below == Material.AIR && above == Material.AIR) this.air[row] |= bit;
                    }
                }
            }
        }
    }

    private double floorBelow(ClientLevel level, Vec3 feet) {
        int x = Mth.floor(feet.x);
        int z = Mth.floor(feet.z);
        LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) return Double.NaN;
        for (int y = Math.min(Mth.floor(feet.y + EPSILON), level.getMaxY()); y >= level.getMinY(); y--) {
            BlockState state = chunk.getBlockState(this.cursor.set(x, y, z));
            if (state.isAir()) continue;
            if (!state.getFluidState().isEmpty()) return Double.NaN;
            double top = y + state.getCollisionShape(level, this.cursor).max(Direction.Axis.Y, feet.z - z, feet.x - x);
            if (Double.isFinite(top) && top <= feet.y + EPSILON) return top;
        }
        return Double.NaN;
    }

    private Material sample(ClientLevel level, LevelChunk chunk, int x, int y, int z,
                            double localX, double sampleY, double localZ) {
        BlockState state = chunk.getBlockState(this.cursor.set(x, y, z));
        if (!state.getFluidState().isEmpty()) return Material.FLUID;
        VoxelShape shape = state.getCollisionShape(level, this.cursor);
        if (contains(shape, localX, sampleY - y, localZ)) return Material.SOLID;

        // Fences and walls may extend above the block that owns their collision shape.
        BlockState lower = chunk.getBlockState(this.cursor.set(x, y - 1, z));
        VoxelShape lowerShape = lower.getCollisionShape(level, this.cursor);
        if (contains(lowerShape, localX, sampleY - (y - 1), localZ)) return Material.SOLID;

        // An empty part of a stair is air, but a non-colliding plant isn't a drop.
        return state.isAir() || !shape.isEmpty() ? Material.AIR : Material.OTHER;
    }

    private static boolean contains(VoxelShape shape, double x, double y, double z) {
        return !shape.isEmpty() && shape.getShape().isFullWide(
            shape.findIndex(Direction.Axis.X, x), shape.findIndex(Direction.Axis.Y, y), shape.findIndex(Direction.Axis.Z, z));
    }

    public boolean hasSurface() {
        return Double.isFinite(this.height);
    }

    public double height() {
        return this.height;
    }

    public float originGridX(Vec3 feet) {
        return (float)((feet.x - this.minBlockX) * 2.0);
    }

    public float originGridZ(Vec3 feet) {
        return (float)((feet.z - this.minBlockZ) * 2.0);
    }

    public void writeRows(Std140Builder builder) {
        for (int z = 0; z < SIZE; z++) {
            long support = this.supports[z];
            long space = this.air[z];
            builder.putIVec4((int)support, (int)(support >>> 32), (int)space, (int)(space >>> 32));
        }
    }

    private enum Material { AIR, SOLID, FLUID, OTHER }
}
