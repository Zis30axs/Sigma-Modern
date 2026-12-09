package com.mentalfrostbyte.jello.gui.lite;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Map;
import org.junit.jupiter.api.Test;

class LiteGuiNavigationTest {
    @Test
    void roundTripsTheWindowAndItsPagesWithoutTouchingOtherPreferences() {
        JsonObject lite = JsonParser.parseString("""
                {"theme":"GLASS","navigation":{
                  "beforeWhole":"MODULES","module":"Speed","query":"速","filter":2,"narrowDetail":true,
                  "settingsSection":"PRIVACY","profileSelection":"Default","profileQuery":"p","profileDetail":true,
                  "musicSection":"PLAYLISTS","musicSearch":"night","musicChart":3,"musicCardStart":4,
                  "musicPlaylistId":9007199254740993,"musicPlaylistName":"夜の音","musicPlaylistTrackCount":37,
                  "musicQueue":true,"musicFullscreen":true,"scrolls":{"sidebar":0.5,"music-queue":121.25}
                }}
                """).getAsJsonObject();
        var expected = lite.deepCopy();
        var state = new LiteGuiNavigation();
        state.read(lite);
        assertEquals(9007199254740993L, state.musicPlaylistId);
        assertEquals(121.25F, state.scrolls.get("music-queue"));
        state.write(lite);
        assertEquals(expected, lite);
    }

    @Test
    void oldOrMalformedNavigationDoesNotLeaveValuesFromTheLastRead() {
        var state = new LiteGuiNavigation();
        state.query = "previous";
        state.musicFullscreen = true;
        state.scrolls.put("sidebar", 9F);
        state.read(JsonParser.parseString("{\"navigation\":[]}").getAsJsonObject());
        assertEquals("HOME", state.beforeWhole);
        assertEquals("GENERAL", state.settingsSection);
        assertEquals("DISCOVER", state.musicSection);
        assertEquals("", state.query);
        assertFalse(state.musicFullscreen);
        assertTrue(state.scrolls.isEmpty());

        var lite = JsonParser.parseString("""
                {"navigation":{"module":[],"query":"ok","filter":17,"musicFullscreen":"true","musicChart":3.5,
                 "musicPlaylistTrackCount":9223372036854775808,"musicPlaylistId":-3,
                 "scrolls":{"one":0.25,"negative":-2,"huge":1e888,"wrong":"7","":1}}}
                """).getAsJsonObject();
        state.read(lite);
        assertEquals("", state.module);
        assertEquals("ok", state.query);
        assertEquals(0, state.filter);
        assertEquals(0, state.musicChart);
        assertEquals(0, state.musicPlaylistTrackCount);
        assertEquals(0L, state.musicPlaylistId);
        assertFalse(state.musicFullscreen);
        assertEquals(Map.of("one", 0.25F), state.scrolls);
    }

    @Test
    void localFavouritesKeepTheirPlaylistIdAndOtherNegativeIdsAreRejected() {
        var state = new LiteGuiNavigation();
        var lite = new JsonObject();
        state.musicPlaylistId = -1;
        state.write(lite);
        assertEquals(-1L, lite.getAsJsonObject("navigation").get("musicPlaylistId").getAsLong());
        var restored = new LiteGuiNavigation();
        restored.read(lite);
        assertEquals(-1L, restored.musicPlaylistId);
        restored.musicPlaylistId = -2;
        restored.write(lite);
        assertEquals(0L, lite.getAsJsonObject("navigation").get("musicPlaylistId").getAsLong());
        lite.getAsJsonObject("navigation").addProperty("musicPlaylistId", -2);
        state.read(lite);
        assertEquals(0L, state.musicPlaylistId);
    }

    @Test
    void boundsStoredInputAndWritesOnlyFiniteNonnegativeScrolls() {
        var state = new LiteGuiNavigation();
        var offsets = new JsonObject();
        for (int i = 0; i < 1000; i++) offsets.addProperty("page-" + i, i);
        var n = new JsonObject();
        n.add("scrolls", offsets);
        String prefix = "a".repeat(511);
        n.addProperty("query", prefix + "🌙tail");
        var lite = new JsonObject();
        lite.add("navigation", n);

        state.read(lite);
        assertEquals(prefix, state.query);
        assertEquals(256, state.scrolls.size());
        state.scrolls.clear();
        state.scrolls.put("new page", 4F);
        state.scrolls.put("invalid", Float.NaN);
        state.scrolls.put("infinite", Float.POSITIVE_INFINITY);
        state.scrolls.put("negative", -12F);
        state.scrolls.put("x".repeat(600), 8F);
        for (int i = 0; i < 300; i++) state.scrolls.put("view-" + i, (float)i);
        state.profileQuery = "b".repeat(700);
        state.write(lite);
        n = lite.getAsJsonObject("navigation");
        assertEquals("b".repeat(512), n.get("profileQuery").getAsString());
        offsets = n.getAsJsonObject("scrolls");
        assertEquals(256, offsets.size());
        assertTrue(offsets.has("new page"));
        assertFalse(offsets.has("invalid"));
        assertFalse(offsets.has("infinite"));
        assertFalse(offsets.has("negative"));
        assertFalse(offsets.has("x".repeat(600)));
    }
}
