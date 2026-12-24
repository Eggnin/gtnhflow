package com.gtnhflow.platform.ui;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BiConsumer;

import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;

/** Process-wide display settings. The initial read can never overwrite a more recent player choice. */
final class DisplaySettings {
    private final ConfigService config;
    private final AppearanceStore files;
    private final ConcurrentLinkedQueue<String> errors = new ConcurrentLinkedQueue<>();
    private CompletableFuture<ConfigSnapshot> initial;
    private long revision;

    DisplaySettings(ConfigService config, AppearanceStore files) {
        this.config = config;
        this.files = files;
        initial = files.load();
    }

    boolean poll(PanelFrame.State state, BiConsumer<String, String> error) {
        for (String failure; (failure = errors.poll()) != null;) error.accept("DISPLAY_SAVE_FAILED", failure);
        if (initial == null || !initial.isDone()) return false;
        CompletableFuture<ConfigSnapshot> loaded = initial;
        initial = null;
        try {
            ConfigSnapshot snapshot = loaded.join();
            if (revision != 0 || snapshot == null) return false;
            Map<String, String> values = snapshot.entries();
            PanelPreferences prefs = PanelPreferences.DEFAULT;
            for (String edge : new String[] { "west", "east" }) {
                int width = Integer.parseInt(values.getOrDefault(edge, "0"));
                if (width < 0 || width > 85) throw new IllegalArgumentException("Invalid display margin");
                if (width != 0) prefs = prefs.resize(edge, width);
            }
            if (Boolean.parseBoolean(values.get("filled"))) prefs = prefs.toggleFill();
            if (Boolean.parseBoolean(values.get("locked"))) prefs = prefs.toggleLock();
            config.write(snapshot);
            state.day = Boolean.parseBoolean(values.get("day"));
            state.hud = Boolean.parseBoolean(values.getOrDefault("hud", "true"));
            state.layout = prefs;
            state.theme = ConsoleThemes.terminal(state.day);
            return true;
        } catch (CompletionException | IllegalArgumentException failure) {
            error.accept("DISPLAY_LOAD_FAILED", failure.getClass().getSimpleName());
            return false;
        }
    }

    void save(PanelFrame.State state) {
        revision++;
        Map<String, String> data = new LinkedHashMap<>();
        data.put("day", Boolean.toString(state.day));
        data.put("hud", Boolean.toString(state.hud));
        data.put("filled", Boolean.toString(state.layout.filled));
        data.put("locked", Boolean.toString(state.layout.locked));
        data.put("west", Integer.toString(state.layout.west));
        data.put("east", Integer.toString(state.layout.east));
        ConfigSnapshot snapshot = new ConfigSnapshot(1, ConfigScope.GLOBAL, null, AppearanceStore.NAMESPACE, data);
        config.write(snapshot);
        ConcurrentLinkedQueue<String> queue = errors;
        files.save(snapshot).whenComplete((unused, failure) -> {
            if (failure != null) queue.add(failure.getClass().getSimpleName());
        });
    }
}
