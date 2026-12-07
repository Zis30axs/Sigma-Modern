package com.mentalfrostbyte.jello.stats;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mentalfrostbyte.jello.event.EventBus;
import com.mentalfrostbyte.jello.event.EventTarget;
import com.mentalfrostbyte.jello.event.impl.client.EventModuleToggle;
import com.mentalfrostbyte.jello.event.impl.game.EventLoadWorld;
import com.mentalfrostbyte.jello.event.impl.game.EventRunLoop;
import com.mentalfrostbyte.jello.event.impl.game.EventTick;
import com.mentalfrostbyte.jello.event.impl.player.EventAttack;
import com.mentalfrostbyte.jello.module.ModuleManager;
import com.mentalfrostbyte.jello.util.io.JsonFileUtil;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What the Lite home page shows: play time, kills and deaths per server, which modules were switched on most often
 * this week, and a live performance monitor (frame time, latency, memory, tick time, garbage collection).
 *
 * <p>Everything stays on this computer, in {@code sigma5/stats.json}. Totals are kept per server ({@code
 * singleplayer} for a local world), module switch-ons per day for the last seven days (a module left on counts once, when it was switched on). A kill is a player this client hit
 * within the last few seconds who then died; a death is the local player dying. Nothing is recorded while the
 * privacy switch is off, and the file can be cleared from the settings.</p>
 *
 * <p>Ticks and frames run on the client thread, which is also the only thread that reads this.</p>
 */
public final class ClientStats {
    private static final Logger LOGGER = LoggerFactory.getLogger("Sigma/Stats");
    private static final long KILL_WINDOW_NANOS = 6_000_000_000L;
    private static final int SAVE_EVERY_TICKS = 20 * 60;
    private static final int KEEP_DAYS = 7;
    /** Monitor samples: one every half second, four minutes' worth so the longest range has room. */
    public static final int SAMPLES = 480;
    public static final float SAMPLE_SECONDS = 0.5F;

    /** Totals for one server. */
    public static final class Totals {
        public long ticks;
        public int kills;
        public int deaths;

        void add(Totals other) {
            this.ticks += other.ticks;
            this.kills += other.kills;
            this.deaths += other.deaths;
        }
    }

    /** A fixed ring of samples; index 0 is the oldest. */
    public static final class Series {
        private final float[] values = new float[SAMPLES];
        private int head;
        private int size;

        void push(float value) {
            this.values[this.head] = value;
            this.head = (this.head + 1) % SAMPLES;
            this.size = Math.min(SAMPLES, this.size + 1);
        }

        /** The newest {@code count} samples, oldest first (fewer while the ring is still filling). */
        public float[] last(int count) {
            int n = Math.min(count, this.size);
            float[] out = new float[n];
            for (int i = 0; i < n; i++) {
                out[i] = this.values[Math.floorMod(this.head - n + i, SAMPLES)];
            }
            return out;
        }

        public float latest() {
            return this.size == 0 ? 0F : this.values[Math.floorMod(this.head - 1, SAMPLES)];
        }

        public boolean isEmpty() {
            return this.size == 0;
        }

        void clear() {
            this.head = 0;
            this.size = 0;
        }
    }

    private final Path file;
    private final ModuleManager modules;
    private final BooleanSupplier recording;

    private final Map<String, Totals> servers = new LinkedHashMap<>();
    /** Day (ISO date) to module name to how many times it was switched on. */
    private final Map<String, Map<String, Long>> usage = new LinkedHashMap<>();
    private final Totals session = new Totals();
    private long sessionStart = System.currentTimeMillis();
    private String sessionServer = "";
    private boolean loaded;
    private boolean dirty;
    private int ticksSinceSave;
    private boolean wasDead;
    private final Map<Integer, Long> recentHits = new HashMap<>();

    // Monitor.
    public final Series frameMs = new Series();
    public final Series latency = new Series();
    public final Series memoryMb = new Series();
    public final Series tickMs = new Series();
    private long frameNanos;
    private long lastFrame;
    private int frames;
    private long sampleStart = System.nanoTime();
    private long tickStart;
    private float tickAccum;
    private int tickCount;
    private float lastTickMs;

    public ClientStats(Path file, ModuleManager modules, BooleanSupplier recording) {
        this.file = file;
        this.modules = modules;
        this.recording = recording;
    }

    // --- persistence -----------------------------------------------------------------------------------

