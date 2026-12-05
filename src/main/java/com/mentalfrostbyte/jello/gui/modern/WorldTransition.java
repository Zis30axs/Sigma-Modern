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
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.lwjgl.system.MemoryStack;

/** Scans the destination's visible surfaces using the depth from its world render pass. */
public final class WorldTransition {
    private static final Identifier EFFECT = Identifier.withDefaultNamespace("world_transition_sonar");
    private static final String UNIFORM = "SonarConfig";
    private static final int UNIFORM_BYTES = (16 + 4 + 4) * Float.BYTES;
    private static final Vector4fc BLACK = new Vector4f(0, 0, 0, 1);
    private static final long REVEAL_MS = 450L;
    private final long startedAt = Util.getMillis();
    private long readyAt = -1L;

    public void reveal() {
        this.readyAt = Util.getMillis();
    }

    public boolean isRevealing() {
        return this.readyAt >= 0L;
    }

    public boolean isFinished() {
        return this.isRevealing() && Util.getMillis() - this.readyAt >= REVEAL_MS;
    }

    public void render(Minecraft mc, RenderTarget target, GraphicsResourceAllocator allocator,
                       CameraRenderState camera, Matrix4fc view, Matrix4fc projection) {
        long now = Util.getMillis();
        float reveal = this.isRevealing() ? Math.clamp((now - this.readyAt) / (float)REVEAL_MS, 0F, 1F) : 0F;
        if (reveal >= 1F) return;

        PostChain chain = mc.getShaderManager().getPostChain(EFFECT, LevelTargetBundle.MAIN_TARGETS);
        if (chain != null && mc.player != null) {
            // The depth sample is in [0,1]. Legacy OpenGL and Iris shader packs use [-1,1] clip Z.
            Matrix4f clipToRelative = new Matrix4f(projection).mul(view).invert();
            if (!RenderSystem.getDevice().getDeviceInfo().isZZeroToOne()) {
                clipToRelative.translate(0, 0, -1).scale(1, 1, 2);
            }

            Vec3 cameraPos = camera.pos;
            Vec3 origin = mc.player.position();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                ByteBuffer parameters = Std140Builder.onStack(stack, UNIFORM_BYTES)
                    .putMat4f(clipToRelative)
                    .putVec4((float)(cameraPos.x - origin.x), (float)(cameraPos.y - origin.y),
                             (float)(cameraPos.z - origin.z), (now - this.startedAt) * 0.001F)
                    .putVec4(fraction(cameraPos.x), fraction(cameraPos.y), fraction(cameraPos.z),
                             reveal * reveal * (3F - 2F * reveal))
                    .get();
                if (uploadParameters(chain, parameters)) {
                    chain.process(target, allocator);
                    return;
                }
            }
        }

        RenderSystem.getDevice().createCommandEncoder().clearColorTexture(target.getColorTexture(), BLACK);
    }

    private static float fraction(double coordinate) {
        return (float)(coordinate - Math.floor(coordinate));
    }

    private static boolean uploadParameters(PostChain chain, ByteBuffer parameters) {
        for (PostPass pass : chain.sodiumExtra$getPasses()) {
            Map<String, GpuBuffer> uniforms = pass.sodiumExtra$getCustomUniforms();
            GpuBuffer buffer = uniforms.get(UNIFORM);
            if (buffer == null || buffer.size() != UNIFORM_BYTES) continue;

            // JSON post uniforms start immutable. The pass owns the replacement across frames and
            // releases it on resource reload along with its other uniforms.
            if ((buffer.usage() & GpuBuffer.USAGE_COPY_DST) == 0) {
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
