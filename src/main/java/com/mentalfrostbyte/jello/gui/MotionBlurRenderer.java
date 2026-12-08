package com.mentalfrostbyte.jello.gui;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import java.util.Optional;
import net.minecraft.client.CameraType;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/** Accumulates the finished world image before the GUI is drawn. Owned by the game renderer. */
public final class MotionBlurRenderer implements AutoCloseable {
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final Vector4f CLEAR = new Vector4f();
    private @Nullable TextureTarget history;
    private @Nullable Entity lastCamera;
    private @Nullable CameraType lastView;
    private Vec3 lastPosition = Vec3.ZERO;
    private long lastFrameNanos;

    public void apply(RenderTarget scene, float strength, @Nullable Entity camera, CameraType view, Vec3 position, long now) {
        if (!(strength > 0F) || scene.width <= 0 || scene.height <= 0) {
            close();
            return;
        }

        long elapsed = now - lastFrameNanos;
        boolean seed = history == null || camera != lastCamera || view != lastView
            || position.distanceToSqr(lastPosition) > 16 * 16 || elapsed <= 0 || elapsed > 250_000_000L;
        if (history == null || scene.width != history.width || scene.height != history.height) {
            close();
            // Keep fractional changes between frames. An 8-bit history can retain old pixels indefinitely at high FPS.
            history = new TextureTarget("Sigma motion blur history", scene.width, scene.height, false, GpuFormat.RGBA16_UNORM);
            seed = true;
        }

        // At 60 FPS the strongest setting keeps 90% of the previous image. Time-based decay keeps the trail
        // duration consistent at other frame rates, and the current frame always contributes.
        float currentWeight = seed ? 1F : (float)(1.0 - Math.pow(strength * 0.90, elapsed * 60.0 / 1_000_000_000.0));
        var weight = RenderSystem.getDynamicUniforms().writeTransform(IDENTITY, new Vector4f(1F, 1F, 1F, currentWeight));
        var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        try (RenderPass pass = encoder.createRenderPass(() -> "Sigma motion blur accumulation", history.getColorTextureView(),
                seed ? Optional.of(CLEAR) : Optional.empty())) {
            pass.setPipeline(RenderPipelines.SIGMA_MOTION_BLUR_ACCUMULATE);
            pass.setUniform("DynamicTransforms", weight);
            pass.bindTexture("InSampler", scene.getColorTextureView(), sampler);
            pass.draw(3, 1, 0, 0);
        }
        if (!seed) {
            try (RenderPass pass = encoder.createRenderPass(() -> "Sigma motion blur composite", scene.getColorTextureView(), Optional.empty())) {
                pass.setPipeline(RenderPipelines.SIGMA_MOTION_BLUR_COMPOSITE);
                pass.bindTexture("InSampler", history.getColorTextureView(), sampler);
                pass.draw(3, 1, 0, 0);
            }
        }
        lastCamera = camera;
        lastView = view;
        lastPosition = position;
        lastFrameNanos = now;
    }

    @Override
    public void close() {
        if (history != null) {
            history.destroyBuffers();
            history = null;
            lastCamera = null;
            lastView = null;
        }
    }
}
