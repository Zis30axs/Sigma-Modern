package com.mentalfrostbyte.jello.gui.lite;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.LinkedHashMap;
import java.util.Map;

/** The last open pages, selections and scroll positions of the Lite ClickGUI. */
final class LiteGuiNavigation {
    private static final int MAX_TEXT = 512;
    private static final int MAX_SCROLLS = 256;

    String beforeWhole = "HOME";
    String module = "";
    String query = "";
    int filter;
    boolean narrowDetail;

    String settingsSection = "GENERAL";
    String profileSelection = "";
    String profileQuery = "";
    boolean profileDetail;

    String musicSection = "DISCOVER";
    String musicSearch = "";
    int musicChart;
    int musicCardStart;
    long musicPlaylistId;
    String musicPlaylistName = "";
    int musicPlaylistTrackCount;
    boolean musicQueue;
    boolean musicFullscreen;

    final Map<String, Float> scrolls = new LinkedHashMap<>();

    void read(JsonObject liteGui) {
        var n = liteGui.get("navigation") instanceof JsonObject obj ? obj : new JsonObject();
        beforeWhole = text(n, "beforeWhole", "HOME");
        module = text(n, "module", "");
        query = text(n, "query", "");
        filter = (int) number(n, "filter", 0, 2);
        narrowDetail = flag(n, "narrowDetail");

        settingsSection = text(n, "settingsSection", "GENERAL");
        profileSelection = text(n, "profileSelection", "");
        profileQuery = text(n, "profileQuery", "");
        profileDetail = flag(n, "profileDetail");

        musicSection = text(n, "musicSection", "DISCOVER");
        musicSearch = text(n, "musicSearch", "");
        musicChart = (int) number(n, "musicChart", 0, Integer.MAX_VALUE);
        musicCardStart = (int) number(n, "musicCardStart", 0, Integer.MAX_VALUE);
        musicPlaylistId = number(n, "musicPlaylistId", -1, Long.MAX_VALUE);
        musicPlaylistName = text(n, "musicPlaylistName", "");
        musicPlaylistTrackCount = (int) number(n, "musicPlaylistTrackCount", 0, Integer.MAX_VALUE);
        musicQueue = flag(n, "musicQueue");
        musicFullscreen = flag(n, "musicFullscreen");

        scrolls.clear();
        if (n.get("scrolls") instanceof JsonObject offsets) {
            for (var entry : offsets.entrySet()) {
                if (entry.getValue() instanceof JsonPrimitive p && p.isNumber()) {
                    float value = p.getAsFloat();
                    if (validOffset(entry.getKey(), value)) scrolls.put(entry.getKey(), value);
                    if (scrolls.size() == MAX_SCROLLS) break;
                }
            }
        }
    }

    void write(JsonObject liteGui) {
        var n = new JsonObject();
        n.addProperty("beforeWhole", bounded(beforeWhole, "HOME"));
        n.addProperty("module", bounded(module, ""));
        n.addProperty("query", bounded(query, ""));
        n.addProperty("filter", Math.clamp(filter, 0, 2));
        n.addProperty("narrowDetail", narrowDetail);

        n.addProperty("settingsSection", bounded(settingsSection, "GENERAL"));
        n.addProperty("profileSelection", bounded(profileSelection, ""));
        n.addProperty("profileQuery", bounded(profileQuery, ""));
        n.addProperty("profileDetail", profileDetail);

        n.addProperty("musicSection", bounded(musicSection, "DISCOVER"));
        n.addProperty("musicSearch", bounded(musicSearch, ""));
        n.addProperty("musicChart", Math.max(0, musicChart));
        n.addProperty("musicCardStart", Math.max(0, musicCardStart));
        n.addProperty("musicPlaylistId", musicPlaylistId < -1 ? 0L : musicPlaylistId);
        n.addProperty("musicPlaylistName", bounded(musicPlaylistName, ""));
        n.addProperty("musicPlaylistTrackCount", Math.max(0, musicPlaylistTrackCount));
        n.addProperty("musicQueue", musicQueue);
        n.addProperty("musicFullscreen", musicFullscreen);

        var offsets = new JsonObject();
        for (var entry : scrolls.entrySet()) {
            if (entry.getValue() != null && validOffset(entry.getKey(), entry.getValue())) {
                offsets.addProperty(entry.getKey(), entry.getValue());
                if (offsets.size() == MAX_SCROLLS) break;
            }
        }
        n.add("scrolls", offsets);
        liteGui.add("navigation", n);
    }

    private static boolean validOffset(String key, float value) {
        return key != null && !key.isBlank() && key.length() <= MAX_TEXT && Float.isFinite(value) && value >= 0F;
    }

    private static String bounded(String value, String fallback) {
        if (value == null) return fallback;
        if (value.length() <= MAX_TEXT) return value;
        int end = Character.isHighSurrogate(value.charAt(MAX_TEXT - 1)) ? MAX_TEXT - 1 : MAX_TEXT;
        return value.substring(0, end);
    }

    private static String text(JsonObject n, String key, String fallback) {
        return n.get(key) instanceof JsonPrimitive p && p.isString() ? bounded(p.getAsString(), fallback) : fallback;
    }

    private static boolean flag(JsonObject n, String key) {
        return n.get(key) instanceof JsonPrimitive p && p.isBoolean() && p.getAsBoolean();
    }

    private static long number(JsonObject n, String key, long min, long max) {
        if (!(n.get(key) instanceof JsonPrimitive p) || !p.isNumber()) return 0L;
        try {
            long value = p.getAsBigDecimal().longValueExact();
            return value >= min && value <= max ? value : 0L;
        } catch (ArithmeticException | NumberFormatException invalid) {
            return 0L;
        }
    }
}
