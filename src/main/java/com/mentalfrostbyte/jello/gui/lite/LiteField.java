package com.mentalfrostbyte.jello.gui.lite;

import java.util.function.Consumer;
import java.util.function.IntPredicate;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import org.jspecify.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * A one-line text field for the Lite ClickGUI's own pages: the module search, profile names and notes, the accent's
 * hex code, the music search. The screen keeps which one has focus; typing goes to it, Enter submits, Escape lets go.
 */
final class LiteField {
    String text = "";
    final int max;
    private final IntPredicate allowed;
    @Nullable Consumer<String> onSubmit;
    @Nullable Consumer<String> onChange;
    long caretStart = System.nanoTime();

    LiteField(int max, IntPredicate allowed) {
        this.max = max;
        this.allowed = allowed;
    }

    LiteField(int max) {
        this(max, c -> true);
    }

    void set(String value) {
        this.text = value == null ? "" : value.length() > this.max ? value.substring(0, this.max) : value;
    }

    boolean charTyped(CharacterEvent e) {
        if (!e.isAllowedChatCharacter()) return false;
        String typed = e.codepointAsString();
        boolean ok = typed.codePoints().allMatch(this.allowed);
        if (ok && this.text.length() + typed.length() <= this.max) {
            this.text += typed;
            this.caretStart = System.nanoTime();
            if (this.onChange != null) this.onChange.accept(this.text);
        }
        return true;
    }

    /** Returns whether the key was the field's; {@code release} is told when Enter or Escape lets go of it. */
    boolean keyPressed(KeyEvent e, Runnable release) {
        switch (e.key()) {
            case GLFW.GLFW_KEY_BACKSPACE -> {
                if (!this.text.isEmpty()) {
                    if (e.hasControlDown()) {
                        String trimmed = this.text.stripTrailing();
                        int cut = Math.max(trimmed.lastIndexOf(' '), trimmed.lastIndexOf('-'));
                        this.text = cut < 0 ? "" : trimmed.substring(0, cut + 1);
                    } else {
                        this.text = this.text.substring(0, this.text.offsetByCodePoints(this.text.length(), -1));
                    }
                    if (this.onChange != null) this.onChange.accept(this.text);
                }
                this.caretStart = System.nanoTime();
                return true;
            }
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                if (this.onSubmit != null) this.onSubmit.accept(this.text);
                release.run();
                return true;
            }
            case GLFW.GLFW_KEY_ESCAPE -> {
                release.run();
                return true;
            }
            default -> {
                if (e.hasControlDown() && e.key() == GLFW.GLFW_KEY_V) {
                    String clip = net.minecraft.client.Minecraft.getInstance().keyboardHandler.getClipboard();
                    if (clip != null) {
                        StringBuilder add = new StringBuilder();
                        clip.replace("\n", " ").codePoints().filter(this.allowed).forEach(add::appendCodePoint);
                        set(this.text + add);
                        if (this.onChange != null) this.onChange.accept(this.text);
                    }
                    return true;
                }
                return false;
            }
        }
    }

    /**
     * Draws the field in {@code r}: a translucent capsule, the text (or the placeholder in faint ink), and a caret
     * while focused. {@code icon} sits at the left when given.
     */
    void draw(GuiGraphicsExtractor g, LiteUi.Rect r, String placeholder, boolean focused, boolean hover, LiteIcons.@Nullable Icon icon) {
        LiteTheme.Palette p = LiteTheme.p();
        float radius = Math.min(7F, r.h() / 2F);
        LiteShapes.fill(g, r.x(), r.y(), r.w(), r.h(), radius, focused ? p.fill2() : hover ? p.fill2() : p.fill());
        if (focused) LiteShapes.ring(g, r.x() - 1, r.y() - 1, r.w() + 2, r.h() + 2, radius + 1, 3, p.wash(0.55F));
        float x = r.x() + 6;
        if (icon != null) {
            LiteIcons.centered(g, icon, x + 4.5F, r.cy(), 9F, p.ink3());
            x += 12;
        }
        float room = r.right() - 6 - x;
        g.enableScissor(r.x() + 1, r.y(), r.right() - 1, r.bottom());
        try {
            float size = 7.5F;
            if (this.text.isEmpty()) {
                LiteText.middle(g, LiteText.Face.TEXT, LiteText.fit(LiteText.Face.TEXT, placeholder, size, room), x, r.cy(), size, p.ink3());
            } else {
                String shown = this.text;
                if (focused) {
                    while (shown.length() > 1 && LiteText.width(LiteText.Face.TEXT, shown, size) > room - 2) shown = shown.substring(1);
                } else {
                    shown = LiteText.fit(LiteText.Face.TEXT, shown, size, room);
                }
                LiteText.middle(g, LiteText.Face.TEXT, shown, x, r.cy(), size, p.ink());
                x += LiteText.width(LiteText.Face.TEXT, shown, size);
            }
            if (focused && (Lite.since(this.caretStart) % 1.0F) < 0.55F) {
                LiteShapes.fill(g, Math.round(x + 0.5F), r.y() + 4, 1, r.h() - 8, 0, p.accent());
            }
        } finally {
            g.disableScissor();
        }
    }
}
