package com.mentalfrostbyte.jello.util.render;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.IdentityHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/** A near-field orthographic first-blocker map. The camera can move and rotate independently of its light-space grid. */
public final class SunShadowMap {
    private static final int SIZE = 96;
    private static final double WIDTH = 48, SUNWARD = 64, DEPTH = 96;
    private static final double DEFAULT_PIVOT_DEPTH = (SUNWARD - 8) / DEPTH;
    private static final double SUN_JUMP_COSINE = Math.cos(Math.toRadians(3));
    private static final int[] OPENING_RADII = {2, 4, 7};
    private static final int RAYS_PER_FRAME = SIZE * 6;
    private static final long BUDGET_NS = 650_000L;
    private static final double EPSILON = 1e-7;
    private static final AABB[] CLEAR = {}, LEAVES = {}, FULL = {};
    private static @Nullable SunShadowMap current;

    private final ClientLevel level;
    private final int[] depths = new int[SIZE * SIZE];
    private final int[] entryDepthHistogram = new int[128];
    private final ByteBuffer pixels = MemoryUtil.memAlloc(SIZE * SIZE * 2 * Short.BYTES);
    private final IdentityHashMap<BlockState, AABB[]> shapes = new IdentityHashMap<>();
    private final Matrix4f transform = new Matrix4f();
    private @Nullable GpuTexture texture;
    private @Nullable GpuTextureView view;
    private @Nullable GpuBuffer upload;
    private @Nullable Projection published, building;
    private int nextTexel, nextOpening, entryCount;
    private float sunX, sunY, sunZ;
    private boolean dirty, visible;

    private SunShadowMap(ClientLevel level) {
        this.level = level;
    }

    /** Called once per eligible rendered frame on the render thread. Incomplete maps are never published. */
    public static @Nullable SunShadowMap update(ClientLevel level, Vec3 camera, float sunX, float sunY, float sunZ) {
        if (current == null || current.level != level) {
            release();
            current = new SunShadowMap(level);
        }
        return current.advance(camera, sunX, sunY, sunZ);
    }

    public GpuTextureView textureView() { return view; }
    public Matrix4fc cameraRelativeToShadow() { return transform; }
    public float sunX() { return sunX; }
    public float sunY() { return sunY; }
    public float sunZ() { return sunZ; }

    public static void release() {
        if (current != null) {
            if (current.view != null) current.view.close();
            if (current.texture != null) current.texture.close();
            if (current.upload != null) current.upload.close();
            MemoryUtil.memFree(current.pixels);
            current = null;
        }
    }

    public static void blockChanged(ClientLevel level, BlockPos pos) {
        Projection p = trackedProjection(level);
        if (p == null) return;
        double x = pos.getX() + 0.5 - p.x, y = pos.getY() + 0.5 - p.y, z = pos.getZ() + 0.5 - p.z;
        double u = x * p.ux + y * p.uy;
        double v = x * p.vx + y * p.vy + z * p.vz;
        double alongSun = x * p.sx + y * p.sy + z * p.sz;
        // A unit cube projects at most sqrt(3)/2 blocks from its center onto any unit axis.
        if (Math.abs(u) <= WIDTH / 2 + 0.87 && Math.abs(v) <= WIDTH / 2 + 0.87
                && alongSun >= SUNWARD - DEPTH - 0.87 && alongSun <= SUNWARD + 0.87) current.dirty = true;
    }

    public static void chunkChanged(ClientLevel level, ChunkPos pos) {
        Projection p = trackedProjection(level);
        if (p == null) return;
        double depthCenter = SUNWARD - DEPTH / 2;
        double x = pos.getMinBlockX() + 8 - (p.x + depthCenter * p.sx);
        double z = pos.getMinBlockZ() + 8 - (p.z + depthCenter * p.sz);
        double halfX = WIDTH / 2 * (Math.abs(p.ux) + Math.abs(p.vx)) + DEPTH / 2 * Math.abs(p.sx);
        double halfZ = WIDTH / 2 * Math.abs(p.vz) + DEPTH / 2 * Math.abs(p.sz);
        if (Math.abs(x) <= halfX + 8 && Math.abs(z) <= halfZ + 8) current.dirty = true;
    }

