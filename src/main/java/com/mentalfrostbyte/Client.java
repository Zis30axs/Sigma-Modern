package com.mentalfrostbyte;

import com.google.gson.JsonObject;
import com.mentalfrostbyte.jello.account.SigmaAccountManager;
import com.mentalfrostbyte.jello.command.CommandContext;
import com.mentalfrostbyte.jello.command.CommandManager;
import com.mentalfrostbyte.jello.config.ModuleConfig;
import com.mentalfrostbyte.jello.event.EventBus;
import com.mentalfrostbyte.jello.gui.ClientMode;
import com.mentalfrostbyte.jello.gui.ClientModeManager;
import com.mentalfrostbyte.jello.gui.GuiInteractionSmoke;
import com.mentalfrostbyte.jello.gui.GuiScreenInteractionSmoke;
import com.mentalfrostbyte.jello.gui.ModeSelectScreen;
import com.mentalfrostbyte.jello.gui.PresentationManager;
import com.mentalfrostbyte.jello.gui.mainmenu.MainMenuRedirectHandler;
import com.mentalfrostbyte.jello.gui.mainmenu.MainMenuRouter;
import com.mentalfrostbyte.jello.input.KeybindHandler;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleManager;
import com.mentalfrostbyte.jello.util.game.MinecraftInstance;
import com.mentalfrostbyte.jello.util.io.JsonFileUtil;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.client.gui.screens.TitleScreen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The Sigma client root: lifecycle, persistent config and the single module registry. */
public class Client implements MinecraftInstance {

    public static final Logger logger = LoggerFactory.getLogger("Sigma");
    public static final String NAME = "Sigma";
    public static final String RELEASE_TARGET = "5.1.1";
    public static final int BETA_ITERATION = 16;
    public static final String FULL_VERSION = RELEASE_TARGET + (BETA_ITERATION > 0 ? "b" + BETA_ITERATION : "");

    private static final Client INSTANCE = new Client();

    private final Path directory;
    private final SigmaAccountManager accountManager;
    // The explored maps and waypoints of the world being played (Jello's Maps page), under sigma5/maps.
    private final com.mentalfrostbyte.jello.map.MapManager mapManager;
    private final ModuleManager moduleManager = new ModuleManager();
    private final CommandManager commandManager = new CommandManager();
    private final KeybindHandler keybindHandler = new KeybindHandler(this.moduleManager);
    private final MainMenuRedirectHandler mainMenuRedirectHandler = new MainMenuRedirectHandler();
    private final ClientModeManager clientModeManager = new ClientModeManager();
    // Which painted backdrop SigmaModern's menus show (night, sunrise, twilight, ...).
    private final com.mentalfrostbyte.jello.gui.modern.ModernSceneSettings modernSceneSettings =
        new com.mentalfrostbyte.jello.gui.modern.ModernSceneSettings();
    // The language of the client's own text; the game's keeps following its own setting.
    private final com.mentalfrostbyte.jello.lang.Translations translations = com.mentalfrostbyte.jello.lang.Translations.current();
    private final PresentationManager presentationManager = new PresentationManager(this.clientModeManager);
    // NetEase Cloud Music (streams, search, charts) with QQ Music for word-timed lyrics. -Dsigma.debug.musicOffline
    // keeps the built-in demo list on a silent, time-keeping backend instead: no network, deterministic for tests.
    private final boolean musicOffline = Boolean.getBoolean("sigma.debug.musicOffline");
    private final com.mentalfrostbyte.jello.music.MusicLibrary musicLibrary;
    private final com.mentalfrostbyte.jello.music.MusicPlayer musicPlayer;
    // Songs picked in the music player, made into Notebot scores under sigma5/notebot.
    private final com.mentalfrostbyte.jello.notebot.SongDownloads songDownloads;
    // Feeds module toggles to SigmaModern's in-game island; it only records them, drawing decides what shows.
    private final Object islandActivity = new com.mentalfrostbyte.jello.gui.modern.ModernIsland.ActivityListener();
    private final Object legacyToggleSound = new com.mentalfrostbyte.jello.gui.legacy.hud.LegacyToggleSound();
    private final Object liteToggleBanner = new com.mentalfrostbyte.jello.gui.lite.LiteHud.ToggleBanner();
    // Main-thread environment snapshots; the music decoding thread applies the local audio effects.
    private final com.mentalfrostbyte.jello.music.MusicEffects musicEffects = new com.mentalfrostbyte.jello.music.MusicEffects();
    private final com.mentalfrostbyte.jello.music.MusicEnvironmentListener musicEnvironment =
        new com.mentalfrostbyte.jello.music.MusicEnvironmentListener(this.musicEffects);

