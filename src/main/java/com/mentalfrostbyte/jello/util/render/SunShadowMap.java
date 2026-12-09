package com.mentalfrostbyte.jello.util.render;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.nio.ByteBuffer;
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
    private static final int RAYS_PER_FRAME = SIZE * 6;
    private static final long BUDGET_NS = 650_000L;
    private static final double EPSILON = 1e-7;
    private static final AABB[] CLEAR = {}, LEAVES = {}, FULL = {};
    private static @Nullable SunShadowMap current;

    private final ClientLevel level;
    private final ByteBuffer pixels = MemoryUtil.memAlloc(SIZE * SIZE * Short.BYTES);
    private final IdentityHashMap<BlockState, AABB[]> shapes = new IdentityHashMap<>();
    private final Matrix4f transform = new Matrix4f();
    private @Nullable GpuTexture texture;
    private @Nullable GpuTextureView view;
    private @Nullable GpuBuffer upload;
    private @Nullable Projection published, building;
    private int nextTexel;
    private boolean dirty;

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
    public float sunX() { return (float) published.sx; }
    public float sunY() { return (float) published.sy; }
    public float sunZ() { return (float) published.sz; }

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
        // Do not reuse another location's shadows after teleportation or a large jump in time of day.
        if (published != null && published.stale(camera, sx, sy, sz, 16, 0.985)) published = null;
        if (building != null && building.stale(camera, sx, sy, sz, 16, 0.985)) building = null;
        if (building == null && (dirty || published == null || published.stale(camera, sx, sy, sz, 4, 0.99995))) {
            building = new Projection(camera, sx, sy, sz);
            nextTexel = 0;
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
                    pixels.putShort(nextTexel * Short.BYTES, (short) Math.round(hit * (65535.0 / DEPTH)));
                }
                if (System.nanoTime() >= end) break;
            }
            if (nextTexel == SIZE * SIZE) {
                uploadDepth();
                published = building;
                building = null;
            }
        }
        if (published == null) return null;
        published.transform(camera, transform);
        return this;
    }

    private void uploadDepth() {
        var device = RenderSystem.getDevice();
        if (texture == null) {
            try {
                texture = device.createTexture("Sigma solar occluders", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                    GpuFormat.R16_UNORM, SIZE, SIZE, 1, 1);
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

        void transform(Vec3 camera, Matrix4f m) {
            double cx = camera.x - x, cy = camera.y - y, cz = camera.z - z;
            m.set((float)(ux/WIDTH), (float)(vx/WIDTH), (float)(-sx/DEPTH), 0,
                  (float)(uy/WIDTH), (float)(vy/WIDTH), (float)(-sy/DEPTH), 0,
                  0, (float)(vz/WIDTH), (float)(-sz/DEPTH), 0,
                  (float)(0.5 + (cx*ux + cy*uy)/WIDTH), (float)(0.5 + (cx*vx + cy*vy + cz*vz)/WIDTH),
                  (float)((SUNWARD - cx*sx - cy*sy - cz*sz)/DEPTH), 1);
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
