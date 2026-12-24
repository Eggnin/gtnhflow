package com.gtnhflow.platform.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.internal.lifecycle.PluginLifecycleHost;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsReporter;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;
import com.gtnhflow.api.publicapi.service.I18nService;
import com.gtnhflow.api.publicapi.task.FlowPlugin;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;
import com.gtnhflow.api.publicapi.task.FlowTask;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.WithdrawalService;
import com.gtnhflow.platform.runtime.withdrawal.RuntimeWithdrawals;
import com.gtnhflow.api.publicapi.ui.UiKit;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistry;

/**
 * Restricted plugin lifecycle host implemented by {@code platform-runtime} and invoked by
 * {@code app-bootstrap} (ARCHITECTURE_RULES.md §1.2-§1.3, B03, R03).
 *
 * <p>Provides each plugin a strictly public {@link FlowPluginContext} (never exposing
 * {@code api-internal} ports), cleanly removes UI slots and revokes active tasks on unregister,
 * and preserves persisted {@link ConfigService} plugin profiles untouched.
 */
public final class RuntimePluginHost implements PluginLifecycleHost {

    /**
     * Internal callback notifying the runtime kernel when a plugin is disabled.
     */
    public interface PluginRevocationHook {

        void onPluginUnregistered(String pluginId);
    }

    private final RuntimeClock clock;
    private final RuntimeIdGenerator idGenerator;
    private final RuntimeTaskKernel taskKernel;
    private final WorldPerception worldPerception;
    private final DiagnosticsSink diagnosticsSink;
    private final ConfigService configService;
    private final I18nService i18nService;
    private final UiSlotRegistry uiSlotRegistry;
    private final UiKit uiKit;
    private final ActionSupportPolicy actionSupportPolicy;
    private PluginRevocationHook revocationHook;

    private final Map<String, PublicTaskKernelView> plugins = new LinkedHashMap<>();

