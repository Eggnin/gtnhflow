package com.gtnhflow.platform.ui;

import java.util.function.IntSupplier;

import org.lwjgl.input.Keyboard;

import com.gtnhflow.platform.ui.ConsoleModel.Page;

/** Suppliers follow changes made in Controls, including unbound shortcuts. */
final class ScreenKeys {
    private final IntSupplier emergency;
    private final IntSupplier panel;
    private final IntSupplier restrictions;

    ScreenKeys(IntSupplier emergency, IntSupplier panel, IntSupplier restrictions) {
        this.emergency = emergency;
        this.panel = panel;
        this.restrictions = restrictions;
    }

    boolean stopHeld() {
        int key = emergency.getAsInt();
        return Keyboard.isKeyDown(Keyboard.KEY_END)
            || (key > 0 && key < Keyboard.KEYBOARD_SIZE && Keyboard.isKeyDown(key));
    }

    String shortcut(Page page, boolean confirming, int key, boolean shift) {
        if (key <= Keyboard.KEY_NONE || key >= Keyboard.KEYBOARD_SIZE) return null;
        if (key == Keyboard.KEY_END || key == emergency.getAsInt()) return "stop";
        if (key == Keyboard.KEY_ESCAPE) return confirming ? "back" : "close";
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
