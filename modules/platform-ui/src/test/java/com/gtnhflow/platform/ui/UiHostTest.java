package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Collections;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.ui.*;

class UiHostTest {
    private final TestUiServices services = new TestUiServices();
    private final UiHost host = services.host();
    private final UiEntryKey key = new UiEntryKey("sample", "first");
    private int created, disposed, commands;
    private boolean removeOnRead;

    private void register(UiEntryKey id) {
        host.registry().register(new UiSlotRegistration(id, UiSlotKind.NAVIGATION, "title", 0, (kit, channel) -> {
            created++;
            return new UiViewHandle() {
                public UiEntryKey entryKey() { return id; }
                public UiPanelModel panel() {
                    if (removeOnRead) host.registry().unregister(id);
                    return new UiPanelModel(AsyncRequestVersion.INITIAL, Collections.emptyList(),
                        Collections.singletonMap("reset", "Test"));
                }
                public void onCommand(UiCommand command) { commands++; }
                public void onDispose() { disposed++; }
            };
        }));
    }

    @Test
    void registrationAndWorldTransitionsArePassiveUntilOneEntryIsExplicitlyMounted() {
        register(key);
        register(new UiEntryKey("sample", "second"));
        host.sessionChanged(new SessionId("next"), new DimensionId(1));
        host.refresh();
        assertEquals(2, host.registry().entries(UiSlotKind.NAVIGATION).size());
        assertNull(host.model().entry);
        assertEquals(0, created);
        assertFalse(host.kit() instanceof UiSlotRegistry);
        assertFalse(host.registry() instanceof ConsoleSlots);
        host.mount(key);
        assertEquals(1, created);
        assertEquals(key, host.model().entry.key);
        host.sessionChanged(null, null);
        assertEquals(1, disposed);
        assertNull(host.model().entry);
        assertEquals(1, created);
    }

    @Test
    void obsoleteInputCannotReachAReplacementOrBypassLayoutLock() {
        register(key);
        host.mount(key);
        PanelFrame original = host.model();
        host.dispatch("lock", original);
        host.dispatch("split:left:33", original);
        host.dispatch("fill", host.model());
        assertTrue(host.model().layout.locked);
        assertFalse(host.model().layout.filled);
        assertEquals(PanelPreferences.DEFAULT.left, host.model().layout.left);
        host.dispatch("palette:quartz", host.model());
        host.sessionChanged(new SessionId("next"), new DimensionId(1));
        assertEquals("quartz", host.kit().themeTokens().themeId());
        assertTrue(host.model().layout.locked);
        host.mount(key);
        PanelFrame previous = host.model();
        host.registry().unregisterAllForPlugin(key.pluginId());
        register(key);
        host.mount(key);
        host.dispatch("activate:0", previous);
        assertEquals(0, commands);
        host.dispatch("activate:0", host.model());
        assertEquals(1, commands);
        assertTrue(services.events.stream().anyMatch(e -> e.reasonCode().equals("rejected")));
    }

    @Test
    void removingTheEntryDuringFinalReadCannotDeliverACommandOrRepublishItsFrame() {
        register(key);
        host.mount(key);
        removeOnRead = true;
        host.dispatch("activate:0", host.model());
        assertNull(host.model().entry);
        assertEquals(1, disposed);
        assertEquals(0, commands);
    }
}
