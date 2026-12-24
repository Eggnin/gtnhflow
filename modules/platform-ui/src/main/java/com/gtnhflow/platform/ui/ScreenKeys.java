package com.gtnhflow.platform.ui;

import java.util.function.IntSupplier;

import org.lwjgl.input.Keyboard;

import com.gtnhflow.platform.ui.ConsoleModel.Page;

/** Suppliers follow changes made in Controls, including unbound shortcuts. */
final class ScreenKeys {
    private final IntSupplier panel;
    private final IntSupplier restrictions;

    ScreenKeys(IntSupplier panel, IntSupplier restrictions) {
        this.panel = panel;
        this.restrictions = restrictions;
    }

    String shortcut(Page page, boolean confirming, int key, boolean shift) {
        if (key <= Keyboard.KEY_NONE || key >= Keyboard.KEYBOARD_SIZE) return null;
        if (key == Keyboard.KEY_ESCAPE) return "escape";
        if (!confirming && (key == restrictions.getAsInt() || key == Keyboard.KEY_R)) return "page:RESTRICTIONS";
        if (key == panel.getAsInt()) return "close";
        if (confirming) return null;
        switch (key) {
            case Keyboard.KEY_TAB: return ConsoleTab.cycle(page, shift);
            case Keyboard.KEY_PRIOR: case Keyboard.KEY_UP: return scroll(page, true);
            case Keyboard.KEY_NEXT: case Keyboard.KEY_DOWN: return scroll(page, false);
            default: return null;
        }
    }

    static String scroll(Page page, boolean previous) {
        switch (page) {
            case DEVICES: case STORAGE:
            case TASKS: case RESTRICTIONS: case PLUGINS: return previous ? "prev" : "next";
            default: return null;
        }
    }
}
