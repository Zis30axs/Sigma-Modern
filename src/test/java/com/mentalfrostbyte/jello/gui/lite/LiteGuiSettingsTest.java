package com.mentalfrostbyte.jello.gui.lite;

import static com.mentalfrostbyte.jello.gui.lite.LiteGuiSettings.StartPage.*;
import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.mentalfrostbyte.jello.music.Track;
import java.util.List;
import org.junit.jupiter.api.Test;

class LiteGuiSettingsTest {
    @Test
    void defaultsToLastPageAndMigratesExistingStartupChoices() {
        assertEquals(LAST, new LiteGuiSettings().startPage);
        for (var old : List.of(HOME, MODULES, LAST)) {
            var root = new JsonObject();
            var lite = new JsonObject();
            root.add("liteGui", lite);
            lite.addProperty("startPage", old.name());
            lite.addProperty("lastPage", "MODULES");
            lite.addProperty("lastCategory", "RENDER");
            var settings = new LiteGuiSettings();
            settings.read(root);
            assertEquals(old == HOME ? LAST : old, settings.startPage);
            assertEquals("MODULES", settings.lastPage);
            assertEquals("RENDER", settings.lastCategory);
            settings.write(root);
            assertFalse(root.getAsJsonObject("liteGui").has("startPage"));
            assertEquals(settings.startPage.name(), root.getAsJsonObject("liteGui").get("openingPage").getAsString());
        }
    }

    @Test
    void explicitStartupChoicesAndNavigationSurviveSavingAndReloading() {
        for (var choice : List.of(HOME, MODULES, LAST)) {
            var settings = new LiteGuiSettings();
            settings.startPage = choice;
            settings.navigation.module = "Ambience";
            settings.navigation.scrolls.put("sidebar", 26F);
            var root = new JsonObject();
            settings.write(root);
            // Prefer the new explicit choice even if an older tool has left both keys in the file.
            root.getAsJsonObject("liteGui").addProperty("startPage", "HOME");
            var loaded = new LiteGuiSettings();
            loaded.read(root);
            assertEquals(choice, loaded.startPage);
            assertEquals("Ambience", loaded.navigation.module);
            assertEquals(26F, loaded.navigation.scrolls.get("sidebar"));
        }
    }

    @Test
    void resetRestoresPreferencesButRetainsNavigationProfileAndFavourites() {
        var settings = new LiteGuiSettings();
        settings.startPage = HOME;
        settings.animations = false;
        settings.lastPage = "SETTINGS";
        settings.lastCategory = "MOVEMENT";
        settings.navigation.settingsSection = "APPEARANCE";
        settings.navigation.scrolls.put("sidebar", 26F);
        settings.profile = "Travel";
        var song = new Track("1", "Title", "", "", "", 120_000, null);
        settings.favourites.add(song);
        settings.reset();
        assertEquals(LAST, settings.startPage);
        assertTrue(settings.animations);
        assertEquals("SETTINGS", settings.lastPage);
        assertEquals("MOVEMENT", settings.lastCategory);
        assertEquals("APPEARANCE", settings.navigation.settingsSection);
        assertEquals(26F, settings.navigation.scrolls.get("sidebar"));
        assertEquals("Travel", settings.profile);
        assertSame(song, settings.favourites.getFirst());
    }
}
