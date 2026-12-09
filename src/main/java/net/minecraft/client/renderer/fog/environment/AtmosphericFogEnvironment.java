package net.minecraft.client.renderer.fog.environment;

import com.mentalfrostbyte.jello.module.impl.render.Ambience;
import java.lang.ref.WeakReference;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.core.BlockPos;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.material.FogType;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

@OnlyIn(Dist.CLIENT)
public class AtmosphericFogEnvironment extends FogEnvironment {
    private static final int MIN_RAIN_FOG_SKY_LIGHT = 8;
    private static final float RAIN_FOG_START_OFFSET = -160.0F;
    private static final float RAIN_FOG_END_OFFSET = -256.0F;
    private float rainFogMultiplier;
    private WeakReference<ClientLevel> ambienceLevel = new WeakReference<>(null);
    private float localRain;

    @Override
    public int getBaseColor(final ClientLevel level, final Camera camera, final int renderDistance, final float partialTicks) {
        int fogColor = camera.attributeProbe().getValue(EnvironmentAttributes.FOG_COLOR, partialTicks);
        if (renderDistance >= 4) {
            float sunAngle = camera.attributeProbe().getValue(EnvironmentAttributes.SUN_ANGLE, partialTicks) * (float) (Math.PI / 180.0);
            float sunX = Mth.sin(sunAngle) > 0.0F ? -1.0F : 1.0F;
            Vector3fc forwardVector = camera.isPanoramicMode() ? camera.panoramicForwards() : camera.forwardVector();
            float lookingAtTheSunFactor = forwardVector.dot(sunX, 0.0F, 0.0F);
            if (lookingAtTheSunFactor > 0.0F) {
                int color = camera.attributeProbe().getValue(EnvironmentAttributes.SUNRISE_SUNSET_COLOR, partialTicks);
                float alpha = ARGB.alphaFloat(color);
                if (alpha > 0.0F) {
                    fogColor = ARGB.srgbLerp(lookingAtTheSunFactor * alpha, fogColor, ARGB.opaque(color));
                }
            }
        }

        int skyColor = camera.attributeProbe().getValue(EnvironmentAttributes.SKY_COLOR, partialTicks);
        // MODIFIED for porting: was sodium-extra's sky_colors MixinAtmosphericFogEnvironment#modifySkyColor
        // (@ModifyArg index 0 on applyWeatherDarken)
        if (me.flashyreese.mods.sodiumextra.client.config.SodiumExtraFeatures.SKY_COLORS && !me.flashyreese.mods.sodiumextra.client.SodiumExtraClientMod.options().detailSettings.skyColors) {
            skyColor = 7907327;
        }

        skyColor = applyWeatherDarken(skyColor, level.getRainLevel(partialTicks), level.getThunderLevel(partialTicks));
        float skyFogEnd = Math.min(camera.attributeProbe().getValue(EnvironmentAttributes.SKY_FOG_END_DISTANCE, partialTicks) / 16.0F, renderDistance);
        float skyColorMixFactor = Mth.clampedLerp(skyFogEnd / 32.0F, 0.25F, 1.0F);
        skyColorMixFactor = 1.0F - (float)Math.pow(skyColorMixFactor, 0.25);
        return ARGB.srgbLerp(skyColorMixFactor, fogColor, skyColor);
    }

    private static int applyWeatherDarken(int color, final float rainLevel, final float thunderLevel) {
        if (rainLevel > 0.0F) {
            float rainColorModifier = 1.0F - rainLevel * 0.5F;
            float rainBlueColorModifier = 1.0F - rainLevel * 0.4F;
            color = ARGB.scaleRGB(color, rainColorModifier, rainColorModifier, rainBlueColorModifier);
        }

        if (thunderLevel > 0.0F) {
            color = ARGB.scaleRGB(color, 1.0F - thunderLevel * 0.5F);
        }

        return color;
    }

