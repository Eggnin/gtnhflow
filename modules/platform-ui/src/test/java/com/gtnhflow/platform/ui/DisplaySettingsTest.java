package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;

final class DisplaySettingsTest implements ConfigService {
    private ConfigSnapshot last;

    @Test void savesOnlyDisplayValuesAndAnInitialReadCannotUndoANewerSelection(@TempDir Path dir) throws Exception {
        Path path = dir.resolve("config/display.properties");
        AppearanceStore files = new AppearanceStore(path);
        try {
            DisplaySettings writer = new DisplaySettings(this, files);
            PanelFrame.State state = new PanelFrame.State();
            state.day = true;
            state.hud = false;
            state.layout = state.layout.resize("west", 7).toggleLock();
            writer.save(state);
            ConfigSnapshot disk = files.load().get(5, TimeUnit.SECONDS);
            assertEquals(last.entries(), disk.entries());
            assertEquals(6, disk.entries().size());
            assertFalse(disk.worldKey().isPresent());
            assertFalse(disk.entries().containsKey("style"));

            DisplaySettings reader = new DisplaySettings(this, files);
            files.load().get(5, TimeUnit.SECONDS);
            PanelFrame.State restored = new PanelFrame.State();
            assertTrue(reader.poll(restored, (code, failure) -> fail(code)));
            assertEquals(ConsoleThemes.terminal(true), restored.theme);
            assertTrue(restored.layout.locked);
            assertEquals(7, restored.layout.west);
            assertFalse(restored.hud);

            DisplaySettings race = new DisplaySettings(this, files);
            PanelFrame.State fresh = new PanelFrame.State();
            race.save(fresh);
            assertEquals("false", files.load().get(5, TimeUnit.SECONDS).entries().get("day"));
            assertFalse(race.poll(fresh, (code, failure) -> fail(code)));
            assertFalse(fresh.day);
            assertEquals(ConsoleThemes.terminal(false), fresh.theme);
            try (java.util.stream.Stream<Path> children = Files.list(path.getParent())) {
                assertEquals(1, children.count());
            }
        } finally {
            files.close();
        }
    }

    @Override public ConfigSnapshot read(ConfigScope scope, WorldKey worldKey, String namespace) { return last; }
    @Override public int currentFormatVersion(String namespace) { return 1; }
    @Override public void write(ConfigSnapshot snapshot) { last = snapshot; }
}
