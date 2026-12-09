package com.mentalfrostbyte.jello.module.impl.gui;

import com.mentalfrostbyte.jello.gui.lite.Lite;
import com.mentalfrostbyte.jello.module.Module;
import com.mentalfrostbyte.jello.module.ModuleCategory;
import com.mentalfrostbyte.jello.setting.BooleanSetting;
import com.mentalfrostbyte.jello.setting.ColorSetting;
import com.mentalfrostbyte.jello.setting.EnumSetting;
import com.mentalfrostbyte.jello.setting.NumberSetting;
import com.mentalfrostbyte.jello.setting.Setting;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import org.jspecify.annotations.Nullable;

/**
 * The list of switched-on modules down the side of the game screen, as a module of its own: a switch to hide it,
 * and the choices of what it lists and how it looks.
 *
 * <p>The list used to be drawn unconditionally by SigmaModern's HUD. That drawing now lives in
 * {@code gui.modern.ModernArrayList}, which asks {@code Modules.enabled} for this module every frame; this class
 * only holds the settings and decides which modules are listed and in what order, the same split as
 * {@code ModernChat}. It {@linkplain #isEnabledByDefault() starts on}, and switched on untouched it draws what the
 * old list did: every other module that is on, by name, in the top-right corner.</p>
 */
public class ModuleArrayList extends Module {

    /** The size the rest of SigmaModern's HUD text is drawn at. */
    public static final float DEFAULT_FONT_SIZE = 11.0F;

    /** The corner the list hangs from. Bottom-left is left out: the chat lives there. */
    public enum Corner {
        TOP_RIGHT,
        TOP_LEFT,
        BOTTOM_RIGHT;

        public boolean isRight() {
            return this != TOP_LEFT;
        }

        public boolean isBottom() {
            return this == BOTTOM_RIGHT;
        }
    }

    public enum Order {
        /** By name, the way the list always was. */
        ALPHABETICAL,
        /** Widest line first, so the list steps in from the corner. */
        LENGTH
    }

    /** How far Jello's list steps down in text size: the old client's 20, 18 and 14 point faces. */
    public enum Size {
        NORMAL(20F),
        SMALL(18F),
        TINY(14F);

        private final float points;

        Size(final float points) {
            this.points = points;
        }

        public float points() {
            return this.points;
        }
    }

    /** Which edges of Classic's list carry the rainbow bar. */
    public enum Outline {
        ALL,
        LEFT,
        RIGHT,
        NONE
    }

    /** How a line of Classic's list comes and goes while {@code Animations} is on. */
    public enum Transition {
        /** The line grows from nothing, pushing the ones below it down. */
        SMOOTH,
        /** The line slides in from the edge of the screen. */
        SLIDE,
        BOTH
    }

    public enum ColorMode {
        /** Every line in {@code Color}. */
        STATIC,
        /** {@code Color}, with a slow wave of brightness running down the list. */
        WAVE,
        /** Pastel hues cycling down the list; {@code Color} is not used. */
        RAINBOW
    }

    private final EnumSetting<Corner> position = this.register(new EnumSetting<>(
            "Position", "Which corner of the screen the list hangs from.", Corner.TOP_RIGHT));

    private final EnumSetting<Order> sort = this.register(new EnumSetting<>(
            "Sort", "ALPHABETICAL by name, or LENGTH for the widest line first.", Order.ALPHABETICAL));

    private final BooleanSetting suffix = this.register(new BooleanSetting(
            "Suffix", "Shows each module's mode after its name in a dimmer color, e.g. Speed Legit Hop.", false));

    private final BooleanSetting stuff = this.register(new BooleanSetting(
            "Stuff", "Show the module's current mode after its name in Lite.", true));

    private final BooleanSetting hideVisuals = this.register(new BooleanSetting(
            "Hide Visuals", "Leaves out Render and Interface modules, whose effect is on screen anyway.", false));

    private final NumberSetting fontSize = this.register(new NumberSetting(
            "Font Size", "Text size in pixels; the rest of the HUD is 11.", DEFAULT_FONT_SIZE, 8.0F, 16.0F, 0.5F));

    private final NumberSetting spacing = this.register(new NumberSetting(
            "Spacing", "Extra pixels between lines.", 0.0F, 0.0F, 6.0F, 1.0F));

    private final NumberSetting background = this.register(new NumberSetting(
            "Background", "How solid the dark glass behind each line is. 0 draws none.", 0.0F, 0.0F, 1.0F, 0.05F));

    private final BooleanSetting blur = this.register(new BooleanSetting(
            "Blur", "Modern: locally blurs the scenery behind the list's rows.", true));

    private final NumberSetting blurStrength = this.register(new NumberSetting(
            "Blur Strength", "Modern: strength of the local background blur behind each row.", 0.8F, 0.0F, 1.0F, 0.05F));

    private final BooleanSetting bloom = this.register(new BooleanSetting(
            "Bloom", "Modern: adds a soft glow in each row's color.", true));

    private final NumberSetting bloomStrength = this.register(new NumberSetting(
            "Bloom Strength", "Modern: brightness of the soft glow around each row.", 0.35F, 0.0F, 1.0F, 0.05F));

    private final BooleanSetting accentBar = this.register(new BooleanSetting(
            "Accent Bar", "A thin bar in each line's color along the list's outer edge.", false));

    private final EnumSetting<ColorMode> colorMode = this.register(new EnumSetting<>(
            "Color Mode", "STATIC, WAVE (a brightness wave down the list) or RAINBOW.", ColorMode.STATIC));

    private final ColorSetting color = this.register(new ColorSetting(
            "Color", "The text color for STATIC and WAVE.", 0xFFEAF6FF));