    @Override
    public void setupFog(final FogData fog, final Camera camera, final ClientLevel level, final float renderDistance, final DeltaTracker deltaTracker) {
        float hazeStrength = Ambience.hazeStrength();
        boolean usesRain = hazeStrength > 0.0F || Ambience.lightingStrength() > 0.0F;
        fog.ambienceRain = this.updateRainFogState(camera, level, deltaTracker, usesRain);
        float rainHaze = hazeStrength * fog.ambienceRain;
        float partialTicks = deltaTracker.getGameTimeDeltaPartialTick(false);
        fog.environmentalStart = camera.attributeProbe().getValue(EnvironmentAttributes.FOG_START_DISTANCE, partialTicks);
        fog.environmentalEnd = camera.attributeProbe().getValue(EnvironmentAttributes.FOG_END_DISTANCE, partialTicks);
        fog.environmentalStart = fog.environmentalStart + -160.0F * this.rainFogMultiplier;
        float minRainFogEnd = Math.min(96.0F, fog.environmentalEnd);
        fog.environmentalEnd = Math.max(minRainFogEnd, fog.environmentalEnd + -256.0F * this.rainFogMultiplier);
        fog.skyEnd = Math.min(renderDistance, camera.attributeProbe().getValue(EnvironmentAttributes.SKY_FOG_END_DISTANCE, partialTicks));
        fog.cloudEnd = Math.min(
            Minecraft.getInstance().options.cloudRange().get() * 16,
            camera.attributeProbe().getValue(EnvironmentAttributes.CLOUD_FOG_END_DISTANCE, partialTicks)
        );
        boolean bossFog = Minecraft.getInstance().gui.hud.getBossOverlay().shouldCreateWorldFog();
        if (bossFog) {
            fog.environmentalStart = Math.min(fog.environmentalStart, 10.0F);
            fog.environmentalEnd = Math.min(fog.environmentalEnd, 96.0F);
            fog.skyEnd = fog.environmentalEnd;
            fog.cloudEnd = fog.environmentalEnd;
        }

        // MODIFIED for porting: was sodium-extra's fog MixinAtmosphericFogEnvironment#postSetupFog (@Inject TAIL)
        if (me.flashyreese.mods.sodiumextra.client.config.SodiumExtraFeatures.FOG) {
            this.sodiumExtra$postSetupFog(fog, level, renderDistance);
        }
        if (rainHaze > 0.0F && !bossFog && fog.environmentalEnd != Float.MAX_VALUE) {
            applyRainHaze(fog, renderDistance, rainHaze);
        }
    }

    private static void applyRainHaze(FogData fog, float renderDistance, float amount) {
        float wetEnd = Mth.clamp(renderDistance * 0.6F, 32.0F, 96.0F);
        if (fog.environmentalEnd > wetEnd) {
            float end = rainFogDistance(fog.environmentalEnd, wetEnd, amount);
            // Scale both distances together so vanilla's existing fog at the camera stays unchanged.
            fog.environmentalStart *= end / fog.environmentalEnd;
            fog.environmentalEnd = end;
        }
        // Keep the local time-of-day brightness as the distant horizon loses colour in the rain.
        float luminance = 0.2126F * fog.color.x + 0.7152F * fog.color.y + 0.0722F * fog.color.z;
        float desaturation = 0.5F * amount;
        fog.color.x = Mth.lerp(desaturation, fog.color.x, luminance);
        fog.color.y = Mth.lerp(desaturation, fog.color.y, luminance);
        fog.color.z = Mth.lerp(desaturation, fog.color.z, luminance);
        fog.skyEnd = rainFogDistance(fog.skyEnd, wetEnd, amount);
        fog.cloudEnd = rainFogDistance(fog.cloudEnd, Math.max(192.0F, wetEnd * 2.5F), amount);
    }

    private static float rainFogDistance(float distance, float wetDistance, float amount) {
        if (distance <= wetDistance || distance == Float.MAX_VALUE) return distance;
        // Interpolate the fog density. Light rain remains visible with a long view distance.
        return 1.0F / Mth.lerp(amount, 1.0F / distance, 1.0F / wetDistance);
    }