    private static @Nullable Projection trackedProjection(ClientLevel level) {
        if (current == null || current.dirty || current.level != level) return null;
        return current.building != null ? current.building : current.published;
    }

    private @Nullable SunShadowMap advance(Vec3 camera, float sx, float sy, float sz) {
        // Compare consecutive eligible frames, including initial builds and empty maps. A time command
        // can move the sun abruptly before either cached projection exhausts its cumulative drift limit.
        boolean sunJumped = sunX * sx + sunY * sy + sunZ * sz < SUN_JUMP_COSINE;
        if (published != null && (sunJumped || published.stale(camera, sx, sy, sz, 16, 0.985))) published = null;
        if (building != null && (sunJumped || building.stale(camera, sx, sy, sz, 16, 0.985))) building = null;
        sunX = sx;
        sunY = sy;
        sunZ = sz;
        if (building == null && (dirty || published == null || published.stale(camera, sx, sy, sz, 4, 0.99995))) {
            building = new Projection(camera, sx, sy, sz);
            nextTexel = 0;
            nextOpening = 0;
            entryCount = 0;
            Arrays.fill(entryDepthHistogram, 0);
            dirty = false;
        }
        if (building != null) {
            long end = System.nanoTime() + BUDGET_NS;
            int limit = Math.min(nextTexel + RAYS_PER_FRAME, SIZE * SIZE);
            while (nextTexel < limit) {
                int batch = Math.min(nextTexel + 24, limit);
                for (; nextTexel < batch; nextTexel++) {
                    double u = ((nextTexel % SIZE + 0.5) / SIZE - 0.5) * WIDTH;
                    double v = ((nextTexel / SIZE + 0.5) / SIZE - 0.5) * WIDTH;
                    double hit = trace(building, u, v);
                    depths[nextTexel] = (int) Math.round(hit * (65535.0 / DEPTH));
                }
                if (System.nanoTime() >= end) break;
            }
            if (nextTexel == SIZE * SIZE) {
                // Reuse the same per-frame budget. Publish the paired depth channels together.
                while (nextOpening < depths.length && System.nanoTime() < end) {
                    int batch = Math.min(nextOpening + 64, depths.length);
                    for (; nextOpening < batch; nextOpening++) {
                        int entry = openingDepth(depths, SIZE, nextOpening);
                        int exit = depths[nextOpening];
                        if (exit - entry >= 65535 / DEPTH) {
                            entryDepthHistogram[entry >>> 9]++;
                            entryCount++;
                        }
                        int offset = nextOpening * (2 * Short.BYTES);
                        pixels.putShort(offset, (short) exit);
                        pixels.putShort(offset + Short.BYTES, (short) entry);
                    }
                }
            }
            if (nextOpening == SIZE * SIZE) {
                visible = entryCount > 0;
                if (visible) {
                    building.pivotDepth = medianEntryDepth();
                    uploadDepth();
                }
                published = building;
                building = null;
            }
        }
        if (published == null || !visible) return null;
        published.transform(camera, sx, sy, sz, transform);
        return this;
    }

    /** Anchor the shear to the typical opening, so nearby canopy and window edges stay on their casters. */
    private double medianEntryDepth() {
        int remaining = (entryCount + 1) / 2;
        for (int i = 0; i < entryDepthHistogram.length; i++) {
            remaining -= entryDepthHistogram[i];
            if (remaining <= 0) return (i + 0.5) / entryDepthHistogram.length;
        }
        return DEFAULT_PIVOT_DEPTH;
    }

