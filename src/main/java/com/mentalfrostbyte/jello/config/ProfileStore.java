package com.mentalfrostbyte.jello.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.module.ModuleManager;
import com.mentalfrostbyte.jello.setting.Setting;
import com.mentalfrostbyte.jello.util.io.JsonFileUtil;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The module profiles under {@code sigma5/profiles}, as the Lite ClickGUI manages them: the same files the
 * {@code config} command saves and loads ({@code <name>.json} with a {@code modules} section), plus a {@code meta}
 * section (description, tags, game versions, dates and a version number) and a local version history under
 * {@code profiles/.history/<name>/v<N>.json}. Nothing leaves this computer.
 *
 * <p>Saving a profile whose modules haven't changed does nothing; otherwise the version goes up by one and the new
 * state is also kept in the history (the newest {@value #KEEP_VERSIONS}), so any earlier version can be compared
 * with or restored.</p>
 */
public final class ProfileStore {
    private static final Logger LOGGER = LoggerFactory.getLogger("Sigma/Profiles");
    public static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9._-]{1,48}");
    private static final int KEEP_VERSIONS = 30;

    public record Meta(String description, List<String> tags, String minVersion, String maxVersion, long created, long modified, int version) {
        Meta withVersion(int version, long modified) {
            return new Meta(this.description, this.tags, this.minVersion, this.maxVersion, this.created, modified, version);
        }
    }

    public record Profile(String name, Meta meta, JsonObject modules, long size) {}

    public record Version(int version, long savedAt, String note, JsonObject modules) {}

    /** One difference between two module states: a module's on/off, its key, or one of its settings. */
    public record Change(String module, String field, String before, String after) {}

    private final Path dir;
    private final ModuleManager modules;
    private @Nullable String gameVersion;

    public ProfileStore(Path dir, ModuleManager modules) {
        this.dir = dir;
        this.modules = modules;
    }

    /** The game version new profiles are marked for. */
    public String gameVersion() {
        if (this.gameVersion == null) {
            try {
                this.gameVersion = net.minecraft.SharedConstants.getCurrentVersion().name();
            } catch (RuntimeException e) {
                return "?";
            }
        }
        return this.gameVersion;
    }

    public Path directory() {
        return this.dir;
    }

    public static boolean validName(String name) {
        return name != null && SAFE_NAME.matcher(name).matches();
    }

    private Path file(String name) {
        return this.dir.resolve(name + ".json");
    }

    private Path historyDir(String name) {
        return this.dir.resolve(".history").resolve(name);
    }

    // --- reading ---------------------------------------------------------------------------------------

    public List<String> names() {
        Set<String> out = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (!Files.isDirectory(this.dir)) return new ArrayList<>();
        try (Stream<Path> files = Files.list(this.dir)) {
            files.forEach(path -> {
                String file = path.getFileName().toString();
                if (Files.isRegularFile(path) && file.endsWith(".json")) {
                    String name = file.substring(0, file.length() - 5);
                    if (validName(name)) out.add(name);
                }
            });
        } catch (IOException failure) {
            LOGGER.warn("Could not list the profiles", failure);
        }
        return new ArrayList<>(out);
    }

    public boolean exists(String name) {
        return validName(name) && Files.isRegularFile(file(name));
    }

    public @Nullable Profile load(String name) {
        if (!exists(name)) return null;
        Path path = file(name);
        JsonObject root = JsonFileUtil.read(path);
        JsonObject mods = root.has("modules") && root.get("modules").isJsonObject() ? root.getAsJsonObject("modules") : new JsonObject();
        long size;
        try {
            size = Files.size(path);
        } catch (IOException e) {
            size = 0L;
        }
        long modified;
        try {
            modified = Files.getLastModifiedTime(path).toMillis();
        } catch (IOException e) {
            modified = System.currentTimeMillis();
        }
        return new Profile(name, readMeta(root, modified), mods, size);
    }

    private Meta readMeta(JsonObject root, long fileTime) {
        JsonObject m = root.has("meta") && root.get("meta").isJsonObject() ? root.getAsJsonObject("meta") : new JsonObject();
        List<String> tags = new ArrayList<>();
        if (m.has("tags") && m.get("tags").isJsonArray()) {
            for (JsonElement tag : m.getAsJsonArray("tags")) {
                if (tag.isJsonPrimitive() && !tag.getAsString().isBlank()) tags.add(tag.getAsString().strip());
            }
        }
        return new Meta(str(m, "description", ""), tags, str(m, "minVersion", gameVersion()), str(m, "maxVersion", gameVersion()),
            num(m, "created", fileTime), num(m, "modified", fileTime), (int) num(m, "version", 1));
    }

    private static String str(JsonObject o, String key, String fallback) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : fallback;
    }

    private static long num(JsonObject o, String key, long fallback) {
        try {
            return o.has(key) ? o.get(key).getAsLong() : fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static JsonObject metaJson(Meta meta) {
        JsonObject m = new JsonObject();
        m.addProperty("description", meta.description());
        JsonArray tags = new JsonArray();
        for (String tag : meta.tags()) tags.add(tag);
        m.add("tags", tags);
        m.addProperty("minVersion", meta.minVersion());
        m.addProperty("maxVersion", meta.maxVersion());
        m.addProperty("created", meta.created());
        m.addProperty("modified", meta.modified());
        m.addProperty("version", meta.version());
        return m;
    }

    /** The client's modules as a profile would save them. */
    public JsonObject liveModules() {
        JsonObject root = new JsonObject();
        ModuleConfig.write(root, this.modules);
        return root.has("modules") ? root.getAsJsonObject("modules") : new JsonObject();
    }

    // --- writing ---------------------------------------------------------------------------------------

    private boolean write(String name, Meta meta, JsonObject mods) {
        JsonObject root = new JsonObject();
        root.add("modules", mods.deepCopy());
        root.add("meta", metaJson(meta));
        try {
            Files.createDirectories(this.dir);
            JsonFileUtil.write(file(name), root);
            return true;
        } catch (IOException failure) {
            LOGGER.error("Could not save profile {}", name, failure);
            return false;
        }
    }

    private void snapshot(String name, int version, String note, JsonObject mods) {
        JsonObject root = new JsonObject();
        root.addProperty("version", version);
        root.addProperty("savedAt", System.currentTimeMillis());
        root.addProperty("note", note);
        root.add("modules", mods.deepCopy());
        Path history = historyDir(name);
        try {
            Files.createDirectories(history);
            JsonFileUtil.write(history.resolve("v" + version + ".json"), root);
            List<Version> all = history(name);
            for (int i = KEEP_VERSIONS; i < all.size(); i++) {
                Files.deleteIfExists(history.resolve("v" + all.get(i).version() + ".json"));
            }
        } catch (IOException failure) {
            LOGGER.warn("Could not keep version {} of profile {}", version, name, failure);
        }
    }

    /** Makes a new profile from the client's modules. Returns false if the name is taken or unusable. */
    public boolean create(String name, String description) {
        if (!validName(name) || exists(name)) return false;
        long now = System.currentTimeMillis();
        JsonObject mods = liveModules();
        Meta meta = new Meta(description, List.of(), gameVersion(), gameVersion(), now, now, 1);
        if (!write(name, meta, mods)) return false;
        snapshot(name, 1, "Created", mods);
        return true;
    }

    /**
     * Saves the client's modules into {@code name} as a new version, if they differ from what it holds. Returns the
     * new version, or 0 when nothing changed or it couldn't be written.
     */
    public int save(String name, String note) {
        Profile profile = load(name);
        if (profile == null) return create(name, "") ? 1 : 0;
        JsonObject mods = liveModules();
        if (mods.equals(profile.modules())) return 0;
        int version = profile.meta().version() + 1;
        if (!write(name, profile.meta().withVersion(version, System.currentTimeMillis()), mods)) return 0;
        snapshot(name, version, note, mods);
        return version;
    }

    /** Replaces the description, tags and version range, keeping the modules and the version number. */
    public boolean saveMeta(String name, String description, List<String> tags, String minVersion, String maxVersion) {
        Profile profile = load(name);
        if (profile == null) return false;
        Meta meta = profile.meta();
        return write(name, new Meta(description, List.copyOf(tags), minVersion, maxVersion, meta.created(), System.currentTimeMillis(),
            meta.version()), profile.modules());
    }

    /** Loads {@code name} into the client. */
    public boolean apply(String name) {
        Profile profile = load(name);
        if (profile == null) return false;
        JsonObject root = new JsonObject();
        root.add("modules", profile.modules().deepCopy());
        ModuleConfig.read(root, this.modules);
        return true;
    }

    /** A free name made from {@code base}: {@code base}, {@code base-2}, {@code base-3}… */
    public String freeName(String base) {
        String clean = base.replaceAll("[^A-Za-z0-9._-]", "-");
        if (clean.isBlank()) clean = "Profile";
        if (clean.length() > 40) clean = clean.substring(0, 40);
        if (!exists(clean)) return clean;
        for (int i = 2; ; i++) {
            String candidate = clean + "-" + i;
            if (!exists(candidate)) return candidate;
        }
    }

    public @Nullable String duplicate(String name) {
        Profile profile = load(name);
        if (profile == null) return null;
        String copy = freeName(name + "-copy");
        long now = System.currentTimeMillis();
        Meta meta = new Meta(profile.meta().description(), profile.meta().tags(), profile.meta().minVersion(), profile.meta().maxVersion(), now,
            now, 1);
        if (!write(copy, meta, profile.modules())) return null;
        snapshot(copy, 1, "Duplicated from " + name, profile.modules());
        return copy;
    }

    public boolean rename(String from, String to) {
        if (!exists(from) || !validName(to) || exists(to)) return false;
        try {
            Files.move(file(from), file(to));
            Path history = historyDir(from);
            if (Files.isDirectory(history)) Files.move(history, historyDir(to));
            return true;
        } catch (IOException failure) {
            LOGGER.error("Could not rename profile {} to {}", from, to, failure);
            return false;
        }
    }

    public boolean delete(String name) {
        if (!exists(name)) return false;
        try {
            Files.deleteIfExists(file(name));
            Path history = historyDir(name);
            if (Files.isDirectory(history)) {
                try (Stream<Path> files = Files.list(history)) {
                    for (Path p : files.toList()) Files.deleteIfExists(p);
                }
                Files.deleteIfExists(history);
            }
            return true;
        } catch (IOException failure) {
            LOGGER.error("Could not delete profile {}", name, failure);
            return false;
        }
    }

    /** Every module back to its default settings and on/off state; keys are kept. */
    public void resetLive() {
        for (Module module : this.modules.all()) {
            for (Setting<?> setting : module.settings()) setting.reset();
            module.setEnabled(module.isEnabledByDefault());
        }
    }

    // --- history ---------------------------------------------------------------------------------------

    /** The kept versions of {@code name}, newest first. */
    public List<Version> history(String name) {
        List<Version> out = new ArrayList<>();
        Path history = historyDir(name);
        if (!validName(name) || !Files.isDirectory(history)) return out;
        try (Stream<Path> files = Files.list(history)) {
            for (Path path : files.toList()) {
                String file = path.getFileName().toString();
                if (!file.startsWith("v") || !file.endsWith(".json")) continue;
                JsonObject root = JsonFileUtil.read(path);
                JsonObject mods = root.has("modules") && root.get("modules").isJsonObject() ? root.getAsJsonObject("modules") : new JsonObject();
                out.add(new Version((int) num(root, "version", 0), num(root, "savedAt", 0L), str(root, "note", ""), mods));
            }
        } catch (IOException failure) {
            LOGGER.warn("Could not read the history of profile {}", name, failure);
        }
        out.sort((a, b) -> Integer.compare(b.version(), a.version()));
        return out;
    }

    /** Makes version {@code version} the profile's newest one again, and loads it. */
    public boolean restore(String name, int version) {
        Profile profile = load(name);
        if (profile == null) return false;
        for (Version v : history(name)) {
            if (v.version() != version) continue;
            int next = profile.meta().version() + 1;
            if (!write(name, profile.meta().withVersion(next, System.currentTimeMillis()), v.modules())) return false;
            snapshot(name, next, "Restored v" + version, v.modules());
            return apply(name);
        }
        return false;
    }

    // --- import / export -------------------------------------------------------------------------------

    public boolean export(String name, Path target) {
        if (!exists(name)) return false;
        try {
            Files.copy(file(name), target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException failure) {
            LOGGER.error("Could not export profile {}", name, failure);
            return false;
        }
    }

    /** Copies a profile file in under a free name made from its file name. Returns the name, or null if it isn't one. */
    public @Nullable String importFile(Path source) {
        JsonObject root;
        try {
            root = JsonFileUtil.read(source);
        } catch (RuntimeException e) {
            return null;
        }
        if (!root.has("modules") || !root.get("modules").isJsonObject()) return null;
        String file = source.getFileName().toString();
        String base = file.toLowerCase(Locale.ROOT).endsWith(".json") ? file.substring(0, file.length() - 5) : file;
        String name = freeName(base);
        long now = System.currentTimeMillis();
        Meta read = readMeta(root, now);
        Meta meta = new Meta(read.description(), read.tags(), read.minVersion(), read.maxVersion(), now, now, 1);
        JsonObject mods = root.getAsJsonObject("modules");
        if (!write(name, meta, mods)) return null;
        snapshot(name, 1, "Imported", mods);
        return name;
    }

    // --- comparing -------------------------------------------------------------------------------------

    public static int enabledCount(JsonObject mods) {
        int n = 0;
        for (Map.Entry<String, JsonElement> e : mods.entrySet()) {
            if (e.getValue().isJsonObject() && bool(e.getValue().getAsJsonObject(), "enabled")) n++;
        }
        return n;
    }

    /** Settings in {@code mods} whose value isn't the module's default. */
    public int modifiedCount(JsonObject mods) {
        return modifiedSettings(mods).size();
    }

    /** "Module › Setting" for every setting in {@code mods} that isn't at its default, with the saved value. */
    public List<Change> modifiedSettings(JsonObject mods) {
        List<Change> out = new ArrayList<>();
        for (Map.Entry<String, JsonElement> e : mods.entrySet()) {
            Optional<Module> module = this.modules.find(e.getKey());
            if (module.isEmpty() || !e.getValue().isJsonObject()) continue;
            JsonObject o = e.getValue().getAsJsonObject();
            if (!o.has("settings") || !o.get("settings").isJsonObject()) continue;
            for (Map.Entry<String, JsonElement> s : o.getAsJsonObject("settings").entrySet()) {
                Optional<Setting<?>> setting = module.get().setting(s.getKey());
                if (setting.isEmpty()) continue;
                JsonElement def = setting.get().defaultJson();
                if (!def.equals(s.getValue())) out.add(new Change(module.get().getName(), s.getKey(), text(def), text(s.getValue())));
            }
        }
        return out;
    }

    /** Per category: how many of its modules {@code mods} has on, and how many there are. */
    public Map<ModuleCategory, int[]> categories(JsonObject mods) {
        Map<ModuleCategory, int[]> out = new EnumMap<>(ModuleCategory.class);
        for (Module module : this.modules.all()) {
            int[] counts = out.computeIfAbsent(module.getCategory(), ignored -> new int[2]);
            counts[1]++;
            JsonElement e = mods.get(module.getName());
            if (e != null && e.isJsonObject() && bool(e.getAsJsonObject(), "enabled")) counts[0]++;
        }
        return out;
    }

    /** What differs between two module states, module by module in name order. */
    public static List<Change> diff(JsonObject before, JsonObject after) {
        List<Change> out = new ArrayList<>();
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        names.addAll(before.keySet());
        names.addAll(after.keySet());
        for (String name : names) {
            JsonObject a = object(before.get(name)), b = object(after.get(name));
            if (a.equals(b)) continue;
            if (bool(a, "enabled") != bool(b, "enabled")) {
                out.add(new Change(name, "enabled", bool(a, "enabled") ? "on" : "off", bool(b, "enabled") ? "on" : "off"));
            }
            String ka = a.has("keybind") ? keyText(a.get("keybind")) : "", kb = b.has("keybind") ? keyText(b.get("keybind")) : "";
            if (!ka.equals(kb)) out.add(new Change(name, "keybind", ka, kb));
            JsonObject sa = object(a.get("settings")), sb = object(b.get("settings"));
            Set<String> settings = new LinkedHashSet<>(sa.keySet());
            settings.addAll(sb.keySet());
            for (String setting : settings) {
                JsonElement va = sa.get(setting), vb = sb.get(setting);
                if (va == null ? vb == null : va.equals(vb)) continue;
                out.add(new Change(name, setting, va == null ? "" : text(va), vb == null ? "" : text(vb)));
            }
        }
        return out;
    }

    private static String keyText(JsonElement keybind) {
        if (keybind == null || !keybind.isJsonObject()) return keybind == null ? "" : text(keybind);
        JsonObject k = keybind.getAsJsonObject();
        String key = str(k, "key", "");
        if (key.startsWith("key.keyboard.")) key = key.substring("key.keyboard.".length()).toUpperCase(Locale.ROOT);
        if (key.startsWith("key.mouse.")) key = "MOUSE " + key.substring("key.mouse.".length());
        if (key.equals("UNKNOWN")) key = "";
        String mode = str(k, "mode", "");
        return key.isEmpty() ? "" : mode.equalsIgnoreCase("HOLD") ? key + " (hold)" : key;
    }

    private static JsonObject object(@Nullable JsonElement e) {
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
    }

    private static boolean bool(JsonObject o, String key) {
        try {
            return o.has(key) && o.get(key).getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String text(JsonElement e) {
        if (e.isJsonPrimitive()) return e.getAsString();
        return e.toString();
    }
}
