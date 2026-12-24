package com.gtnhflow.platform.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.FutureTask;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.service.I18nService;
import com.gtnhflow.api.publicapi.ui.UiCommand;
import com.gtnhflow.api.publicapi.ui.UiCommandDispatcher;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiKit;
import com.gtnhflow.api.publicapi.ui.UiPanelModel;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;
import com.gtnhflow.api.publicapi.ui.UiViewHandle;

class ConsoleSlotsTest {

    private final List<String> events = new ArrayList<>();
    private final UiEntryKey first = new UiEntryKey("demo", "one");
    private final UiEntryKey second = new UiEntryKey("demo", "two");
    private final UiKit kit = new UiKit() {
        public UiThemeTokens themeTokens() { return ConsoleThemes.byId("industrial"); }
        public I18nService i18n() {
            return new I18nService() {
                public String activeLocale() { return "zh_CN"; }
                public boolean hasKey(String key) { return true; }
                public String translate(String key, Object... args) { return "标题" + key; }
            };
        }
    };
    private final ConsoleSlots slots = new ConsoleSlots(kit, (id, text) -> events.add(id + text));

    @Test
    void listsFourKindsInOrderWithStablePriorityAndTranslatedTitles() {
        for (UiSlotKind kind : UiSlotKind.values()) {
            add(new View(new UiEntryKey("demo", kind.name())), kind, 10);
        }
        add(new View(first), UiSlotKind.NAVIGATION, -1);
        add(new View(second), UiSlotKind.NAVIGATION, -1);
        assertThrows(IllegalStateException.class, () -> add(new View(first), UiSlotKind.SETTINGS, 1));
        List<ConsoleSlots.Entry> frame = slots.snapshot();
        assertEquals(6, frame.size());
        assertEquals(first, frame.get(0).key);
        assertEquals("标题one", frame.get(0).title);
        assertEquals(second, slots.entries(UiSlotKind.NAVIGATION).get(1).key());
        for (UiSlotKind kind : UiSlotKind.values()) assertEquals(kind, frame.get(kind.ordinal() + 2).kind);
        assertThrows(UnsupportedOperationException.class, frame::clear);
        assertThrows(UnsupportedOperationException.class, frame.get(0).actions::clear);
        assertThrows(UnsupportedOperationException.class, slots.entries(UiSlotKind.SETTINGS)::clear);
    }

    @Test
    void dispatchIsScopedAndDoesNotLogPayloads() {
        View a = add(new View(first));
        View b = add(new View(second));
        slots.snapshot();
        a.channel.dispatch(command(second, "show"));
        a.channel.dispatch(command(first, "private"));
        assertFalse(slots.activate(first, "private", 1));
        assertTrue(a.received.isEmpty());
        assertTrue(b.received.isEmpty());
        a.channel.dispatch(command(first, "show"));
        assertEquals(Collections.singletonList(command(first, "show")), a.received);
        assertTrue(slots.activate(second, "show", 42));
        assertEquals(42, b.received.get(0).issuedAtMonotonicNanos());
        assertFalse(events.toString().contains("private"));
    }

    @Test
    void workerCannotRunViewCallbacks() throws Exception {
        View view = add(new View(first));
        slots.snapshot();
        FutureTask<Void> attempt = new FutureTask<>(() -> {
            assertThrows(IllegalStateException.class, () -> view.channel.dispatch(command(first, "show")));
            return null;
        });
        new Thread(attempt).start();
        attempt.get();
        assertTrue(view.received.isEmpty());
    }

    @Test
    void oldChannelsCannotReachResetOrReplacedViews() {
        List<View> views = new ArrayList<>();
        slots.register(new UiSlotRegistration(first, UiSlotKind.SETTINGS, "title", 0, (k, channel) -> {
            View v = new View(first);
            v.channel = channel;
            views.add(v);
            return v;
        }));
        slots.snapshot();
        slots.resetViews();
        slots.snapshot();
        views.get(0).channel.dispatch(command(first, "show"));
        assertEquals(1, views.get(0).disposed);
        assertTrue(views.get(1).received.isEmpty());
        assertTrue(slots.unregister(first));
        assertFalse(slots.unregister(first));
        View replacement = add(new View(first));
        slots.snapshot();
        views.get(1).channel.dispatch(command(first, "show"));
        assertEquals(1, views.get(1).disposed);
        assertTrue(replacement.received.isEmpty());
        assertTrue(views.get(1).received.isEmpty());
    }