    /** First light-space depth at which opposite silhouettes enclose this sunlit column. */
    static int openingDepth(int[] depths, int width, int index) {
        int x = index % width, y = index / width;
        int entry = depths[index];
        for (int r : OPENING_RADII) {
            boolean horizontal = x >= r && x + r < width;
            boolean vertical = y >= r && y + r < width;
            if (horizontal) entry = Math.min(entry, Math.max(depths[index - r], depths[index + r]));
            int dy = r * width;
            if (vertical) entry = Math.min(entry, Math.max(depths[index - dy], depths[index + dy]));
            int diagonal = (int)(r * 0.707106781 + 0.5);
            if (x >= diagonal && x + diagonal < width && y >= diagonal && y + diagonal < width) {
                int diagonalY = diagonal * width;
                entry = Math.min(entry, Math.max(depths[index - diagonalY - diagonal], depths[index + diagonalY + diagonal]));
                entry = Math.min(entry, Math.max(depths[index - diagonalY + diagonal], depths[index + diagonalY - diagonal]));
            }
        }
        return entry;
    }

    private void uploadDepth() {
        var device = RenderSystem.getDevice();
        if (texture == null) {
            try {
                texture = device.createTexture("Sigma solar occluders", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                    GpuFormat.RG16_UNORM, SIZE, SIZE, 1, 1);
                view = device.createTextureView(texture);
                upload = device.createBuffer(() -> "Sigma solar depth upload", GpuBuffer.USAGE_COPY_SRC | GpuBuffer.USAGE_COPY_DST, pixels.capacity());
            } catch (RuntimeException failure) {
                release();
                throw failure;
            }
        }
        // The OpenGL raw writeToTexture path assumes unsigned-byte components. The staging copy
        // uses the destination's actual transfer type, including native 16-bit depth codes.
        var encoder = device.createCommandEncoder();
        var slice = upload.slice();
        encoder.writeToBuffer(slice, pixels);
        encoder.copyBufferToTexture(slice, 0, 0, SIZE, SIZE, texture, 0, 0, SIZE, SIZE, 0, 0);
    }

    static final class Projection {
        final double x, y, z, sx, sy, sz;
        final double ux, uy, vx, vy, vz, rx, ry, rz;
        final int stepX, stepY, stepZ, baseX, baseY, baseZ;
        final int anchorX, anchorY, anchorZ;
        double pivotDepth = DEFAULT_PIVOT_DEPTH;

        Projection(Vec3 camera, float dx, float dy, float dz) {
            anchorX = (int) (Math.rint(camera.x / 4) * 4);
            anchorY = (int) (Math.rint(camera.y / 4) * 4);
            anchorZ = (int) (Math.rint(camera.z / 4) * 4);
            baseX = anchorX & -16;
            baseY = anchorY & -16;
            baseZ = anchorZ & -16;
            double length = Math.sqrt((double) dx * dx + (double) dy * dy + (double) dz * dz);
            sx = dx / length;
            sy = dy / length;
            sz = dz / length;
            double xy = Math.hypot(sx, sy);
            ux = xy > 0 ? sy / xy : 1;
            uy = xy > 0 ? -sx / xy : 0;
            vx = uy * sz;
            vy = -ux * sz;
            vz = ux * sy - uy * sx;
            // Keep overlapping texels on the same world-space sun rays when the camera crosses a
            // four-block cache anchor. A correction in the light plane leaves the depth origin intact.
            double texel = WIDTH / SIZE;
            double u = anchorX * ux + anchorY * uy;
            double v = anchorX * vx + anchorY * vy + anchorZ * vz;
            double offsetU = Math.rint(u / texel) * texel - u;
            double offsetV = Math.rint(v / texel) * texel - v;
            x = anchorX + offsetU * ux + offsetV * vx;
            y = anchorY + offsetU * uy + offsetV * vy;
            z = anchorZ + offsetV * vz;
            rx = reciprocal(-sx);
            ry = reciprocal(-sy);
            rz = reciprocal(-sz);
            stepX = rx < 0 ? -1 : 1;
            stepY = ry < 0 ? -1 : 1;
            stepZ = rz < 0 ? -1 : 1;
        }

