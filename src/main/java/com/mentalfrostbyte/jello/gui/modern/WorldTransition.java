package com.mentalfrostbyte.jello.gui.modern;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.PostPass;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryStack;

/** A single liquid wave on the supporting surface at the destination. */
public final class WorldTransition {
    private static final Identifier EFFECT = Identifier.withDefaultNamespace("world_transition_sonar");
    private static final String UNIFORM = "SonarConfig";
    private static final int UNIFORM_BYTES = (16 + 4 + 4) * Float.BYTES + LiquidSurface.UNIFORM_BYTES;
    private static final Vector4fc BLACK = new Vector4f(0, 0, 0, 1);
    private static final long REVEAL_MS = 450L;
    private final LiquidSurface surface = new LiquidSurface();
    private long startedAt = -1L;
    private @Nullable BlockPos waveOrigin;
    private long readyAt = -1L;
    private boolean firstRevealFrame;

    /** Hold the wave until the first frame after the destination is ready. */
    public static WorldTransition forLite() {
        WorldTransition transition = new WorldTransition();
        transition.firstRevealFrame = true;
        return transition;
    }

    public void reveal() {
        this.readyAt = Util.getMillis();
    }

    public boolean isRevealing() {
        return this.readyAt >= 0L;
    }

    public boolean isFinished() {
        return this.isRevealing() && Util.getMillis() - this.readyAt >= REVEAL_MS;
    }

    float revealProgress(long now) {
        if (!this.isRevealing() || this.firstRevealFrame) return 0F;
        return Math.clamp((now - this.readyAt) / (float)REVEAL_MS, 0F, 1F);
    }

    void frameRendered(long now) {
        if (!this.firstRevealFrame || !this.isRevealing()) return;
        // Start both clocks together after the first shader compilation and terrain pass.
        this.firstRevealFrame = false;
        this.readyAt = now;
        if (this.startedAt >= 0L) this.startedAt = now;
    }

    public void render(Minecraft mc, RenderTarget target, GraphicsResourceAllocator allocator,
                       CameraRenderState camera, Matrix4fc view, Matrix4fc projection) {
        long now = Util.getMillis();
        float reveal = this.revealProgress(now);
        if (reveal >= 1F) return;

        // Dimension changes render during loading. A Lite wave should only run once, on ready terrain.
        if (this.firstRevealFrame && !this.isRevealing()) {
            RenderSystem.getDevice().createCommandEncoder().clearColorTexture(target.getColorTexture(), BLACK);
            return;
        }

        PostChain chain = mc.getShaderManager().getPostChain(EFFECT, LevelTargetBundle.MAIN_TARGETS);
        if (chain != null && mc.player != null && mc.level != null) {
            // The depth sample is in [0,1]. Legacy OpenGL and Iris shader packs use [-1,1] clip Z.
            Matrix4f clipToRelative = new Matrix4f(projection).mul(view).invert();
            if (!RenderSystem.getDevice().getDeviceInfo().isZZeroToOne()) {
                clipToRelative.translate(0, 0, -1).scale(1, 1, 2);
            }

            Vec3 cameraPos = camera.pos;
            Vec3 origin = mc.player.position();
            this.surface.update(mc.level, origin, now);
            float seconds = -1F;
            float surfaceOffset = 0F;
            if (this.surface.hasSurface()) {
                surfaceOffset = (float)(this.surface.height() - origin.y);
                BlockPos ground = BlockPos.containing(origin.x, this.surface.height() - 0.0001, origin.z);
                if (!ground.equals(this.waveOrigin)) {
                    this.waveOrigin = ground;
                    this.startedAt = -1L;
                }
                // Start when a wave can actually appear, even if chunk meshing took several seconds.
                if (this.startedAt < 0L && (this.isRevealing() || mc.levelRenderer.isSectionCompiledAndVisible(ground))) {
                    this.startedAt = now;
                }
                if (this.startedAt >= 0L) seconds = (now - this.startedAt) * 0.001F;
            }

            try (MemoryStack stack = MemoryStack.stackPush()) {
                Std140Builder parameters = Std140Builder.onStack(stack, UNIFORM_BYTES)
                    .putMat4f(clipToRelative)
                    .putVec4((float)(cameraPos.x - origin.x), (float)(cameraPos.y - origin.y),
                             (float)(cameraPos.z - origin.z), seconds)
                    .putVec4(this.surface.originGridX(origin), this.surface.originGridZ(origin),
                             surfaceOffset, reveal * reveal * (3F - 2F * reveal));
                this.surface.writeRows(parameters);
                if (uploadParameters(chain, parameters.get())) {
                    chain.process(target, allocator);
                    this.frameRendered(Util.getMillis());
                    return;
                }
            }
        }

        RenderSystem.getDevice().createCommandEncoder().clearColorTexture(target.getColorTexture(), BLACK);
    }

    private static boolean uploadParameters(PostChain chain, ByteBuffer parameters) {
        for (PostPass pass : chain.sodiumExtra$getPasses()) {
            Map<String, GpuBuffer> uniforms = pass.sodiumExtra$getCustomUniforms();
            GpuBuffer buffer = uniforms.get(UNIFORM);
            if (buffer == null) continue;

            // JSON post uniforms start immutable. The pass owns the replacement across frames and
            // releases it on resource reload along with its other uniforms.
            if ((buffer.usage() & GpuBuffer.USAGE_COPY_DST) == 0 || buffer.size() != UNIFORM_BYTES) {
                GpuBuffer writable = RenderSystem.getDevice().createBuffer(() -> UNIFORM,
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, parameters);
                uniforms.put(UNIFORM, writable);
                buffer.close();
            } else {
                RenderSystem.getDevice().createCommandEncoder().writeToBuffer(buffer.slice(), parameters);
            }
            return true;
        }
        return false;
    }
}
