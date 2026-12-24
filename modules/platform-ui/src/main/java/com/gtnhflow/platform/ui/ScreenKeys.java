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
            case Keyboard.KEY_TAB:
                Page[] pages = Page.values();
                return "page:" + pages[Math.floorMod(page.ordinal() + (shift ? -1 : 1), pages.length)].name();
            case Keyboard.KEY_PRIOR: return scroll(page, true);
            case Keyboard.KEY_NEXT: return scroll(page, false);
            case Keyboard.KEY_UP: return page == Page.MAP ? "up" : scroll(page, true);
            case Keyboard.KEY_DOWN: return page == Page.MAP ? "down" : scroll(page, false);
            case Keyboard.KEY_LEFT: return page == Page.MAP ? "left" : null;
            case Keyboard.KEY_RIGHT: return page == Page.MAP ? "right" : null;
            case Keyboard.KEY_HOME: return page == Page.MAP ? "center" : null;
            default: return null;
        }
    }

    static String scroll(Page page, boolean previous) {
        switch (page) {
            case MAP: return previous ? "above" : "below";
            case TASKS: case RESTRICTIONS: case PLUGINS: return previous ? "prev" : "next";
            default: return null;
        }
    }
}
