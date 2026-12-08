package com.mentalfrostbyte.jello.gui.modern;

import com.mentalfrostbyte.Client;
import com.mentalfrostbyte.jello.gui.ClientMode;
import com.mentalfrostbyte.jello.gui.lite.LiteOptionsScreen;
import com.mentalfrostbyte.jello.gui.lite.LiteServersScreen;
import com.mentalfrostbyte.jello.gui.lite.LiteWorldsScreen;
import com.viaversion.viafabricplus.screen.impl.PerServerVersionScreen;
import com.viaversion.viafabricplus.screen.impl.ProtocolSelectionScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import org.jspecify.annotations.Nullable;

/**
 * Routes game screens to the active Modern or Lite presentation.
 *
 * <p>{@link #route} runs in {@code Gui.setScreen} so entering from the title, pausing, refreshing a list, or
 * returning from another screen all use the selected presentation. Only exact vanilla classes are replaced.
 * Modern also supplies its own ViaFabricPlus version pickers.</p>
 */
public final class ModernScreens {
    private ModernScreens() {}

    /** True while SigmaModern is the active presentation. Safe to call from any render or input path. */
    public static boolean active() {
        Client client = Client.getInstance();
        return client.isStarted() && client.getClientModeManager().get() == ClientMode.SIGMA_MODERN;
    }

    public static @Nullable Screen route(@Nullable Screen screen) {
        if (screen == null) return null;
        // Class checks first: these screens are never opened before Sigma has started, so Client isn't touched
        // (and initialized) for the loading screens that go through setScreen during startup.
        Class<?> type = screen.getClass();
        if (type != SelectWorldScreen.class && type != JoinMultiplayerScreen.class && type != OptionsScreen.class
            && type != ProtocolSelectionScreen.class && type != PerServerVersionScreen.class) return screen;
        // Only the mode matters here (not isStarted()): the client's own startup may already open one of these.
        ClientMode mode = Client.getInstance().getClientModeManager().get();
        if (mode == ClientMode.SIGMA_LITE) {
            if (screen instanceof SelectWorldScreen worlds) return new LiteWorldsScreen(worlds.getLastScreen());
            if (screen instanceof JoinMultiplayerScreen servers) return new LiteServersScreen(servers.getLastScreen());
            if (screen instanceof OptionsScreen options) {
                return new LiteOptionsScreen(options.getLastScreen(), net.minecraft.client.Minecraft.getInstance().options, options.isInWorld());
            }
            return screen;
        }
        if (mode != ClientMode.SIGMA_MODERN) return screen;
        if (screen instanceof SelectWorldScreen worlds) return new ModernWorldsScreen(worlds.getLastScreen());
        if (screen instanceof JoinMultiplayerScreen servers) return new ModernServersScreen(servers.getLastScreen());
        // ViaFabricPlus's version pickers: the global one is a singleton whose parent open() just set.
        if (screen instanceof ProtocolSelectionScreen protocols) return ModernProtocolScreen.global(protocols.prevScreen);
        if (screen instanceof PerServerVersionScreen forced) {
            return ModernProtocolScreen.perServer(forced.prevScreen, forced.selectionConsumer(), forced.selectionSupplier());
        }
        OptionsScreen options = (OptionsScreen) screen;
        return new ModernOptionsScreen(options.getLastScreen(), net.minecraft.client.Minecraft.getInstance().options, options.isInWorld());
    }
}
