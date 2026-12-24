package com.gtnhflow.bootstrap;

import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.settings.KeyBinding;

import org.lwjgl.input.Keyboard;

import com.gtnhflow.platform.runtime.RuntimeShortcutRegistry;

import cpw.mods.fml.client.registry.ClientRegistry;

/** Physical bindings belong to Controls. END stays a raw safety key, never a competing KeyBinding. */
final class ClientShortcuts {

    enum Panel {
        NONE,
        OVERVIEW,
        RESTRICTIONS
    }

    private final RuntimeShortcutRegistry defaults;
    private KeyBinding overview;
    private KeyBinding restrictions;

    ClientShortcuts(RuntimeShortcutRegistry defaults) {
        this.defaults = defaults;
    }

    void register(GameSettings settings) {
        overview = register(
            settings,
            "panel",
            key(RuntimeShortcutRegistry.ACTION_TOGGLE_PANEL, Keyboard.KEY_G),
            Keyboard.KEY_F6,
            Keyboard.KEY_F9);
        restrictions = register(
            settings,
            "restrictions",
            key(RuntimeShortcutRegistry.ACTION_OPEN_RESTRICTIONS, Keyboard.KEY_R),
            Keyboard.KEY_INSERT,
            Keyboard.KEY_DELETE);
    }

    private KeyBinding register(GameSettings settings, String id, int preferred, int backup, int alternate) {
        int code = choose(settings.keyBindings, null, emergencyKey(), preferred, backup, alternate);
        KeyBinding binding = new KeyBinding("key.gtnhflow." + id, code, "key.categories.gtnhflow");
        ClientRegistry.registerKeyBinding(binding);
        return binding;
    }

    // FML reloads options.txt after post-init. Recheck saved bindings before the first input loop
    // and after Controls changes. Never modify a foreign binding or reclaim an explicitly unbound key.
    void checkConflicts(GameSettings settings) {
        boolean changed = resolve(settings.keyBindings, overview, Keyboard.KEY_F6, Keyboard.KEY_F9);
        changed |= resolve(settings.keyBindings, restrictions, Keyboard.KEY_INSERT, Keyboard.KEY_DELETE);
        if (changed) {
            KeyBinding.resetKeyBindingArrayAndHash();
        }
    }

    private boolean resolve(KeyBinding[] bindings, KeyBinding own, int backup, int alternate) {
        int current = own.getKeyCode();
        if (current == Keyboard.KEY_NONE) {
            return false;
        }
        int code = choose(bindings, own, emergencyKey(), current, backup, alternate);
        if (code == current) {
            return false;
        }
        own.setKeyCode(code);
        return true;
    }

    static int choose(KeyBinding[] bindings, KeyBinding own, int stopKey, int... candidates) {
        for (int code : candidates) {
            if (code == Keyboard.KEY_NONE || code == Keyboard.KEY_END
                || code == stopKey
                || code == Keyboard.KEY_ESCAPE
                || code == Keyboard.KEY_F1
                || code == Keyboard.KEY_F3
                || code == Keyboard.KEY_F4
                || code >= Keyboard.KEYBOARD_SIZE
                || code < -100) {
                continue;
            }
            boolean free = true;
            for (KeyBinding binding : bindings) {
                if (binding != own && binding.getKeyCode() == code) {
                    free = false;
                    break;
                }
            }
            if (free) {
                return code;
            }
        }
        return Keyboard.KEY_NONE;
    }

    int emergencyKey() {
        return key(RuntimeShortcutRegistry.ACTION_EMERGENCY_STOP, Keyboard.KEY_END);
    }

    int panelKey() {
        return overview.getKeyCode();
    }

    int restrictionsKey() {
        return restrictions.getKeyCode();
    }

    Panel panel(int code, GameSettings settings) {
        if (code == Keyboard.KEY_NONE || (settings.showDebugProfilerChart && settings.showDebugInfo
            && code >= Keyboard.KEY_1
            && code <= Keyboard.KEY_0)) {
            return Panel.NONE;
        }
        if (code == panelKey()) return Panel.OVERVIEW;
        return code == restrictionsKey() ? Panel.RESTRICTIONS : Panel.NONE;
    }

    private int key(String action, int fallback) {
        String name = defaults.bindingFor(action)
            .orElse("");
        int key = Keyboard.getKeyIndex(name.startsWith("KEY_") ? name.substring(4) : name);
        return key <= 0 || key >= Keyboard.KEYBOARD_SIZE ? fallback : key;
    }
}
