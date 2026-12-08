package com.mentalfrostbyte.jello.module.impl.render;

import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.Modules;
import com.mentalfrostbyte.jello.setting.NumberSetting;

public final class MotionBlur extends Module {
    private final NumberSetting strength = this.register(new NumberSetting(
        "Strength (%)", "Amount of motion blur applied to the world view.", 50F, 0F, 100F, 1F));

    public MotionBlur() {
        super(ModuleCategory.RENDER, "MotionBlur", "Adds motion blur to the world view.");
    }

    /** Returns the configured strength normalized to [0, 1], or zero when the effect is off. */
    public static float activeStrength() {
        MotionBlur module = Modules.enabled(MotionBlur.class);
        return module == null ? 0F : module.strength.get() / 100F;
    }
}
