package com.mentalfrostbyte.jello.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.ModuleManager;
import com.mentalfrostbyte.jello.module.impl.combat.KillAura;
import com.mentalfrostbyte.jello.module.impl.combat.Target;
import com.mentalfrostbyte.jello.module.impl.gui.ModuleArrayList;
import com.mentalfrostbyte.jello.module.impl.render.Ambience;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import com.mentalfrostbyte.jello.setting.EnumSetting;
import com.mentalfrostbyte.jello.setting.NumberSetting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** How {@link ModuleConfig#read} decides a module's on/off state, in particular for modules that start on. */
class ModuleConfigTest {

    private final ModuleManager modules = new ModuleManager();

    private final StartsOn startsOn = new StartsOn();

    private final StartsOff startsOff = new StartsOff();

    ModuleConfigTest() {
        this.modules.register(this.startsOn);
        this.modules.register(this.startsOff);
    }

    @AfterEach
    void switchEverythingOff() {
        this.modules.all().forEach(module -> module.setEnabled(false));
    }

    @Test
    void aFreshConfigPutsEveryModuleInItsDefaultState() {
        ModuleConfig.read(new JsonObject(), this.modules);
        assertTrue(this.startsOn.isEnabled());
        assertFalse(this.startsOff.isEnabled());
    }

    @Test
    void aConfigWrittenBeforeAModuleExistedStillSwitchesItOn() {
        ModuleConfig.read(json("{\"modules\": {\"StartsOff\": {\"enabled\": true}}}"), this.modules);
        assertTrue(this.startsOn.isEnabled());
        assertTrue(this.startsOff.isEnabled());
    }

    @Test
    void aSavedStateWinsOverTheDefault() {
        ModuleConfig.read(json("{\"modules\": {\"startson\": {\"enabled\": false}}}"), this.modules);
        assertFalse(this.startsOn.isEnabled(), "looked up case-insensitively, like any module name");
    }

    @Test
    void anUnusableSavedStateFallsBackToTheDefault() {
        ModuleConfig.read(json("{\"modules\": {\"StartsOn\": {\"enabled\": \"no\"}, \"StartsOff\": 3}}"), this.modules);
        assertTrue(this.startsOn.isEnabled());
        assertFalse(this.startsOff.isEnabled());

        ModuleConfig.read(json("{\"modules\": []}"), this.modules);
        assertTrue(this.startsOn.isEnabled());
    }

    @Test
    void settingsAreInPlaceBeforeAModuleIsSwitchedOnEvenByDefault() {
        ModuleConfig.read(json("{\"modules\": {\"StartsOn\": {\"settings\": {\"Level\": 7}}}}"), this.modules);
        assertTrue(this.startsOn.isEnabled());
        assertEquals(7F, this.startsOn.levelAtEnable);
    }

    @Test
    void oldKillAuraTargetFiltersMigrateToTarget() {
        ModuleManager combat = new ModuleManager();
        KillAura aura = new KillAura();
        Target target = new Target();
        combat.register(aura);
        combat.register(target);

        ModuleConfig.read(json("{\"modules\":{\"KillAura\":{\"enabled\":false,\"settings\":"
                + "{\"Players\":false,\"Mobs\":false,\"Animals\":true,\"Invisibles\":true}}}}"), combat);

        assertTrue(target.isEnabled());
        assertFalse(((BooleanSetting) target.setting("Players").orElseThrow()).get());
        assertFalse(((BooleanSetting) target.setting("Mobs").orElseThrow()).get());
        assertTrue(((BooleanSetting) target.setting("Animals").orElseThrow()).get());
        assertTrue(((BooleanSetting) target.setting("Invisibles").orElseThrow()).get());

        target.setEnabled(false);
    }

    @Test
    void activeRainHazeMigratesWithoutChangingTheLookOrTheBinding() {
        Ambience ambience = new Ambience();
        this.modules.register(ambience);
        JsonObject profile = json("""
                {"modules":{"rAiNhAzE":{"enabled":true,"keybind":{"key":"key.keyboard.h","mode":"HOLD"},
                "settings":{"sTrEnGtH (%)":81}}}}
                """);
        ModuleConfig.read(profile, this.modules);
        assertTrue(ambience.isEnabled());
        assertEquals(ambience, this.modules.find("AM").orElseThrow());
        assertEquals(81F, ambience.setting("Haze Strength (%)").orElseThrow().get());
        assertTrue(ambience.setting("Haze Strength (%)").orElseThrow().isVisible());
        assertFalse(ambience.setting("Lighting Strength (%)").orElseThrow().isVisible());
        assertFalse(ambience.setting("Sun Shafts").orElseThrow().isVisible());
        assertFalse(ambience.setting("Sun Shaft Strength (%)").orElseThrow().isVisible());
        assertEquals("key.keyboard.h", ambience.getKeybind().key().getName());
        assertEquals("HOLD", ambience.getKeybind().mode().name());

        ModuleConfig.write(profile, this.modules);
        assertFalse(profile.getAsJsonObject("modules").has("rAiNhAzE"));
        JsonObject canonical = profile.deepCopy();
        ModuleConfig.read(profile, this.modules);
        ModuleConfig.write(profile, this.modules);
        assertEquals(canonical, profile);
    }

    @Test
    void inactiveRainHazeGetsLightingDefaultsAndModernProfilesTakePrecedence() {
        Ambience ambience = new Ambience();
        this.modules.register(ambience);
        ModuleConfig.read(json("""
                {"modules":{"RainHaze":{"enabled":false,"settings":{"Strength (%)":62}}}}
                """), this.modules);
        assertFalse(ambience.isEnabled());
        assertEquals(true, ambience.setting("Atmospheric Lighting").orElseThrow().get());
        assertEquals(75F, ambience.setting("Lighting Strength (%)").orElseThrow().get());
        assertEquals(62F, ambience.setting("Haze Strength (%)").orElseThrow().get());

        ModuleConfig.read(json("""
                {"modules":{"aMbiEnCe":{"enabled":false,"settings":{"Rain Haze":false,"Haze Strength (%)":23}},
                "RainHaze":{"enabled":true,"settings":{"Strength (%)":92}}}}
                """), this.modules);
        assertFalse(ambience.isEnabled());
        assertFalse(ambience.setting("Haze Strength (%)").orElseThrow().isVisible());
        assertEquals(23F, ambience.setting("Haze Strength (%)").orElseThrow().get());
    }

    @Test
    void switchingToALegacyProfileResetsStrengthsItNeverStored() {
        Ambience ambience = new Ambience();
        this.modules.register(ambience);
        ModuleConfig.read(json("""
                {"modules":{"Ambience":{"enabled":false,"settings":{"Haze Strength (%)":0,"Lighting Strength (%)":0}}}}
                """), this.modules);
        assertEquals(0F, ambience.setting("Haze Strength (%)").orElseThrow().get());
        assertEquals(0F, ambience.setting("Lighting Strength (%)").orElseThrow().get());

        ModuleConfig.read(json("""
                {"modules":{"RainHaze":{"enabled":false}}}
                """), this.modules);
        assertFalse(ambience.isEnabled());
        assertEquals(true, ambience.setting("Atmospheric Lighting").orElseThrow().get());
        assertEquals(75F, ambience.setting("Lighting Strength (%)").orElseThrow().get());
        assertEquals(55F, ambience.setting("Haze Strength (%)").orElseThrow().get());
    }

    @Test
    void sunShaftsRespectTheParentAndUseDefaultsForOlderProfiles() {
        Ambience ambience = new Ambience();
        this.modules.register(ambience);
        ModuleConfig.read(json("""
                {"modules":{"Ambience":{"enabled":false,"settings":{
                  "Atmospheric Lighting":true,"Sun Shafts":false,"Sun Shaft Strength (%)":19
                }}}}
                """), this.modules);
        assertTrue(ambience.setting("Sun Shafts").orElseThrow().isVisible());
        assertFalse(ambience.setting("Sun Shaft Strength (%)").orElseThrow().isVisible());
        assertEquals(19F, ambience.setting("Sun Shaft Strength (%)").orElseThrow().get());

        ModuleConfig.read(json("""
                {"modules":{"Ambience":{"enabled":false,"settings":{"Atmospheric Lighting":true}}}}
                """), this.modules);
        assertEquals(true, ambience.setting("Sun Shafts").orElseThrow().get());
        assertTrue(ambience.setting("Sun Shaft Strength (%)").orElseThrow().isVisible());
        assertEquals(70F, ambience.setting("Sun Shaft Strength (%)").orElseThrow().get());
        assertEquals(0F, Ambience.sunShaftStrength());
    }

    @Test
    void skyboxPersistsIndependentlyAndOlderProfilesUseVanilla() {
        Ambience ambience = new Ambience();
        this.modules.register(ambience);
        ModuleConfig.read(json("""
                {"modules":{"Ambience":{"enabled":false,"settings":{
                  "Rain Haze":false,"Atmospheric Lighting":false,"Lighting Strength (%)":0
                }}}}
                """), this.modules);
        EnumSetting<?> choice = (EnumSetting<?>) ambience.setting("Skybox").orElseThrow();
        assertEquals(Ambience.Skybox.VANILLA, choice.get());
        assertTrue(choice.isVisible());
        for (Ambience.Skybox preset : Ambience.Skybox.values()) {
            choice.setIndex(preset.ordinal());
            assertEquals(Ambience.Skybox.VANILLA, Ambience.skybox());
            JsonObject saved = new JsonObject();
            ModuleConfig.write(saved, this.modules);
            assertEquals(preset.name(), saved.getAsJsonObject("modules").getAsJsonObject("Ambience")
                    .getAsJsonObject("settings").get("Skybox").getAsString());
            choice.reset();
            ModuleConfig.read(saved, this.modules);
            assertEquals(preset, choice.get());
        }

        ModuleConfig.read(json("""
                {"modules":{"Ambience":{"enabled":true,"settings":{"Atmospheric Lighting":true}}}}
                """), this.modules);
        assertEquals(Ambience.Skybox.VANILLA, choice.get());
        choice.cycle();
        ModuleConfig.read(new JsonObject(), this.modules);
        assertEquals(Ambience.Skybox.VANILLA, choice.get());
    }

    @Test
    void liteStuffDefaultsOnInOlderProfilesAndPersistsSeparatelyFromSuffix() {
        ModuleArrayList list = new ModuleArrayList();
        this.modules.register(list);
        BooleanSetting stuff = (BooleanSetting) list.setting("Stuff").orElseThrow();
        BooleanSetting suffix = (BooleanSetting) list.setting("Suffix").orElseThrow();
        stuff.set(false);
        suffix.set(true);
        JsonObject current = new JsonObject();
        ModuleConfig.write(current, this.modules);
        JsonObject saved = current.getAsJsonObject("modules").getAsJsonObject("ArrayList").getAsJsonObject("settings");
        assertFalse(saved.get("Stuff").getAsBoolean());
        assertTrue(saved.get("Suffix").getAsBoolean());

        ModuleConfig.read(json("""
                {"modules":{"ArrayList":{"settings":{"Suffix":false}}}}
                """), this.modules);
        assertTrue(stuff.get());
        assertFalse(suffix.get());
        ModuleConfig.read(current, this.modules);
        assertFalse(stuff.get());
        assertTrue(suffix.get());
        ModuleConfig.read(new JsonObject(), this.modules);
        assertTrue(stuff.get());
        assertTrue(suffix.get());
    }

    @Test
    void whatIsWrittenReadsBackTheSame() {
        this.startsOn.setEnabled(false);
        this.startsOff.setEnabled(true);
        JsonObject root = new JsonObject();
        ModuleConfig.write(root, this.modules);
        this.switchEverythingOff();

        ModuleConfig.read(root, this.modules);
        assertFalse(this.startsOn.isEnabled());
        assertTrue(this.startsOff.isEnabled());
    }

    private static JsonObject json(final String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static final class StartsOn extends Module {
        private final NumberSetting level = this.register(new NumberSetting("Level", "test", 1F, 0F, 10F, 1F));

        float levelAtEnable = Float.NaN;

        StartsOn() {
            super(ModuleCategory.INTERFACE, "StartsOn", "test");
        }

        @Override
        public boolean isEnabledByDefault() {
            return true;
        }

        @Override
        protected void onEnable() {
            this.levelAtEnable = this.level.get();
        }
    }

    private static final class StartsOff extends Module {
        StartsOff() {
            super(ModuleCategory.MISC, "StartsOff", "test");
        }
    }
}
