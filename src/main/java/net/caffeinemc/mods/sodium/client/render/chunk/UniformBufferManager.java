package net.caffeinemc.mods.sodium.client.render.chunk;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.systems.RenderSystem;
import net.caffeinemc.mods.sodium.client.gpu.GPULimits;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.impl.CompactChunkVertex;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.caffeinemc.mods.sodium.mixin.core.render.texture.TextureAtlasAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DynamicUniformStorage;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.util.Mth;
import net.minecraft.world.level.dimension.DimensionType;
import org.joml.Matrix4f;
import org.jspecify.annotations.NonNull;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

public class UniformBufferManager implements net.irisshaders.iris.mixinterface.ShadowRenderListAccess { // MODIFIED for porting: iris compat.sodium MixinUniformData
    private static final int GLOBAL_UNIFORM_SIZE = 256;
    private static final int INITIAL_GLOBAL_UNIFORM_CAPACITY = 8;
    private static final int TIME_BUFFER_SIZE_PER_REGION = RenderRegion.REGION_SIZE * Integer.BYTES;

    /**
     * MODIFIED for porting: iris compat.sodium MixinUniformData @Unique fields (its ShadowRenderListAccess implementation) -
     * a second set of terrain uniforms for the shadow pass, swapped in and out around it. The storage field lost its
     * {@code final} because upstream declares it {@code @Mutable @Shadow @Final}.
     */
    private DynamicUniformStorage<GlobalUniforms> uniformStorage;

    private DynamicUniformStorage<GlobalUniforms> iris$shadowUbo;

    private GpuBufferSlice iris$shadowUboSlice;

    private boolean iris$shadowUboFrame;

    private boolean iris$isSwappedToShadow = false;

    @Override
    public void iris$beginShadowRenderListScope() {
        if (this.iris$isSwappedToShadow) {
            return;
        }

        this.iris$isSwappedToShadow = true;
        var x = this.uniformStorage;
        this.uniformStorage = this.iris$shadowUbo;
        this.iris$shadowUbo = x;
        var z = this.uniformData;
        this.uniformData = this.iris$shadowUboSlice;
        this.iris$shadowUboSlice = z;
        var y = this.hasUpdatedThisFrame;
        this.hasUpdatedThisFrame = this.iris$shadowUboFrame;
        this.iris$shadowUboFrame = y;
    }

    @Override
    public void iris$endShadowRenderListScope() {
        if (!this.iris$isSwappedToShadow) {
            return;
        }

        this.iris$isSwappedToShadow = false;
        var x = this.uniformStorage;
        this.uniformStorage = this.iris$shadowUbo;
        this.iris$shadowUbo = x;
        var z = this.uniformData;
        this.uniformData = this.iris$shadowUboSlice;
        this.iris$shadowUboSlice = z;
        var y = this.hasUpdatedThisFrame;
        this.hasUpdatedThisFrame = this.iris$shadowUboFrame;
        this.iris$shadowUboFrame = y;
    }
    private GpuBufferSlice uniformData;

    private final GpuBuffer sectionTimeInfo;
    private final GpuBufferSlice.MappedView sectionTimeInfoMap;

    private boolean hasUpdatedThisFrame = false;

    public UniformBufferManager(ClientLevel level, int renderDistance) {
        int renderDistanceDiameter = (2 * renderDistance) + 1;
        int totalVerticalDistance = level.getMaxSectionY() - level.getMinSectionY() + 1;

        int regionsX = (renderDistanceDiameter + (2 * RenderRegion.REGION_WIDTH) - 2) / RenderRegion.REGION_WIDTH;
        int regionsY = (totalVerticalDistance + (2 * RenderRegion.REGION_HEIGHT) - 2) / RenderRegion.REGION_HEIGHT;

        int maxRegions = regionsX * regionsY * regionsX * 2;

        this.uniformStorage = new DynamicUniformStorage<>("Sodium terrain uniforms", GLOBAL_UNIFORM_SIZE, INITIAL_GLOBAL_UNIFORM_CAPACITY);

        this.sectionTimeInfo = RenderSystem.getDevice().createBuffer(() -> "Section time info",
                GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER | GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_WRITE,
                (long) maxRegions * TIME_BUFFER_SIZE_PER_REGION);

        ByteBuffer copy = MemoryUtil.memAlloc(maxRegions * TIME_BUFFER_SIZE_PER_REGION);
        MemoryUtil.memSet(copy, 0xFFFFFFFF);
        RenderSystem.getDevice().createCommandEncoder().writeToBuffer(this.sectionTimeInfo.slice(), copy);
        MemoryUtil.memFree(copy);

        if (RenderSystem.getDevice().getDeviceInfo().features().persistentMapping()) {
            this.sectionTimeInfoMap = this.sectionTimeInfo.map(false, true);
        } else {
            this.sectionTimeInfoMap = null;
        }

        // MODIFIED for porting: was iris's compat.sodium MixinUniformData#iris$init (@Inject into <init> at RETURN)
        if (net.irisshaders.iris.mixin.IrisMixinPlugin.isEnabled()) {
            this.iris$shadowUbo = new DynamicUniformStorage<>("Sodium terrain uniforms (Shadow)", 256, 8);
        }
    }