    private final BooleanSetting textShadow = this.register(new BooleanSetting(
            "Text Shadow", "A drop shadow under the text, so it reads over bright scenery.", true));

    private final BooleanSetting animations = this.register(new BooleanSetting(
            "Animations", "Animate rows when modules toggle. In Lite, rows open with a slight bounce and close smoothly.", true));

    private final BooleanSetting sound = this.register(new BooleanSetting(
            "Sound", "Jello and Classic: a sound as a module is switched on or off.", true));

    private final EnumSetting<Size> size = this.register(new EnumSetting<>(
            "Size", "Jello: the size of the text.", Size.NORMAL));

    private final EnumSetting<Outline> outline = this.register(new EnumSetting<>(
            "Outline", "Classic: which edges of the list get a bar in the rainbow.", Outline.ALL));

    private final EnumSetting<Transition> transition = this.register(new EnumSetting<>(
            "Transition", "Classic: how a line enters and leaves, with Animations on.", Transition.SMOOTH));

    public ModuleArrayList() {
        super(ModuleCategory.INTERFACE, "ArrayList", "Lists the modules that are switched on down the side of the screen");
        this.stuff.visibleWhen(() -> mc != null && Lite.active());
        this.suffix.visibleWhen(() -> !this.stuff.isVisible());
        this.color.visibleWhen(() -> !this.colorMode.is(ColorMode.RAINBOW));
        this.blurStrength.visibleWhen(this.blur::get);
        this.bloomStrength.visibleWhen(this.bloom::get);
    }

    /** The list was always on screen before it was a module; it stays that way for configs that predate it. */
    @Override
    public boolean isEnabledByDefault() {
        return true;
    }

    /**
     * The modules to list, in order: every switched-on module but this one (a list that is showing is on, so naming
     * itself says nothing), minus Render and Interface modules under {@code Hide Visuals}. {@code width} measures a
     * module's whole line, suffix included, for {@link Order#LENGTH}; ties fall back to the name.
     */
    public List<Module> listed(final Collection<Module> modules, final ToIntFunction<Module> width) {
        return this.listed(modules, this.rowOrder(Module::getName, width::applyAsInt));
    }

    /** A theme can use the same comparator for its active modules and the rows still animating out. */
    public List<Module> listed(final Collection<Module> modules, final Comparator<Module> order) {
        return modules.stream()
                .filter(module -> module != this && module.isEnabled() && !this.hidden(module))
                .sorted(order)
                .toList();
    }

    /** The same ordering applies to live and departing HUD rows, including rows with premeasured widths. */
    public <T> Comparator<T> rowOrder(final Function<T, String> displayName, final ToDoubleFunction<T> width) {
        Comparator<T> byName = Comparator.comparing(displayName, String.CASE_INSENSITIVE_ORDER);
        return this.sort.is(Order.LENGTH) ? Comparator.comparingDouble(width).reversed().thenComparing(byName) : byName;
    }

    /**
     * Whether the old Jello and Classic lists name this module: every module but this one and the interface's own,
     * minus Render and Interface modules under {@code Hide Visuals}. They draw all of these, on or off, and let a
     * line fade out as its module is switched off, so - unlike {@link #listed} - this does not look at the switch.
     */
    public boolean lists(final Module module) {
        return module != this && module.getCategory() != ModuleCategory.INTERFACE && !this.hidden(module);
    }

    private boolean hidden(final Module module) {
        return this.hideVisuals.get()
                && (module.getCategory() == ModuleCategory.RENDER || module.getCategory() == ModuleCategory.INTERFACE);
    }

    /**
     * What follows a module's name under {@code Suffix}: its first choice setting's value, worded for reading
     * ({@code LEGIT_HOP} becomes "Legit Hop"). Null with {@code Suffix} off or for a module without such a setting.
     */
    public @Nullable String suffixOf(final Module module) {
        return this.suffix.get() ? modeOf(module) : null;
    }

    /** Lite's optional label for a module's main Mode. Other enum settings describe individual options. */
    public @Nullable String stuffOf(final Module module) {
        if (this.stuff.get() && module.setting("Mode").orElse(null) instanceof EnumSetting<?> mode) {
            return EnumSetting.label(mode.get());
        }
        return null;
    }

    /** A module's first choice setting, worded for reading; null for a module that has none. */
    public static @Nullable String modeOf(final Module module) {
        for (Setting<?> setting : module.settings()) {
            if (setting instanceof EnumSetting<?> choice) {
                return EnumSetting.label(choice.get());
            }
        }

        return null;
    }

    public Corner getPosition() {
        return this.position.get();
    }

    public float getFontSize() {
        return this.fontSize.get();
    }

    public int getSpacing() {
        return this.spacing.getInt();
    }

    public float getBackground() {
        return this.background.get();
    }

    public boolean hasBlur() {
        return this.blur.get();
    }

    public float getBlurStrength() {
        return this.blurStrength.get();
    }

    public boolean hasBloom() {
        return this.bloom.get();
    }

    public float getBloomStrength() {
        return this.bloomStrength.get();
    }

    public boolean hasAccentBar() {
        return this.accentBar.get();
    }

    public ColorMode getColorMode() {
        return this.colorMode.get();
    }

    public int getColor() {
        return this.color.get();
    }

    public boolean hasTextShadow() {
        return this.textShadow.get();
    }

    public boolean isAnimated() {
        return this.animations.get();
    }

    public boolean playsSound() {
        return this.sound.get();
    }

    public Size getSize() {
        return this.size.get();
    }

    public Outline getOutline() {
        return this.outline.get();
    }

    public Transition getTransition() {
        return this.transition.get();
    }
}
