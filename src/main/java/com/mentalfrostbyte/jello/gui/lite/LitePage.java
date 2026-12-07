package com.mentalfrostbyte.jello.gui.lite;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;

/**
 * One of the Lite ClickGUI's pages beside the module lists: home, profiles, settings, music. A page draws itself into
 * the content area every frame and registers what can be clicked as it draws (see {@link LiteClickGuiScreen#hit}).
 */
abstract class LitePage {
    final LiteClickGuiScreen ui;

    LitePage(LiteClickGuiScreen ui) {
        this.ui = ui;
    }

    abstract void render(GuiGraphicsExtractor g, LiteUi.Rect area);

    /** The page was opened. */
    void opened() {}

    /** Esc was pressed with nothing focused; return whether the page used it (to step back inside itself). */
    boolean escape() {
        return false;
    }

    /** A key the screen didn't use; return whether the page did. */
    boolean keyPressed(KeyEvent e) {
        return false;
    }
}
