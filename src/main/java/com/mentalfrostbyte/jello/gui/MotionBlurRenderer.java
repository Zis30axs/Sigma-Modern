package com.mentalfrostbyte.jello.gui;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import java.util.Optional;
import net.minecraft.client.CameraType;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/** MakeUp camera motion blur. Only the camera transform and position carry over between frames. */
public final class MotionBlurRenderer implements AutoCloseable {
    private @Nullable TextureTarget output;
    private @Nullable Frame previous;

    record Frame(Matrix4fc worldToClip, Vec3 position, @Nullable Entity camera, CameraType view,
                 int width, int height, boolean forwardDepth, long nanos) {
        boolean follows(Frame last) {
            long dt = nanos - last.nanos;
            return dt > 0 && dt <= 250_000_000L && camera == last.camera && view == last.view
                    && width == last.width && height == last.height && forwardDepth == last.forwardDepth
                    && position.distanceToSqr(last.position) <= 16 * 16;
        }

        /** Maps this frame's NDC xy and sampled [0,1] depth to the previous frame's homogeneous clip space. */
        Matrix4f previousClip(Frame last, boolean zeroToOne) {
            Matrix4f inverse = new Matrix4f(worldToClip).invert();
            if (!zeroToOne) inverse.translate(0F, 0F, -1F).scale(1F, 1F, 2F);
            // Subtract before converting to float to preserve sub-block movement far from the origin.
            Vec3 delta = position.subtract(last.position);
            return new Matrix4f(last.worldToClip).translate((float)delta.x, (float)delta.y, (float)delta.z).mul(inverse);
        }
    }

    public void apply(RenderTarget scene, float strength, @Nullable Entity camera, CameraType view, Vec3 position,
                      Matrix4fc projection, Matrix4fc modelView, boolean forwardDepth, long now) {
        if (!(strength > 0F) || scene.width <= 0 || scene.height <= 0 || scene.getDepthTextureView() == null) {
            close();
            return;
        }

        Frame last = previous;
        Frame current = new Frame(new Matrix4f(projection).mul(modelView), position, camera, view,
                scene.width, scene.height, forwardDepth, now);
        previous = current;
        if (last == null || !current.follows(last)
                || (position.equals(last.position) && current.worldToClip.equals(last.worldToClip))) return;

        var device = RenderSystem.getDevice();
        Matrix4f reprojection = current.previousClip(last, device.getDeviceInfo().isZZeroToOne());
        if (!reprojection.isFinite()) return;
        if (output == null) {
            output = new TextureTarget("Sigma motion blur", scene.width, scene.height, false, GpuFormat.RGBA8_UNORM);
        } else if (output.width != scene.width || output.height != scene.height) {
            output.resize(scene.width, scene.height);
        }

        float seconds = (now - last.nanos) / 1_000_000_000F;
        // Map the original slider midpoint to MakeUp's default strength of 1.
        var params = RenderSystem.getDynamicUniforms().writeTransform(reprojection,
                new Vector4f(2F * strength, seconds, forwardDepth ? 1F : 0F, 0F));
        var encoder = device.createCommandEncoder();
        var samplers = RenderSystem.getSamplerCache();
        try (var pass = encoder.createRenderPass(() -> "Sigma motion blur", output.getColorTextureView(), Optional.empty())) {
            pass.setPipeline(RenderPipelines.SIGMA_MOTION_BLUR);
            pass.setUniform("DynamicTransforms", params);
            pass.bindTexture("Sampler0", scene.getColorTextureView(), samplers.getClampToEdge(FilterMode.LINEAR));
            pass.bindTexture("Sampler1", scene.getDepthTextureView(), samplers.getClampToEdge(FilterMode.NEAREST));
            pass.draw(3, 1, 0, 0);
        }
        encoder.copyTextureToTexture(output.getColorTexture(), scene.getColorTexture(), 0, 0, 0, 0, 0, scene.width, scene.height);
    }

    @Override
    public void close() {
        if (output != null) output.destroyBuffers();
        output = null;
        previous = null;
    }
}
