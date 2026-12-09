package net.caffeinemc.mods.sodium.client.render.chunk;

import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.module.impl.render.WaterReflections;
import com.mentalfrostbyte.jello.util.render.ReflectionHistory;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DynamicUniformStorage;
import org.jspecify.annotations.Nullable;

/** Binds one shared history and one set of reprojection parameters for the wet terrain passes. */
final class WaterReflectionTerrain implements AutoCloseable {
    static final BindGroupLayout BIND_GROUP = BindGroupLayout.builder()
            .withSampler("u_ReflectionHistory")
            .withUniform("u_ReflectionParams", UniformType.UNIFORM_BUFFER)
            .build();

    private @Nullable DynamicUniformStorage<DynamicUniformStorage.DynamicUniform> uniforms;
    private @Nullable GpuBufferSlice slice;
    private float strength;
    private float rain;
    private float puddles;

    boolean appliesTo(TerrainRenderPass pass) {
        if (ReflectionHistory.previous() == null || pass == DefaultTerrainRenderPasses.CUTOUT) {
            return false;
        }
        WaterReflections module = Modules.enabled(WaterReflections.class);
        if (module == null || module.strength() <= 0F) {
            return false;
        }
        this.strength = module.strength();
        this.rain = Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState.weatherRenderState.intensity;
        this.puddles = module.rainPuddles() ? this.rain : 0F;
        return pass.isTranslucent() || this.puddles > 0F;
    }

    void bind(RenderPass pass, CameraTransform camera) {
        var frame = ReflectionHistory.previous();
        if (this.slice == null) {
            if (this.uniforms == null) {
                this.uniforms = new DynamicUniformStorage<>("Water reflection terrain", 112, 1);
            }
            var minecraft = Minecraft.getInstance();
            var level = minecraft.level;
            var previous = frame.cameraPosition();
            float depthScale = RenderSystem.getDevice().getDeviceInfo().isZZeroToOne() ? 1F : 0.5F;
            float seconds = (Math.floorMod(level.getGameTime(), 2400L)
                    + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false)) / 20F;
            float skylight = level.dimensionType().hasSkyLight() ? (15 - level.getSkyDarken()) / 15F : 0F;
            this.slice = this.uniforms.writeUniform(buffer -> Std140Builder.intoBuffer(buffer)
                    .putMat4f(frame.viewProjection())
                    .putVec4((float) (camera.x - previous.x), (float) (camera.y - previous.y),
                            (float) (camera.z - previous.z), depthScale)
                    .putVec4(worldPhase(camera.x), 0F, worldPhase(camera.z), seconds)
                    .putVec4(this.strength, this.puddles, skylight, this.rain)
                    .get());
        }
        pass.setUniform("u_ReflectionParams", this.slice);
        pass.bindTexture("u_ReflectionHistory", frame.textureView(),
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
    }

    // Use double precision until the camera origin has been reduced, including near the world border.
    private static float worldPhase(double coordinate) {
        return (float) (coordinate - Math.floor(coordinate / 4096.0) * 4096.0);
    }

    void endFrame() {
        if (this.slice != null) {
            this.uniforms.endFrame();
            this.slice = null;
        }
    }

    @Override
    public void close() {
        if (this.uniforms != null) {
            this.uniforms.close();
        }
    }
}
