package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.ui.UiThemeTokens;

class ConsoleThemesTest {

    @Test
    void cyclesThroughCompleteOpaquePalettes() {
        UiThemeTokens theme = ConsoleThemes.byId(null);
        for (String id : new String[] { "industrial", "alloy", "cryogenic", "quartz" }) {
            assertEquals(id, theme.themeId());
            assertEquals(ConsoleThemes.byId(id), theme);
            assertTrue(ConsoleThemes.label(id).matches("[一-龥]+"));
            assertEquals(21, theme.argbColors().size());
            for (int color : theme.argbColors().values()) assertEquals(255, color >>> 24);
            assertTrue(contrast(theme, "ink", "panel") >= 4.5);
            assertTrue(contrast(theme, "ink", "well") >= 4.5);
            assertTrue(contrast(theme, "on", "accent") >= 4.5);
            theme = ConsoleThemes.next(id);
        }
        assertEquals("industrial", theme.themeId());
        assertEquals(theme, ConsoleThemes.byId("unknown"));
        assertEquals(0xffffac48, theme.colorOrDefault("accent", 0));
        assertEquals(200, ConsoleThemes.byId("cryogenic").animationDurationMs());
    }

    private double contrast(UiThemeTokens theme, String a, String b) {
        double x = luminance(theme.argbColors().get(a)) + 0.05;
        double y = luminance(theme.argbColors().get(b)) + 0.05;
        return Math.max(x, y) / Math.min(x, y);
    }

    private double luminance(int color) {
        return 0.2126 * channel(color >> 16) + 0.7152 * channel(color >> 8) + 0.0722 * channel(color);
    }

    private double channel(int value) {
        double c = (value & 255) / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }
}
