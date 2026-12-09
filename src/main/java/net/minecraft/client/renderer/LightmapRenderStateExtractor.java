package net.minecraft.client.renderer;

import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.module.impl.render.Ambience;
import com.mentalfrostbyte.jello.module.impl.render.Fullbright;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.state.LightmapRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.FogType;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Vector3f;
import org.joml.Vector3fc;

@OnlyIn(Dist.CLIENT)
public class LightmapRenderStateExtractor {
    public static final Vector3fc WHITE = new Vector3f(1.0F, 1.0F, 1.0F);
    private boolean needsUpdate;
    private final GameRenderer renderer;
    private final Minecraft minecraft;
    private final RandomSource randomSource = RandomSource.create();
    private float blockLightFlicker;

    public LightmapRenderStateExtractor(final GameRenderer renderer, final Minecraft minecraft) {
        this.renderer = renderer;
        this.minecraft = minecraft;
    }

    public void tick() {
        this.blockLightFlicker = this.blockLightFlicker
            + (this.randomSource.nextFloat() - this.randomSource.nextFloat()) * this.randomSource.nextFloat() * this.randomSource.nextFloat() * 0.1F;
        this.blockLightFlicker *= 0.9F;
        this.needsUpdate = true;
    }

    /**
     * MODIFIED for porting: was iris's MixinLightTexture#storeDarknessValue (@Inject RETURN) - the darkness factor is exposed
     * to shader packs.
     */
    private float calculateDarknessScale(final LivingEntity camera, final float darknessGamma, final float partialTickTime) {
        float irisResult = this.iris$calculateDarknessScale(camera, darknessGamma, partialTickTime);
        if (net.irisshaders.iris.mixin.IrisMixinPlugin.isEnabled()) {
            net.irisshaders.iris.uniforms.CapturedRenderingState.INSTANCE.setDarknessLightFactor((float)(irisResult * this.minecraft.options.darknessEffectScale().get()));
        }

        return irisResult;
    }

    // MODIFIED for porting: original vanilla body of calculateDarknessScale
    private float iris$calculateDarknessScale(final LivingEntity camera, final float darknessGamma, final float partialTickTime) {
        float darkness = 0.45F * darknessGamma;
        return Math.max(0.0F, Mth.cos((camera.tickCount - partialTickTime) * (float) Math.PI * 0.025F) * darkness);
    }

    private void extractAmbience(LightmapRenderState state, ClientLevel level, Camera camera, LocalPlayer player, float partialTicks) {
        float strength = Ambience.lightingStrength();
        if (strength <= 0.0F || !level.canHaveWeather() || level.dimensionType().skybox() != DimensionType.Skybox.OVERWORLD) return;
        CameraRenderState view = this.renderer.gameRenderState().levelRenderState.cameraRenderState;
        if (view.fogType != FogType.NONE || view.entityRenderState.doesMobEffectBlockSky
                || state.nightVisionEffectIntensity > 0.0F || player.hasEffect(MobEffects.DARKNESS)
                || player.hasEffect(MobEffects.BLINDNESS) || this.minecraft.gui.hud.getBossOverlay().shouldCreateWorldFog()) return;

        float angle = camera.attributeProbe().getValue(EnvironmentAttributes.SUN_ANGLE, partialTicks);
        float height = Mth.cos(angle * Mth.DEG_TO_RAD);
        state.ambienceStrength = strength;
        state.ambienceDaylight = (float)Mth.smoothstep(Mth.clampedMap(height, -0.24F, 0.20F, 0.0F, 1.0F));
        state.ambienceGoldenHour = 1.0F - (float)Mth.smoothstep(Mth.clampedMap(Math.abs(height), 0.08F, 0.65F, 0.0F, 1.0F));
        state.ambienceRain = view.fogData.ambienceRain;
    }

