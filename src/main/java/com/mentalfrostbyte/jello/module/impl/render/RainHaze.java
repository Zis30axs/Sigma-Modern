package com.mentalfrostbyte.jello.module.impl.render;

import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.setting.NumberSetting;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.mixin.IrisMixinPlugin;

public final class RainHaze extends Module {
    private final NumberSetting strength = this.register(new NumberSetting(
        "Strength (%)", "Density of the haze at full rainfall.", 55F, 0F, 100F, 1F));

    public RainHaze() {
        super(ModuleCategory.RENDER, "RainHaze", "Adds haze in the rain. Pauses shader packs while enabled.");
    }

    public static float activeStrength() {
        RainHaze module = Modules.enabled(RainHaze.class);
        return module == null ? 0F : module.strength.get() / 100F;
    }

    @Override
    protected void onEnable() {
        if (IrisMixinPlugin.isEnabled()) {
            Iris.setRainHazeActive(true);
        }
    }

    @Override
    protected void onDisable() {
        if (IrisMixinPlugin.isEnabled()) {
            Iris.setRainHazeActive(false);
        }
    }
}
