package com.mentalfrostbyte.jello.module.impl.render;

import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.setting.NumberSetting;

public final class Bloom extends Module {
    private final NumberSetting strength = this.register(new NumberSetting(
        "Strength (%)", "Glow intensity. 50% matches MakeUp Ultra Fast.", 50F, 0F, 100F, 1F));

    public Bloom() {
        super(ModuleCategory.RENDER, "Bloom", "Adds a soft glow around bright areas of the world.");
    }

    float strength() {
        return this.strength.get() / 50F;
    }

    public static float activeStrength() {
        Bloom module = Modules.enabled(Bloom.class);
        return module == null ? 0F : module.strength();
    }
}