        boolean stale(Vec3 camera, float sunX, float sunY, float sunZ, double distance, double cosine) {
            return camera.distanceToSqr(anchorX, anchorY, anchorZ) > distance * distance || sx * sunX + sy * sunY + sz * sunZ < cosine;
        }

        void transform(Vec3 camera, double liveX, double liveY, double liveZ, Matrix4f m) {
            double cx = camera.x - x, cy = camera.y - y, cz = camera.z - z;
            // In cached UV/depth space the current sun has a small lateral slope. Remove that slope
            // around the nearby caster plane: every point along a current sunlight ray now has the
            // same UV, even before the next geometry rebuild completes. Depth remains in atlas units.
            double dotSun = liveX * sx + liveY * sy + liveZ * sz;
            double shearU = (liveX * ux + liveY * uy) * (DEPTH / WIDTH) / dotSun;
            double shearV = (liveX * vx + liveY * vy + liveZ * vz) * (DEPTH / WIDTH) / dotSun;
            double zx = -sx / DEPTH, zy = -sy / DEPTH, zz = -sz / DEPTH;
            double z0 = SUNWARD / DEPTH + cx * zx + cy * zy + cz * zz;
            m.set((float)(ux/WIDTH + shearU*zx), (float)(vx/WIDTH + shearV*zx), (float)zx, 0,
                  (float)(uy/WIDTH + shearU*zy), (float)(vy/WIDTH + shearV*zy), (float)zy, 0,
                  (float)(shearU*zz), (float)(vz/WIDTH + shearV*zz), (float)zz, 0,
                  (float)(0.5 + (cx*ux + cy*uy)/WIDTH + shearU*(z0-pivotDepth)),
                  (float)(0.5 + (cx*vx + cy*vy + cz*vz)/WIDTH + shearV*(z0-pivotDepth)), (float)z0, 1);
        }
    }

    private static double reciprocal(double dir) {
        return Math.abs(dir) < 1e-12 ? 1e30 : 1 / dir;
    }

    static double boundary(double origin, int block, int stride, int step, double reciprocal) {
        if (reciprocal == 1e30) return Double.POSITIVE_INFINITY;
        return ((block & -stride) + (step > 0 ? stride : 0) - origin) * reciprocal;
    }

    static int enteredCell(double origin, double direction, double distance) {
        double coordinate = Math.fma(direction, distance + EPSILON, origin);
        if (direction != 0) coordinate = Math.nextAfter(coordinate, Math.copySign(Double.POSITIVE_INFINITY, direction));
        return (int) Math.floor(coordinate);
    }

