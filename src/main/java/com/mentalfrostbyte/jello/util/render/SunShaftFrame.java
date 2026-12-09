package com.mentalfrostbyte.jello.util.render;

import me.flashyreese.mods.sodiumextra.client.SodiumExtraClientMod;
import me.flashyreese.mods.sodiumextra.client.config.SodiumExtraFeatures;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.mixin.IrisMixinPlugin;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.FogType;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/** Projected solar disc and color for the current world frame. Coordinates are relative to the camera. */
public record SunShaftFrame(float u, float v, float radiusU, float radiusV, float strength, float red, float green, float blue) {
    public static @Nullable SunShaftFrame forView(GameRenderState frame, Matrix4fc projection, Matrix4fc modelView, float strength) {
        var view = frame.levelRenderState.cameraRenderState;
        var sky = frame.levelRenderState.skyRenderState;
        var light = frame.lightmapRenderState;
        if (strength <= 0F || light.ambienceStrength <= 0F || !view.initialized || view.isPanoramicMode
                || frame.windowRenderState.isMinimized || view.fogType != FogType.NONE || view.entityRenderState.doesMobEffectBlockSky
                || sky.skybox != DimensionType.Skybox.OVERWORLD || (IrisMixinPlugin.isEnabled() && Iris.isPackInUseQuick())
                || (SodiumExtraFeatures.SKY && !SodiumExtraClientMod.options().detailSettings.sun)) return null;

        // SkyRenderer rotates around Y by -90 degrees, then around X by the sun angle.
        float sin = Mth.sin(sky.sunAngle);
        float cos = Mth.cos(sky.sunAngle);
        if (cos <= -0.075F) return null;
        Matrix4f toClip = new Matrix4f(projection).mul(modelView);
        Vector4f center = toClip.transform(new Vector4f(-100F * sin, 100F * cos, 0F, 1F));
        if (!(center.w > 0.1F)) return null;
        float ndcX = center.x / center.w;
        float ndcY = center.y / center.w;

        // The bright disc occupies eight of the stock sprite's 32 texels. The quad is 60 units wide
        // at radius 100. Project both disc tangents so FOV, camera roll and off-axis stretch match it.
        Vector4f tangentA = toClip.transform(new Vector4f(0F, 0F, 7.5F, 0F));
        Vector4f tangentB = toClip.transform(new Vector4f(-7.5F * cos, -7.5F * sin, 0F, 0F));
        // Signed distance to each clip edge in disc radii. Stop issuing passes once the last part
        // of the disc leaves the image, including while zoomed or using an unusually wide viewport.
        float outside = Math.max(edgeDistance(center.x, center.w, tangentA.x, tangentA.w, tangentB.x, tangentB.w),
                edgeDistance(center.y, center.w, tangentA.y, tangentA.w, tangentB.y, tangentB.w));
        if (!(outside < 1F)) return null;
        float radiusU = (float)Math.hypot(tangentA.x - ndcX * tangentA.w, tangentB.x - ndcX * tangentB.w) * 0.5F / center.w;
        float radiusV = (float)Math.hypot(tangentA.y - ndcY * tangentA.w, tangentB.y - ndcY * tangentB.w) * 0.5F / center.w;

        float edge = 1F - (float)Mth.smoothstep(Math.max(outside, 0F));
        float horizon = (float)Mth.smoothstep(Mth.clampedMap(cos, -0.075F, 0.075F, 0F, 1F));
        float overcast = Mth.clamp(1F - sky.rainBrightness, 0F, 1F);
        float gold = light.ambienceGoldenHour;
        float amount = strength * edge * horizon * (0.62F + 0.38F * gold) * (1F - 0.72F * overcast);
        if (amount < 0.001F) return null;
        return new SunShaftFrame(ndcX * 0.5F + 0.5F, ndcY * 0.5F + 0.5F, radiusU, radiusV, amount,
                Mth.lerp(overcast, 1F, 0.81F), Mth.lerp(overcast, 0.95F - 0.18F * gold, 0.87F),
                Mth.lerp(overcast, 0.85F - 0.36F * gold, 1F));
    }

    private static float edgeDistance(float axis, float w, float a, float aw, float b, float bw) {
        float beyond = Math.abs(axis) - w;
        if (beyond <= 0F) return 0F;
        float side = Math.signum(axis);
        return beyond / (float)Math.hypot(side * a - aw, side * b - bw);
    }
}
