package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.service.I18nService;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.ui.UiCommand;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiKit;
import com.gtnhflow.api.publicapi.ui.UiItemDrop;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistry;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;
import com.gtnhflow.platform.ui.ConsoleModel.Page;

/** Client-thread controller. The only asynchronous input is the log opener's text result. */
public final class FlowConsole implements UiSlotRegistry, UiKit {

    private final DiagnosticsSink diagnostics;
    private final ConsoleSlots slots;
    private AtomicReference<String> feedback = new AtomicReference<>();
    private final UiKit kit = new UiKit() {
        @Override public UiThemeTokens themeTokens() { return FlowConsole.this.themeTokens(); }
        @Override public I18nService i18n() { return FlowConsole.this.i18n(); }
    };
    private final UiSlotRegistry registry = new UiSlotRegistry() {
        @Override public void register(UiSlotRegistration value) { FlowConsole.this.register(value); }
        @Override public boolean unregister(UiEntryKey key) { return FlowConsole.this.unregister(key); }
        @Override public void unregisterAllForPlugin(String id) { FlowConsole.this.unregisterAllForPlugin(id); }
        @Override public List<UiSlotRegistration> entries(UiSlotKind kind) { return FlowConsole.this.entries(kind); }
    };

    private final Runnable pauseAll;
    private TaskKernel kernel;
    private WorldPerception world;
    private I18nService language;
    private LongSupplier ticks = () -> 0L;
    private LongSupplier nanos = System::nanoTime;
    private Runnable openLogs;
    private ConsoleModel.State state = new ConsoleModel.State();
    private ConsoleModel frame;
    private ConsoleSafety safety = new ConsoleSafety(null, state);
    private long sequence;
    private boolean open;
    private boolean logPending;
    private boolean logRequested;
    private long lastLog;
    private boolean auditFailed;

    public FlowConsole(DiagnosticsSink diagnostics, Runnable pauseAll) {
        this.pauseAll = Objects.requireNonNull(pauseAll);
        this.diagnostics = Objects.requireNonNull(diagnostics);
        slots = new ConsoleSlots(kit, this::slotEvent);
        publish();
    }

    public void bind(TaskKernel kernel, WorldPerception world, I18nService i18n,
        LongSupplier tick, LongSupplier nanos, Runnable openLogs) {
        this.kernel = Objects.requireNonNull(kernel);
        this.world = Objects.requireNonNull(world);
        this.language = Objects.requireNonNull(i18n);
        this.ticks = Objects.requireNonNull(tick);
        this.nanos = Objects.requireNonNull(nanos);
        this.openLogs = Objects.requireNonNull(openLogs);
        sessionChanged();
    }

    public UiKit kit() { return kit; }
    public UiSlotRegistry registry() { return registry; }
    @Override public UiThemeTokens themeTokens() { return state.theme; }
    @Override public I18nService i18n() { return language; }
    @Override public List<UiSlotRegistration> entries(UiSlotKind kind) { return slots.entries(kind); }
    @Override public void register(UiSlotRegistration registration) {
        slots.register(registration);
        invalidateSlots();
    }
    @Override public boolean unregister(UiEntryKey key) {
        boolean removed = slots.unregister(key);
        if (removed) invalidateSlots();
        return removed;
    }
    @Override public void unregisterAllForPlugin(String pluginId) {
        slots.unregisterAllForPlugin(pluginId);
        invalidateSlots();
    }

    private void invalidateSlots() {
        state.slotsVersion++;
        state.entries = Collections.emptyList();
        if (state.page == Page.PLUGINS) select(0);
        frame = new ConsoleModel(state);
    }

    public void sessionChanged() {
        open = false;
        logPending = false;
        feedback = new AtomicReference<>();
        ConsoleModel.State previous = state;
        state = new ConsoleModel.State();
        safety = new ConsoleSafety(kernel, state);
        state.theme = previous.theme;
        state.hudEnabled = previous.hudEnabled;
        state.layout = previous.layout;
        state.screenVersion = previous.screenVersion;
        slots.resetViews();
        if (world != null) {
            state.session = world.currentSessionId();
            state.dimension = world.currentDimensionId();
        }
        refresh(false);
    }

