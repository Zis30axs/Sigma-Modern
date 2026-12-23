package com.mentalfrostbyte.jello.util.render;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.resource.ResourceDescriptor;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import java.util.Optional;
import net.minecraft.client.renderer.RenderPipelines;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/** MakeUp bloom, applied to the world before motion blur and HUD rendering. */
public final class WorldBloomRenderer implements AutoCloseable {
    private static final Matrix4f IDENTITY = new Matrix4f();

    private @Nullable TextureTarget exposure;
    private long lastFrame;

    @Override
    public void close() {
        if (exposure != null) exposure.destroyBuffers();
        exposure = null;
        lastFrame = 0;
    }

    // These targets are fully overwritten. Pool them with the other world post effects across frames.
    private record Level(int width, int height) implements ResourceDescriptor<RenderTarget> {
        @Override public RenderTarget allocate() {
            return new TextureTarget("Sigma bloom", width, height, false, GpuFormat.RGBA8_UNORM);
        }
        @Override public void free(RenderTarget target) { target.destroyBuffers(); }
    }

    static float softLod(int height) {
        return (float)(Math.log(Math.max(1.0, height / 128.0)) / Math.log(2.0));
    }

    static float exposureWeight(long elapsedNanos) {
        if (elapsedNanos <= 0 || elapsedNanos > 250_000_000L) return 1F;
        return (float)(1.0 - Math.exp(-1.25 * elapsedNanos / 1_000_000_000.0));
    }

    public void apply(RenderTarget scene, float strength, GraphicsResourceAllocator pool, long now) {
        if (!(strength > 0F) || scene.width < 1 || scene.height < 1) {
            close();
            return;
        }
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        boolean firstFrame = exposure == null;
        if (firstFrame) {
            exposure = new TextureTarget("Sigma bloom exposure", 1, 1, false, GpuFormat.RGBA16_FLOAT);
        }
        float weight = firstFrame ? 1F : exposureWeight(now - lastFrame);
        lastFrame = now;
        var params = RenderSystem.getDynamicUniforms().writeTransform(IDENTITY, new Vector4f(weight, 0F, 0F, 0F));
        try (var pass = encoder.createRenderPass(() -> "Sigma bloom exposure", exposure.getColorTextureView(),
                firstFrame ? Optional.of(new Vector4f()) : Optional.empty())) {
            pass.setPipeline(RenderPipelines.SIGMA_BLOOM_EXPOSURE);
            pass.setUniform("DynamicTransforms", params);
            pass.bindTexture("InSampler", scene.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.draw(3, 1, 0, 0);
        }
        float lod = softLod(scene.height);
        // Fold the first 2x2 reduction into highlight extraction when level zero won't be sampled.
        int first = lod >= 1F ? 1 : 0;
        reduce(encoder, pool, scene, scene, first, lod, strength);
    }

    // Blaze3D targets are single-level. Build only the mip levels needed for MakeUp's fractional softLod.
    private void reduce(CommandEncoder encoder, GraphicsResourceAllocator pool, RenderTarget scene,
                        RenderTarget source, int level, float lod, float strength) {
        Level size = new Level(Math.max(1, scene.width >> level), Math.max(1, scene.height >> level));
        RenderTarget target = pool.acquire(size);
        try {
            var linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
            try (var pass = encoder.createRenderPass(() -> "Sigma bloom mip", target.getColorTextureView(), Optional.empty())) {
                if (source == scene) {
                    pass.setPipeline(RenderPipelines.SIGMA_BLOOM_HIGHLIGHTS);
                    pass.bindTexture("Sampler0", scene.getColorTextureView(), linear);
                    pass.bindTexture("Sampler1", exposure.getColorTextureView(), linear);
                } else {
                    pass.setPipeline(RenderPipelines.TRACY_BLIT);
                    pass.bindTexture("InSampler", source.getColorTextureView(), linear);
                }
                pass.draw(3, 1, 0, 0);
            }
            if (level < lod) {
                reduce(encoder, pool, scene, target, level + 1, lod, strength);
                return;
            }

            float fraction = lod - (int)lod;
            RenderTarget fine = fraction == 0F ? target : source;
            var params = RenderSystem.getDynamicUniforms().writeTransform(IDENTITY,
                    new Vector4f(strength, (float)scene.height / scene.width, fraction, 0F));
            try (var pass = encoder.createRenderPass(() -> "Sigma bloom", scene.getColorTextureView(), Optional.empty())) {
                pass.setPipeline(RenderPipelines.SIGMA_BLOOM);
                pass.setUniform("DynamicTransforms", params);
                pass.bindTexture("Sampler0", fine.getColorTextureView(), linear);
                pass.bindTexture("Sampler1", target.getColorTextureView(), linear);
                pass.draw(3, 1, 0, 0);
            }
        } finally {
            pool.release(size, target);
        }
    }
}