    public RuntimePluginHost(
        RuntimeClock clock,
        RuntimeIdGenerator idGenerator,
        RuntimeTaskKernel taskKernel,
        WorldPerception worldPerception,
        DiagnosticsSink diagnosticsSink,
        ConfigService configService,
        I18nService i18nService,
        UiSlotRegistry uiSlotRegistry,
        UiKit uiKit,
        ActionSupportPolicy actionSupportPolicy) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.idGenerator = Objects.requireNonNull(idGenerator, "idGenerator");
        this.taskKernel = Objects.requireNonNull(taskKernel, "taskKernel");
        this.worldPerception = Objects.requireNonNull(worldPerception, "worldPerception");
        this.diagnosticsSink = Objects.requireNonNull(diagnosticsSink, "diagnosticsSink");
        this.configService = Objects.requireNonNull(configService, "configService");
        this.i18nService = Objects.requireNonNull(i18nService, "i18nService");
        this.uiSlotRegistry = Objects.requireNonNull(uiSlotRegistry, "uiSlotRegistry");
        this.uiKit = PluginUiSlots.publicKit(Objects.requireNonNull(uiKit, "uiKit"));
        this.actionSupportPolicy = Objects.requireNonNull(actionSupportPolicy, "actionSupportPolicy");
    }

    void bindRevocationHook(PluginRevocationHook hook) {
        this.revocationHook = Objects.requireNonNull(hook, "hook");
    }

    @Override
    public void registerPlugin(FlowPlugin plugin) {
        taskKernel.requireClientThread();
        Objects.requireNonNull(plugin, "plugin");
        String pluginId = requireNonBlank(plugin.pluginId(), "pluginId");
        if (plugins.containsKey(pluginId)) {
            recordLifecycleEvent("PLUGIN_DUPLICATE", "Duplicate plugin registration rejected: " + pluginId, pluginId);
            throw new IllegalStateException("Plugin already registered: " + pluginId);
        }

        PublicTaskKernelView view = new PublicTaskKernelView(taskKernel, pluginId, plugin);
        plugins.put(pluginId, view);
        FlowPluginContext context = new PublicOnlyPluginContext(
            pluginId,
            view,
            new PerceptionView(worldPerception, view::requireActive),
            event -> {
                view.requireActive();
                taskKernel.recordPluginEvent(pluginId, event);
            },
            new PluginConfig(view, configService),
            i18nService,
            new PluginUiSlots(pluginId, () -> view.active, uiSlotRegistry,
                (code, ex) -> recordEvent(code, "插件界面操作失败 " + ex.getClass().getSimpleName(),
                    pluginId, DiagCategory.UI_ACTION, DiagSeverity.WARN)),
            uiKit);

        try {
            plugin.onEnable(context);
            recordLifecycleEvent("PLUGIN_REGISTERED", "Plugin enabled: " + pluginId, pluginId);
        } catch (RuntimeException | LinkageError ex) {
            if (plugins.remove(pluginId, view)) {
                revokePlugin(pluginId, view);
            }
            recordUncaughtError("PLUGIN_ENABLE_FAILED", pluginId, ex);
            throw ex;
        }
    }

    @Override
    public boolean unregisterPlugin(String pluginId) {
        taskKernel.requireClientThread();
        if (pluginId == null || pluginId.trim().isEmpty()) {
            return false;
        }
        String cleanId = pluginId.trim();
        PublicTaskKernelView removed = plugins.remove(cleanId);
        if (removed == null) {
            return false;
        }

        revokePlugin(cleanId, removed);
        // Invoke plugin disable hook without deleting persisted ConfigService profiles (R03).
        try {
            removed.plugin.onDisable();
        } catch (RuntimeException | LinkageError ex) {
            recordUncaughtError("PLUGIN_DISABLE_FAILED", cleanId, ex);
        }

        recordLifecycleEvent("PLUGIN_UNREGISTERED", "Plugin disabled and cleaned up: " + cleanId, cleanId);
        return true;
    }

    private void revokePlugin(String cleanId, PublicTaskKernelView view) {
        // Revoke this registration permanently, even if the same object is enabled again.
        view.active = false;
        actionSupportPolicy.unregisterPluginWhitelist(cleanId);
        if (revocationHook != null) {
            try {
                revocationHook.onPluginUnregistered(cleanId);
            } catch (RuntimeException ex) {
                recordUncaughtError("PLUGIN_REVOKE_TASKS_FAILED", cleanId, ex);
            }
        }

        // Completely remove UI slots owned by this plugin (B03).
        safeUnregisterUi(cleanId);
    }

    @Override
    public Set<String> registeredPluginIds() {
        return Collections.unmodifiableSet(new LinkedHashSet<String>(plugins.keySet()));
    }

    public boolean isPluginRegistered(String pluginId) {
        return pluginId != null && plugins.containsKey(pluginId.trim());
    }

    private void safeUnregisterUi(String pluginId) {
        try {
            uiSlotRegistry.unregisterAllForPlugin(pluginId);
        } catch (RuntimeException ex) {
            recordUncaughtError("PLUGIN_UI_CLEANUP_FAILED", pluginId, ex);
        }
    }

    private void recordLifecycleEvent(String reasonCode, String message, String pluginId) {
        recordEvent(reasonCode, message, pluginId, DiagCategory.TASK_LIFECYCLE, DiagSeverity.INFO);
    }

    private void recordEvent(
        String reasonCode, String message, String pluginId, DiagCategory category, DiagSeverity severity) {
        try {
            long seq = idGenerator.nextEventSequence();
            Map<String, String> details = new LinkedHashMap<String, String>();
            details.put("pluginId", pluginId);
            diagnosticsSink.record(DiagnosticsEvent.builder(
                idGenerator.nextEventId(seq),
                "platform-runtime",
                category,
                severity)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .reasonCode(reasonCode)
                .message(message)
                .details(details)
                .build());
        } catch (RuntimeException ignored) {
            // Diagnostics failure must not break plugin lifecycle operations.
        }
    }

    private void recordUncaughtError(String reasonCode, String pluginId, Throwable ex) {
        try {
            long seq = idGenerator.nextEventSequence();
            Map<String, String> details = new LinkedHashMap<String, String>();
            details.put("pluginId", pluginId);
            RuntimeFaults.describe(details, ex);
            diagnosticsSink.record(DiagnosticsEvent.builder(
                idGenerator.nextEventId(seq),
                "platform-runtime",
                DiagCategory.UNCAUGHT_ERROR,
                DiagSeverity.ERROR)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .reasonCode(reasonCode)
                .message(ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage())
                .details(details)
                .build());
        } catch (RuntimeException ignored) {
            // Best-effort diagnostics logging.
        }
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    /** A registration can only access its own profile, even after a same-ID reload. */
    private static final class PluginConfig implements ConfigService {

        private final PublicTaskKernelView owner;
        private final ConfigService profiles;

        private PluginConfig(PublicTaskKernelView owner, ConfigService profiles) {
            this.owner = owner;
            this.profiles = profiles;
        }

        private void check(ConfigScope scope, String namespace) {
            owner.delegate.requireClientThread();
            if (owner.active && scope == ConfigScope.PLUGIN_PROFILE && owner.pluginId.equals(namespace)) {
                return;
            }
            String code = owner.active ? "CONFIG_SCOPE_DENIED" : "PLUGIN_UNREGISTERED";
            owner.delegate.recordPluginDenial(owner.pluginId, code, "插件只能访问本次注册对应的专属配置");
            throw new SecurityException(code);
        }

        @Override
        public ConfigSnapshot read(ConfigScope scope, WorldKey worldKey, String namespace) {
            check(scope, namespace);
            return profiles.read(scope, worldKey, namespace);
        }

        @Override
        public void write(ConfigSnapshot snapshot) {
            check(snapshot.scope(), snapshot.namespace());
            profiles.write(snapshot);
        }

        @Override
        public int currentFormatVersion(String namespace) {
            check(ConfigScope.PLUGIN_PROFILE, namespace);
            return profiles.currentFormatVersion(namespace);
        }
    }

    /**
     * Strictly public capability facade passed to plugins. Holds zero references to restricted
     * {@code api-internal} ports so reflection or downcasting cannot bypass isolation (B03).
     */
    private static final class PublicOnlyPluginContext implements FlowPluginContext {

        private final TaskKernel taskKernel;
        private final WithdrawalService withdrawals;
        private final WorldPerception worldPerception;
        private final DiagnosticsReporter diagnosticsSink;
        private final ConfigService configService;
        private final I18nService i18nService;
        private final UiSlotRegistry uiSlotRegistry;
        private final UiKit uiKit;

        private PublicOnlyPluginContext(
            String pluginId,
            TaskKernel taskKernel,
            WorldPerception worldPerception,
            DiagnosticsReporter diagnosticsSink,
            ConfigService configService,
            I18nService i18nService,
            UiSlotRegistry uiSlotRegistry,
            UiKit uiKit) {
            this.taskKernel = taskKernel;
            this.withdrawals = new RuntimeWithdrawals(pluginId, worldPerception);
            this.worldPerception = worldPerception;
            this.diagnosticsSink = diagnosticsSink;
            this.configService = configService;
            this.i18nService = i18nService;
            this.uiSlotRegistry = uiSlotRegistry;
            this.uiKit = uiKit;
        }

        @Override
        public TaskKernel taskKernel() {
            return taskKernel;
        }

        @Override
        public WithdrawalService withdrawals() {
            return withdrawals;
        }

        @Override
        public WorldPerception worldPerception() {
            return worldPerception;
        }

        @Override
        public DiagnosticsReporter diagnosticsSink() {
            return diagnosticsSink;
        }

        @Override
        public ConfigService configService() {
            return configService;
        }

        @Override
        public I18nService i18nService() {
            return i18nService;
        }

        @Override
        public UiSlotRegistry uiSlotRegistry() {
            return uiSlotRegistry;
        }

        @Override
        public UiKit uiKit() {
            return uiKit;
        }
    }

    /**
     * Narrow wrapper exposing strictly {@link TaskKernel} to plugins so downcasting cannot reach
     * restricted runtime internals or {@code api-internal} callbacks (B03).
     */
    private static final class PublicTaskKernelView implements TaskKernel {

        private final RuntimeTaskKernel delegate;
        private final String pluginId;
        private final FlowPlugin plugin;
        private volatile boolean active = true;

        private PublicTaskKernelView(RuntimeTaskKernel delegate, String pluginId, FlowPlugin plugin) {
            this.delegate = delegate;
            this.pluginId = pluginId;
            this.plugin = plugin;
        }

        @Override
        public TaskSnapshot submitTask(FlowTask task) {
            return delegate.submitTask(task, pluginId, () -> active);
        }

        private boolean requireActive() {
            delegate.requireClientThread();
            if (!active) {
                delegate.recordPluginDenial(pluginId, "PLUGIN_UNREGISTERED", "插件注册已失效");
                throw new IllegalStateException("PLUGIN_UNREGISTERED");
            }
            return true;
        }

        private boolean canControl(TaskId taskId, String operation) {
            delegate.requireClientThread();
            if (active && delegate.taskSnapshot(taskId).filter(task -> pluginId.equals(task.pluginId())).isPresent()) {
                return true;
            }
            delegate.recordPluginDenial(pluginId, active ? "TASK_IDENTITY_MISMATCH" : "PLUGIN_UNREGISTERED",
                operation + " " + taskId);
            return false;
        }

        @Override
        public Optional<TaskSnapshot> taskSnapshot(TaskId taskId) {
            return active ? delegate.taskSnapshot(taskId).filter(task -> pluginId.equals(task.pluginId()))
                : Optional.empty();
        }

        @Override
        public List<TaskSnapshot> activeTasks() {
            if (!active) return Collections.emptyList();
            List<TaskSnapshot> owned = new ArrayList<>();
            for (TaskSnapshot task : delegate.activeTasks()) {
                if (pluginId.equals(task.pluginId())) owned.add(task);
            }
            return Collections.unmodifiableList(owned);
        }

        @Override
        public void pauseTask(TaskId taskId, String reason) {
            if (canControl(taskId, "pauseTask")) {
                delegate.requestPause(taskId, reason, false);
            }
        }

        @Override
        public void resumeTask(TaskId taskId) {
            if (canControl(taskId, "resumeTask")) {
                delegate.resumeFromPlugin(taskId);
            }
        }

        @Override
        public void cancelTask(TaskId taskId, String reason) {
            if (canControl(taskId, "cancelTask")) {
                delegate.cancelTask(taskId, reason);
            }
        }

        @Override
        public void triggerEmergencyStop(String reason) {
            if (active) {
                delegate.triggerEmergencyStop(reason);
            } else {
                delegate.recordPluginDenial(pluginId, "PLUGIN_UNREGISTERED", "triggerEmergencyStop");
            }
        }

        @Override
        public boolean isEmergencyStopped() {
            return delegate.isEmergencyStopped();
        }

        @Override
        public boolean resetEmergencyStop(String confirmationNote) {
            delegate.recordPluginDenial(pluginId, "PLAYER_CONFIRMATION_REQUIRED", "只有玩家可以复位急停");
            return false;
        }

        @Override
        public List<UnresolvedRestriction> unresolvedRestrictions() {
            if (!active) return Collections.emptyList();
            List<UnresolvedRestriction> owned = new ArrayList<>();
            for (UnresolvedRestriction restriction : delegate.unresolvedRestrictions()) {
                if (taskSnapshot(restriction.taskId()).isPresent()) owned.add(restriction);
            }
            return Collections.unmodifiableList(owned);
        }

        @Override
        public boolean reconcileAndClearRestriction(ResourceKey resourceKey, String confirmationNote) {
            delegate.recordPluginDenial(pluginId, "PLAYER_CONFIRMATION_REQUIRED", "只有玩家可以手动解除未决限制 " + resourceKey);
            return false;
        }

        @Override
        public GateDecision previewGates(ActionRequest request, List<GateCheck> pluginChecks) {
            requireActive();
            if (!pluginId.equals(request.pluginId())) {
                delegate.recordPluginDenial(pluginId, "TASK_IDENTITY_MISMATCH", "不能以其他插件身份预览");
                throw new SecurityException("TASK_IDENTITY_MISMATCH");
            }
            return delegate.previewGates(request, pluginChecks);
        }
    }
}