    public void extract(final LightmapRenderState renderState, final float partialTicks) {
        renderState.needsUpdate = this.needsUpdate;
        if (this.needsUpdate) {
            ClientLevel level = this.minecraft.level;
            LocalPlayer player = this.minecraft.player;
            if (level != null && player != null) {
                ProfilerFiller profiler = Profiler.get();
                profiler.push("lightmap");
                Camera camera = this.renderer.mainCamera();
                renderState.blockFactor = this.blockLightFlicker + 1.4F;
                // MODIFIED for porting: was iris's MixinLightTexture#resetDarknessValue (@Inject at the first INVOKE of
                // EnvironmentAttributeProbe#getValue inside extract)
                if (net.irisshaders.iris.mixin.IrisMixinPlugin.isEnabled()) {
                    net.irisshaders.iris.uniforms.CapturedRenderingState.INSTANCE.setDarknessLightFactor(0.0F);
                }

                renderState.blockLightTint = ARGB.vector3fFromRGB24(camera.attributeProbe().getValue(EnvironmentAttributes.BLOCK_LIGHT_TINT, partialTicks));
                renderState.skyFactor = camera.attributeProbe().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, partialTicks);
                renderState.skyLightColor = ARGB.vector3fFromRGB24(camera.attributeProbe().getValue(EnvironmentAttributes.SKY_LIGHT_COLOR, partialTicks));
                EndFlashState endFlashState = level.endFlashState();
                if (endFlashState != null && !this.minecraft.options.hideLightningFlash().get()) {
                    float intensity = endFlashState.getIntensity(partialTicks);
                    if (this.minecraft.gui.hud.getBossOverlay().shouldCreateWorldFog()) {
                        renderState.skyFactor += intensity / 3.0F;
                    } else {
                        renderState.skyFactor += intensity;
                    }
                }

                renderState.ambientColor = ARGB.vector3fFromRGB24(camera.attributeProbe().getValue(EnvironmentAttributes.AMBIENT_LIGHT_COLOR, partialTicks));
                float brightnessOption = this.minecraft.options.gamma().get().floatValue();
                float darknessEffectScaleOption = this.minecraft.options.darknessEffectScale().get().floatValue();
                float darknessEffectBrightnessModifier = player.getEffectBlendFactor(MobEffects.DARKNESS, partialTicks) * darknessEffectScaleOption;
                renderState.brightness = Math.max(0.0F, brightnessOption - darknessEffectBrightnessModifier);
                renderState.darknessEffectScale = this.calculateDarknessScale(player, darknessEffectBrightnessModifier, partialTicks)
                    * darknessEffectScaleOption;
                float waterVision = player.getWaterVision();
                if (player.hasEffect(MobEffects.NIGHT_VISION)) {
                    renderState.nightVisionEffectIntensity = GameRenderer.nightVisionScale(player, partialTicks);
                } else if (waterVision > 0.0F && player.hasEffect(MobEffects.CONDUIT_POWER)) {
                    renderState.nightVisionEffectIntensity = waterVision;
                } else {
                    renderState.nightVisionEffectIntensity = 0.0F;
                }

                renderState.nightVisionColor = ARGB.vector3fFromRGB24(camera.attributeProbe().getValue(EnvironmentAttributes.NIGHT_VISION_COLOR, partialTicks));
                renderState.bossOverlayWorldDarkening = this.renderer.bossOverlayWorldDarkening(partialTicks);
                // Sigma hook: Fullbright rewrites the finished lightmap state. It goes here, and not into the
                // brightness option, because that option is validated 0..1 and an out-of-range write replaces
                // the user's own brightness with the default. Nothing needs restoring either - this whole body
                // runs again next tick.
                Fullbright fullbright = Modules.enabled(Fullbright.class);
                renderState.ambienceStrength = 0.0F;
                if (fullbright != null) {
                    fullbright.apply(renderState);
                } else {
                    this.extractAmbience(renderState, level, camera, player, partialTicks);
                }

                profiler.pop();
                this.needsUpdate = false;
            }
        }
    }
}