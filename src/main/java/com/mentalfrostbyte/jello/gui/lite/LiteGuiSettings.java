package com.mentalfrostbyte.jello.gui.lite;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mentalfrostbyte.jello.music.Track;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Lite ClickGUI's own settings page, persisted as {@code "liteGui"} in the client config: how the window looks
 * (theme, accent, glass, blur, motion, corners, background, typeface), how it behaves, the performance monitor, the
 * toggle banner, statistics privacy and the profile in use.
 *
 * <p>Reading is forgiving: a missing or malformed value keeps its default. The language is not here; it is the
 * client's own language setting, which this page only changes.</p>
 */
public final class LiteGuiSettings {
    private static final String CONFIG_KEY = "liteGui";

    public static final int DEFAULT_ACCENT = 0xEF5965;
    public static final int[] ACCENTS = {0xEF5965, 0xFF9500, 0xFFCC00, 0x34C759, 0x30B0C7, 0x007AFF, 0x5856D6, 0xAF52DE, 0xFF2D55, 0x8E8E93};

    /** Where the ClickGUI opens. */
    public enum StartPage {
        HOME("Home", "主页"),
        MODULES("Modules", "模块"),
        LAST("Last page", "上次的页面");

        public final String en;
        public final String zh;

        StartPage(String en, String zh) {
            this.en = en;
            this.zh = zh;
        }

        public String label() {
            return Lite.t(this.en, this.zh);
        }
    }

    // Appearance.
    public LiteTheme.Theme theme = LiteTheme.Theme.LIGHT;
    public int accent = DEFAULT_ACCENT;
    /** How opaque the window's glass is, 0..1. */
    public float glassOpacity = 0.85F;
    /** How strongly what is behind the window is blurred, 0..1 (0 turns the blur off). */
    public float blur = 0.65F;
    /** How quickly the window animates, 0..1; 0.5 is Lite's own pace. */
    public float animationSpeed = 0.8F;
    /** The window's corner radius in GUI units. */
    public int cornerRadius = 12;
    /** An image file shown behind the window instead of the world or the wallpaper, or empty. */
    public String background = "";
    public LiteText.Family font = LiteText.Family.HELVETICA;
    /** Shadows, rims and highlights on the window and its cards. */
    public boolean decorations = true;
    public boolean animations = true;
    /** Blurs the world behind the window. */
    public boolean acrylic = true;

    // General and ClickGUI.
    public StartPage startPage = StartPage.LAST;
    public String lastPage = "HOME";
    public String lastCategory = "COMBAT";
    final LiteGuiNavigation navigation = new LiteGuiNavigation();
    public boolean descriptions = true;
    public boolean compact;

    // Controls.
    public boolean typeToSearch = true;
    public boolean arrowKeys = true;
    public boolean middleClickBind = true;

    // Performance.
    public boolean monitor = true;
    /** Seconds of history the monitor graphs show: 30, 60 or 120. */
    public int graphSeconds = 60;

    // Notifications.
    public boolean toggleBanner = true;

    // Privacy.
    public boolean recordStats = true;
    /** Hides the account name, the server address and the face on the home page. */
    public boolean streamerMode;

    /** The profile the client's modules were last loaded from or saved to, or empty. */
    public String profile = "";

    // Music.
    /**
     * The songs hearted in the music player, newest first. They are kept here, on this computer: NetEase's own
     * "liked songs" are not touched.
     */
    public final List<Track> favourites = new ArrayList<>();
    /** The lyrics under the cover in the music player's now-playing panel. */
    public boolean musicLyrics = true;
    /** The in-game now-playing corner: cover, song, the sung line and a spectrum, bottom left. */
    public boolean musicHud = true;

    public boolean isFavourite(Track track) {
        for (Track t : this.favourites) if (t.id().equals(track.id())) return true;
        return false;
    }

    /** Hearts {@code track}, or takes its heart away; returns whether it is a favourite now. */
    public boolean toggleFavourite(Track track) {
        if (this.favourites.removeIf(t -> t.id().equals(track.id()))) return false;
        this.favourites.addFirst(track);
        return true;
    }

