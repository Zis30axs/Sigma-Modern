package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.Client;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/** Filters only the parts of the current world frame sampled by Liquid Glass HUD elements. */
public final class LiteHudBlur implements AutoCloseable {
    private static final RenderPipeline HORIZONTAL = pipeline(true);
    private static final RenderPipeline VERTICAL = pipeline(false);
    private final LiteBlurCompatibility compatibility = new LiteBlurCompatibility("sigma_hud_blur");
    private @Nullable TextureTarget horizontal;

    private static RenderPipeline pipeline(boolean horizontal) {
        var builder = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("sigma", horizontal ? "pipeline/lite_hud_blur_x" : "pipeline/lite_hud_blur_y"))
                .withVertexShader("core/screenquad")
                .withFragmentShader(Identifier.fromNamespaceAndPath("sigma", "core/lite_hud_blur"))
                .withBindGroupLayout(BindGroupLayouts.IN_SAMPLER)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES);
        if (horizontal) builder.withShaderDefine("HORIZONTAL");
        return builder.build();
    }

    public boolean render(Iterable<ScreenRectangle> bounds, RenderTarget scene, RenderTarget output, int guiScale, PostChain chain) {
        if (!Lite.active() || Client.getInstance().getLiteGuiSettings().theme != LiteTheme.Theme.GLASS
                || !compatibility.supports(chain)) {
            close();
            return false;
        }
        var device = RenderSystem.getDevice();
        if (!device.precompilePipeline(HORIZONTAL).isValid() || !device.precompilePipeline(VERTICAL).isValid()) return false;
        int w = output.width, h = output.height;
        if (horizontal == null) {
            horizontal = new TextureTarget("Lite HUD horizontal blur", w, h, false, GpuFormat.RGBA8_UNORM);
        } else if (horizontal.width != w || horizontal.height != h) {
            horizontal.resize(w, h);
        }
        var regions = LiteBlurRegions.collect(bounds, scene.width, scene.height, guiScale, w, h);
        // The vertical pass reads three texels above and below each output pixel.
        draw(scene, horizontal, HORIZONTAL, regions, 3);
        draw(horizontal, output, VERTICAL, regions, 0);
        return true;
    }

    private static void draw(RenderTarget input, RenderTarget output, RenderPipeline pipeline, List<ScreenRectangle> regions, int halo) {
        try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                pipeline == HORIZONTAL ? () -> "Lite HUD horizontal blur" : () -> "Lite HUD vertical blur",
                output.getColorTextureView(), Optional.empty())) {
            pass.setPipeline(pipeline);
            pass.bindTexture("InSampler", input.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            for (var area : regions) {
                int top = Math.max(0, area.top() - halo), bottom = Math.min(output.height, area.bottom() + halo);
                pass.enableScissor(area.left(), output.height - bottom, area.width(), bottom - top);
                pass.draw(3, 1, 0, 0);
            }
        }
    }

    @Override public void close() {
        if (horizontal != null) {
            horizontal.destroyBuffers();
            horizontal = null;
        }
    }
}
