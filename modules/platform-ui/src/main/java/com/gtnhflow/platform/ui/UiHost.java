package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.service.I18nService;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiKit;
import com.gtnhflow.api.publicapi.ui.UiItemDrop;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistry;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;

/** Client-thread UI services. Registration and session changes never invoke a view factory. */
public final class UiHost {
    private final DiagnosticsSink diagnostics;
    private final LongSupplier ticks, nanos;
    private final ConsoleSlots slots;
    private final PanelFrame.State state = new PanelFrame.State();
    private PanelFrame frame = new PanelFrame(state);
    private UiEntryKey selected;
    private I18nService language;
    private BooleanSupplier stopped = () -> true;
    private long sequence;

    private final UiKit kit = new UiKit() {
        @Override public UiThemeTokens themeTokens() { return state.theme; }
        @Override public I18nService i18n() { return language; }
    };

    // The registry handed to plugins does not expose dispatch, mounting or session changes.
    private final UiSlotRegistry registry = new UiSlotRegistry() {
        @Override public void register(UiSlotRegistration value) { slots.register(value); }

        @Override public boolean unregister(UiEntryKey key) {
            if (key.equals(selected)) clearSelection();
            return slots.unregister(key);
        }

        @Override public void unregisterAllForPlugin(String id) {
            if (selected != null && selected.pluginId().equals(id)) clearSelection();
            slots.unregisterAllForPlugin(id);
        }

        @Override public List<UiSlotRegistration> entries(UiSlotKind kind) { return slots.entries(kind); }
    };

    public UiHost(DiagnosticsSink diagnostics, LongSupplier ticks, LongSupplier nanos) {
        this.diagnostics = Objects.requireNonNull(diagnostics);
        this.ticks = Objects.requireNonNull(ticks);
        this.nanos = Objects.requireNonNull(nanos);
        slots = new ConsoleSlots(kit, (id, text) -> audit(id, text, Collections.emptyMap(), !"slot_activated".equals(id)));
    }

    public UiKit kit() { return kit; }
    public UiSlotRegistry registry() { return registry; }

    public void bind(I18nService language, BooleanSupplier stopped) {
        this.language = Objects.requireNonNull(language);
        this.stopped = Objects.requireNonNull(stopped);
    }

    public void sessionChanged(SessionId session, DimensionId dimension) {
        state.session = session;
        state.dimension = dimension;
        clearSelection();
        slots.resetViews();
    }

    void unmount() {
        if (selected == null) return;
        clearSelection();
        // The view's own dispatcher must expire along with its last visible frame.
        slots.resetViews();
    }

    private void clearSelection() {
        selected = null;
        state.generation++;
        state.entry = null;
        state.detailPage = 0;
        state.modal = false;
        frame = new PanelFrame(state);
    }

    void mount(UiEntryKey key) {
        unmount();
        selected = Objects.requireNonNull(key);
        refresh();
    }

    PanelFrame model() { return frame; }

    void refresh() {
        if (selected == null || state.session == null) return;
        long generation = state.generation;
        List<ConsoleSlots.Entry> entries = slots.snapshot(selected);
        // A view factory or panel callback can remove its own registration.
        if (generation != state.generation) return;
        state.entry = entries.isEmpty() ? null : entries.get(0);
        state.stopped = stopped.getAsBoolean();
        frame = new PanelFrame(state);
    }

    private boolean current(PanelFrame drawn) {
        return drawn != null && drawn.samePluginView(frame) && !stopped.getAsBoolean();
    }

    /** Only local widget IDs reach this router. A plugin command never acts on the host. */
    void dispatch(String action, PanelFrame drawn) {
        if (action == null) return;
        try {
            String[] args = action.split(":", -1);
            boolean accepted = current(drawn) && apply(args, drawn);
            audit(accepted ? args[0] : "rejected", accepted ? "调整面板" : "控件无效或已过期",
                Collections.emptyMap(), !accepted);
        } catch (IllegalArgumentException invalid) {
            audit("rejected", "控件参数无效", Collections.emptyMap(), true);
        } finally {
            refresh();
        }
    }

    private boolean apply(String[] args, PanelFrame drawn) {
        if (args.length == 2 && "activate".equals(args[0])) {
            int index = Integer.parseInt(args[1]);
            if (index < 0 || index >= drawn.entry.actions.size()) return false;
            String command = new ArrayList<>(drawn.entry.actions.keySet()).get(index);
            return slots.activate(drawn.entry, command, nanos.getAsLong(), () -> current(drawn));
        }
        if (args.length == 2 && "detail".equals(args[0])) {
            int page = Integer.parseInt(args[1]);
            if (page < 0) return false;
            state.detailPage = page;
        } else if (args.length == 2 && "palette".equals(args[0])) {
            UiThemeTokens next = ConsoleThemes.byId(args[1]);
            if (!next.themeId().equals(args[1])) return false;
            state.theme = next;
        } else if (args.length == 1 && "lock".equals(args[0])) {
            state.layout = state.layout.toggleLock();
        } else if (state.layout.locked) {
            return false;
        } else if (args.length == 1 && "fill".equals(args[0])) {
            state.layout = state.layout.toggleFill();
        } else if (args.length == 1 && "defaults".equals(args[0])) {
            state.layout = PanelPreferences.DEFAULT;
        } else if (args.length == 3 && "split".equals(args[0])) {
            int ratio = Integer.parseInt(args[2]);
            if (ratio < 1 || ratio > 85) return false;
            state.layout = state.layout.resize(args[1], ratio);
        } else return false;
        state.generation++;
        frame = new PanelFrame(state);
        return true;
    }

    void treeAction(String gesture) {
        audit("tree_view", "调整树视图", Collections.singletonMap("gesture", gesture), false);
    }

    void cancelDrop(String reason) {
        audit("item_drop_cancelled", "已取消物品选择", Collections.singletonMap("reason", reason), false);
    }

    boolean deliverDrop(PanelFrame drawn, PanelInput.Drop drop, UiItemDrop.Source source) {
        boolean delivered = false;
        if (current(drawn) && drawn.acceptsItems()) {
            UiItemDrop payload = new UiItemDrop(source, drop.item, drawn.entry.version);
            delivered = slots.drop(drawn.entry, drop.target, payload, nanos.getAsLong(), () -> current(drawn));
        }
        Map<String, String> details = new LinkedHashMap<>();
        details.put("origin", source.name());
        details.put("target", drop.target);
        audit(delivered ? "item_drop" : "item_drop_rejected", delivered ? "已选择物品" : "投放目标已变化",
            details, !delivered);
        refresh();
        return delivered;
    }

    void reportFailure(String code, Throwable error) {
        audit(code, "界面操作失败", Collections.singletonMap("type", error.getClass().getSimpleName()), true);
    }

    private void audit(String id, String message, Map<String, String> args, boolean warning) {
        try {
            Map<String, String> details = new LinkedHashMap<>(args);
            if (selected != null) details.put("entry", selected.toString());
            details.put("control", id);
            diagnostics.record(DiagnosticsEvent.builder(UUID.randomUUID().toString(), "platform-ui",
                DiagCategory.UI_ACTION, warning ? DiagSeverity.WARN : DiagSeverity.INFO)
                .sequenceNumber(++sequence).epochMillis(System.currentTimeMillis())
                .clientTick(ticks.getAsLong()).monotonicNanos(nanos.getAsLong())
                .sessionId(state.session).dimensionId(state.dimension)
                .reasonCode(id).message(message).details(details).build());
        } catch (RuntimeException | LinkageError unavailable) {
            // Never recursively report to a failed sink or prevent the next emergency stop.
        }
    }
}
