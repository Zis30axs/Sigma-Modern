package com.mentalfrostbyte.jello.gui.jello;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class JelloSpotlightSearchTest {
    @Test
    void completionUsesTheSpellingThatMatchedTheTypedPrefix() {
        String display = "自动疾跑模块";
        String canonical = "Run";
        assertEquals(display, JelloSpotlightScreen.completion("自动疾跑", display, canonical));
        assertEquals(canonical, JelloSpotlightScreen.completion("ru", display, canonical));
        assertNull(JelloSpotlightScreen.completion("奔跑", display, canonical));
    }
}
