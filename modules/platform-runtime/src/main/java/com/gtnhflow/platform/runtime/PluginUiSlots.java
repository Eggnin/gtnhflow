package com.gtnhflow.platform.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.service.I18nService;
import com.gtnhflow.api.publicapi.ui.UiCommand;
import com.gtnhflow.api.publicapi.ui.UiCommandDispatcher;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiKit;
import com.gtnhflow.api.publicapi.ui.UiPanelModel;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistry;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;
import com.gtnhflow.api.publicapi.ui.UiViewFactory;
import com.gtnhflow.api.publicapi.ui.UiViewHandle;

/** Main-thread UI capabilities for one enable attempt, including its mounted views. */
final class PluginUiSlots implements UiSlotRegistry {

    private final String owner;
    private final Thread registrationThread = Thread.currentThread();
    private final BooleanSupplier active;
    private final UiSlotRegistry registry;
    private final BiConsumer<String, RuntimeException> report;
    private final Map<UiEntryKey, Entry> entries = new HashMap<>();

    PluginUiSlots(String owner, BooleanSupplier active, UiSlotRegistry registry,
        BiConsumer<String, RuntimeException> report) {
        this.owner = owner;
        this.active = active;
        this.registry = registry;
        this.report = report;
    }

    // The shell may implement both UiKit and UiSlotRegistry on the same object.
    static UiKit publicKit(UiKit kit) {
        return new UiKit() {
            @Override
            public UiThemeTokens themeTokens() {
                return kit.themeTokens();
            }

            @Override
            public I18nService i18n() {
                return kit.i18n();
            }
        };
    }

    private <T> T checked(String code, Supplier<T> operation) {
        try {
            return operation.get();
        } catch (RuntimeException ex) {
            report.accept(code, ex);
            throw ex;
        }
    }

    private void requireOwner(String pluginId) {
        if (Thread.currentThread() != registrationThread) {
            throw new IllegalStateException("只能在插件注册线程操作界面");
        }
        if (!active.getAsBoolean()) {
            throw new IllegalStateException("插件已停用，界面入口失效");
        }
        if (!owner.equals(pluginId)) {
            throw new IllegalArgumentException("不能操作其他插件的界面入口");
        }
    }

    @Override
    public void register(UiSlotRegistration registration) {
        checked("PLUGIN_UI_REGISTER_FAILED", () -> {
            UiEntryKey key = registration.key();
            requireOwner(key.pluginId());
            Entry entry = new Entry(key, registration.viewFactory());
            if (entries.putIfAbsent(key, entry) != null) {
                throw new IllegalStateException("界面入口重复 " + key);
            }
            try {
                registry.register(new UiSlotRegistration(key, registration.slotKind(), registration.titleKey(),
                    registration.sortOrder(), entry));
            } catch (RuntimeException ex) {
                entries.remove(key, entry);
                throw ex;
            }
            return null;
        });
    }

    @Override
    public boolean unregister(UiEntryKey key) {
        return checked("PLUGIN_UI_UNREGISTER_FAILED", () -> {
            requireOwner(key.pluginId());
            if (entries.remove(key) == null || !registry.unregister(key)) {
                report.accept("PLUGIN_UI_ENTRY_MISSING", new IllegalStateException("界面入口不存在 " + key));
                return false;
            }
            return true;
        });
    }

    @Override
    public void unregisterAllForPlugin(String pluginId) {
        checked("PLUGIN_UI_CLEAR_FAILED", () -> {
            requireOwner(pluginId);
            entries.clear();
            registry.unregisterAllForPlugin(owner);
            return null;
        });
    }

    @Override
    public List<UiSlotRegistration> entries(UiSlotKind kind) {
        return checked("PLUGIN_UI_LIST_FAILED", () -> {
            requireOwner(owner);
            List<UiSlotRegistration> result = new ArrayList<>();
            for (UiSlotRegistration item : registry.entries(kind)) {
                if (entries.get(item.key()) == item.viewFactory()) {
                    result.add(item);
                }
            }
            return Collections.unmodifiableList(result);
        });
    }

    private final class Entry implements UiViewFactory {

        private final UiEntryKey key;
        private final UiViewFactory factory;

        Entry(UiEntryKey key, UiViewFactory factory) {
            this.key = key;
            this.factory = factory;
        }

        void requireCurrent() {
            requireOwner(key.pluginId());
            if (entries.get(key) != this) {
                throw new IllegalStateException("界面入口已失效 " + key);
            }
        }

        @Override
        public UiViewHandle create(UiKit kit, UiCommandDispatcher dispatcher) {
            return checked("PLUGIN_UI_CREATE_FAILED", () -> {
                requireCurrent();
                View view = new View(this);
                view.handle = Objects.requireNonNull(factory.create(publicKit(kit),
                    command -> view.send(command, dispatcher)), "view");
                try {
                    if (!key.equals(view.handle.entryKey())) {
                        throw new IllegalArgumentException("界面身份与注册入口不符 " + key);
                    }
                    requireCurrent();
                    return view;
                } catch (RuntimeException ex) {
                    try {
                        view.onDispose();
                    } catch (RuntimeException cleanupFailure) {
                        ex.addSuppressed(cleanupFailure);
                    }
                    throw ex;
                }
            });
        }
    }

    private final class View implements UiViewHandle {

        private final Entry entry;
        private UiViewHandle handle;

        View(Entry entry) {
            this.entry = entry;
        }

        @Override
        public UiEntryKey entryKey() {
            return entry.key;
        }

        private UiViewHandle current() {
            entry.requireCurrent();
            if (handle == null) {
                throw new IllegalStateException("界面未挂载 " + entry.key);
            }
            return handle;
        }

        @Override
        public UiPanelModel panel() {
            return checked("PLUGIN_UI_PANEL_FAILED", () -> Objects.requireNonNull(current().panel(), "panel"));
        }

        @Override
        public void onCommand(UiCommand command) {
            send(command, value -> handle.onCommand(value));
        }

        private void send(UiCommand command, UiCommandDispatcher dispatcher) {
            checked("PLUGIN_UI_COMMAND_FAILED", () -> {
                current();
                if (!entry.key.equals(command.sourceEntry())) {
                    throw new IllegalArgumentException("命令来源与界面入口不符 " + entry.key);
                }
                dispatcher.dispatch(command);
                return null;
            });
        }

        @Override
        public void onDispose() {
            // Cleanup remains available after revocation, but commands must already be disabled.
            UiViewHandle previous = handle;
            handle = null;
            if (previous != null) {
                checked("PLUGIN_UI_DISPOSE_FAILED", () -> {
                    previous.onDispose();
                    return null;
                });
            }
        }
    }
}
