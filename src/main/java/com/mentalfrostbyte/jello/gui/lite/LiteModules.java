package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.jello.gui.ModuleStyleFilter;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.impl.gui.Keyboard;
import com.mentalfrostbyte.jello.module.impl.gui.PotionStatus;
import com.mentalfrostbyte.jello.module.impl.gui.TargetHud;
import java.util.Set;

/**
 * Which modules Lite lists. The shared modules work in every presentation; of the presentation-supplied ones Lite
 * offers only those its own HUD draws - the key display, the target card and the effect list. Jello's and
 * SigmaModern's own widgets would do nothing here, so they are not shown.
 */
public final class LiteModules {
    private static final Set<Class<? extends Module>> SUPPLIED = Set.of(Keyboard.class, PotionStatus.class, TargetHud.class);

    private LiteModules() {}

    public static boolean shows(Module module) {
        return ModuleStyleFilter.styleOf(module) == ModuleStyleFilter.SHARED || SUPPLIED.contains(module.getClass());
    }
}