    /** Traverse whole empty sections in one step, then only actual voxels inside occupied sections. */
    private double trace(Projection p, double u, double v) {
        // Keep DDA coordinates near zero. At the world border even a double cannot represent a tiny
        // advance across an integer cell boundary for a ray grazing that boundary.
        double ox = (p.x - p.baseX) + u*p.ux + v*p.vx + SUNWARD*p.sx;
        double oy = (p.y - p.baseY) + u*p.uy + v*p.vy + SUNWARD*p.sy;
        double oz = (p.z - p.baseZ) + v*p.vz + SUNWARD*p.sz;
        double enter = 0;
        while (enter < DEPTH - EPSILON) {
            int x = enteredCell(ox, -p.sx, enter);
            int y = enteredCell(oy, -p.sy, enter);
            int z = enteredCell(oz, -p.sz, enter);
            double sectionEnd = Math.min(DEPTH, Math.min(boundary(ox,x,16,p.stepX,p.rx),
                Math.min(boundary(oy,y,16,p.stepY,p.ry), boundary(oz,z,16,p.stepZ,p.rz))));
            if (!(sectionEnd > enter)) return enter; // Fail closed if an invalid ray cannot advance.
            if (level.isInsideBuildHeight(p.baseY + y)) {
                LevelChunk chunk = level.getChunkSource().getChunkNow((p.baseX + x) >> 4, (p.baseZ + z) >> 4);
                if (chunk == null) return enter;
                LevelChunkSection section = chunk.getSection(level.getSectionIndex(p.baseY + y));
                if (!section.hasOnlyAir()) {
                    double tx = boundary(ox,x,1,p.stepX,p.rx), ty = boundary(oy,y,1,p.stepY,p.ry), tz = boundary(oz,z,1,p.stepZ,p.rz);
                    while (enter < sectionEnd - EPSILON) {
                        BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                        double exit = Math.min(sectionEnd, Math.min(tx, Math.min(ty, tz)));
                        if (!state.isAir()) {
                            if (state.isSolidRender()) return enter;
                            AABB[] shape = shapes.computeIfAbsent(state, SunShadowMap::occluder);
                            if (shape == FULL) return enter;
                            if (shape == LEAVES) {
                                if (leafCovers(p.baseX + ox-p.sx*enter, p.baseY + oy-p.sy*enter, p.baseZ + oz-p.sz*enter,
                                        p.baseX + x, p.baseY + y, p.baseZ + z)) return enter;
                            } else if (shape != CLEAR) {
                                double t = intersect(shape, p, ox-x, oy-y, oz-z, enter, exit);
                                if (t < DEPTH) return t;
                            }
                        }
                        if (exit >= sectionEnd - EPSILON) break;
                        if (tx <= exit + EPSILON) { x += p.stepX; tx += Math.abs(p.rx); }
                        if (ty <= exit + EPSILON) { y += p.stepY; ty += Math.abs(p.ry); }
                        if (tz <= exit + EPSILON) { z += p.stepZ; tz += Math.abs(p.rz); }
                        enter = exit;
                    }
                }
            }
            enter = sectionEnd;
        }
        return DEPTH;
    }

    private static AABB[] occluder(BlockState state) {
        if (state.is(BlockTags.LEAVES)) return LEAVES;
        if (state.getLightDampening() >= 15) return FULL;
        VoxelShape shape = state.getOcclusionShape();
        if (shape.isEmpty() && (state.is(BlockTags.FENCES) || state.is(BlockTags.FENCE_GATES) || state.is(BlockTags.BARS)
                || state.is(BlockTags.WALLS) || state.is(BlockTags.DOORS) || state.is(BlockTags.TRAPDOORS))) {
            shape = state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        }
        if (shape.isEmpty()) return CLEAR;
        return shape == Shapes.block() ? FULL : shape.toAabbs().toArray(AABB[]::new);
    }

    // Approximate cutout foliage with stable holes on each actual leaf block rather than a solid canopy cube.
    private static boolean leafCovers(double x, double y, double z, int bx, int by, int bz) {
        int h = (int)Math.floor(x*4) * 0x85ebca6b ^ (int)Math.floor(y*4) * 0xc2b2ae35 ^ (int)Math.floor(z*4) * 0x27d4eb2d;
        h ^= bx * 127 + by * 257 + bz * 509;
        h = (h ^ h >>> 16) * 0x7feb352d;
        return (h >>> 28) < 10;
    }

    private static double intersect(AABB[] boxes, Projection p, double x, double y, double z, double enter, double exit) {
        double closest = DEPTH;
        for (AABB box : boxes) {
            double ax = (box.minX-x)*p.rx, bx = (box.maxX-x)*p.rx;
            double ay = (box.minY-y)*p.ry, by = (box.maxY-y)*p.ry;
            double az = (box.minZ-z)*p.rz, bz = (box.maxZ-z)*p.rz;
            double near = Math.max(enter, Math.max(Math.min(ax,bx), Math.max(Math.min(ay,by), Math.min(az,bz))));
            double far = Math.min(exit, Math.min(Math.max(ax,bx), Math.min(Math.max(ay,by), Math.max(az,bz))));
            if (near < far) closest = Math.min(closest, near);
        }
        return closest;
    }
}
