package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import com.gtnhflow.api.publicapi.id.AsyncRequestVersion;
import com.gtnhflow.api.publicapi.service.I18nService;
import com.gtnhflow.api.publicapi.ui.UiCommand;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiKit;
import com.gtnhflow.api.publicapi.ui.UiItemDrop;
import com.gtnhflow.api.publicapi.ui.UiPanelModel;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistry;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;
import com.gtnhflow.api.publicapi.ui.UiViewHandle;

/** Main-thread registry. Each mount owns one dispatcher, even when its key is reused. */
public final class ConsoleSlots implements UiSlotRegistry {

    public static final class Entry {
        public final UiEntryKey key;
        public final UiSlotKind kind;
        public final AsyncRequestVersion version;
        public final String title;
        public final List<String> lines;
        public final Map<String, String> actions;
        final UiPanelModel panel;
        private final Object mountId, frameId;

        boolean sameMount(Entry other) { return mountId == other.mountId; }

        boolean sameFrame(Entry other) {
            return frameId == other.frameId && title.equals(other.title);
        }

        private Entry(UiSlotRegistration registration, String title, UiPanelModel panel, Object mountId, Object frameId) {
            this.panel = panel;
            this.mountId = mountId;
            this.frameId = frameId;
            key = registration.key();
            kind = registration.slotKind();
            version = panel.version();
            this.title = title;
            lines = panel.lines();
            actions = panel.actions();
        }
    }

    private final Map<UiEntryKey, Mount> mounts = new LinkedHashMap<>();
    private final UiKit kit;
    private final BiConsumer<String, String> audit;
    private final Predicate<UiEntryKey> visible;
    private boolean busy;
    private boolean reporting;

    public ConsoleSlots(UiKit kit, BiConsumer<String, String> audit) {
        this(kit, audit, key -> true);
    }

    ConsoleSlots(UiKit kit, BiConsumer<String, String> audit, Predicate<UiEntryKey> visible) {
        this.visible = Objects.requireNonNull(visible);
        Objects.requireNonNull(kit, "kit");
        this.audit = Objects.requireNonNull(audit, "audit");
        // Do not expose other interfaces implemented by the host.
        this.kit = new UiKit() {
            public UiThemeTokens themeTokens() { return kit.themeTokens(); }
            public I18nService i18n() { return kit.i18n(); }
        };
    }

    @Override
    public void register(UiSlotRegistration registration) {
        if (mounts.putIfAbsent(registration.key(), new Mount(registration)) != null) {
            report("duplicate", "入口重复注册");
            throw new IllegalStateException("Duplicate UI entry: " + registration.key());
        }
    }

    @Override
    public boolean unregister(UiEntryKey key) {
        Mount removed = mounts.remove(key);
        if (removed == null) return false;
        dispose(Collections.singletonList(removed));
        return true;
    }

    @Override
    public void unregisterAllForPlugin(String pluginId) {
        List<Mount> removed = new ArrayList<>();
        mounts.entrySet().removeIf(item -> {
            if (!item.getKey().pluginId().equals(pluginId)) return false;
            removed.add(item.getValue());
            return true;
        });
        dispose(removed);
    }

    public void resetViews() {
        List<Mount> old = new ArrayList<>(mounts.values());
        mounts.replaceAll((key, mount) -> new Mount(mount.registration));
        dispose(old);
    }

    // Detach the entire batch before invoking even the first disposal callback.
    private void dispose(List<Mount> removed) {
        boolean previous = busy;
        busy = true;
        try {
            for (Mount mount : removed) {
                UiViewHandle view = mount.view;
                mount.view = null;
                mount.panel = null;
                if (view != null) release(view);
            }
        } finally {
            busy = previous;
        }
    }

    private void release(UiViewHandle view) {
        try {
            view.onDispose();
        } catch (RuntimeException | LinkageError failure) {
            report("dispose_failed", "视图清理失败");
        }
    }

    @Override
    public List<UiSlotRegistration> entries(UiSlotKind slotKind) {
        List<UiSlotRegistration> result = new ArrayList<>();
        for (Mount mount : mounts.values()) {
            if (mount.registration.slotKind() == slotKind) result.add(mount.registration);
        }
        result.sort(Comparator.comparingInt(UiSlotRegistration::sortOrder));
        return Collections.unmodifiableList(result);
    }

    public List<Entry> snapshot() {
        return snapshot(null);
    }

    /** A host can mount one declaration without instantiating unrelated views. */
    List<Entry> snapshot(UiEntryKey selected) {
        if (busy) return Collections.emptyList();
        busy = true;
        try {
            List<Mount> ordered = new ArrayList<>();
            if (selected == null) ordered.addAll(mounts.values());
            else if (mounts.containsKey(selected)) ordered.add(mounts.get(selected));
            ordered.sort(Comparator.comparing((Mount m) -> m.registration.slotKind())
                .thenComparingInt(m -> m.registration.sortOrder()));
            Map<Mount, Entry> visible = new LinkedHashMap<>();
            for (Mount mount : ordered) {
                if (!mount.current()) continue;
                try {
                    if (!mount.open()) continue;
                    mount.refresh();
                    if (!mount.current()) continue;
                    String title = kit.i18n().translate(mount.registration.titleKey());
                    if (mount.current()) {
                        visible.put(mount, new Entry(mount.registration, title, mount.panel, mount.id, mount.frameId));
                        mount.published = true;
                    }
                } catch (RuntimeException | LinkageError failure) {
                    dispose(Collections.singletonList(mount));
                    report("view_failed", "视图读取失败");
                }
            }
            // A later view may have removed an earlier one during sampling.
            visible.keySet().removeIf(mount -> !mount.current());
            return Collections.unmodifiableList(new ArrayList<>(visible.values()));
        } finally {
            busy = false;
        }
    }