    public void load() {
        this.loaded = true;
        if (!Files.isRegularFile(this.file)) return;
        JsonObject root = JsonFileUtil.read(this.file);
        if (root.has("servers") && root.get("servers").isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("servers").entrySet()) {
                if (!e.getValue().isJsonObject()) continue;
                JsonObject o = e.getValue().getAsJsonObject();
                Totals t = new Totals();
                t.ticks = getLong(o, "ticks");
                t.kills = (int) getLong(o, "kills");
                t.deaths = (int) getLong(o, "deaths");
                this.servers.put(e.getKey(), t);
            }
        }
        if (root.has("enables") && root.get("enables").isJsonObject()) {
            for (Map.Entry<String, JsonElement> day : root.getAsJsonObject("enables").entrySet()) {
                if (!day.getValue().isJsonObject()) continue;
                Map<String, Long> map = new HashMap<>();
                for (Map.Entry<String, JsonElement> m : day.getValue().getAsJsonObject().entrySet()) {
                    try {
                        map.put(m.getKey(), m.getValue().getAsLong());
                    } catch (RuntimeException ignored) {
                        // A broken entry is dropped.
                    }
                }
                this.usage.put(day.getKey(), map);
            }
        }
        prune();
    }

    public void save() {
        if (!this.loaded || !this.dirty) return;
        JsonObject root = new JsonObject();
        JsonObject servers = new JsonObject();
        for (Map.Entry<String, Totals> e : this.servers.entrySet()) {
            JsonObject o = new JsonObject();
            o.addProperty("ticks", e.getValue().ticks);
            o.addProperty("kills", e.getValue().kills);
            o.addProperty("deaths", e.getValue().deaths);
            servers.add(e.getKey(), o);
        }
        root.add("servers", servers);
        JsonObject days = new JsonObject();
        for (Map.Entry<String, Map<String, Long>> day : this.usage.entrySet()) {
            JsonObject o = new JsonObject();
            day.getValue().forEach(o::addProperty);
            days.add(day.getKey(), o);
        }
        root.add("enables", days);
        try {
            JsonFileUtil.write(this.file, root);
            this.dirty = false;
        } catch (IOException failure) {
            LOGGER.error("Could not save the statistics", failure);
        }
    }

    /** Forgets everything recorded, on disk too. */
    public void clear() {
        this.servers.clear();
        this.usage.clear();
        this.session.ticks = 0;
        this.session.kills = 0;
        this.session.deaths = 0;
        this.sessionStart = System.currentTimeMillis();
        this.recentHits.clear();
        try {
            Files.deleteIfExists(this.file);
        } catch (IOException failure) {
            LOGGER.error("Could not delete the statistics", failure);
        }
        this.dirty = false;
    }

    private static long getLong(JsonObject o, String key) {
        try {
            return o.has(key) ? o.get(key).getAsLong() : 0L;
        } catch (RuntimeException e) {
            return 0L;
        }
    }

    private void prune() {
        LocalDate oldest = LocalDate.now().minusDays(KEEP_DAYS - 1L);
        Iterator<String> days = this.usage.keySet().iterator();
        while (days.hasNext()) {
            String day = days.next();
            try {
                if (LocalDate.parse(day).isBefore(oldest)) days.remove();
            } catch (RuntimeException e) {
                days.remove();
            }
        }
    }

    // --- recording -------------------------------------------------------------------------------------

    /** The key a server's totals are kept under: its address, or {@code singleplayer}. */
    public static @Nullable String currentServerKey() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return null;
        if (mc.hasSingleplayerServer()) return "singleplayer";
        ServerData data = mc.getCurrentServer();
        return data == null || data.ip == null || data.ip.isBlank() ? "unknown" : data.ip.strip().toLowerCase(Locale.ROOT);
    }

    @EventTarget
    public void onLoadWorld(EventLoadWorld event) {
        String key = currentServerKey();
        String next = key == null ? "" : key;
        if (!next.equals(this.sessionServer)) {
            this.sessionServer = next;
            this.session.ticks = 0;
            this.session.kills = 0;
            this.session.deaths = 0;
            this.sessionStart = System.currentTimeMillis();
        }
        this.recentHits.clear();
        this.wasDead = false;
    }

    /** Each switch-on in a world counts once; the ones done while loading the config at start-up don't. */
    @EventTarget
    public void onToggle(EventModuleToggle event) {
        if (!event.isEnabled() || !this.loaded || !this.recording.getAsBoolean()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        this.usage.computeIfAbsent(LocalDate.now().toString(), ignored -> new HashMap<>()).merge(event.getModule().getName(), 1L, Long::sum);
        this.dirty = true;
    }

    @EventTarget
    public void onAttack(EventAttack event) {
        Entity target = event.getTarget();
        if (target instanceof Player && target != Minecraft.getInstance().player) {
            this.recentHits.put(target.getId(), System.nanoTime());
        }
    }

    @EventTarget
    public void onTick(EventTick event) {
        if (event.isPre()) {
            this.tickStart = System.nanoTime();
            return;
        }
        if (this.tickStart != 0L) {
            this.lastTickMs = (System.nanoTime() - this.tickStart) / 1_000_000F;
            this.tickAccum += this.lastTickMs;
            this.tickCount++;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            this.recentHits.clear();
            return;
        }
        if (!this.recording.getAsBoolean()) return;
        String key = currentServerKey();
        if (key == null) return;
        if (!key.equals(this.sessionServer)) {
            this.sessionServer = key;
            this.session.ticks = 0;
            this.session.kills = 0;
            this.session.deaths = 0;
            this.sessionStart = System.currentTimeMillis();
        }
        Totals totals = this.servers.computeIfAbsent(key, ignored -> new Totals());
        totals.ticks++;
        this.session.ticks++;

        boolean dead = mc.player.isDeadOrDying();
        if (dead && !this.wasDead) {
            totals.deaths++;
            this.session.deaths++;
        }
        this.wasDead = dead;

        if (!this.recentHits.isEmpty()) {
            long now = System.nanoTime();
            Iterator<Map.Entry<Integer, Long>> it = this.recentHits.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Integer, Long> hit = it.next();
                Entity entity = mc.level.getEntity(hit.getKey());
                if (entity instanceof LivingEntity living && living.isDeadOrDying()) {
                    totals.kills++;
                    this.session.kills++;
                    it.remove();
                } else if (now - hit.getValue() > KILL_WINDOW_NANOS || entity == null) {
                    it.remove();
                }
            }
        }

        this.dirty = true;
        if (++this.ticksSinceSave >= SAVE_EVERY_TICKS) {
            this.ticksSinceSave = 0;
            prune();
            save();
        }
    }

    @EventTarget
    public void onFrame(EventRunLoop event) {
        long now = System.nanoTime();
        if (this.lastFrame != 0L) {
            this.frameNanos += now - this.lastFrame;
            this.frames++;
        }
        this.lastFrame = now;
        if (now - this.sampleStart < (long) (SAMPLE_SECONDS * 1_000_000_000L)) return;
        this.sampleStart = now;
        this.frameMs.push(this.frames == 0 ? 0F : this.frameNanos / 1_000_000F / this.frames);
        this.frameNanos = 0L;
        this.frames = 0;
        this.latency.push(currentLatency());
        Runtime runtime = Runtime.getRuntime();
        this.memoryMb.push((runtime.totalMemory() - runtime.freeMemory()) / (1024F * 1024F));
        this.tickMs.push(this.tickCount == 0 ? this.lastTickMs : this.tickAccum / this.tickCount);
        this.tickAccum = 0F;
        this.tickCount = 0;
    }

    // --- reading ---------------------------------------------------------------------------------------

    /** Totals for {@code server}, or for every server together when it is {@code null}. */
    public Totals totals(@Nullable String server) {
        if (server != null) return this.servers.getOrDefault(server, new Totals());
        Totals all = new Totals();
        for (Totals t : this.servers.values()) all.add(t);
        return all;
    }

    public Totals session() {
        return this.session;
    }

    public long sessionStartMillis() {
        return this.sessionStart;
    }

    /** The servers there are totals for, most played first. */
    public List<String> servers() {
        List<String> out = new ArrayList<>(this.servers.keySet());
        out.sort((a, b) -> Long.compare(this.servers.get(b).ticks, this.servers.get(a).ticks));
        return out;
    }

    /** How many times each module was switched on over the last seven days, most first. */
    public List<Map.Entry<String, Long>> topModules(int limit) {
        prune();
        Map<String, Long> sum = new HashMap<>();
        for (Map<String, Long> day : this.usage.values()) day.forEach((k, v) -> sum.merge(k, v, Long::sum));
        List<Map.Entry<String, Long>> out = new ArrayList<>(sum.entrySet());
        out.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        return out.subList(0, Math.min(limit, out.size()));
    }

    public float lastTickMs() {
        return this.lastTickMs;
    }

    public static int currentLatency() {
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener connection = mc.getConnection();
        if (connection == null || mc.player == null) return 0;
        PlayerInfo info = connection.getPlayerInfo(mc.player.getUUID());
        return info == null ? 0 : info.getLatency();
    }

    /** Garbage collections since start, and the milliseconds they took. */
    public static long[] garbageCollections() {
        long count = 0L, millis = 0L;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            count += Math.max(0L, bean.getCollectionCount());
            millis += Math.max(0L, bean.getCollectionTime());
        }
        return new long[]{count, millis};
    }

    public static int listenerFailures() {
        return EventBus.failures();
    }
}
