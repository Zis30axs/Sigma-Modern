package com.mentalfrostbyte.jello.module.impl.gui;

import com.mentalfrostbyte.jello.gui.modern.NotebotScreen;
import net.minecraft.client.gui.screens.Screen;

/** Opens Notebot's own screen: the songs in {@code sigma5/notebot}, what they need, and playing one. */
public class NotebotMenu extends ScreenLauncher {

    public NotebotMenu() {
        super("NotebotMenu", "Opens Notebot's song list: pick a song and play it on note blocks");
    }

    @Override
    protected Screen create() {
        return new NotebotScreen(null);
    }
}
