package com.mentalfrostbyte.jello.gui.lite;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.resource.ResourceDescriptor;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import java.nio.ByteBuffer;
import java.util.Optional;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/** The live backdrop between the two GUI strata of Lite's Liquid Glass ClickGUI. */
public final class LiteBackdropBlur implements AutoCloseable {
    private static final int UBO_SIZE = 3 * 4 * Float.BYTES;
    private static final RenderPipeline FILTER = pipeline("lite_backdrop_blur")
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("Kernel", UniformType.UNIFORM_BUFFER).build()).build();
    private static final RenderPipeline REDUCE_TWO = pipeline("lite_backdrop_reduce").build();
    private static final RenderPipeline REDUCE_FOUR = pipeline("lite_backdrop_reduce")
            .withLocation(Identifier.fromNamespaceAndPath("sigma", "pipeline/lite_backdrop_reduce_four"))
            .withShaderDefine("REDUCE_FOUR").build();
    private @Nullable GpuBuffer kernels;
    private int stride;

    private static RenderPipeline.Builder pipeline(String name) {
        return RenderPipeline.builder().withLocation(Identifier.fromNamespaceAndPath("sigma", "pipeline/" + name))
                .withVertexShader("core/screenquad").withFragmentShader(Identifier.fromNamespaceAndPath("sigma", "core/" + name))
                .withBindGroupLayout(BindGroupLayouts.IN_SAMPLER).withPrimitiveTopology(PrimitiveTopology.TRIANGLES);
    }

    // Each pass overwrites its entire destination. These targets need neither a depth attachment nor a clear.
    private record Target(int width, int height, GpuFormat format) implements ResourceDescriptor<RenderTarget> {
        @Override public RenderTarget allocate() { return new TextureTarget("Lite glass backdrop", width, height, false, format); }
        @Override public void free(RenderTarget target) { target.destroyBuffers(); }
    }

    /** Returns false if a resource pack cannot supply the filter, allowing the regular menu blur to take over. */
    public boolean process(RenderTarget main, int radius, GraphicsResourceAllocator pool) {
        if (radius <= 0 || main.width <= 0 || main.height <= 0 || main.getColorTextureView() == null) return true;
        radius = Math.min(radius, GameRenderer.MAX_BLUR_RADIUS);
        int divisor = divisor(radius);
        var device = RenderSystem.getDevice();
        RenderPipeline reduction = divisor == 4 ? REDUCE_FOUR : REDUCE_TWO;
        if (!device.precompilePipeline(FILTER).isValid() || (divisor > 1 && !device.precompilePipeline(reduction).isValid())) return false;
        if (kernels == null) createKernels();
        var target = new Target(Math.ceilDiv(main.width, divisor), Math.ceilDiv(main.height, divisor), main.getColorTexture().getFormat());
        var encoder = device.createCommandEncoder();
        var first = pool.acquire(target);
        try {
            var horizontal = kernels.slice((long)(radius - 1) * 2 * stride, UBO_SIZE);
            var vertical = kernels.slice((long)((radius - 1) * 2 + 1) * stride, UBO_SIZE);
            if (divisor == 1) {
                pass(encoder, FILTER, main, first, horizontal);
                pass(encoder, FILTER, first, main, vertical);
            } else {
                pass(encoder, reduction, main, first, null);
                var second = pool.acquire(target);
                try {
                    pass(encoder, FILTER, first, second, horizontal);
                    pass(encoder, FILTER, second, first, vertical);
                } finally {
                    pool.release(target, second);
                }
                pass(encoder, RenderPipelines.TRACY_BLIT, first, main, null);
            }
        } finally {
            pool.release(target, first);
        }
        return true;
    }

    private static void pass(CommandEncoder encoder, RenderPipeline pipeline, RenderTarget source, RenderTarget target,
                             @Nullable GpuBufferSlice kernel) {
        try (var pass = encoder.createRenderPass(() -> "Lite Liquid Glass backdrop", target.getColorTextureView(), Optional.empty())) {
            pass.setPipeline(pipeline);
            pass.bindTexture("InSampler", source.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            if (kernel != null) pass.setUniform("Kernel", kernel);
            pass.draw(3, 1, 0, 0);
        }
    }

    static int divisor(int radius) {
        return radius <= 2 ? 1 : radius <= 5 ? 2 : 4;
    }

    /** Symmetric one-sided kernel. Three vanilla boxes have variance radius * (radius + 1) per axis. */
    static float[] weights(int radius) {
        int d = divisor(radius);
        float[] weights = new float[9];
        if (d == 1) {
            // Exact discrete convolution of the three boxes, including the small-radius opening/closing frames.
            int[] coefficients = radius == 1 ? new int[]{7, 6, 3, 1} : new int[]{19, 18, 15, 10, 6, 3, 1};
            for (int i = 0; i < coefficients.length; i++) weights[i] = coefficients[i];
        } else {
            // In reduced texels the area prefilter plus linear reconstruction contributes 1/4 pixel².
            // The remaining kernel is the piecewise quadratic profile of three convolved boxes.
            double a = Math.sqrt((double)radius * (radius + 1) / (d * d) - 0.25);
            for (int x = 0; x < weights.length; x++) {
                double tail = Math.max(0.0, 3.0 * a - x);
                weights[x] = (float)(x <= a ? 2.0 * (3.0 * a * a - x * x) : tail * tail);
            }
        }
        float sum = weights[0];
        for (int i = 1; i < weights.length; i++) sum += 2F * weights[i];
        for (int i = 0; i < weights.length; i++) weights[i] /= sum;
        return weights;
    }

    /** Both axes and every integer menu radius share one read-only buffer across frames and resizes. */
    private void createKernels() {
        var device = RenderSystem.getDevice();
        stride = Mth.roundToward(UBO_SIZE, device.getDeviceInfo().limits().minUniformOffsetAlignment());
        ByteBuffer data = MemoryUtil.memCalloc(stride * 2 * GameRenderer.MAX_BLUR_RADIUS);
        try {
            for (int radius = 1; radius <= GameRenderer.MAX_BLUR_RADIUS; radius++) {
                float[] w = weights(radius);
                for (int axis = 0; axis < 2; axis++) {
                    int base = ((radius - 1) * 2 + axis) * stride;
                    data.putFloat(base, 1 - axis).putFloat(base + 4, axis).putFloat(base + 8, w[0]);
                    int count = 0;
                    for (int i = 1; i < w.length; i += 2) {
                        float weight = w[i] + w[i + 1];
                        if (weight == 0F) break;
                        data.putFloat(base + 16 + 4 * count, i + w[i + 1] / weight);
                        data.putFloat(base + 32 + 4 * count, weight);
                        count++;
                    }
                    data.putFloat(base + 12, count);
                }
            }
            kernels = device.createBuffer(() -> "Lite backdrop blur kernels", GpuBuffer.USAGE_UNIFORM, data);
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    @Override public void close() {
        if (kernels != null) {
            kernels.close();
            kernels = null;
        }
    }
}
