package com.mentalfrostbyte.jello.util.render;

import com.mentalfrostbyte.jello.module.impl.render.Ambience;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.BindGroupLayout;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;

/** A world-oriented panorama behind the vanilla sun, moon, stars and clouds. */
public final class AmbienceSkyRenderer implements AutoCloseable {
    private static final int SLICES = 64;
    private static final int RINGS = 20;
    private static final int INDEX_COUNT = SLICES * RINGS * 6;
    private static final Identifier FEATURES = Identifier.fromNamespaceAndPath("sigma", "textures/environment/skybox_features.png");
    private static final Identifier SHADER = Identifier.fromNamespaceAndPath("sigma", "core/ambience_sky");
    private static final RenderPipeline PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("sigma", "pipeline/ambience_sky"))
            .withVertexShader(SHADER).withFragmentShader(SHADER)
            .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.FOG)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            .withBindGroupLayout(BindGroupLayout.builder().withUniform("SkyAtmosphere", UniformType.UNIFORM_BUFFER).build())
            .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
            .withPrimitiveTopology(PrimitiveTopology.QUADS).build();

    private final GpuBuffer dome = createDome();
    private final MappableRingBuffer parameters = new MappableRingBuffer(() -> "Ambience sky atmosphere",
            GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_MAP_WRITE, 32);

    private static GpuBuffer createDome() {
        var format = DefaultVertexFormat.POSITION_TEX;
        try (var bytes = ByteBufferBuilder.exactlySized(SLICES * RINGS * 4 * format.getVertexSize())) {
            var builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, format);
            for (int ring = 0; ring < RINGS; ring++) {
                for (int slice = 0; slice < SLICES; slice++) {
                    vertex(builder, ring, slice);
                    vertex(builder, ring + 1, slice);
                    vertex(builder, ring + 1, slice + 1);
                    vertex(builder, ring, slice + 1);
                }
            }
            try (var mesh = builder.buildOrThrow()) {
                return RenderSystem.getDevice().createBuffer(() -> "Ambience sky dome", GpuBuffer.USAGE_VERTEX, mesh.vertexBuffer());
            }
        }
    }

    private static void vertex(BufferBuilder builder, int ring, int slice) {
        float v = (float) ring / RINGS;
        float u = (float) slice / SLICES;
        double azimuth = slice == SLICES ? 0 : u * Math.PI * 2.0;
        double polar = v * Math.PI * 0.5;
        double radius = 16.0 * Math.sin(polar);
        builder.addVertex((float) (radius * Math.cos(azimuth)), (float) (16.0 * Math.cos(polar)),
                (float) (radius * Math.sin(azimuth))).setUv(u, v);
    }

    public void render(RenderTarget target, TextureManager textures, SkyRenderState sky) {
        var buffer = parameters.currentBuffer();
        float sunY = (float) Math.cos(sky.sunAngle);
        float daylight = (float) Mth.smoothstep(Mth.clamp((sunY + 0.20F) / 0.42F, 0F, 1F));
        float twilight = 1F - (float) Mth.smoothstep(Mth.clamp((Math.abs(sunY + 0.025F) - 0.025F) / 0.39F, 0F, 1F));
        int theme = switch (sky.ambienceSkybox) {
            case ALPINE -> 1;
            case AFTERGLOW -> 2;
            case AURORA -> 3;
            case VANILLA -> throw new IllegalArgumentException("Vanilla sky uses the native sky disc");
        };
        try (var view = buffer.map(false, true)) {
            Std140Builder.intoBuffer(view.data())
                    .putVec4((float) -Math.sin(sky.sunAngle), sunY, daylight, twilight)
                    .putVec4(1F - sky.rainBrightness, sky.ambienceThunder, sky.ambienceSkyDrift, theme);
        }
        var transforms = RenderSystem.getDynamicUniforms().writeTransform(RenderSystem.getModelViewMatrixCopy(), ARGB.vector4fFromARGB32(sky.skyColor));
        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        var indexBuffer = indices.getBuffer(INDEX_COUNT);
        var texture = textures.getTexture(FEATURES);
        var sampler = RenderSystem.getSamplerCache().getSampler(AddressMode.REPEAT, AddressMode.CLAMP_TO_EDGE,
                FilterMode.LINEAR, FilterMode.LINEAR, false);
        try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Ambience sky",
                target.getColorTextureView(), Optional.empty(), target.getDepthTextureView(), OptionalDouble.empty())) {
            pass.setPipeline(PIPELINE);
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transforms);
            pass.setUniform("SkyAtmosphere", buffer);
            pass.bindTexture("Sampler0", texture.getTextureView(), sampler);
            pass.setVertexBuffer(0, dome.slice());
            pass.setIndexBuffer(indexBuffer, indices.type());
            pass.drawIndexed(INDEX_COUNT, 1, 0, 0, 0);
        }
        parameters.rotate();
    }

    @Override
    public void close() {
        dome.close();
        parameters.close();
    }
}
