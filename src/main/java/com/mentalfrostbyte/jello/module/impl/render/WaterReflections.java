package com.mentalfrostbyte.jello.module.impl.render;

import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import com.mentalfrostbyte.jello.setting.NumberSetting;

public final class WaterReflections extends Module {
    private final NumberSetting strength = this.register(new NumberSetting(
        "Strength (%)", "Intensity of reflections on water and puddles.", 55F, 0F, 100F, 1F));
    private final BooleanSetting rainPuddles = this.register(new BooleanSetting(
        "Rain Puddles", "Show reflective puddles on the ground when it rains.", true));

    public WaterReflections() {
        super(ModuleCategory.RENDER, "WaterReflections", "Reflects the surroundings on water and rain puddles.");
    }

    public float strength() {
        return this.strength.get() / 100F;
    }

    public boolean rainPuddles() {
        return this.rainPuddles.get();
    }

    /** Returns the normalized strength, or zero while reflections are disabled. */
    public static float activeStrength() {
        WaterReflections module = Modules.enabled(WaterReflections.class);
        return module == null ? 0F : module.strength();
    }
}