    public void prepareFrame() {
        this.hasUpdatedThisFrame = false;
    }

    public void endFrame() {
        // MODIFIED for porting: was iris's compat.sodium MixinUniformData#iris$endFrame (@Inject HEAD)
        if (net.irisshaders.iris.mixin.IrisMixinPlugin.isEnabled()) {
            this.iris$shadowUboSlice = null;
            this.iris$shadowUbo.endFrame();
        }

        this.uniformStorage.endFrame();
        this.uniformData = null;
    }

    public void update(ChunkRenderMatrices matrices, FogParameters fogParameters) {
        if (this.hasUpdatedThisFrame) {
            return;
        }
        this.hasUpdatedThisFrame = true;

        double subTexelPrecision = (1 << GPULimits.getSubTexelPrecisionBits());
        double subTexelOffset = 1.0f / CompactChunkVertex.TEXTURE_MAX_VALUE;

        var textureAtlas = (TextureAtlasAccessor) Minecraft.getInstance()
                .getTextureManager()
                .getTexture(TextureAtlas.LOCATION_BLOCKS);

        this.uniformData = this.uniformStorage.writeUniform(new GlobalUniforms(
                new Matrix4f(matrices.projection()),
                new Matrix4f(matrices.modelView()),
                fogParameters.red(), fogParameters.green(), fogParameters.blue(), fogParameters.alpha(),
                fogParameters.environmentalStart(), fogParameters.environmentalEnd(),
                fogParameters.renderStart(), fogParameters.renderEnd(),
                1.0f / textureAtlas.sodium$getWidth(), 1.0f / textureAtlas.sodium$getHeight(),
                (float) (subTexelOffset - (((1.0D / textureAtlas.sodium$getWidth()) / subTexelPrecision))),
                (float) (subTexelOffset - (((1.0D / textureAtlas.sodium$getHeight()) / subTexelPrecision))),
                (float) (1.0 / (Minecraft.getInstance().options.chunkSectionFadeInTime().get() * 1000.0)),
                Minecraft.getInstance().options.textureFiltering().get() == TextureFilteringMethod.RGSS ? 1 : 0,
                FaceLighting.current(Minecraft.getInstance())
        ));
    }

    public GpuBufferSlice getUniformBuffer() {
        if (this.uniformData == null) {
            throw new IllegalStateException("Global terrain uniforms have not been updated");
        }

        return this.uniformData;
    }

    public GpuBuffer getSectionTimeInfo() {
        return this.sectionTimeInfo;
    }

    private static final ByteBuffer INVALID = MemoryUtil.memAlloc(1024);

    static {
        MemoryUtil.memSet(INVALID, 0xFFFFFFFF);
    }

    public void clearRegionTimes(int id) {
        long regionTimesOffset = (long) id * TIME_BUFFER_SIZE_PER_REGION;

        if (this.sectionTimeInfoMap != null) {
            long pRegionTimes = MemoryUtil.memAddress(this.sectionTimeInfoMap.data()) + regionTimesOffset;
            MemoryUtil.memSet(pRegionTimes, 0xFFFFFFFF, TIME_BUFFER_SIZE_PER_REGION);
        } else {
            GpuBufferSlice slice = this.sectionTimeInfo.slice(regionTimesOffset, TIME_BUFFER_SIZE_PER_REGION);
            RenderSystem.getDevice().createCommandEncoder().writeToBuffer(slice, INVALID);
        }
    }

