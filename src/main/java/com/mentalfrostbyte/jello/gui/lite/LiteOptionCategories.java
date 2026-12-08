package com.mentalfrostbyte.jello.gui.lite;

import com.mentalfrostbyte.jello.gui.lite.LiteIcons.Icon;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.CreditsAndAttributionScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.AccessibilityOptionsScreen;
import net.minecraft.client.gui.screens.options.ChatOptionsScreen;
import net.minecraft.client.gui.screens.options.LanguageSelectScreen;
import net.minecraft.client.gui.screens.options.OnlineOptionsScreen;
import net.minecraft.client.gui.screens.options.SkinCustomizationScreen;
import net.minecraft.client.gui.screens.options.SoundOptionsScreen;
import net.minecraft.client.gui.screens.options.WorldOptionsScreen;
import net.minecraft.client.gui.screens.options.controls.ControlsScreen;
import net.minecraft.client.gui.screens.packs.PackSelectionScreen;
import net.minecraft.client.gui.screens.telemetry.TelemetryInfoScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;

/** Live game settings and the full settings pages that own their more advanced controls. */
final class LiteOptionCategories {
    private LiteOptionCategories() {}

    record Category(String label, String description, Icon icon, int color, List<OptionInstance<?>> options, List<Link> links) {}
    record Link(String label, Runnable open, boolean enabled) {}

    static List<Category> create(LiteOptionsScreen parent, Options o) {
        Minecraft mc = Minecraft.getInstance();
        Category connection = parent.isInWorld()
            ? new Category(label("options.worldOptions.title"), text("world.desc"),
                Icon.CUBE, Lite.GREEN, List.of(), List.of(link("options.worldOptions.button",
                    () -> new WorldOptionsScreen(parent, Objects.requireNonNull(mc.level)))))
            : new Category(label("options.online.title"), text("online.desc"),
                Icon.PEOPLE, Lite.GREEN, List.of(o.allowServerListing(), o.realmsNotifications()),
                List.of(link("options.online", () -> new OnlineOptionsScreen(parent, o))));
        return List.of(
            new Category(text("graphics"), text("graphics.desc"),
                Icon.MONITOR, Lite.BLUE, List.of(o.fov(), o.graphicsPreset(), o.renderDistance(), o.framerateLimit(), o.fullscreen(), o.enableVsync()),
                List.of(link("options.video", () -> net.caffeinemc.mods.sodium.client.gui.VideoSettingsScreen.createScreen(parent)))),
            new Category(label("options.sounds"), text("sound.desc"),
                Icon.SPEAKER, Lite.PINK, List.of(o.getSoundSourceOptionInstance(SoundSource.MASTER),
                    o.getSoundSourceOptionInstance(SoundSource.MUSIC), o.getSoundSourceOptionInstance(SoundSource.PLAYERS), o.showSubtitles()),
                List.of(link("options.sounds.title", () -> new SoundOptionsScreen(parent, o)))),
            new Category(label("options.controls"), text("controls.desc"),
                Icon.KEYBOARD, Lite.INDIGO, List.of(o.sensitivity(), o.invertMouseY(), o.autoJump(), o.toggleSprint()),
                List.of(link("options.controls", () -> new ControlsScreen(parent, o)))),
            new Category(label("options.skinCustomisation.title"), text("skin.desc"),
                Icon.PERSON, Lite.ORANGE, List.of(o.mainHand()), List.of(link("options.skinCustomisation", () -> new SkinCustomizationScreen(parent, o)))),
            new Category(label("options.resourcepack"), text("packs.desc"),
                Icon.LAYERS, Lite.TEAL, List.of(), List.of(link("resourcePack.title", () -> new PackSelectionScreen(mc.getResourcePackRepository(),
                    repository -> {
                        o.updateResourcePacks(repository);
                        mc.gui.setScreen(parent);
                    }, mc.getResourcePackDirectory(), Component.translatable("resourcePack.title"))))),
            new Category(label("options.language.title"), text("language.desc"),
                Icon.GLOBE, Lite.BLUE, List.of(o.forceUnicodeFont(), o.japaneseGlyphVariants()),
                List.of(link("options.language", () -> new LanguageSelectScreen(parent, o, mc.getLanguageManager())))),
            new Category(label("options.chat.title"), text("chat.desc"),
                Icon.TEXT, Lite.GREEN, List.of(o.chatVisibility(), o.chatScale(), o.chatOpacity(), o.chatColors()),
                List.of(link("options.chat", () -> new ChatOptionsScreen(parent, o)))),
            new Category(label("options.accessibility.title"), text("accessibility.desc"),
                Icon.HAND, Lite.INDIGO, List.of(o.showSubtitles(), o.screenEffectScale(), o.fovEffectScale(), o.hideLightningFlash()),
                List.of(link("options.accessibility", () -> new AccessibilityOptionsScreen(parent, o)))),
            connection,
            new Category(text("about"), text("about.desc"),
                Icon.INFO, Lite.GRAY, List.of(), List.of(
                    new Link(label("options.telemetry"), () -> mc.gui.setScreen(new TelemetryInfoScreen(parent, o)), mc.allowsTelemetry()),
                    link("options.credits_and_attribution", () -> new CreditsAndAttributionScreen(parent))))
        );
    }

    private static Link link(String key, Supplier<Screen> destination) {
        return new Link(label(key), () -> Minecraft.getInstance().gui.setScreen(destination.get()), true);
    }

    /** The sidebar has its own navigation affordance, so it doesn't need the vanilla button's trailing ellipsis. */
    private static String label(String key) {
        return Component.translatable(key).getString().replaceFirst("(\\.\\.\\.|…)+$", "");
    }

    private static String text(String key) {
        return Component.translatable("sigma.lite.options." + key).getString();
    }
}