    private JsonObject config = new JsonObject();
    private final com.mentalfrostbyte.jello.gui.modern.HudLayout hudLayout = new com.mentalfrostbyte.jello.gui.modern.HudLayout();
    // The Lite ClickGUI's own settings (theme, accent, behaviour, privacy) and what its home page shows.
    private final com.mentalfrostbyte.jello.gui.lite.LiteGuiSettings liteGuiSettings = new com.mentalfrostbyte.jello.gui.lite.LiteGuiSettings();
    private final com.mentalfrostbyte.jello.stats.ClientStats clientStats;
    private final com.mentalfrostbyte.jello.config.ProfileStore profileStore;
    private boolean modulesRegistered;
    private boolean started;
    // -1 means "no screenshot pending"; set by -Dsigma.debug.screenshotAfterFrames so the capture happens
    // a few real frames after the debug GUI opens, instead of the still-blank frame open() runs on.
    private int screenshotFramesRemaining = -1;
    // Further captures after the first, when screenshotAfterFrames lists several frame counts ("6,40,90"): each
    // is counted from the arming point and saved as sigma-debug-<frames>.png, so one launch covers an animation.
    private final java.util.ArrayDeque<Integer> screenshotSchedule = new java.util.ArrayDeque<>();
    private int screenshotFrame;
    private boolean screenshotSeries;
    // -Dsigma.debug.chatCloseAfterFrames=<n>: close the chat n frames after the arming point, to capture it folding away.
    private int chatCloseCountdown = -1;
    // -Dsigma.debug.openGuiInWorld: open the ClickGUI once a world has loaded (e.g. after --quickPlaySingleplayer),
    // so it can be checked over a real world rather than only over the no-world background.
    private boolean openGuiInWorldPending = Boolean.getBoolean("sigma.debug.openGuiInWorld");
    // What -Dsigma.debug.enableModules / -Dsigma.debug.settings changed, so saving writes the user's own values instead.
    private final java.util.List<DebugOverride> debugOverrides = new java.util.ArrayList<>();

    /** One value a debug flag set: {@code setting} is null for the module's on/off state. */
    private record DebugOverride(String module, @org.jspecify.annotations.Nullable String setting,
                                 com.google.gson.JsonElement saved, com.google.gson.JsonElement applied) {
    }