    public boolean activate(UiEntryKey key, String commandId, long nanos) {
        Mount mount = mounts.get(key);
        if (mount == null || mount.panel == null || !mount.panel.actions().containsKey(commandId)) {
            report("rejected", "视图命令无效或已过期");
            return false;
        }
        return mount.send(new UiCommand(key, commandId, Collections.emptyMap(), nanos), false);
    }

    boolean activate(Entry drawn, String commandId, long nanos, BooleanSupplier active) {
        return activate(drawn, commandId, Collections.emptyMap(), nanos, active);
    }

    boolean activate(Entry drawn, String commandId, Map<String, String> arguments, long nanos, BooleanSupplier active) {
        Mount mount = mounts.get(drawn.key);
        if (mount == null || drawn.frameId != mount.frameId) return false;
        return mount.send(new UiCommand(drawn.key, commandId, arguments, nanos), false, active);
    }

    boolean drop(Entry drawn, String id, UiItemDrop payload, long nanos, BooleanSupplier active) {
        Mount mount = mounts.get(drawn.key);
        if (mount == null || drawn.frameId != mount.frameId || !drawn.panel.sameFrame(mount.panel)) {
            report("rejected", "投放入口已变化");
            return false;
        }
        return mount.send(UiCommand.itemDrop(drawn.key, id, payload, nanos), false, active);
    }

    private final class Mount {
        final Object id = new Object();
        // Rotate on every observed change, even if a later snapshot reuses an old version and contents.
        Object frameId = new Object();
        final UiSlotRegistration registration;
        UiViewHandle view;
        UiPanelModel panel;
        boolean attempted;
        boolean published;

        Mount(UiSlotRegistration registration) {
            this.registration = registration;
        }

        boolean current() {
            return mounts.get(registration.key()) == this;
        }

        boolean open() {
            if (attempted) return view != null;
            attempted = true;
            Thread owner = Thread.currentThread();
            UiViewHandle candidate = Objects.requireNonNull(
                registration.viewFactory().create(kit, command -> {
                    if (Thread.currentThread() != owner) {
                        throw new IllegalStateException("UI commands require the view thread");
                    }
                    send(command, true, () -> visible.test(registration.key()));
                }));
            try {
                if (!current() || !registration.key().equals(candidate.entryKey()) || !current()) {
                    report("invalid_view", "视图与入口不匹配");
                    return false;
                }
                view = candidate;
                return true;
            } finally {
                if (view == null) release(candidate);
            }
        }

        boolean refresh() {
            UiPanelModel next = Objects.requireNonNull(view.panel());
            if (!current()) return false;
            if (panel != null && next.version().isStaleComparedTo(panel.version())) return false;
            if (!next.sameFrame(panel)) {
                frameId = new Object();
                panel = next;
            }
            return true;
        }

        private boolean declared(UiCommand command, boolean fromView) {
            if (!command.itemDrop().isPresent()) {
                return panel.actions().containsKey(command.commandId()) || (!fromView && (panel.form()
                    .map(form -> form.rowIds().contains(command.commandId())).orElse(false)
                    || panel.workspace().flatMap(w -> w.editCommand()).filter(command.commandId()::equals).isPresent()));
            }
            return !fromView && command.itemDrop().get().version().equals(panel.version())
                && panel.layout().dropIds().contains(command.commandId());
        }

        boolean send(UiCommand command, boolean fromView) {
            return send(command, fromView, () -> true);
        }

        boolean send(UiCommand command, boolean fromView, BooleanSupplier active) {
            if (busy || reporting || !current() || command == null || !registration.key().equals(command.sourceEntry())
                || !published || panel == null || !declared(command, fromView)) {
                report("rejected", "视图命令无效或已过期");
                return false;
            }
            busy = true;
            try {
                UiPanelModel drawn = panel;
                if (!refresh() || !drawn.sameFrame(panel) || !active.getAsBoolean()) {
                    published = false;
                    report("rejected", "视图命令无效或已过期");
                    return false;
                }
                view.onCommand(command);
                if (fromView) report("activated", "视图已接收命令");
                return true;
            } catch (RuntimeException | LinkageError failure) {
                dispose(Collections.singletonList(this));
                report("command_failed", "视图命令处理失败");
                return false;
            } finally {
                busy = false;
            }
        }
    }

    private void report(String event, String message) {
        if (reporting) return;
        reporting = true;
        try {
            audit.accept("slot_" + event, message);
        } finally {
            reporting = false;
        }
    }
}