    // MODIFIED for porting: was the body of sodium-extra's fog MixinAtmosphericFogEnvironment#postSetupFog
    private void sodiumExtra$postSetupFog(final FogData fog, final ClientLevel level, final float renderDistance) {
        me.flashyreese.mods.sodiumextra.client.config.SodiumExtraGameOptions.AtmosphericFogSettings settings = me.flashyreese.mods.sodiumextra.client.fog.FogDistanceHelper.getAtmosphericSettings(level);
        int fogDistance = settings.distanceChunks;
        if (me.flashyreese.mods.sodiumextra.client.fog.FogDistanceHelper.isBossFogActive()) {
            return;
        }

        if (fogDistance == me.flashyreese.mods.sodiumextra.client.fog.FogDistanceHelper.FOG_DISTANCE_VANILLA) {
            sodiumExtra$applyCloudFog(fog, settings);
            return;
        }

        if (me.flashyreese.mods.sodiumextra.client.fog.FogDistanceHelper.disablesFog(fogDistance)) {
            // Keep vanilla sky fog; the sky shader uses it to blend the horizon cleanly.
            fog.environmentalStart = Float.MAX_VALUE;
            fog.environmentalEnd = Float.MAX_VALUE;
            sodiumExtra$applyCloudFog(fog, settings);
            return;
        }

        float end = me.flashyreese.mods.sodiumextra.client.fog.FogDistanceHelper.getEnd(fogDistance);
        fog.environmentalStart = me.flashyreese.mods.sodiumextra.client.fog.FogDistanceHelper.getStart(settings);
        fog.environmentalEnd = end;
        // Match the sky's horizon tint to the custom terrain fog so the two don't seam.
        fog.skyEnd = Math.min(end, renderDistance);
        sodiumExtra$applyCloudFog(fog, settings);
    }

    // MODIFIED for porting: was sodium-extra's fog MixinAtmosphericFogEnvironment#applyCloudFog
    private static void sodiumExtra$applyCloudFog(final FogData fog, final me.flashyreese.mods.sodiumextra.client.config.SodiumExtraGameOptions.AtmosphericFogSettings settings) {
        if (settings.cloudFogPercent != me.flashyreese.mods.sodiumextra.client.fog.FogDistanceHelper.VANILLA_CLOUD_FOG_PERCENT) {
            // Vanilla already capped cloudEnd with the dimension's fog attribute; only pull it closer.
            fog.cloudEnd = Math.min(fog.cloudEnd, me.flashyreese.mods.sodiumextra.client.fog.FogDistanceHelper.getCloudEnd(settings.cloudFogPercent));
        }
    }

    private float updateRainFogState(final Camera camera, final ClientLevel level, final DeltaTracker deltaTracker, boolean usesRain) {
        BlockPos blockPos = camera.blockPosition();
        Biome biome = level.getBiome(blockPos).value();
        float deltaTicks = deltaTracker.getGameTimeDeltaTicks();
        float partialTicks = deltaTracker.getGameTimeDeltaPartialTick(false);
        boolean rainsInBiome = biome.hasPrecipitation();
        float skyLightLevelMultiplier = Mth.clamp((level.getLightEngine().getLayerListener(LightLayer.SKY).getLightValue(blockPos) - 8.0F) / 7.0F, 0.0F, 1.0F);
        float rain = level.getRainLevel(partialTicks);
        float targetRainFogMultiplier = rain * skyLightLevelMultiplier * (rainsInBiome ? 1.0F : 0.5F);
        this.rainFogMultiplier = this.rainFogMultiplier + (targetRainFogMultiplier - this.rainFogMultiplier) * deltaTicks * 0.2F;
        if (!usesRain || rain <= 0.0F || !level.canHaveWeather()) {
            this.localRain = 0.0F;
            return 0.0F;
        }
        // The target follows the visual Weather override, local precipitation and skylight.
        // Ease between biomes and shelter so the distant fog and the light on surfaces change together.
        float target = skyLightLevelMultiplier > 0.0F && level.getPrecipitationAt(blockPos) == Biome.Precipitation.RAIN
                ? rain * skyLightLevelMultiplier : 0.0F;
        if (this.ambienceLevel.get() != level) {
            this.ambienceLevel = new WeakReference<>(level);
            this.localRain = target;
        } else {
            this.localRain = Mth.lerp(Mth.clamp(deltaTicks * 0.15F, 0.0F, 1.0F), this.localRain, target);
        }
        if (target == 0.0F && this.localRain < 0.001F) this.localRain = 0.0F;
        return Math.min(rain, this.localRain);
    }

    @Override
    public boolean isApplicable(final @Nullable FogType fogType, final Entity entity) {
        return fogType == FogType.ATMOSPHERIC;
    }
}