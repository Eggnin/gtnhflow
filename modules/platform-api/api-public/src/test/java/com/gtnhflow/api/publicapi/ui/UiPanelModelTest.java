package com.gtnhflow.api.publicapi.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;

class UiPanelModelTest {

    @Test
    void snapshotsVersionLinesAndButtonOrder() {
        AsyncRequestVersion version = AsyncRequestVersion.INITIAL.next();
        List<String> lines = new ArrayList<>(Arrays.asList("First", "Second"));
        Map<String, String> actions = new LinkedHashMap<>();
        actions.put("refresh", "Refresh");
        actions.put("close", "Close");
        UiPanelModel panel = new UiPanelModel(version, lines, actions);
        lines.clear();
        actions.clear();

        assertEquals(version, panel.version());
        assertEquals(Arrays.asList("First", "Second"), panel.lines());
        assertEquals(Arrays.asList("refresh", "close"), new ArrayList<>(panel.actions().keySet()));
        assertEquals("Refresh", panel.actions().get("refresh"));
        assertThrows(UnsupportedOperationException.class, () -> panel.lines().clear());
        assertThrows(UnsupportedOperationException.class, () -> panel.actions().clear());
        assertThrows(UnsupportedOperationException.class,
            () -> panel.actions().entrySet().iterator().next().setValue("Changed"));
    }

    @Test
    void rejectsMissingInputsAndInvalidButtons() {
        AsyncRequestVersion version = AsyncRequestVersion.INITIAL;
        List<String> lines = Collections.emptyList();
        Map<String, String> actions = new LinkedHashMap<>();
        assertThrows(NullPointerException.class, () -> new UiPanelModel(null, lines, actions));
        assertThrows(NullPointerException.class, () -> new UiPanelModel(version, null, actions));
        assertThrows(NullPointerException.class, () -> new UiPanelModel(version, lines, null));
        assertThrows(NullPointerException.class,
            () -> new UiPanelModel(version, Collections.singletonList(null), actions));
        assertThrows(NullPointerException.class,
            () -> new UiPanelModel(version, lines, Collections.singletonMap(null, "Close")));
        assertThrows(NullPointerException.class,
            () -> new UiPanelModel(version, lines, Collections.singletonMap("close", null)));
        assertThrows(IllegalArgumentException.class,
            () -> new UiPanelModel(version, lines, Collections.singletonMap(" ", "Close")));
        assertThrows(IllegalArgumentException.class,
            () -> new UiPanelModel(version, lines, Collections.singletonMap("close", " ")));
        actions.put("close", "Close");
        actions.put(" close ", "Other");
        assertThrows(IllegalArgumentException.class, () -> new UiPanelModel(version, lines, actions));
    }

    @Test
    void legacyHandleDefaultsToEmptyPanelAndIgnoresCommands() {
        UiViewHandle handle = new UiViewHandle() {
            @Override
            public UiEntryKey entryKey() {
                return new UiEntryKey("sample", "status");
            }

            @Override
            public void onDispose() {}
        };
        handle.onCommand(new UiCommand(handle.entryKey(), "refresh", Collections.emptyMap(), 1L));
        assertEquals(AsyncRequestVersion.INITIAL, handle.panel().version());
        assertTrue(handle.panel().lines().isEmpty());
        assertTrue(handle.panel().actions().isEmpty());
    }
}