    public void open(boolean restrictions) {
        if (world == null) return;
        if (!sameWorld()) sessionChanged();
        open = true;
        changePage(restrictions ? Page.RESTRICTIONS : Page.OVERVIEW);
        state.message = "";
        refresh(false);
        audit("open", "打开控制台", Collections.emptyMap(), false);
    }

    public void close() {
        if (!open) return;
        open = false;
        safety.disarm();
        clearSources();
        state.entries = Collections.emptyList();
        audit("close", "关闭控制台", Collections.emptyMap(), false);
        publish();
    }

    public boolean isOpen() { return open; }
    public boolean hudEnabled() { return state.hudEnabled; }
    public ConsoleModel model() { return frame; }

    /** Captures only this request's mailbox. A late worker cannot write to the next session. */
    public Consumer<String> feedbackReceiver() {
        AtomicReference<String> request = feedback;
        return result -> request.compareAndSet(null, Objects.requireNonNull(result));
    }

    /** Immediate client-thread failures, before a worker is started. */
    public void postFeedback(String result) {
        feedbackReceiver().accept(result);
    }

    public void tick() {
        if (world == null) return;
        if (!sameWorld()) {
            sessionChanged();
            return;
        }
        String result = feedback.getAndSet(null);
        if (logPending && result != null) {
            logPending = false;
            state.message = result;
            boolean failed = !result.equals("已请求打开日志目录");
            audit("log_result", failed ? "打开日志目录失败" : "已请求打开日志目录", Collections.emptyMap(), failed);
        }
        refresh(open);
    }

    private boolean sameWorld() {
        return Objects.equals(state.session, world.currentSessionId())
            && Objects.equals(state.dimension, world.currentDimensionId());
    }

    private void refresh(boolean sample) {
        try {
            state.tick = ticks.getAsLong();
            if (kernel != null) {
                state.stopped = kernel.isEmergencyStopped();
                state.tasks = kernel.activeTasks();
                state.restrictions = kernel.unresolvedRestrictions();
            }
            if (open) {
                BlockPos3 player = state.session == null ? null : world.playerPosition().orElse(null);
                if (!Objects.equals(player, state.player)) clearSources();
                state.player = player;
                state.entries = slots.snapshot();
                if (sample && player != null && state.dimension != null) refreshSources(player);
            }
            if (state.index >= state.size() && state.index != 0) select(Math.max(0, state.size() - 1));
            if (safety.expired(nanos.getAsLong())) {
                safety.disarm();
                state.message = "确认已失效，请重新核对";
                audit("expired", state.message, Collections.emptyMap(), true);
            }
        } catch (RuntimeException | LinkageError failure) {
            clearSources();
            reportFailure("refresh", failure);
        }
        publish();
    }

    private void clearSources() {
        state.topology = null;
        state.devices = Collections.emptyList();
        state.inventories = Collections.emptyList();
        state.dx = state.dy = state.dz = 0;
        if (state.page == Page.DEVICES || state.page == Page.STORAGE) select(0);
    }

    private void refreshSources(BlockPos3 player) {
        if (state.page == Page.OVERVIEW || state.page == Page.STORAGE) {
            List<ContainerInventorySnapshot> previous = state.inventories;
            state.inventories = ConsoleSources.inventories(world, state);
            if (state.page == Page.STORAGE && state.index < previous.size()) {
                ContainerInventorySnapshot old = previous.get(state.index);
                int index = 0;
                while (index < state.inventories.size()
                    && !old.targetRef().equals(state.inventories.get(index).targetRef())) index++;
                if (index == state.inventories.size()) select(0);
                else state.index = index;
            }
        } else if (state.page == Page.DEVICES) {
            SparseTopologySnapshot snapshot = world.latestTopology(state.dimension, player, ConsoleModel.RADIUS)
                .orElse(null);
            if (snapshot != null && (!state.session.equals(snapshot.stamp().sessionId())
                || !state.dimension.equals(snapshot.stamp().dimensionId()))) snapshot = null;
            if (snapshot == state.topology) return;
            BlockPos3 selected = state.index < state.devices.size() ? state.devices.get(state.index) : null;
            state.topology = snapshot;
            state.devices = ConsoleSources.devices(state);
            if (state.devices.isEmpty()) state.dx = state.dy = state.dz = 0;
            select(selected == null ? 0 : Math.max(0, state.devices.indexOf(selected)));
        }
    }

