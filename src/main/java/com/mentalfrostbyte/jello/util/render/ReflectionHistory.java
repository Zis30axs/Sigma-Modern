package com.mentalfrostbyte.jello.util.render;

import com.mentalfrostbyte.jello.module.impl.render.WaterReflections;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.util.Optional;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.mixin.IrisMixinPlugin;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;

/** Quarter-resolution opaque color and reverse-Z depth, published together to both terrain passes a frame later. */
public final class ReflectionHistory {
    private static final RenderPipeline CAPTURE = RenderPipeline.builder()
        .withLocation(Identifier.fromNamespaceAndPath("sigma", "pipeline/reflection_history"))
        .withVertexShader("core/screenquad")
        .withFragmentShader(Identifier.fromNamespaceAndPath("sigma", "core/reflection_history"))
        .withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1)
        .withColorTargetState(new ColorTargetState(Optional.empty(), GpuFormat.RGBA16_FLOAT, ColorTargetState.WRITE_ALL))
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
        .build();

    private static @Nullable Frame read;
    private static @Nullable Frame write;
    private static boolean available;
    private static boolean capturedThisFrame;
    private static @Nullable ClientLevel level;
    private static @Nullable Entity camera;
    private static @Nullable CameraType view;

    private ReflectionHistory() {}

    public static final class Frame {
        private final TextureTarget target;
        private final Matrix4f viewProjection = new Matrix4f();
        private Vec3 position = Vec3.ZERO;

        private Frame(int width, int height) {
            target = new TextureTarget("Sigma reflection history", width, height, false, GpuFormat.RGBA16_FLOAT);
        }

        public GpuTextureView textureView() {
            return target.getColorTextureView();
        }

        public int width() {
            return target.width;
        }

        public int height() {
            return target.height;
        }

        public Matrix4fc viewProjection() {
            return viewProjection;
        }

        public Vec3 cameraPosition() {
            return position;
        }
    }

    /** Valid only during the current frame. */
    public static @Nullable Frame previous() {
        return available ? read : null;
    }

    public static void beginFrame(RenderTarget scene, CameraRenderState state, CameraType cameraType) {
        Minecraft mc = Minecraft.getInstance();
        if (!(WaterReflections.activeStrength() > 0F) || mc.level == null || !state.initialized || state.isPanoramicMode
                || mc.gameRenderer.isRenderingWorldTransition() || (IrisMixinPlugin.isEnabled() && Iris.isPackInUseQuick())
                || scene.width < 1 || scene.height < 1 || scene.getColorTextureView() == null || scene.getDepthTextureView() == null) {
            release();
            return;
        }

        int w = (scene.width + 3) / 4, h = (scene.height + 3) / 4;
        Entity entity = mc.getCameraEntity();
        if (write == null || write.width() != w || write.height() != h) {
            release();
            write = new Frame(w, h);
            read = new Frame(w, h);
        }
        // The capture from the preceding frame becomes public before opaque terrain starts. Keep that same
        // snapshot bound for translucent water even after this frame's opaque capture has completed.
        Frame swap = read;
        read = write;
        write = swap;
        available = level == mc.level && entity == camera && cameraType == view && read.position.distanceToSqr(state.pos) < 256.0;
        level = mc.level;
        camera = entity;
        view = cameraType;
    }

    public static void capture(RenderTarget scene, Matrix4fc projection, Matrix4fc modelView, Vec3 position) {
        if (write == null) return;
        var nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "Sigma capture opaque reflections", write.textureView(), Optional.empty())) {
            pass.setPipeline(CAPTURE);
            pass.bindTexture("Sampler0", scene.getColorTextureView(), nearest);
            pass.bindTexture("Sampler1", scene.getDepthTextureView(), nearest);
            pass.draw(3, 1, 0, 0);
        }
        write.viewProjection.set(projection).mul(modelView);
        write.position = position;
        capturedThisFrame = true;
    }

    /** Also runs on menu frames without a world pass, so an unloaded world's buffers are freed. */
    public static void endFrame() {
        if (!capturedThisFrame && write != null) release();
        capturedThisFrame = false;
    }

    public static void release() {
        available = false;
        capturedThisFrame = false;
        if (read != null) read.target.destroyBuffers();
        if (write != null) write.target.destroyBuffers();
        read = null;
        write = null;
        level = null;
        camera = null;
        view = null;
    }
}
