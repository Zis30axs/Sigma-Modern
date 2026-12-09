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

/** Atmospheric scattering from the visible part of the sun through this frame's opaque silhouettes. */
public final class SunShaftRenderer implements AutoCloseable {
    private static final BindGroupLayout PARAMETERS = BindGroupLayout.builder().withUniform("SunShafts", UniformType.UNIFORM_BUFFER).build();
    private static final ColorTargetState INTENSITY = new ColorTargetState(Optional.empty(), GpuFormat.R8_UNORM, ColorTargetState.WRITE_RED);
    private static final ColorTargetState SCREEN = new ColorTargetState(
            Optional.of(new BlendFunction(BlendFactor.ONE_MINUS_DST_COLOR, BlendFactor.ONE, BlendFactor.ZERO, BlendFactor.ONE)),
            GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_COLOR);
    private static final RenderPipeline MASK = pipeline("sun_shafts_mask", INTENSITY).withBindGroupLayout(BindGroupLayouts.SAMPLER0).build();
    private static final RenderPipeline RADIAL = pipeline("sun_shafts_radial", INTENSITY)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0).withBindGroupLayout(PARAMETERS).build();
    private static final RenderPipeline COMPOSITE = pipeline("sun_shafts_composite", SCREEN)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1).withBindGroupLayout(PARAMETERS).build();

    private @Nullable TextureTarget occlusion;
    private @Nullable TextureTarget shafts;
    private @Nullable MappableRingBuffer parameters;
    private boolean captured;

    private static RenderPipeline.Builder pipeline(String name, ColorTargetState target) {
        return RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("sigma", "pipeline/" + name))
                .withVertexShader("core/screenquad")
                .withFragmentShader(Identifier.fromNamespaceAndPath("sigma", "core/" + name))
                .withColorTargetState(target)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES);
    }

    /** After opaque terrain, cutouts and solid entities, before translucent passes can change depth. */
    public void captureOcclusion(RenderTarget scene) {
        captured = false;
        if (scene.width < 1 || scene.height < 1 || scene.getDepthTextureView() == null) return;
        int w = (scene.width + 3) / 4;
        int h = (scene.height + 3) / 4;
        if (occlusion == null || occlusion.width != w || occlusion.height != h) {
            close();
            occlusion = new TextureTarget("Sun shaft sky visibility", w, h, false, GpuFormat.R8_UNORM);
            shafts = new TextureTarget("Sun shaft intensity", w, h, false, GpuFormat.R8_UNORM);
        }
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "Sun shaft sky visibility", occlusion.getColorTextureView(), Optional.empty())) {
            pass.setPipeline(MASK);
            pass.bindTexture("Sampler0", scene.getDepthTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.draw(3, 1, 0, 0);
        }
        captured = true;
    }

    /** After clouds and translucency, while the main target still holds scene depth and before the hand/HUD. */
    public void render(RenderTarget scene, float sunU, float sunV, float radiusU, float radiusV,
                       float strength, float red, float green, float blue) {
        if (!captured) return;
        captured = false;
        if (strength <= 0.0F || radiusU <= 0.0F || radiusV <= 0.0F || occlusion == null || shafts == null
                || scene.getColorTextureView() == null || scene.getDepthTextureView() == null) return;
        if (parameters == null) {
            parameters = new MappableRingBuffer(() -> "Sun shaft parameters", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, 32);
        }
        GpuBuffer buffer = parameters.currentBuffer();
        try (GpuBufferSlice.MappedView view = buffer.map(false, true)) {
            Std140Builder.intoBuffer(view.data()).putVec4(sunU, sunV, radiusU, radiusV).putVec4(red, green, blue, strength);
        }
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        var linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        try (RenderPass pass = encoder.createRenderPass(() -> "Sun shaft radial scattering", shafts.getColorTextureView(), Optional.empty())) {
            pass.setPipeline(RADIAL);
            pass.setUniform("SunShafts", buffer);
            pass.bindTexture("Sampler0", occlusion.getColorTextureView(), linear);
            pass.draw(3, 1, 0, 0);
        }
        // Only the color attachment is writable. The scene depth can safely be sampled in this pass.
        try (RenderPass pass = encoder.createRenderPass(() -> "Sun shaft atmospheric light", scene.getColorTextureView(), Optional.empty())) {
            pass.setPipeline(COMPOSITE);
            pass.setUniform("SunShafts", buffer);
            pass.bindTexture("Sampler0", shafts.getColorTextureView(), linear);
            pass.bindTexture("Sampler1", scene.getDepthTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.draw(3, 1, 0, 0);
        }
        parameters.rotate();
    }

    @Override
    public void close() {
        captured = false;
        if (occlusion != null) occlusion.destroyBuffers();
        if (shafts != null) shafts.destroyBuffers();
        if (parameters != null) parameters.close();
        occlusion = null;
        shafts = null;
        parameters = null;
    }
}