    @Test
    void keepsLatestFrameAndRejectsChangedVersionEvenWhenButtonLooksIdentical() {
        View view = add(new View(first));
        for (int i = 1; i <= 3; i++) {
            view.model = model(i, "same");
            assertEquals(i, slots.snapshot().get(0).version.value());
        }
        view.model = model(2, "late");
        ConsoleSlots.Entry entry = slots.snapshot().get(0);
        assertEquals(3, entry.version.value());
        assertEquals(Collections.singletonList("same"), entry.lines);
        assertFalse(slots.activate(first, "show", 1));
        view.model = model(3, "same");
        slots.snapshot();
        view.model = model(4, "same");
        assertFalse(slots.activate(first, "show", 2));
        assertFalse(slots.activate(first, "show", 2));
        assertTrue(view.received.isEmpty());
        assertEquals(4, slots.snapshot().get(0).version.value());
        assertTrue(slots.activate(first, "show", 3));
    }

    @Test
    void removesWholeBatchBeforeCallbacksAndContinuesAfterDisposeFailure() {
        View a = add(new View(first));
        View b = add(new View(second));
        View other = add(new View(new UiEntryKey("other", "one")));
        slots.snapshot();
        a.cleanup = () -> {
            assertFalse(slots.unregister(second));
            b.channel.dispatch(command(second, "show"));
            throw new IllegalStateException("private");
        };
        slots.unregisterAllForPlugin("demo");
        assertEquals(1, a.disposed);
        assertEquals(1, b.disposed);
        assertTrue(b.received.isEmpty());
        assertEquals(0, other.disposed);
        assertEquals(other.key, slots.snapshot().get(0).key);
        assertFalse(events.toString().contains("private"));
    }

    @Test
    void staleFactoryAndWrongKeyAreDisposedOnce() {
        View a = new View(first);
        View b = new View(first);
        slots.register(new UiSlotRegistration(first, UiSlotKind.SETTINGS, "a", 0, (k, d) -> {
            assertTrue(slots.snapshot().isEmpty());
            slots.unregister(first);
            return a;
        }));
        slots.register(new UiSlotRegistration(second, UiSlotKind.SETTINGS, "b", 0, (k, d) -> b));
        assertTrue(slots.snapshot().isEmpty());
        assertTrue(slots.snapshot().isEmpty());
        assertEquals(1, a.disposed);
        assertEquals(1, b.disposed);
    }

    @Test
    void panelFailureIsIsolatedAndReportedOnlyOnce() {
        View broken = add(new View(first) {
            public UiPanelModel panel() { throw new NoClassDefFoundError("private"); }
        });
        add(new View(second));
        for (int i = 0; i < 3; i++) assertEquals(second, slots.snapshot().get(0).key);
        assertEquals(1, broken.disposed);
        assertEquals(1, events.size());
        assertFalse(events.toString().contains("private"));
    }

    @Test
    void nestedDispatchAndCommandFailureCannotReactivateView() {
        View broken = add(new View(first) {
            public void onCommand(UiCommand command) {
                super.onCommand(command);
                channel.dispatch(command);
                throw new IllegalArgumentException("private");
            }
        });
        slots.snapshot();
        assertFalse(slots.activate(first, "show", 1));
        assertEquals(1, broken.received.size());
        assertEquals(1, broken.disposed);
        assertTrue(slots.snapshot().isEmpty());
    }

    private View add(View view) {
        return add(view, UiSlotKind.NAVIGATION, 0);
    }

    private View add(View view, UiSlotKind kind, int priority) {
        slots.register(new UiSlotRegistration(view.key, kind, view.key.entryId(), priority, (publicKit, channel) -> {
            assertNotSame(kit, publicKit);
            assertEquals(kit.themeTokens(), publicKit.themeTokens());
            view.channel = channel;
            return view;
        }));
        return view;
    }

    private static UiCommand command(UiEntryKey key, String id) {
        return new UiCommand(key, id, Collections.singletonMap("arg", "private"), 7);
    }

    private static UiPanelModel model(long version, String line) {
        return new UiPanelModel(new AsyncRequestVersion(version), Collections.singletonList(line),
            Collections.singletonMap("show", "显示"));
    }

    private static class View implements UiViewHandle {
        final UiEntryKey key;
        final List<UiCommand> received = new ArrayList<>();
        UiPanelModel model = model(1, "private");
        UiCommandDispatcher channel;
        Runnable cleanup = () -> {};
        int disposed;

        View(UiEntryKey key) { this.key = key; }
        public UiEntryKey entryKey() { return key; }
        public UiPanelModel panel() { return model; }
        public void onCommand(UiCommand command) { received.add(command); }
        public void onDispose() {
            disposed++;
            cleanup.run();
        }
    }
}
