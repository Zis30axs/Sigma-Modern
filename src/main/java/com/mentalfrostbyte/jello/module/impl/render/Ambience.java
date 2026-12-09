package com.mentalfrostbyte.jello.module.impl.render;

import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import com.mentalfrostbyte.jello.setting.NumberSetting;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.mixin.IrisMixinPlugin;

public final class Ambience extends Module {
    public static final float DEFAULT_HAZE_STRENGTH = 55F;
    public static final float DEFAULT_LIGHTING_STRENGTH = 75F;

    private final BooleanSetting rainHaze = this.register(new BooleanSetting(
        "Rain Haze", "Add haze outdoors when it rains.", true));
    private final NumberSetting hazeStrength = this.register(new NumberSetting(
        "Haze Strength (%)", "Density of the haze at full rainfall.", DEFAULT_HAZE_STRENGTH, 0F, 100F, 1F));
    private final BooleanSetting atmosphericLighting = this.register(new BooleanSetting(
        "Atmospheric Lighting", "Tint the world's lighting as the time of day and weather change.", true));
    private final NumberSetting lightingStrength = this.register(new NumberSetting(
        "Lighting Strength (%)", "Intensity of the atmospheric lighting.", DEFAULT_LIGHTING_STRENGTH, 0F, 100F, 1F));

    public Ambience() {
        super(ModuleCategory.RENDER, "Ambience", "Adjusts rain haze and atmospheric lighting. Pauses shader packs while enabled.");
        this.hazeStrength.visibleWhen(this.rainHaze::get);
        this.lightingStrength.visibleWhen(this.atmosphericLighting::get);
    }

    public static float hazeStrength() {
        Ambience ambience = Modules.enabled(Ambience.class);
        return ambience != null && ambience.rainHaze.get() ? ambience.hazeStrength.get() / 100F : 0F;
    }

    public static float lightingStrength() {
        Ambience ambience = Modules.enabled(Ambience.class);
        return ambience != null && ambience.atmosphericLighting.get() ? ambience.lightingStrength.get() / 100F : 0F;
    }

    @Override
    protected void onEnable() {
        if (IrisMixinPlugin.isEnabled()) {
            Iris.setAmbienceActive(true);
        }
    }

    @Override
    protected void onDisable() {
        if (IrisMixinPlugin.isEnabled()) {
            Iris.setAmbienceActive(false);
        }
    }
}
