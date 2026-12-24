package com.mentalfrostbyte.jello.module;

import com.mentalfrostbyte.jello.module.impl.combat.AntiBot;
import com.mentalfrostbyte.jello.module.impl.combat.AdaptiveProjectileDefense;
import com.mentalfrostbyte.jello.module.impl.combat.AimAssist;
import com.mentalfrostbyte.jello.module.impl.combat.AutoClicker;
import com.mentalfrostbyte.jello.module.impl.combat.AutoProjectile;
import com.mentalfrostbyte.jello.module.impl.combat.Criticals;
import com.mentalfrostbyte.jello.module.impl.combat.CrystalAura;
import com.mentalfrostbyte.jello.module.impl.combat.KillAura;
import com.mentalfrostbyte.jello.module.impl.combat.NoClickDelay;
import com.mentalfrostbyte.jello.module.impl.combat.SuperKnockback;
import com.mentalfrostbyte.jello.module.impl.combat.Target;
import com.mentalfrostbyte.jello.module.impl.combat.TickBase;
import com.mentalfrostbyte.jello.module.impl.combat.Velocity;
import com.mentalfrostbyte.jello.module.impl.gui.Bird;
import com.mentalfrostbyte.jello.module.impl.gui.BrainFreeze;
import com.mentalfrostbyte.jello.module.impl.gui.Compass;
import com.mentalfrostbyte.jello.module.impl.gui.Coords;
import com.mentalfrostbyte.jello.module.impl.gui.InfoHud;
import com.mentalfrostbyte.jello.module.impl.gui.HudClock;
import com.mentalfrostbyte.jello.module.impl.gui.Keyboard;
import com.mentalfrostbyte.jello.module.impl.gui.KeyStrokes;
import com.mentalfrostbyte.jello.module.impl.gui.Maps;
import com.mentalfrostbyte.jello.module.impl.gui.MiniMap;
import com.mentalfrostbyte.jello.module.impl.gui.ModernChat;
import com.mentalfrostbyte.jello.module.impl.gui.ModuleArrayList;
import com.mentalfrostbyte.jello.module.impl.gui.PotionStatus;
import com.mentalfrostbyte.jello.module.impl.gui.Radar;
import com.mentalfrostbyte.jello.module.impl.gui.Rwr;
import com.mentalfrostbyte.jello.module.impl.gui.Scoreboard;
import com.mentalfrostbyte.jello.module.impl.gui.Snake;
import com.mentalfrostbyte.jello.module.impl.gui.Spotlight;
import com.mentalfrostbyte.jello.module.impl.gui.SuspectList;
import com.mentalfrostbyte.jello.module.impl.gui.TabGui;
import com.mentalfrostbyte.jello.module.impl.gui.TargetHud;
import com.mentalfrostbyte.jello.module.impl.misc.ClientIdSpoofer;
import com.mentalfrostbyte.jello.module.impl.misc.ClientSpoof;
import com.mentalfrostbyte.jello.module.impl.misc.CustomTitle;
import com.mentalfrostbyte.jello.module.impl.misc.Derp;
import com.mentalfrostbyte.jello.module.impl.misc.FakePlayer;
import com.mentalfrostbyte.jello.module.impl.misc.AutoReconnect;
import com.mentalfrostbyte.jello.module.impl.misc.ModuleAntiCheat;
import com.mentalfrostbyte.jello.module.impl.misc.ModuleAntiExploit;
import com.mentalfrostbyte.jello.module.impl.misc.ModuleSelfDetection;
import com.mentalfrostbyte.jello.module.impl.gui.NotebotMenu;
import com.mentalfrostbyte.jello.module.impl.misc.Notebot;
import com.mentalfrostbyte.jello.module.impl.misc.Relay;
import com.mentalfrostbyte.jello.module.impl.movement.Speed;
import com.mentalfrostbyte.jello.module.impl.movement.Sprint;
import com.mentalfrostbyte.jello.module.impl.movement.NoJumpDelay;
import com.mentalfrostbyte.jello.module.impl.movement.NoSlow;
import com.mentalfrostbyte.jello.module.impl.movement.Stuck;
import com.mentalfrostbyte.jello.module.impl.movement.BlockFly;
import com.mentalfrostbyte.jello.module.impl.movement.Fly;
import com.mentalfrostbyte.jello.module.impl.movement.InvMove;
import com.mentalfrostbyte.jello.module.impl.player.AutoTool;
import com.mentalfrostbyte.jello.module.impl.player.ChestSteal;
import com.mentalfrostbyte.jello.module.impl.player.GodMode;
import com.mentalfrostbyte.jello.module.impl.player.InvManager;
import com.mentalfrostbyte.jello.module.impl.player.NoFall;
import com.mentalfrostbyte.jello.module.impl.player.AutoPearl;
import com.mentalfrostbyte.jello.util.movement.MovementCorrector;
import com.mentalfrostbyte.jello.module.impl.render.BlockAnimation;
import com.mentalfrostbyte.jello.module.impl.render.BlockEsp;
import com.mentalfrostbyte.jello.module.impl.render.Bloom;
import com.mentalfrostbyte.jello.module.impl.render.CameraNoClip;
import com.mentalfrostbyte.jello.module.impl.render.Cape;
import com.mentalfrostbyte.jello.module.impl.render.ContainerPreview;
import com.mentalfrostbyte.jello.module.impl.render.Freecam;
import com.mentalfrostbyte.jello.module.impl.render.Fullbright;
import com.mentalfrostbyte.jello.module.impl.render.Esp;
import com.mentalfrostbyte.jello.module.impl.render.LowFire;
import com.mentalfrostbyte.jello.module.impl.render.MotionBlur;
import com.mentalfrostbyte.jello.module.impl.render.Ambience;
import com.mentalfrostbyte.jello.module.impl.render.WaterReflections;
import com.mentalfrostbyte.jello.module.impl.render.NoHurtCam;
import com.mentalfrostbyte.jello.module.impl.render.NoRender;
import com.mentalfrostbyte.jello.module.impl.render.SmoothBobbing;
import com.mentalfrostbyte.jello.module.impl.render.NameTags;
import com.mentalfrostbyte.jello.module.impl.render.Rotation;
import com.mentalfrostbyte.jello.module.impl.render.RotationIndicator;
import com.mentalfrostbyte.jello.module.impl.render.Trajectories;
import com.mentalfrostbyte.jello.module.impl.world.Fucker;
import com.mentalfrostbyte.jello.module.impl.world.ChestAura;
import com.mentalfrostbyte.jello.module.impl.world.Weather;
import com.mentalfrostbyte.jello.module.impl.world.Disabler;
import com.mentalfrostbyte.jello.util.movement.MovementCorrector;

