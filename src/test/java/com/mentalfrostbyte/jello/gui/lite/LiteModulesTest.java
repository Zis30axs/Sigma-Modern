package com.mentalfrostbyte.jello.gui.lite;

import static org.junit.jupiter.api.Assertions.*;

import com.mentalfrostbyte.jello.module.impl.gui.Keyboard;
import com.mentalfrostbyte.jello.module.impl.gui.Maps;
import com.mentalfrostbyte.jello.module.impl.gui.ModernChat;
import com.mentalfrostbyte.jello.module.impl.gui.PotionStatus;
import com.mentalfrostbyte.jello.module.impl.gui.Radar;
import com.mentalfrostbyte.jello.module.impl.gui.TargetHud;
import com.mentalfrostbyte.jello.module.impl.render.NameTags;
import org.junit.jupiter.api.Test;

class LiteModulesTest {

    @Test
    void offersSharedModulesAndTheWidgetsLitesHudDraws() {
        assertTrue(LiteModules.shows(new ModernChat()), "a shared module works in every presentation");
        assertTrue(LiteModules.shows(new Keyboard()));
        assertTrue(LiteModules.shows(new TargetHud()));
        assertTrue(LiteModules.shows(new PotionStatus()));
    }

    @Test
    void leavesOutOtherPresentationsWidgets() {
        assertFalse(LiteModules.shows(new Maps()), "Jello's own screen");
        assertFalse(LiteModules.shows(new Radar()), "drawn only by SigmaModern's HUD");
        assertFalse(LiteModules.shows(new NameTags()), "drawn only by SigmaModern's HUD");
    }
}