    /** The theme's palette with this accent and opacity. */
    public LiteTheme.Palette palette() {
        return LiteTheme.build(this.theme, this.accent, this.glassOpacity);
    }

    /** {@code seconds} scaled by the animation speed (0.5 keeps it), or 0 with animations off. */
    public float duration(float seconds) {
        if (!this.animations) return 0.0001F;
        return seconds * (1.5F - Lite.clamp01(this.animationSpeed));
    }

    /** Restore preferences while keeping navigation history, the active profile and hearted songs. */
    public void reset() {
        JsonObject json = new JsonObject();
        new LiteGuiSettings().write(json);
        readPreferences(json.getAsJsonObject(CONFIG_KEY));
    }

    private void readPreferences(JsonObject o) {
        this.theme = readEnum(o, "theme", LiteTheme.Theme.class, this.theme);
        this.accent = readInt(o, "accent", this.accent) & 0xFFFFFF;
        this.glassOpacity = Lite.clamp01(readFloat(o, "glassOpacity", this.glassOpacity));
        this.blur = Lite.clamp01(readFloat(o, "blur", this.blur));
        this.animationSpeed = Lite.clamp01(readFloat(o, "animationSpeed", this.animationSpeed));
        this.cornerRadius = Math.clamp(readInt(o, "cornerRadius", this.cornerRadius), 0, 24);
        this.background = readString(o, "background", this.background);
        this.font = readEnum(o, "font", LiteText.Family.class, this.font);
        this.decorations = readBool(o, "decorations", this.decorations);
        this.animations = readBool(o, "animations", this.animations);
        this.acrylic = readBool(o, "acrylic", this.acrylic);
        if (o.has("openingPage")) {
            this.startPage = readEnum(o, "openingPage", StartPage.class, this.startPage);
        } else if (o.has("startPage")) {
            // Older versions wrote HOME even when the user never chose an opening page.
            StartPage legacy = readEnum(o, "startPage", StartPage.class, StartPage.LAST);
            this.startPage = legacy == StartPage.HOME ? StartPage.LAST : legacy;
        }
        this.descriptions = readBool(o, "descriptions", this.descriptions);
        this.compact = readBool(o, "compact", this.compact);
        this.typeToSearch = readBool(o, "typeToSearch", this.typeToSearch);
        this.arrowKeys = readBool(o, "arrowKeys", this.arrowKeys);
        this.middleClickBind = readBool(o, "middleClickBind", this.middleClickBind);
        this.monitor = readBool(o, "monitor", this.monitor);
        int seconds = readInt(o, "graphSeconds", this.graphSeconds);
        this.graphSeconds = seconds <= 30 ? 30 : seconds <= 60 ? 60 : 120;
        this.toggleBanner = readBool(o, "toggleBanner", this.toggleBanner);
        this.recordStats = readBool(o, "recordStats", this.recordStats);
        this.streamerMode = readBool(o, "streamerMode", this.streamerMode);
        this.musicLyrics = readBool(o, "musicLyrics", this.musicLyrics);
        this.musicHud = readBool(o, "musicHud", this.musicHud);
    }

    public void read(JsonObject config) {
        if (!config.has(CONFIG_KEY) || !config.get(CONFIG_KEY).isJsonObject()) return;
        JsonObject o = config.getAsJsonObject(CONFIG_KEY);
        readPreferences(o);
        this.lastPage = readString(o, "lastPage", this.lastPage);
        this.lastCategory = readString(o, "lastCategory", this.lastCategory);
        this.navigation.read(o);
        this.profile = readString(o, "profile", this.profile);
        this.favourites.clear();
        if (o.has("favourites") && o.get("favourites").isJsonArray()) {
            for (JsonElement e : o.getAsJsonArray("favourites")) {
                if (!e.isJsonObject()) continue;
                JsonObject t = e.getAsJsonObject();
                String id = readString(t, "id", "");
                if (id.isEmpty() || this.favourites.stream().anyMatch(f -> f.id().equals(id))) continue;
                String cover = readString(t, "cover", "");
                long duration;
                try {
                    duration = t.has("durationMs") ? t.get("durationMs").getAsLong() : 0L;
                } catch (RuntimeException ex) {
                    duration = 0L;
                }
                this.favourites.add(new Track(id, readString(t, "title", id), readString(t, "artist", ""), readString(t, "album", ""),
                    readString(t, "tag", ""), Math.max(0L, duration), cover.isEmpty() ? null : cover));
            }
        }
    }