    public void writeMeshTimes(int id, int sectionIndex, int relativeBuiltTime) {
        long sectionTimeOffset = ((long) id * RenderRegion.REGION_SIZE + sectionIndex) * Integer.BYTES;

        if (sectionTimeOffset >= this.sectionTimeInfo.size()) {
            throw new IllegalStateException("Overflowed the mesh time buffer at " + id + "x" + sectionIndex);
        }

        if (this.sectionTimeInfoMap != null) {
            long pSectionTime = MemoryUtil.memAddress(this.sectionTimeInfoMap.data()) + sectionTimeOffset;
            MemoryUtil.memPutInt(pSectionTime, relativeBuiltTime);
        } else {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                ByteBuffer data = stack.malloc(Integer.BYTES);
                data.putInt(relativeBuiltTime);
                data.flip();
                GpuBufferSlice slice = this.sectionTimeInfo.slice(sectionTimeOffset, Integer.BYTES);
                RenderSystem.getDevice().createCommandEncoder().writeToBuffer(slice, data);
            }
        }
    }

    public void delete() {
        if (this.sectionTimeInfoMap != null) {
            this.sectionTimeInfoMap.close();
        }
        this.sectionTimeInfo.close();
        this.uniformStorage.close();
    }

    /** Corrects the cardinal term baked with AO at mesh time, using the sun that the sky renderer draws. */
    private record FaceLighting(float east, float up, float south, float west, float down, float north) {
        private static final FaceLighting NONE = new FaceLighting(0, 0, 0, 0, 0, 0);

        static FaceLighting current(Minecraft minecraft) {
            var state = minecraft.gameRenderer.gameRenderState();
            var lightmap = state.lightmapRenderState;
            var sky = state.levelRenderState.skyRenderState;
            float amount = lightmap.ambienceStrength * lightmap.ambienceDaylight;
            if (amount <= 0F || minecraft.level == null || sky.skybox != DimensionType.Skybox.OVERWORLD
                    || (net.irisshaders.iris.mixin.IrisMixinPlugin.isEnabled() && net.irisshaders.iris.Iris.isPackInUseQuick())) {
                return NONE;
            }

            float sunX = -Mth.sin(sky.sunAngle);
            float sunY = Mth.cos(sky.sunAngle);
            float rain = lightmap.ambienceRain;
            float skyFill = 0.68F + 0.08F * rain;
            float direct = 0.32F * (1F - 0.92F * rain);
            var baked = minecraft.level.cardinalLighting();
            return new FaceLighting(
                    gain(skyFill + direct * Math.max(sunX, 0F), baked.east(), amount),
                    gain(skyFill + 0.04F + direct * Math.max(sunY, 0F), baked.up(), amount),
                    gain(skyFill, baked.south(), amount),
                    gain(skyFill + direct * Math.max(-sunX, 0F), baked.west(), amount),
                    gain(0.75F * skyFill, baked.down(), amount),
                    gain(skyFill, baked.north(), amount));
        }

        private static float gain(float target, float baked, float amount) {
            return (target / baked - 1F) * amount;
        }
    }

    private record GlobalUniforms(
            Matrix4f projection,
            Matrix4f modelView,
            float fogRed,
            float fogGreen,
            float fogBlue,
            float fogAlpha,
            float environmentalFogStart,
            float environmentalFogEnd,
            float renderFogStart,
            float renderFogEnd,
            float textureAtlasWidthInverse,
            float textureAtlasHeightInverse,
            float subTexelOffsetX,
            float subTexelOffsetY,
            float fadeInFactor,
            int useRgbaTextureFiltering,
            FaceLighting faces
    ) implements DynamicUniformStorage.DynamicUniform {
        @Override
        public void write(@NonNull ByteBuffer byteBuffer) {
            Std140Builder.intoBuffer(byteBuffer)
                    .putMat4f(this.projection)
                    .putMat4f(this.modelView)
                    .putVec4(this.fogRed, this.fogGreen, this.fogBlue, this.fogAlpha)
                    .putVec2(this.environmentalFogStart, this.environmentalFogEnd)
                    .putVec2(this.renderFogStart, this.renderFogEnd)
                    .putVec2(this.textureAtlasWidthInverse, this.textureAtlasHeightInverse)
                    .putVec2(this.subTexelOffsetX, this.subTexelOffsetY)
                    .putFloat(this.fadeInFactor)
                    .putInt(this.useRgbaTextureFiltering)
                    .putInt(this.faces == FaceLighting.NONE ? 0 : 1)
                    // Ordering follows MaterialParameters.shadedFace(). IDs 0 and 7 are neutral.
                    .putVec4(0, this.faces.east, this.faces.up, this.faces.south)
                    .putVec4(this.faces.west, this.faces.down, this.faces.north, 0)
                    .get();
        }
    }
}