    private Client() {
        this.directory = mc.gameDirectory.toPath().resolve("sigma5");
        this.accountManager = new SigmaAccountManager(this.directory.resolve("accounts.json"));
        this.mapManager = new com.mentalfrostbyte.jello.map.MapManager(this.directory.resolve("maps"));
        this.clientStats = new com.mentalfrostbyte.jello.stats.ClientStats(this.directory.resolve("stats.json"), this.moduleManager,
            () -> this.liteGuiSettings.recordStats);
        this.profileStore = new com.mentalfrostbyte.jello.config.ProfileStore(this.directory.resolve("profiles"), this.moduleManager);
        if (this.musicOffline) {
            this.musicLibrary = new com.mentalfrostbyte.jello.music.MusicLibrary(null);
            this.musicPlayer = new com.mentalfrostbyte.jello.music.MusicPlayer(
                new com.mentalfrostbyte.jello.music.SilentBackend(System::nanoTime), new com.mentalfrostbyte.jello.music.DemoMusicSource());
        } else {
            // No network here: the session only reads (or creates) its device and cookie files.
            com.mentalfrostbyte.jello.music.netease.NeteaseApi netease = new com.mentalfrostbyte.jello.music.netease.NeteaseApi(
                new com.mentalfrostbyte.jello.music.netease.NeteaseSession(this.directory));
            this.musicLibrary = new com.mentalfrostbyte.jello.music.MusicLibrary(netease);
            // -Dsigma.debug.musicMuted: stream and keep time as usual but output silence (captures of real playback);
            // unlike setting the volume, nothing of it reaches the saved config.
            boolean muted = Boolean.getBoolean("sigma.debug.musicMuted");
            this.musicPlayer = new com.mentalfrostbyte.jello.music.MusicPlayer(
                new com.mentalfrostbyte.jello.music.StreamingBackend(track -> {
                    com.mentalfrostbyte.jello.music.netease.NeteaseApi.Stream stream =
                        netease.stream(com.mentalfrostbyte.jello.music.netease.NeteaseApi.songId(track));
                    return stream == null ? null : new com.mentalfrostbyte.jello.music.StreamingBackend.Resolved(stream.url(), stream.trialEndMs());
                }, () -> muted ? 0.0 : mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.MASTER), this.musicEffects),
                new com.mentalfrostbyte.jello.music.ListSource("网易云 · 热歌榜", java.util.List.of()));
            // A QR login can make a track that was only a 30 s preview playable in full: load it again (the player
            // belongs to the main thread; the login finishes on its own).
            com.mentalfrostbyte.jello.music.MusicPlayer player = this.musicPlayer;
            this.musicLibrary.account().onSignedIn(() -> mc.execute(() -> {
                if (player.isPreview()) player.reloadCurrent();
            }));
        }
        com.mentalfrostbyte.jello.music.MusicLibrary library = this.musicLibrary;
        this.songDownloads = new com.mentalfrostbyte.jello.notebot.SongDownloads(
            this.directory.resolve(com.mentalfrostbyte.jello.notebot.SongLibrary.FOLDER),
            track -> {
                com.mentalfrostbyte.jello.music.MusicLibrary.Audio audio = library.fetchAudio(track);
                return new com.mentalfrostbyte.jello.notebot.SongDownloads.Audio(audio.bytes(), audio.preview());
            },
            track -> com.mentalfrostbyte.jello.notebot.LyricTimings.of(library.lyrics().wordTimed(track), track),
            job -> mc.execute(() -> com.mentalfrostbyte.jello.gui.modern.MusicBrowse.announce(job)));
    }

    public static Client getInstance() {
        return INSTANCE;
    }

    /**
     * Called once from {@code Minecraft.onGameLoadFinished}.
     *
     * <p>{@code started} only becomes {@code true} once every step below has completed - it means
     * "startup finished", not "startup began". If any step throws, {@link #rollbackFailedStart(Throwable)}
     * unregisters the global handlers and disables whatever modules {@link ModuleConfig#read} had already
     * switched on, then the original failure is rethrown so it is not silently lost. {@code started}
     * stays {@code false}, which is what makes a later retry of this method legitimate instead of a no-op.</p>
     */
    public void start() {
        if (this.started) {
            return;
        }

        logger.info("Starting {} {} for Minecraft {}", NAME, FULL_VERSION, mc.getLaunchedVersion());
        try {
            this.config = JsonFileUtil.read(this.getConfigFile());
            this.accountManager.load();
            boolean hasClientMode = this.config.has("clientMode");
            this.clientModeManager.read(this.config);
            this.modernSceneSettings.read(this.config);
            this.translations.read(this.config);
            this.commandManager.registerDefaults();
            this.commandManager.read(this.config);
            this.hudLayout.read(this.config);
            this.liteGuiSettings.read(this.config);
            this.clientStats.load();

            if (!this.modulesRegistered) {
                this.moduleManager.registerAll();
                this.modulesRegistered = true;
            }
            ModuleConfig.read(this.config, this.moduleManager);
            this.musicPlayer.read(this.config);
            this.musicLibrary.read(this.config);
            this.musicEffects.read(this.config);
            this.applyDebugClientModeIfRequested();
            // After that save on purpose: these are for captures and shouldn't reach the user's config.
            this.applyDebugModulesIfRequested();
            if (Boolean.getBoolean("sigma.debug.logMode")) {
                logger.info("Sigma debug: clientMode={}", this.clientModeManager.get());
            }
            EventBus.register(this.keybindHandler);
            EventBus.register(this.mainMenuRedirectHandler);
            EventBus.register(this.musicPlayer);
            EventBus.register(this.islandActivity);
            EventBus.register(this.musicEnvironment);
            EventBus.register(this.legacyToggleSound);
            EventBus.register(this.liteToggleBanner);
            EventBus.register(this.mapManager);
            EventBus.register(this.clientStats);
            // -Dsigma.debug.musicPreview: start the (silent) player a third of the way in, so captures show it playing.
            if (Boolean.getBoolean("sigma.debug.musicPreview")) {
                this.musicPlayer.play();
                this.musicPlayer.seekFraction(0.35F);
            }
            // -Dsigma.debug.musicSearch=<query>: queue that search's results (and with -Dsigma.debug.musicAutoplay play
            // the first), so the island and the window can be captured with a real track.
            String debugSearch = System.getProperty("sigma.debug.musicSearch");
            if (debugSearch != null && !debugSearch.isBlank() && this.musicLibrary.isOnline()) {
                boolean autoplay = Boolean.getBoolean("sigma.debug.musicAutoplay");
                this.musicLibrary.search(debugSearch.strip()).thenAccept(source -> mc.execute(() -> {
                    if (!source.tracks().isEmpty()) this.musicPlayer.setSource(source, 0, autoplay);
                }));
            }

            // The mode is a title-screen presentation choice, not an in-game ClickGUI setting. A saved
            // mode goes straight to its main menu; a fresh config chooses once before any Sigma main
            // menu appears.
            if (mc.gui.screen() instanceof TitleScreen) {
                if (hasClientMode) {
                    MainMenuRouter.openSelected();
                } else {
                    logger.info("Opening first-run client mode selection");
                    mc.gui.setScreen(new ModeSelectScreen(null, true));
                }
            }

            this.openDebugGuiIfRequested();
            this.openDebugScreenIfRequested();
            // Armed independently of openGui, so a plain launch that lands on the main menu can be captured too;
            // an in-world GUI arms its own countdown once it actually opens.
            if (!this.openGuiInWorldPending) this.armDebugScreenshot();
        } catch (final RuntimeException failure) {
            logger.error("Startup failed, rolling back", failure);
            this.rollbackFailedStart();
            throw failure;
        }

        this.started = true;
        logger.info("Started with {} modules.", this.moduleManager.all().size());
    }

    /**
     * Best-effort cleanup after a failed {@link #start()}: unregisters the global listeners
     * (unregistering an object that was never registered is a no-op) and disables any module that
     * {@link ModuleConfig#read} had already switched on before the failure. One module's cleanup failing
     * must not stop the rest, so each is isolated and logged rather than left enabled.
     *
     * <p>{@code modulesRegistered} is deliberately left as-is: the module instances themselves stay valid
     * and registered in {@link ModuleManager} even after a failed startup, so a retry does not re-run
     * {@link ModuleManager#registerAll()} and cannot hit a duplicate-registration error from that. The one
     * case this does not cover - {@code registerAll()} itself throwing partway through, from a duplicate
     * class or name in the hardcoded list - is a programming error rather than a runtime condition, and
     * is deliberately not retryable; fixing the list is the correct response, not a rollback.</p>
     */
    private void rollbackFailedStart() {
        EventBus.unregister(this.mapManager);
        EventBus.unregister(this.clientStats);
        EventBus.unregister(this.legacyToggleSound);
        EventBus.unregister(this.liteToggleBanner);
        EventBus.unregister(this.islandActivity);
        EventBus.unregister(this.musicEnvironment);
        this.musicEnvironment.reset();
        EventBus.unregister(this.musicPlayer);
        this.musicPlayer.pause();
        EventBus.unregister(this.mainMenuRedirectHandler);
        EventBus.unregister(this.keybindHandler);
        for (Module module : this.moduleManager.all()) {
            if (module.isEnabled()) {
                try {
                    module.setEnabled(false);
                } catch (final RuntimeException cleanupFailure) {
                    logger.error("Could not disable {} while rolling back a failed startup", module.getName(), cleanupFailure);
                }
            }
        }
    }

    /**
     * {@code -Dsigma.debug.enableModules=A,B} switches modules on and {@code -Dsigma.debug.settings=Module/Setting=value;...}
     * sets their settings, for captures. They never reach the user's config: the config is written on a normal exit,
     * when a ClickGUI closes and from the music settings, and each of those writes keeps the value the file had for
     * anything these set (see {@link #keepDebugOverridesOutOf}) - unless the user changed it themselves meanwhile.
     */
    private void applyDebugModulesIfRequested() {
        String enable = System.getProperty("sigma.debug.enableModules");
        if (enable != null) {
            for (String name : enable.split(",")) {
                if (name.isBlank()) continue;
                this.moduleManager.find(name.strip()).ifPresentOrElse(module -> {
                    com.google.gson.JsonElement saved = new com.google.gson.JsonPrimitive(module.isEnabled());
                    module.setEnabled(true);
                    this.debugOverrides.add(new DebugOverride(module.getName(), null, saved, new com.google.gson.JsonPrimitive(module.isEnabled())));
                    logger.info("Sigma debug: enabled {}", module.getName());
                }, () -> logger.warn("Sigma debug: no module named '{}'", name.strip()));
            }
        }

        String settings = System.getProperty("sigma.debug.settings");
        if (settings != null) {
            for (String entry : settings.split(";")) {
                int slash = entry.indexOf('/'), equals = entry.indexOf('=');
                if (slash < 0 || equals < slash) continue;
                String moduleName = entry.substring(0, slash).strip(), settingName = entry.substring(slash + 1, equals).strip();
                String value = entry.substring(equals + 1).strip();
                boolean applied = this.moduleManager.find(moduleName).flatMap(module -> module.setting(settingName).map(setting -> {
                    com.google.gson.JsonElement saved = setting.toJson();
                    if (!setting.fromJson(com.google.gson.JsonParser.parseString(value))) return false;
                    this.debugOverrides.add(new DebugOverride(module.getName(), setting.getName(), saved, setting.toJson()));
                    return true;
                })).orElse(false);
                logger.info("Sigma debug: {} {}/{} = {}", applied ? "set" : "could not set", moduleName, settingName, value);
            }
        }
    }

    /**
     * Puts back, in the {@code modules} section just written to {@code root}, the value each debug override replaced -
     * where the value is still the one the override set; one the user has changed since is theirs and is kept.
     */
    private void keepDebugOverridesOutOf(final JsonObject root) {
        if (this.debugOverrides.isEmpty() || !(root.get("modules") instanceof JsonObject modules)) {
            return;
        }
        for (DebugOverride override : this.debugOverrides) {
            if (!(modules.get(override.module()) instanceof JsonObject module)) continue;
            JsonObject holder = override.setting() == null ? module
                : module.get("settings") instanceof JsonObject settings ? settings : null;
            String key = override.setting() == null ? "enabled" : override.setting();
            if (holder != null && override.applied().equals(holder.get(key))) {
                holder.add(key, override.saved());
            }
        }
    }

    private void applyDebugClientModeIfRequested() {
        String requested = System.getProperty("sigma.debug.setClientMode");
        if (requested == null || requested.isBlank()) {
            return;
        }

        for (ClientMode mode : ClientMode.values()) {
            if (mode.name().equalsIgnoreCase(requested)) {
                this.clientModeManager.set(mode);
                this.saveConfig();
                logger.info("Sigma debug: set clientMode={}", mode);
                return;
            }
        }

        logger.warn("Sigma debug: unknown clientMode '{}'", requested);
    }

    private void openDebugGuiIfRequested() {
        String requested = System.getProperty("sigma.debug.openGui");
        if (requested == null || requested.isBlank()) {
            return;
        }

        for (ClientMode mode : ClientMode.values()) {
            if (mode.name().equalsIgnoreCase(requested)) {
                this.clientModeManager.set(mode);
                mc.gui.setScreen(this.presentationManager.createClickGui(this.moduleManager));
                logger.info("Sigma debug: opened {} GUI", mode);
                if (Boolean.getBoolean("sigma.debug.smoke")) {
                    GuiInteractionSmoke.run(this.moduleManager);
                }
                if (Boolean.getBoolean("sigma.debug.screenSmoke")) {
                    GuiScreenInteractionSmoke.run(mc.gui.screen());
                }
                String previewView = System.getProperty("sigma.debug.modernPreviewView");
                if (previewView != null && mc.gui.screen() instanceof com.mentalfrostbyte.jello.gui.modern.ModernClickGuiScreen modernScreen) {
                    modernScreen.debugPreview(previewView);
                }
                if (previewView != null && mc.gui.screen() instanceof com.mentalfrostbyte.jello.gui.lite.LiteClickGuiScreen liteScreen) {
                    liteScreen.debugPreview(previewView);
                }
                return;
            }
        }

        logger.warn("Sigma debug: unknown GUI mode '{}'", requested);
    }

    /**
     * {@code -Dsigma.debug.openScreen=WORLDS|SERVERS|OPTIONS|PROTOCOL|MODES|SOUND}: opens the vanilla world list, server
     * list, options hub, ViaFabricPlus version picker or a plain vanilla sub-page through the normal
     * {@code setScreen} route, so a presentation that replaces those screens can be captured without clicking
     * through the menu. Over the selected main menu at startup - or, with {@code -Dsigma.debug.openGuiInWorld},
     * once a world has loaded (with no parent, so closing it returns to the game).
     */
    private void openDebugScreenIfRequested() {
        // -Dsigma.debug.openScreenDelayFrames=<n> opens it from the main menu n frames later instead, e.g. to
        // leave a presentation's window chrome installed before switching away from it.
        if (!this.openGuiInWorldPending && this.openScreenDelay < 0) this.openDebugScreen(MainMenuRouter.createSelected());
    }

    private int openScreenDelay = Integer.getInteger("sigma.debug.openScreenDelayFrames", -1);

    private boolean openDebugScreen(final net.minecraft.client.gui.screens.Screen parent) {
        String requested = System.getProperty("sigma.debug.openScreen");
        if (requested == null || requested.isBlank()) {
            return false;
        }

        // CHAT opens the chat over a few sample lines (-Dsigma.debug.chatInput pre-fills the input, -Dsigma.debug.chatType
        // then types into it as a key press would, which is what brings up command suggestions; -Dsigma.debug.chatLines=<n>
        // adds n more lines). CHAT_HUD only adds the lines, for the unfocused chat. Both need a world.
        String target = requested.trim().toUpperCase(java.util.Locale.ROOT);
        if (target.equals("CHAT") || target.equals("CHAT_HUD")) {
            if (mc.player == null) {
                logger.warn("Sigma debug: {} needs a world (use it with openGuiInWorld)", target);
                return false;
            }
            this.addDebugChatLines();
            if (target.equals("CHAT")) {
                net.minecraft.client.gui.screens.ChatScreen chatScreen = new net.minecraft.client.gui.screens.ChatScreen(System.getProperty("sigma.debug.chatInput", ""), false);
                mc.gui.setScreen(chatScreen);
                String typed = System.getProperty("sigma.debug.chatType");
                if (typed != null && !typed.isEmpty()) chatScreen.insertText(typed, false);
            }
            logger.info("Sigma debug: opened {}", target);
            return true;
        }

        // SUSPECTS / SUSPECTS_HUD switch AntiCheat and SuspectList on, put a made-up cheater in front of the player and
        // run the real detector over a made-up trajectory (see AntiCheatDemo). SUSPECTS also pulls the list's drawer
        // out (over the game, since nothing is open); SUSPECTS_HUD leaves it shut, for the name tag and the chat
        // alerts. Both need a world.
        if (target.equals("SUSPECTS") || target.equals("SUSPECTS_HUD")) {
            if (mc.player == null) {
                logger.warn("Sigma debug: {} needs a world (use it with openGuiInWorld)", target);
                return false;
            }
            com.mentalfrostbyte.jello.module.impl.misc.ModuleAntiCheat antiCheat = this.moduleManager.get(com.mentalfrostbyte.jello.module.impl.misc.ModuleAntiCheat.class);
            antiCheat.setEnabled(true);
            this.moduleManager.get(com.mentalfrostbyte.jello.module.impl.gui.SuspectList.class).setEnabled(true);
            com.mentalfrostbyte.jello.anticheat.client.AntiCheatDemo.seed(antiCheat);
            com.mentalfrostbyte.jello.gui.modern.ModernSuspectDrawer.setOpenNow(target.equals("SUSPECTS"));
            logger.info("Sigma debug: opened {}", target);
            return true;
        }

        net.minecraft.client.gui.screens.Screen options = new net.minecraft.client.gui.screens.options.OptionsScreen(parent, mc.options, mc.level != null);
        net.minecraft.client.gui.screens.Screen screen = switch (requested.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "WORLDS" -> new net.minecraft.client.gui.screens.worldselection.SelectWorldScreen(parent);
            case "SERVERS" -> new net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen(parent);
            case "OPTIONS" -> options;
            // Through VFP's own singleton, so the router sees exactly what a real "open" hands it.
            case "PROTOCOL" -> com.viaversion.viafabricplus.screen.impl.ProtocolSelectionScreen.INSTANCE.get(parent);
            case "MODES" -> new ModeSelectScreen(parent);
            // The Jello / Classic alt managers, over a few offline accounts made up in the game directory's own store.
            case "ALTS" -> {
                this.seedDebugAccounts();
                yield new com.mentalfrostbyte.jello.gui.account.JelloAltManagerScreen(parent);
            }
            case "ALTS_CLASSIC_ADD" -> new com.mentalfrostbyte.jello.gui.account.ClassicAltPromptScreen(parent,
                com.mentalfrostbyte.jello.gui.account.ClassicAltPromptScreen.Mode.ADD, new com.mentalfrostbyte.jello.gui.account.AccountOps(() -> {
                }));
            case "ALTS_CLASSIC" -> {
                this.seedDebugAccounts();
                yield new com.mentalfrostbyte.jello.gui.account.ClassicAltManagerScreen(parent);
            }
            // Jello's in-game pages: the options, the Keybind Manager and the credits.
            case "JELLO_OPTIONS" -> new com.mentalfrostbyte.jello.gui.jello.JelloOptionsScreen(parent);
            case "SPOTLIGHT" -> new com.mentalfrostbyte.jello.gui.jello.JelloSpotlightScreen();
            case "SNAKE" -> new com.mentalfrostbyte.jello.gui.jello.JelloSnakeScreen();
            case "BIRD" -> new com.mentalfrostbyte.jello.gui.jello.JelloBirdScreen();
            case "MAPS" -> new com.mentalfrostbyte.jello.gui.jello.JelloMapsScreen();
            case "KEYBINDS" -> new com.mentalfrostbyte.jello.gui.jello.JelloKeybindScreen();
            case "CREDITS" -> new com.mentalfrostbyte.jello.gui.jello.JelloCreditsScreen(parent);
            case "NOTEBOT" -> new com.mentalfrostbyte.jello.gui.modern.NotebotScreen(parent);
            // A plain vanilla sub-page, for checking how a presentation skins vanilla widgets.
            case "SOUND" -> new net.minecraft.client.gui.screens.options.SoundOptionsScreen(options, mc.options);
            default -> null;
        };
        if (screen == null) {
            logger.warn("Sigma debug: unknown screen '{}'", requested);
            return false;
        }
        mc.gui.setScreen(screen);
        logger.info("Sigma debug: opened {} as {}", requested, mc.gui.screen().getClass().getSimpleName());
        return true;
    }

    /** {@code -Dsigma.debug.openScreen=ALTS}: a handful of offline accounts, only when the store is empty. */
    private void seedDebugAccounts() {
        if (!this.accountManager.accounts().isEmpty()) {
            return;
        }
        for (String name : new String[] {"Notch", "jeb_", "Dinnerbone", "Steve_123", "Alex_Cat", "Herobrine"}) {
            this.accountManager.addOffline(name);
        }
    }

    /** Sample chat lines covering what a chat skin has to handle: colors, bold, a link, a wrapping line, Chinese. */
    private void addDebugChatLines() {
        net.minecraft.client.gui.components.ChatComponent chat = mc.gui.hud.getChat();
        for (int i = 1; i <= Integer.getInteger("sigma.debug.chatLines", 0); i++) {
            chat.addPlayerMessage(net.minecraft.network.chat.Component.literal("<Steve> earlier message " + i), null, null);
        }
        chat.addClientSystemMessage(net.minecraft.network.chat.Component.literal("Welcome back. This world was last played today."));
        chat.addPlayerMessage(
            net.minecraft.network.chat.Component.literal("<Steve> ")
                .append(net.minecraft.network.chat.Component.literal("anyone up for the nether tonight?").withStyle(net.minecraft.ChatFormatting.WHITE)),
            null, null
        );
        chat.addPlayerMessage(
            net.minecraft.network.chat.Component.literal("[Server] ").withStyle(net.minecraft.ChatFormatting.GOLD, net.minecraft.ChatFormatting.BOLD)
                .append(net.minecraft.network.chat.Component.literal("Restart in ").withStyle(style -> style.withBold(false).withColor(net.minecraft.ChatFormatting.YELLOW)))
                .append(net.minecraft.network.chat.Component.literal("5 minutes").withStyle(style -> style.withBold(false).withColor(net.minecraft.ChatFormatting.RED)))
                .append(net.minecraft.network.chat.Component.literal(". Read the ").withStyle(style -> style.withBold(false).withColor(net.minecraft.ChatFormatting.YELLOW)))
                .append(net.minecraft.network.chat.Component.literal("changelog").withStyle(style -> style.withBold(false).withUnderlined(true)
                    .withColor(net.minecraft.ChatFormatting.AQUA)
                    .withClickEvent(new net.minecraft.network.chat.ClickEvent.OpenUrl(java.net.URI.create("https://example.com/changelog")))
                    .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(net.minecraft.network.chat.Component.literal("Opens the changelog"))))),
            null, null
        );
        chat.addPlayerMessage(net.minecraft.network.chat.Component.literal(
            "<Alex> a long line to see the wrap: we fenced the wheat farm, moved the villagers into the new hall, and the iron farm is finally running at full speed."
        ), null, null);
        chat.addPlayerMessage(net.minecraft.network.chat.Component.literal("<小明> 你好！今晚一起去下界吗？我带了两组金苹果。"), null, null);
        chat.addPlayerMessage(net.minecraft.network.chat.Component.literal("<Steve> ")
            .append(net.minecraft.network.chat.Component.literal("sure, bring pickaxes").withStyle(net.minecraft.ChatFormatting.ITALIC, net.minecraft.ChatFormatting.GRAY)), null, null);
    }

    /**
     * Called once per rendered GUI frame from {@code Gui.extractRenderState}. Only does anything while a
     * {@code -Dsigma.debug.screenshotAfterFrames} countdown is pending, so this is free the rest of the
     * time. Lets a debug run capture what the currently open Sigma screen actually looks like, rather than
     * only exercising its input handlers.
     */
    // -Dsigma.debug.maximizeAfterFrames=<n>: maximize the window after n frames, restore it n frames later, and
    // log the slowest frames around each change - for measuring resize hitches without touching the mouse.
    private int maximizeCountdown = Integer.getInteger("sigma.debug.maximizeAfterFrames", -1);
    private int maximizePhase;
    private long lastFrameNanos;
    private int timingFramesLeft;

    public void onGuiFrameRendered() {
        long frameNow = System.nanoTime();
        if (this.timingFramesLeft > 0) {
            long gap = (frameNow - this.lastFrameNanos) / 1_000_000;
            if (gap > 25) logger.info("Sigma debug: slow frame {} ms (fb {}x{})", gap, mc.getWindow().getWidth(), mc.getWindow().getHeight());
            this.timingFramesLeft--;
        }
        this.lastFrameNanos = frameNow;
        if (this.openScreenDelay > 0 && --this.openScreenDelay == 0) {
            mc.execute(() -> this.openDebugScreen(mc.gui.screen()));
        }
        if (this.maximizeCountdown > 0 && --this.maximizeCountdown == 0 && this.maximizePhase < 4) {
            long handle = mc.getWindow().handle();
            long callStart = System.nanoTime();
            if (this.maximizePhase % 2 == 0) org.lwjgl.glfw.GLFW.glfwMaximizeWindow(handle);
            else org.lwjgl.glfw.GLFW.glfwRestoreWindow(handle);
            logger.info("Sigma debug: {} window (the call itself took {} ms)", this.maximizePhase % 2 == 0 ? "maximized" : "restored",
                (System.nanoTime() - callStart) / 1_000_000);
            this.maximizePhase++;
            this.maximizeCountdown = Integer.getInteger("sigma.debug.maximizeAfterFrames", -1);
            this.timingFramesLeft = 40;
        }
        if (this.openGuiInWorldPending && mc.level != null && mc.player != null && mc.gui.screen() == null) {
            this.openGuiInWorldPending = false;
            logger.info("Sigma debug: in-world GUI opening, player facing {} (yRot {})", mc.player.getDirection(), mc.player.getYRot());
            // Deferred: this runs at the end of GUI extraction, not a place to swap screens.
            mc.execute(() -> {
                if (this.openDebugScreen(null)) return;
                mc.gui.setScreen(this.presentationManager.createClickGui(this.moduleManager));
                String previewView = System.getProperty("sigma.debug.modernPreviewView");
                if (previewView != null && mc.gui.screen() instanceof com.mentalfrostbyte.jello.gui.modern.ModernClickGuiScreen modernScreen) {
                    modernScreen.debugPreview(previewView);
                }
            });
            this.armDebugScreenshot();
        }
        if (this.chatCloseCountdown > 0 && --this.chatCloseCountdown == 0) {
            mc.execute(() -> {
                if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.ChatScreen) mc.gui.setScreen(null);
            });
        }
        if (this.screenshotFramesRemaining < 0) {
            return;
        }
        this.screenshotFrame++;
        if (this.screenshotFramesRemaining > 0) {
            this.screenshotFramesRemaining--;
            return;
        }
        String name = this.screenshotSeries ? "sigma-debug-" + (this.screenshotFrame - 1) + ".png" : "sigma-debug.png";
        Integer next = this.screenshotSchedule.poll();
        this.screenshotFramesRemaining = next == null ? -1 : next - this.screenshotFrame;
        net.minecraft.client.Screenshot.grab(
            mc.gameDirectory, name, mc.gameRenderer.mainRenderTarget(), 1,
            message -> logger.info("Sigma debug: {}", message.getString())
        );
    }

    private void armDebugScreenshot() {
        String screenshotAfter = System.getProperty("sigma.debug.screenshotAfterFrames");
        if (screenshotAfter != null && !screenshotAfter.isBlank()) {
            java.util.List<Integer> frames = java.util.Arrays.stream(screenshotAfter.split(","))
                .map(String::trim).filter(part -> !part.isEmpty()).map(Integer::parseInt).sorted().toList();
            this.screenshotSeries = frames.size() > 1;
            this.screenshotSchedule.clear();
            this.screenshotSchedule.addAll(frames.subList(1, frames.size()));
            this.screenshotFrame = 0;
            this.screenshotFramesRemaining = frames.getFirst();
            this.chatCloseCountdown = Integer.getInteger("sigma.debug.chatCloseAfterFrames", -1);
        }
    }

    /**
     * Called once while the game is tearing down, before the window goes away.
     *
     * <p>A broken module or a config save failure must not stop the rest of teardown: every enabled
     * module gets an isolated attempt at {@link Module#setEnabled(boolean)}, the global handlers are
     * always unregistered, and {@code started} is always cleared in a {@code finally} so a second call
     * to this method - or a later {@link #start()} - sees a consistent, defined state regardless of what
     * failed. Every failure is logged; the first one is rethrown once cleanup is complete, with any
     * further failures attached to it as suppressed, so a caller that cares can still see something went
     * wrong without that visibility coming at the cost of incomplete teardown.</p>
     */
    public void shutdown() {
        if (!this.started) {
            return;
        }

        logger.info("Shutting down...");
        this.accountManager.closeNetEase();
        RuntimeException failure = null;
        try {
            if (mc != null && mc.gui.screen() instanceof com.mentalfrostbyte.jello.gui.lite.LiteClickGuiScreen lite) {
                lite.saveNavigation();
            }
            this.saveConfig();
        } catch (final RuntimeException saveFailure) {
            // Config save failing must not block teardown - the log is the only trace if nothing below
            // also fails.
            logger.error("Could not save the config while shutting down", saveFailure);
            failure = saveFailure;
        }

        try {
            EventBus.unregister(this.mapManager);
            this.mapManager.flush();
            EventBus.unregister(this.clientStats);
            this.clientStats.save();
            EventBus.unregister(this.legacyToggleSound);
            EventBus.unregister(this.liteToggleBanner);
            EventBus.unregister(this.islandActivity);
            EventBus.unregister(this.musicEnvironment);
            this.musicEnvironment.reset();
            EventBus.unregister(this.musicPlayer);
            // Stops the audio line and the download/decode threads.
            this.musicPlayer.close();
            this.musicLibrary.close();
            this.songDownloads.close();
            EventBus.unregister(this.mainMenuRedirectHandler);
            EventBus.unregister(this.keybindHandler);

            for (Module module : this.moduleManager.all()) {
                if (!module.isEnabled()) {
                    continue;
                }
                try {
                    module.setEnabled(false);
                } catch (final RuntimeException moduleFailure) {
                    logger.error("Could not disable {} while shutting down", module.getName(), moduleFailure);
                    if (failure == null) {
                        failure = moduleFailure;
                    } else {
                        failure.addSuppressed(moduleFailure);
                    }
                }
            }
        } finally {
            this.started = false;
            logger.info("Done.");
        }

        if (failure != null) {
            throw failure;
        }
    }

    public boolean isStarted() {
        return this.started;
    }

    public void saveConfig() {
        ModuleConfig.write(this.config, this.moduleManager);
        this.keepDebugOverridesOutOf(this.config);
        this.clientModeManager.write(this.config);
        this.modernSceneSettings.write(this.config);
        this.translations.write(this.config);
        this.commandManager.write(this.config);
        this.musicPlayer.write(this.config);
        this.musicLibrary.write(this.config);
        this.musicEffects.write(this.config);
        this.hudLayout.write(this.config);
        this.liteGuiSettings.write(this.config);
        try {
            JsonFileUtil.write(this.getConfigFile(), this.config);
        } catch (IOException failure) {
            logger.error("Could not save the config", failure);
        }
    }

    public com.mentalfrostbyte.jello.lang.Translations getTranslations() {
        return this.translations;
    }

    public com.mentalfrostbyte.jello.map.MapManager getMapManager() {
        return this.mapManager;
    }

    public ModuleManager getModuleManager() {
        return this.moduleManager;
    }

    public CommandManager getCommandManager() {
        return this.commandManager;
    }

    /** Runs a local chat command when {@code content} starts with the configured prefix. */
    public boolean interceptChat(final String content) {
        CommandContext ctx = new CommandContext(
            this.moduleManager,
            this.commandManager,
            this.directory.resolve("profiles"),
            com.mentalfrostbyte.jello.util.text.ChatUtil::print,
            this::saveConfig,
            () -> this.translations.selected() == com.mentalfrostbyte.jello.lang.ClientLanguage.ZH_CN);
        return this.commandManager.interceptChat(content, ctx);
    }

    /** Keeps the walking in step with a facing that is only reported to the server; see {@link com.mentalfrostbyte.jello.util.movement.MovementCorrector}. */
    public com.mentalfrostbyte.jello.util.movement.MovementCorrector getMovementCorrector() {
        return this.moduleManager.get(com.mentalfrostbyte.jello.util.movement.MovementCorrector.class);
    }

    public SigmaAccountManager getAccountManager() {
        return this.accountManager;
    }

    public com.mentalfrostbyte.jello.music.MusicPlayer getMusicPlayer() {
        return this.musicPlayer;
    }

    public com.mentalfrostbyte.jello.music.MusicEffects getMusicEffects() {
        return this.musicEffects;
    }

    public com.mentalfrostbyte.jello.music.MusicLibrary getMusicLibrary() {
        return this.musicLibrary;
    }

    public com.mentalfrostbyte.jello.notebot.SongDownloads getSongDownloads() {
        return this.songDownloads;
    }

    public ClientModeManager getClientModeManager() {
        return this.clientModeManager;
    }

    public com.mentalfrostbyte.jello.gui.modern.ModernSceneSettings getModernSceneSettings() {
        return this.modernSceneSettings;
    }

    public PresentationManager getPresentationManager() {
        return this.presentationManager;
    }

    public JsonObject getConfig() {
        return this.config;
    }

    public com.mentalfrostbyte.jello.gui.lite.LiteGuiSettings getLiteGuiSettings() {
        return this.liteGuiSettings;
    }

    public com.mentalfrostbyte.jello.stats.ClientStats getClientStats() {
        return this.clientStats;
    }

    public com.mentalfrostbyte.jello.config.ProfileStore getProfileStore() {
        return this.profileStore;
    }

    public com.mentalfrostbyte.jello.gui.modern.HudLayout getHudLayout() {
        return this.hudLayout;
    }

    public Path getDirectory() {
        return this.directory;
    }

    private Path getConfigFile() {
        return this.directory.resolve("config.json");
    }
}
