package com.gtnhflow.platform.runtime;

import java.util.Collections;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.task.FlowPlugin;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;
import com.gtnhflow.api.publicapi.ui.UiCommand;
import com.gtnhflow.api.publicapi.ui.UiCommandDispatcher;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiKit;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistry;
import com.gtnhflow.api.publicapi.ui.UiViewHandle;

class PluginUiSlotsTest {

    private final RuntimeTestHarness h = new RuntimeTestHarness();
    private final RuntimeTestHarness.StubPlugin plugin = h.registerSimplePlugin("owner");
    private final UiSlotRegistry slots = plugin.capturedContext.uiSlotRegistry();
    private final UiEntryKey key = new UiEntryKey("owner", "page");
    private final UiEntryKey other = new UiEntryKey("other", "page");
    private final AtomicReference<UiCommandDispatcher> dispatcher = new AtomicReference<>();
    private final AtomicReference<UiCommand> sent = new AtomicReference<>();

    @Test
    void b03WorkerCannotModifyUiAndCallbackFailuresAreRecorded() throws Exception {
        FutureTask<IllegalStateException> attempt = new FutureTask<>(() -> Assertions.assertThrows(
            IllegalStateException.class, () -> slots.register(page(key, new Handle(key)))));
        new Thread(attempt).start();
        attempt.get();
        Assertions.assertTrue(h.uiSlots.entries.isEmpty());
        recorded("PLUGIN_UI_REGISTER_FAILED");

        slots.register(page(key, new Handle(key)));
        UiViewHandle view = h.uiSlots.entries.get(key).viewFactory().create(h.uiKit, command -> {
            throw new IllegalStateException("dispatch failure");
        });
        Assertions.assertThrows(IllegalStateException.class, () -> dispatcher.get().dispatch(command(key)));
        recorded("PLUGIN_UI_COMMAND_FAILED");
        view.onDispose();
    }

    @Test
    void b03OnlyOwnEntriesAreVisibleAndMutable() {
        UiSlotRegistry foreign = h.registerSimplePlugin("other").capturedContext.uiSlotRegistry();
        foreign.register(page(other, new Handle(other)));
        slots.register(page(key, new Handle(key)));
        Assertions.assertNotSame(h.uiSlots, slots);
        Assertions.assertNotSame(h.uiKit, plugin.capturedContext.uiKit());
        Assertions.assertSame(h.uiKit.tokens, plugin.capturedContext.uiKit().themeTokens());
        Assertions.assertSame(h.uiKit.i18n, plugin.capturedContext.uiKit().i18n());
        Assertions.assertEquals(1, slots.entries(UiSlotKind.NAVIGATION).size());
        Assertions.assertEquals(key, slots.entries(UiSlotKind.NAVIGATION).get(0).key());
        Assertions.assertThrows(UnsupportedOperationException.class, () -> slots.entries(UiSlotKind.NAVIGATION).clear());
        Assertions.assertThrows(IllegalArgumentException.class,
            () -> slots.register(page(new UiEntryKey("other", "extra"), new Handle(other))));
        Assertions.assertThrows(IllegalArgumentException.class, () -> slots.unregister(other));
        Assertions.assertThrows(IllegalArgumentException.class, () -> slots.unregisterAllForPlugin("other"));
        Assertions.assertThrows(IllegalStateException.class, () -> slots.register(page(key, new Handle(key))));
        Assertions.assertTrue(slots.unregister(key));
        slots.register(page(key, new Handle(key)));
        slots.unregisterAllForPlugin("owner");
        Assertions.assertEquals(Collections.singleton(other), h.uiSlots.entries.keySet());
        recorded("PLUGIN_UI_REGISTER_FAILED");
        recorded("PLUGIN_UI_UNREGISTER_FAILED");
        recorded("PLUGIN_UI_CLEAR_FAILED");
    }

    @Test
    void b03ReinstallCannotReviveOldContextFactoryOrView() {
        Handle handle = new Handle(key);
        slots.register(page(key, handle));
        UiSlotRegistration old = h.uiSlots.entries.get(key);
        UiViewHandle mounted = mount(old);
        h.runtime.pluginLifecycleHost().unregisterPlugin("owner");
        Assertions.assertTrue(h.uiSlots.entries.isEmpty());
        h.runtime.pluginLifecycleHost().registerPlugin(plugin);
        plugin.capturedContext.uiSlotRegistry().register(page(key, new Handle(key)));
        Assertions.assertThrows(IllegalStateException.class, () -> slots.register(page(key, handle)));
        Assertions.assertThrows(IllegalStateException.class, () -> slots.unregister(key));
        Assertions.assertThrows(IllegalStateException.class, () -> slots.unregisterAllForPlugin("owner"));
        Assertions.assertThrows(IllegalStateException.class, () -> slots.entries(UiSlotKind.NAVIGATION));
        Assertions.assertThrows(IllegalStateException.class, () -> mount(old));
        Assertions.assertThrows(IllegalStateException.class, mounted::panel);
        Assertions.assertThrows(IllegalStateException.class, () -> mounted.onCommand(command(key)));
        Assertions.assertThrows(IllegalStateException.class, () -> dispatcher.get().dispatch(command(key)));
        mounted.onDispose();
        mounted.onDispose();
        Assertions.assertEquals(1, handle.disposals);
        Assertions.assertEquals(1, h.uiSlots.entries.size());
        recorded("PLUGIN_UI_CREATE_FAILED");
        recorded("PLUGIN_UI_PANEL_FAILED");
        recorded("PLUGIN_UI_COMMAND_FAILED");
    }