import java.util.ArrayList;\nimport java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The one registry of modules.
 *
 * <p>Every module exists exactly once and is registered exactly once, here. Nothing about how the client
 * looks decides whether a module exists: an interface may choose to show a module differently, or not to
 * show it at all, but that is a decision made where the drawing happens, over the single set of modules
 * this class holds.</p>
 */
public final class ModuleManager {

    private final Map<Class<? extends Module>, Module> byClass = new LinkedHashMap<>();

    /** Keyed by lower-cased name, so a command or a config can look a module up as the user typed it. */
    private final Map<String, Module> byName = new LinkedHashMap<>();

    /** Registers every module the client ships with. */
    public void registerAll() {
        ModuleAntiCheat antiCheat = new ModuleAntiCheat();
        this.register(antiCheat);
        this.register(new ModuleAntiExploit());
        this.register(new ModuleArrayList());
        this.register(new ModuleSelfDetection());
        this.register(new BlockAnimation());
        this.register(new BlockFly());
        this.register(new Fly());
        this.register(new InvMove());
        this.register(new Bird());
        this.register(new BrainFreeze());
        this.register(new CameraNoClip());
        this.register(new Compass());
        this.register(new Coords());
        this.register(new Criticals());
        this.register(new ClientIdSpoofer());
        this.register(new ClientSpoof());
        this.register(new CustomTitle());
        this.register(new Derp());
        this.register(new Disabler());
        this.register(new FakePlayer());
        this.register(new Freecam());
        this.register(new Fullbright());
        this.register(new Esp());
        this.register(new BlockEsp());
        this.register(new HudClock());
        this.register(new InfoHud());
        this.register(new Keyboard());
        this.register(new KeyStrokes());
        this.register(new AntiBot());
        this.register(new Target());
        this.register(new KillAura());
        this.register(new CrystalAura());
        this.register(new TickBase());
        this.register(new AimAssist());
        this.register(new AutoClicker());
        this.register(new AutoProjectile());
        this.register(new AdaptiveProjectileDefense());
        this.register(new AutoPearl());
        this.register(new AutoTool());
        this.register(new ChestSteal());
        this.register(new GodMode());
        this.register(new InvManager());
        this.register(new LowFire());
        this.register(new MotionBlur());
        this.register(new Bloom());
        this.register(new ContainerPreview());
        this.register(new WaterReflections());
        this.register(new Ambience());
        this.register(new Cape());
        this.register(new Maps());
        this.register(new MiniMap());
        this.register(new ModernChat());
        this.register(new NameTags());
        this.register(new NoFall());
        this.register(new NoClickDelay());
        this.register(new NoJumpDelay());
        this.register(new NoSlow());
        this.register(new NoHurtCam());
        this.register(new NoRender());
        this.register(new SmoothBobbing());
        this.register(new PotionStatus());
        this.register(new Radar());
        this.register(new Rwr());
        this.register(new Rotation());
        this.register(new RotationIndicator());
        this.register(new Trajectories());
        this.register(new Scoreboard());
        this.register(new Snake());
        this.register(new MovementCorrector());
        this.register(new Speed());
        this.register(new Sprint());
        this.register(new Stuck());
        this.register(new Spotlight());
        this.register(new SuperKnockback());
        this.register(new SuspectList(antiCheat));
        this.register(new TabGui(this));
        this.register(new TargetHud());
        this.register(new Velocity());
        this.register(new AutoReconnect());
        this.register(new Relay());
        this.register(new Notebot());
        this.register(new NotebotMenu());
        this.register(new Fucker());
        this.register(new ChestAura());
        this.register(new Weather());
    }

