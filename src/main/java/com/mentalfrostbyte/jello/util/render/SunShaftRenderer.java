package com.mentalfrostbyte.jello.util.render;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.BlendFactor;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import java.util.Optional;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/** Integrates illuminated air between the eye and opaque surfaces, then upsamples against their original depth. */
public final class SunShaftRenderer implements AutoCloseable {
    private static final BindGroupLayout PARAMETERS = BindGroupLayout.builder().withUniform("SunShafts", UniformType.UNIFORM_BUFFER).build();
    private static final ColorTargetState SCATTERING_TARGET = new ColorTargetState(Optional.empty(), GpuFormat.RG8_UNORM,
            ColorTargetState.WRITE_RED | ColorTargetState.WRITE_GREEN);
    private static final RenderPipeline VOLUME = pipeline("sun_shafts_volume", BindGroupLayouts.SAMPLER0_SAMPLER1, SCATTERING_TARGET);
    private static final RenderPipeline RESOLVE = pipeline("sun_shafts_resolve", BindGroupLayouts.SAMPLER0, SCATTERING_TARGET);
    private static final RenderPipeline COMPOSITE = pipeline("sun_shafts_composite", BindGroupLayouts.SAMPLER0_SAMPLER1, new ColorTargetState(
            Optional.of(new BlendFunction(BlendFactor.ONE_MINUS_DST_COLOR, BlendFactor.ONE, BlendFactor.ZERO, BlendFactor.ONE)),
            GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_COLOR));

    private @Nullable TextureTarget volume;
    private @Nullable TextureTarget resolved;
    private @Nullable MappableRingBuffer parameters;

    private static RenderPipeline pipeline(String name, BindGroupLayout textures, ColorTargetState target) {
        return RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("sigma", "pipeline/" + name))
                .withVertexShader("core/screenquad")
                .withFragmentShader(Identifier.fromNamespaceAndPath("sigma", "core/" + name))
                .withBindGroupLayout(textures).withBindGroupLayout(PARAMETERS)
                .withColorTargetState(target).withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();
    }

    /** Opaque world depth is complete here; glass, water, weather and the hand draw over the scattered light later. */
    public void render(RenderTarget scene, SunShaftFrame sun, SunShadowMap shadow) {
        if (scene.width < 1 || scene.height < 1 || scene.getColorTextureView() == null || scene.getDepthTextureView() == null) return;
        // Preserve the aspect ratio and avoid multiplying integration cost on 4K and ultrawide displays.
        float scale = Math.min(0.25F, 640F / Math.max(scene.width, scene.height));
        int width = Math.max(1, (int) Math.ceil(scene.width * scale));
        int height = Math.max(1, (int) Math.ceil(scene.height * scale));
        if (volume == null) {
            volume = new TextureTarget("Sunlit air and depth", width, height, false, GpuFormat.RG8_UNORM);
            resolved = new TextureTarget("Filtered sunlit air", width, height, false, GpuFormat.RG8_UNORM);
        } else if (volume.width != width || volume.height != height) {
            volume.resize(width, height);
            resolved.resize(width, height);
        }
        if (parameters == null) {
            parameters = new MappableRingBuffer(() -> "Sun shaft parameters", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, 160);
        }
        GpuBuffer buffer = parameters.currentBuffer();
        try (GpuBufferSlice.MappedView view = buffer.map(false, true)) {
            Std140Builder.intoBuffer(view.data())
                    .putMat4f(sun.inverseViewProjection()).putMat4f(shadow.cameraRelativeToShadow())
                    .putVec4(shadow.sunX(), shadow.sunY(), shadow.sunZ(), 0F)
                    .putVec4(sun.red(), sun.green(), sun.blue(), sun.strength());
        }
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        var nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        var linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        try (RenderPass pass = encoder.createRenderPass(() -> "Sun shaft volume", volume.getColorTextureView(), Optional.empty())) {
            pass.setPipeline(VOLUME);
            pass.setUniform("SunShafts", buffer);
            pass.bindTexture("Sampler0", scene.getDepthTextureView(), nearest);
            pass.bindTexture("Sampler1", shadow.textureView(), linear);
            pass.draw(3, 1, 0, 0);
        }
        try (RenderPass pass = encoder.createRenderPass(() -> "Sun shaft local contrast", resolved.getColorTextureView(), Optional.empty())) {
            pass.setPipeline(RESOLVE);
            pass.setUniform("SunShafts", buffer);
            pass.bindTexture("Sampler0", volume.getColorTextureView(), linear);
            pass.draw(3, 1, 0, 0);
        }
        try (RenderPass pass = encoder.createRenderPass(() -> "Sun shaft depth-aware composite", scene.getColorTextureView(), Optional.empty())) {
            pass.setPipeline(COMPOSITE);
            pass.setUniform("SunShafts", buffer);
            pass.bindTexture("Sampler0", resolved.getColorTextureView(), linear);
            pass.bindTexture("Sampler1", scene.getDepthTextureView(), nearest);
            pass.draw(3, 1, 0, 0);
        }
        parameters.rotate();
    }

    @Override
    public void close() {
        if (volume != null) volume.destroyBuffers();
        if (resolved != null) resolved.destroyBuffers();
        if (parameters != null) parameters.close();
        volume = null;
        resolved = null;
        parameters = null;
    }
}