    @Test
    void b03FailedEnableRevokesAlreadyPublishedUi() {
        AtomicReference<UiSlotRegistry> leaked = new AtomicReference<>();
        FlowPlugin failing = new FlowPlugin() {
            @Override
            public String pluginId() {
                return "other";
            }

            @Override
            public String displayNameKey() {
                return "other.title";
            }

            @Override
            public void onEnable(FlowPluginContext context) {
                leaked.set(context.uiSlotRegistry());
                leaked.get().register(page(other, new Handle(other)));
                throw new IllegalStateException("failed enable");
            }

            @Override
            public void onDisable() {}
        };
        Assertions.assertThrows(IllegalStateException.class, () -> h.runtime.pluginLifecycleHost().registerPlugin(failing));
        Assertions.assertTrue(h.uiSlots.entries.isEmpty());
        h.registerSimplePlugin("other");
        Assertions.assertThrows(IllegalStateException.class, () -> leaked.get().register(page(other, new Handle(other))));
        recorded("PLUGIN_ENABLE_FAILED");
        recorded("PLUGIN_UI_REGISTER_FAILED");
    }

    @Test
    void b03ViewAndBothCommandDirectionsAreBoundToTheExactEntry() {
        Handle wrong = new Handle(other);
        slots.register(page(key, wrong));
        Assertions.assertThrows(IllegalArgumentException.class, () -> mount(h.uiSlots.entries.get(key)));
        Assertions.assertEquals(1, wrong.disposals);
        slots.unregister(key);

        Handle handle = new Handle(key);
        slots.register(page(key, handle));
        UiSlotRegistration old = h.uiSlots.entries.get(key);
        UiViewHandle mounted = mount(old);
        Assertions.assertSame(handle.panel(), mounted.panel());
        UiCommand forged = command(new UiEntryKey("owner", "different"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> mounted.onCommand(forged));
        Assertions.assertThrows(IllegalArgumentException.class, () -> dispatcher.get().dispatch(command(other)));
        Assertions.assertNull(handle.received);
        Assertions.assertNull(sent.get());
        UiCommand valid = command(key);
        mounted.onCommand(valid);
        dispatcher.get().dispatch(valid);
        Assertions.assertSame(valid, handle.received);
        Assertions.assertSame(valid, sent.get());
        mounted.onDispose();
        Assertions.assertThrows(IllegalStateException.class, () -> dispatcher.get().dispatch(valid));
        slots.unregister(key);
        slots.register(page(key, new Handle(key)));
        Assertions.assertThrows(IllegalStateException.class, () -> mount(old));
        recorded("PLUGIN_UI_COMMAND_FAILED");
    }

    private UiSlotRegistration page(UiEntryKey source, Handle handle) {
        return new UiSlotRegistration(source, UiSlotKind.NAVIGATION, "title", 0, (kit, commands) -> {
            assertPublicKit(kit);
            dispatcher.set(commands);
            return handle;
        });
    }

    private void assertPublicKit(UiKit kit) {
        Assertions.assertNotSame(h.uiKit, kit);
        Assertions.assertSame(h.uiKit.tokens, kit.themeTokens());
    }

    private UiViewHandle mount(UiSlotRegistration page) {
        return page.viewFactory().create(h.uiKit, sent::set);
    }

    private UiCommand command(UiEntryKey source) {
        return new UiCommand(source, "open", Collections.emptyMap(), 1L);
    }

    private void recorded(String reason) {
        Assertions.assertTrue(h.diagnostics.events.stream().anyMatch(event -> reason.equals(event.reasonCode())), reason);
    }

    private static final class Handle implements UiViewHandle {

        private final UiEntryKey key;
        private UiCommand received;
        private int disposals;

        Handle(UiEntryKey key) {
            this.key = key;
        }

        @Override
        public UiEntryKey entryKey() {
            return key;
        }

        @Override
        public void onCommand(UiCommand command) {
            received = command;
        }

        @Override
        public void onDispose() {
            disposals++;
        }
    }
}