    /**
     * Registration is all-or-nothing: both a class collision and a name collision are checked before
     * either map is touched, so a rejected registration never leaves {@code byClass} and {@code byName}
     * disagreeing about whether the module exists. The preflight check is safe without locking because
     * registration happens only during {@link #registerAll()}, on a single lifecycle thread.
     */
    public void register(final Module module) {
        Module sameClass = this.byClass.get(module.getClass());
        if (sameClass != null) {
            throw new IllegalStateException(module.getClass().getName() + " is already registered");
        }

        String key = module.getName().toLowerCase(Locale.ROOT);
        Module sameName = this.byName.get(key);
        if (sameName != null) {
            throw new IllegalStateException("Two modules are both named '" + module.getName()
                    + "': " + sameName.getClass().getName() + " and " + module.getClass().getName());
        }

        this.byClass.put(module.getClass(), module);
        this.byName.put(key, module);
    }

    /**
     * The single instance of a module. A module asking for another one by class is asking for something
     * that must exist, so an unregistered class is a programming error rather than a missing value.
     */
    public <T extends Module> T get(final Class<T> type) {
        Module module = this.byClass.get(type);
        if (module == null) {
            throw new IllegalStateException(type.getName() + " is not registered");
        }

        return type.cast(module);
    }

    /** Looks a module up by name, case insensitively - for commands, the config and search. */
    public Optional<Module> find(final String name) {
        String key = name.toLowerCase(Locale.ROOT);
        Module match = this.byName.get(key);
        if (match == null && key.equals("am")) {
            match = this.byName.get("ambience");
        }
        return Optional.ofNullable(match);
    }

    /** Every module, in registration order. */
    public Collection<Module> all() {
        return Collections.unmodifiableCollection(this.byClass.values());
    }

    public List<Module> byCategory(final ModuleCategory category) {
        List<Module> found = new ArrayList<>();
        for (Module module : this.byClass.values()) {
            if (module.getCategory() == category) {
                found.add(module);
            }
        }

        return found;
    }
}