    public void write(JsonObject config) {
        JsonObject o = new JsonObject();
        o.addProperty("theme", this.theme.name());
        o.addProperty("accent", String.format(Locale.ROOT, "#%06X", this.accent & 0xFFFFFF));
        o.addProperty("glassOpacity", this.glassOpacity);
        o.addProperty("blur", this.blur);
        o.addProperty("animationSpeed", this.animationSpeed);
        o.addProperty("cornerRadius", this.cornerRadius);
        o.addProperty("background", this.background);
        o.addProperty("font", this.font.name());
        o.addProperty("decorations", this.decorations);
        o.addProperty("animations", this.animations);
        o.addProperty("acrylic", this.acrylic);
        o.addProperty("openingPage", this.startPage.name());
        o.addProperty("lastPage", this.lastPage);
        o.addProperty("lastCategory", this.lastCategory);
        this.navigation.write(o);
        o.addProperty("descriptions", this.descriptions);
        o.addProperty("compact", this.compact);
        o.addProperty("typeToSearch", this.typeToSearch);
        o.addProperty("arrowKeys", this.arrowKeys);
        o.addProperty("middleClickBind", this.middleClickBind);
        o.addProperty("monitor", this.monitor);
        o.addProperty("graphSeconds", this.graphSeconds);
        o.addProperty("toggleBanner", this.toggleBanner);
        o.addProperty("recordStats", this.recordStats);
        o.addProperty("streamerMode", this.streamerMode);
        o.addProperty("profile", this.profile);
        o.addProperty("musicLyrics", this.musicLyrics);
        o.addProperty("musicHud", this.musicHud);
        JsonArray favourites = new JsonArray();
        for (Track t : this.favourites) {
            JsonObject json = new JsonObject();
            json.addProperty("id", t.id());
            json.addProperty("title", t.title());
            json.addProperty("artist", t.artist());
            json.addProperty("album", t.album());
            json.addProperty("tag", t.tag());
            json.addProperty("durationMs", t.durationMs());
            if (t.cover() != null) json.addProperty("cover", t.cover());
            favourites.add(json);
        }
        o.add("favourites", favourites);
        config.add(CONFIG_KEY, o);
    }

    /** Parses {@code #RRGGBB} or {@code RRGGBB}; -1 when it isn't a colour. */
    public static int parseHex(String text) {
        String s = text == null ? "" : text.strip();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() == 3) s = "" + s.charAt(0) + s.charAt(0) + s.charAt(1) + s.charAt(1) + s.charAt(2) + s.charAt(2);
        if (s.length() != 6) return -1;
        try {
            return Integer.parseInt(s, 16);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static boolean readBool(JsonObject o, String key, boolean fallback) {
        JsonElement e = o.get(key);
        try {
            return e != null && e.isJsonPrimitive() ? e.getAsBoolean() : fallback;
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private static float readFloat(JsonObject o, String key, float fallback) {
        JsonElement e = o.get(key);
        try {
            float value = e != null && e.isJsonPrimitive() ? e.getAsFloat() : fallback;
            return Float.isFinite(value) ? value : fallback;
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private static int readInt(JsonObject o, String key, int fallback) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonPrimitive()) return fallback;
        if (e.getAsJsonPrimitive().isString()) {
            int parsed = parseHex(e.getAsString());
            if (parsed >= 0) return parsed;
        }
        try {
            return e.getAsInt();
        } catch (RuntimeException ex) {
            return fallback;
        }
    }

    private static String readString(JsonObject o, String key, String fallback) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : fallback;
    }

    private static <E extends Enum<E>> E readEnum(JsonObject o, String key, Class<E> type, E fallback) {
        String name = readString(o, key, "");
        for (E value : type.getEnumConstants()) if (value.name().equalsIgnoreCase(name)) return value;
        return fallback;
    }
}
