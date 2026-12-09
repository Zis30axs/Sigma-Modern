package com.mentalfrostbyte.jello.util.render;

import me.flashyreese.mods.sodiumextra.client.SodiumExtraClientMod;
import me.flashyreese.mods.sodiumextra.client.config.SodiumExtraFeatures;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.mixin.IrisMixinPlugin;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;

/** World-space sunlight and the transform from sampled scene depth to camera-relative world positions. */
public record SunShaftFrame(Matrix4fc inverseViewProjection, Vec3 cameraPosition, float sunX, float sunY, float sunZ,
                            float strength, float red, float green, float blue, float shelter) {
    public static @Nullable SunShaftFrame forView(ClientLevel level, GameRenderState frame, Matrix4fc projection, Matrix4fc modelView,
                                                   float strength, boolean zeroToOne) {
        var view = frame.levelRenderState.cameraRenderState;
        var sky = frame.levelRenderState.skyRenderState;
        var light = frame.lightmapRenderState;
        if (strength <= 0F || light.ambienceStrength <= 0F || !view.initialized || view.isPanoramicMode
                || frame.windowRenderState.isMinimized || view.fogType != FogType.NONE || view.entityRenderState.doesMobEffectBlockSky
                || sky.skybox != DimensionType.Skybox.OVERWORLD || (IrisMixinPlugin.isEnabled() && Iris.isPackInUseQuick())
                || (SodiumExtraFeatures.SKY && !SodiumExtraClientMod.options().detailSettings.sun)) return null;

        // Match SkyRenderer's rotation: sunrise in the east, noon overhead, sunset in the west.
        float sunX = (float)-Math.sin(sky.sunAngle);
        float sunY = (float)Math.cos(sky.sunAngle);
        if (sunY <= 0F) return null;
        float horizon = (float)Mth.smoothstep(Mth.clamp(sunY / 0.075F, 0F, 1F));
        float overcast = Mth.clamp(1F - sky.rainBrightness, 0F, 1F);
        float gold = light.ambienceGoldenHour;
        // Clouds weaken the direct light. Locally rainier air scatters more of what remains.
        float amount = strength * horizon * (0.86F + 0.14F * gold)
                * (1F - 0.60F * overcast) * (1F + 0.25F * light.ambienceRain);
        if (amount < 0.001F) return null;

        Matrix4f inverse = new Matrix4f(projection).mul(modelView).invert();
        // The shader receives sampled depth in [0,1] on both Vulkan and OpenGL.
        if (!zeroToOne) inverse.translate(0F, 0F, -1F).scale(1F, 1F, 2F);
        // Both ends of each view ray are reconstructed relative to view.pos. Keeping the camera
        // effects in the inverse preserves the translation of the near plane while walking.
        return new SunShaftFrame(inverse, view.pos, sunX, sunY, 0F, amount,
                Mth.lerp(overcast, 1F, 0.82F), Mth.lerp(overcast, 0.95F - 0.18F * gold, 0.89F),
                Mth.lerp(overcast, 0.85F - 0.36F * gold, 1F), shelter(level, view.pos));
    }

    // Sky and block light are sampled at voxel centers. Interpolating them prevents a
    // doorway or a lantern from changing the visibility of a whole beam in one step.
    private static float shelter(ClientLevel level, Vec3 eye) {
        double px = eye.x - 0.5, py = eye.y - 0.5, pz = eye.z - 0.5;
        int x = Mth.floor(px), y = Mth.floor(py), z = Mth.floor(pz);
        var pos = new BlockPos.MutableBlockPos();
        var light = level.getLightEngine();
        double brightness = Mth.lerp3(px - x, py - y, pz - z,
                light.getRawBrightness(pos.set(x, y, z), 0), light.getRawBrightness(pos.set(x + 1, y, z), 0),
                light.getRawBrightness(pos.set(x, y + 1, z), 0), light.getRawBrightness(pos.set(x + 1, y + 1, z), 0),
                light.getRawBrightness(pos.set(x, y, z + 1), 0), light.getRawBrightness(pos.set(x + 1, y, z + 1), 0),
                light.getRawBrightness(pos.set(x, y + 1, z + 1), 0), light.getRawBrightness(pos.set(x + 1, y + 1, z + 1), 0));
        return 1F - (float) Mth.smoothstep(Mth.clamp(brightness / 12.0, 0.0, 1.0));
    }
}
