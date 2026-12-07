package com.mentalfrostbyte.jello.gui.modern;

/**
 * Marks a Modern screen whose glass panels are designed over a strong backdrop blur. While one is open,
 * {@code GameRenderer.extractOptions} forces the blur to its maximum radius rather than leaving it to the
 * user's "menu background blurriness" slider - the same treatment the ClickGUI has always had.
 */
public interface ModernBlurredBackdrop {
    default boolean usesStrongBackdropBlur() { return true; }

    /** The blur radius to use, out of {@code max}; Lite's ClickGUI scales it by its blur setting. */
    default int backdropBlurRadius(int max) { return max; }
}