    private void publish() {
        try {
            state.health = Objects.requireNonNull(diagnostics.health());
        } catch (RuntimeException | LinkageError failure) {
            state.health = new DiagnosticsHealthSnapshot(DiagnosticsHealthState.WRITE_FAILED, 0, 0, 0, "诊断状态不可用");
            audit("health", "无法读取诊断健康状态", Collections.emptyMap(), true);
        }
        if (auditFailed) state.message = "诊断记录失败，请检查本地日志";
        frame = new ConsoleModel(state);
    }

    public void dispatch(String action) { dispatch(action, frame); }

    public void dispatch(String action, ConsoleModel drawn) {
        if (!open) return;
        try {
            // No stale frame, dialog, logging failure or drag may delay a player pause.
            if ("pauseAll".equals(action) || "escape".equals(action)) {
                boolean closeAfterPause = "escape".equals(action) && state.confirm.isEmpty();
                safety.disarm();
                pauseAll.run();
                state.message = "已请求全部暂停，请在任务队列手动恢复";
                audit("pauseAll", state.message, Collections.singletonMap("source", action), false);
                if (closeAfterPause) {
                    close();
                    return;
                }
            } else if ("close".equals(action)) {
                close();
                return;
            } else if (!sameWorld()) {
                sessionChanged();
                return;
            } else {
                UiCommand command = ConsoleCommand.parse(action, nanos.getAsLong());
                if (command == null || drawn == null || drawn.screenVersion != state.screenVersion
                    || drawn.page != state.page
                    || !Objects.equals(drawn.session, state.session) || !Objects.equals(drawn.dimension, state.dimension)
                    || !drawn.theme.equals(state.theme) || drawn.layout != state.layout
                    || drawn.detailPage != state.detailPage
                    || !drawn.confirm.equals(state.confirm) || drawn.index != state.index) {
                    reject();
                } else {
                    state.message = "";
                    if (!route(command, drawn)) reject();
                    else auditCommand(command, drawn);
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            reportFailure("command", failure);
        }
        refresh(false);
    }

    private boolean route(UiCommand command, ConsoleModel drawn) {
        String id = command.commandId();
        long now = command.issuedAtMonotonicNanos();
        if (!"confirm".equals(id)) safety.disarm();
        Map<String, String> args = command.arguments();
        int index = Integer.parseInt(args.getOrDefault("index", "0"));
        switch (id) {
            case "lock":
                state.layout = state.layout.toggleLock();
                return true;
            case "defaults": case "fill": case "split":
                if (state.layout.locked) return false;
                if ("defaults".equals(id)) state.layout = PanelPreferences.DEFAULT;
                else if ("fill".equals(id)) state.layout = state.layout.toggleFill();
                else state.layout = state.layout.resize(args.get("side"), Integer.parseInt(args.get("ratio")));
                return true;
            case "cell":
                // Compatibility with clients selecting a same-height position by relative coordinates.
                if (state.page != Page.DEVICES || state.player == null || !Objects.equals(drawn.player, state.player)
                    || !state.player.equals(world.playerPosition().orElse(null))) return false;
                state.dx = Integer.parseInt(args.get("dx"));
                state.dz = Integer.parseInt(args.get("dz"));
                state.dy = 0;
                int found = state.devices.indexOf(state.player.offset(state.dx, 0, state.dz));
                if (found >= 0) select(found);
                return true;
            case "task": case "review":
                if (state.page != Page.OVERVIEW) return false;
                boolean task = "task".equals(id);
                if (!sameRow(drawn, task ? Page.TASKS : Page.RESTRICTIONS, index)) return false;
                changePage(task ? Page.TASKS : Page.RESTRICTIONS);
                select(index);
                return true;
            case "page":
                changePage(Page.valueOf(args.get("page")));
                return true;
            case "back": return true;
            case "prev": case "next":
                if (state.size() == 0) return false;
                select(Math.floorMod(state.index + ("prev".equals(id) ? -1 : 1), state.size()));
                return true;
            case "select":
                if (index >= state.size() || !sameRow(drawn, state.page, index)) return false;
                select(index);
                return true;
            case "detail":
                if (state.size() == 0 || !sameRow(drawn, state.page, state.index)) return false;
                if (state.detailPage != index) state.screenVersion++;
                state.detailPage = index;
                return true;
            case "entry":
                if (!sameEntry(drawn, index)) return false;
                changePage(Page.PLUGINS);
                select(index);
                return true;
            case "activate":
                if (state.page != Page.PLUGINS || !sameEntry(drawn, state.index)) return false;
                ConsoleSlots.Entry entry = drawn.entries.get(state.index);
                if (index >= entry.actions.size()) return false;
                String action = new ArrayList<>(entry.actions.keySet()).get(index);
                return slots.activate(entry.key, action, now);
            case "palette":
                state.theme = ConsoleThemes.byId(args.get("id"));
                return true;
            case "theme":
                state.theme = ConsoleThemes.next(state.theme.themeId());
                return true;
            case "hud":
                state.hudEnabled = !state.hudEnabled;
                return true;
            case "logs":
                if (logPending || (logRequested && now - lastLog < 1_000_000_000L)) {
                    state.message = "日志目录正在打开，请稍候";
                    return true;
                }
                lastLog = now;
                logRequested = true;
                feedback = new AtomicReference<>();
                openLogs.run();
                logPending = true;
                state.message = "正在打开日志目录…";
                return true;
            case "reset": case "clear": case "pause": case "resume": case "cancel": case "confirm":
                return safety.apply(id, now, drawn);
            default: return false;
        }
    }

    void treeAction(String gesture) {
        if (open && state.page == Page.PLUGINS) {
            audit("tree_view", "调整树视图", Collections.singletonMap("gesture", gesture), false);
        }
    }

    void cancelDrop(String reason) {
        if (open) audit("item_drop_cancelled", "已取消物品选择", Collections.singletonMap("reason", reason), false);
    }

    /** No text command, button or plugin dispatcher can enter this path. */
    boolean deliverDrop(ConsoleModel drawn, PanelInput.Drop drop, UiItemDrop.Source source) {
        if (!open) return false;
        boolean delivered = false;
        try {
            if (!sameWorld()) {
                sessionChanged();
                return false;
            }
            if (drawn != null && drawn.sameDropView(frame) && !kernel.isEmergencyStopped()
                && sameEntry(drawn, state.index)) {
                ConsoleSlots.Entry entry = drawn.entries.get(state.index);
                UiItemDrop payload = new UiItemDrop(source, drop.item, entry.version);
                // A plugin may invalidate its view while the host is re-reading the panel.
                delivered = slots.drop(entry, drop.target, payload, nanos.getAsLong(),
                    () -> open && sameWorld() && drawn.sameDropView(frame) && !kernel.isEmergencyStopped());
            }
            Map<String, String> details = new LinkedHashMap<>();
            details.put("origin", source.name());
            details.put("target", drop.target);
            if (drawn != null && drawn.acceptsItems()) {
                details.put("entry", drawn.entries.get(drawn.index).key.toString());
            }
            state.message = delivered ? "" : "投放目标已变化，请重新选择";
            audit(delivered ? "item_drop" : "item_drop_rejected", delivered ? "已选择物品" : state.message,
                details, !delivered);
        } catch (RuntimeException | LinkageError failure) {
            reportFailure("item_drop_error", failure);
        }
        if (open) refresh(false);
        return delivered;
    }

    private boolean sameRow(ConsoleModel drawn, Page page, int index) {
        if (page == Page.PLUGINS) return sameEntry(drawn, index);
        if (page == Page.STORAGE) return index < drawn.inventories.size() && index < state.inventories.size()
            && drawn.inventories.get(index).equals(state.inventories.get(index));
        if (page == Page.DEVICES) return index < drawn.devices.size() && index < state.devices.size()
            && Objects.equals(drawn.player, state.player) && Objects.equals(state.player, world.playerPosition().orElse(null))
            && drawn.devices.get(index).equals(state.devices.get(index));
        if (page == Page.TASKS) return index < drawn.tasks.size() && index < state.tasks.size()
            && drawn.tasks.get(index).taskId().equals(state.tasks.get(index).taskId())
            && drawn.tasks.get(index).generation().equals(state.tasks.get(index).generation());
        return index < drawn.restrictions.size() && index < state.restrictions.size()
            && drawn.restrictions.get(index).equals(state.restrictions.get(index));
    }

    private boolean sameEntry(ConsoleModel drawn, int index) {
        if (drawn.slotsVersion != state.slotsVersion || index >= drawn.entries.size()
            || index >= state.entries.size()) return false;
        ConsoleSlots.Entry old = drawn.entries.get(index);
        ConsoleSlots.Entry current = state.entries.get(index);
        return old.sameFrame(current);
    }

    private void select(int index) {
        if (state.index != index || state.detailPage != 0) state.screenVersion++;
        state.index = index;
        state.detailPage = 0;
        if (state.page == Page.DEVICES && state.player != null && index < state.devices.size()) {
            BlockPos3 p = state.devices.get(index);
            state.dx = p.x() - state.player.x();
            state.dy = p.y() - state.player.y();
            state.dz = p.z() - state.player.z();
        }
    }

    private void changePage(Page page) {
        safety.disarm();
        if (page != state.page) clearSources();
        state.screenVersion++;
        state.page = page;
        select(0);
    }

    private void reject() {
        safety.disarm();
        state.message = "操作无效或状态已变化，请重新核对";
        audit("rejected", state.message, Collections.emptyMap(), true);
    }

    public void reportFailure(String code, Throwable error) {
        safety.disarm();
        state.message = "界面操作失败，请检查本地日志";
        audit(code, state.message, Collections.singletonMap("type", error.getClass().getSimpleName()), true);
    }

    private void slotEvent(String code, String message) {
        audit(code, message, Collections.emptyMap(), !"slot_activated".equals(code));
    }

    private void auditCommand(UiCommand command, ConsoleModel drawn) {
        Map<String, String> args = new LinkedHashMap<>(command.arguments());
        args.put("sourcePage", drawn.page.name());
        if (!drawn.confirm.isEmpty()) args.put("dialog", drawn.confirm);
        if ("theme".equals(command.commandId()) || "palette".equals(command.commandId())) {
            args.put("theme", state.theme.themeId());
        }
        if ("lock".equals(command.commandId())) args.put("locked", Boolean.toString(state.layout.locked));
        if ("fill".equals(command.commandId())) args.put("filled", Boolean.toString(state.layout.filled));
        if ("hud".equals(command.commandId())) args.put("alwaysVisible", Boolean.toString(state.hudEnabled));
        audit(command.commandId(), "玩家操作控制台", args, false);
    }

    private void audit(String id, String message, Map<String, String> args, boolean warning) {
        try {
            Map<String, String> details = new LinkedHashMap<>(args);
            details.put("page", state.page.name());
            details.put("control", id);
            details.put("selection", Integer.toString(state.index));
            if (state.player != null) details.put("player", state.player.toString());
            diagnostics.record(DiagnosticsEvent.builder(UUID.randomUUID().toString(), "platform-ui",
                DiagCategory.UI_ACTION, warning ? DiagSeverity.WARN : DiagSeverity.INFO)
                .sequenceNumber(++sequence).epochMillis(System.currentTimeMillis())
                .clientTick(ticks.getAsLong()).monotonicNanos(nanos.getAsLong())
                .sessionId(state.session).dimensionId(state.dimension)
                .reasonCode(id).message(message).details(details).build());
            auditFailed = false;
        } catch (RuntimeException | LinkageError unavailable) {
            // Never recursively report to a failed sink or prevent the next emergency stop.
            auditFailed = true;
        }
    }
}
