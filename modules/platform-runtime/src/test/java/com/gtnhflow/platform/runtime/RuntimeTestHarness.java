package com.gtnhflow.platform.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.internal.motor.ControlLeaseReport;
import com.gtnhflow.api.internal.motor.ControlLeaseState;
import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.internal.motor.MotorPrecheckResult;
import com.gtnhflow.api.internal.motor.MotorReportListener;
import com.gtnhflow.api.internal.motor.MotorService;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.probe.ActiveProbePort;
import com.gtnhflow.api.internal.probe.ProbeCompletionEvent;
import com.gtnhflow.api.internal.probe.ProbeCompletionListener;
import com.gtnhflow.api.internal.probe.ProbeDispatchResult;
import com.gtnhflow.api.internal.probe.ProbeQuotaDecision;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthState;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.diagnostics.FieldSnapshotRequest;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.perception.SpatialAccessDecision;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.service.I18nService;
import com.gtnhflow.api.publicapi.task.FlowPlugin;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;
import com.gtnhflow.api.publicapi.task.FlowTask;
import com.gtnhflow.api.publicapi.task.TaskExecutionView;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiKit;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistry;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;

/**
 * Pure-Java deterministic test harness and stubs for verifying {@code platform-runtime}
 * acceptance cases A01-A05, R01-R04, and B03.
 */
final class RuntimeTestHarness {

    static final String DEFAULT_PLUGIN_ID = "test-plugin";
    static final WorldKey DEFAULT_WORLD = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "save-alpha", "player-1");
    static final DimensionId OVERWORLD = new DimensionId(0);

    final FakeClock clock = new FakeClock();
    final StubDiagnosticsSink diagnostics = new StubDiagnosticsSink();
    final StubWorldPerception perception = new StubWorldPerception();
    final StubMotorService motor;
    final StubActiveProbePort probePort = new StubActiveProbePort();
    final StubUiSlotRegistry uiSlots = new StubUiSlotRegistry();
    final StubUiKit uiKit = new StubUiKit();
    final PlatformRuntime runtime;

    SessionId activeSession;

    RuntimeTestHarness() {
        this(new StubMotorService());
    }

    RuntimeTestHarness(StubMotorService motor) {
        this.motor = motor;
        this.runtime = new PlatformRuntime(
            clock,
            RuntimeConfig.defaults(),
            perception,
            motor,
            probePort,
            diagnostics,
            uiSlots,
            uiKit,
            null);
        this.uiKit.i18n = runtime.i18nService();
        this.activeSession = startWorldSession(DEFAULT_WORLD, OVERWORLD);
        registerSimplePlugin(DEFAULT_PLUGIN_ID);
    }

    SessionId startWorldSession(WorldKey worldKey, DimensionId dimensionId) {
        SessionId sessionId = runtime.sessionManager().onWorldJoined(worldKey, dimensionId);
        perception.sessionId = sessionId;
        perception.dimensionId = dimensionId;
        this.activeSession = sessionId;
        return sessionId;
    }

    SessionId switchDimension(DimensionId newDimension) {
        SessionId sessionId = runtime.sessionManager().onDimensionChanged(newDimension);
        perception.sessionId = sessionId;
        perception.dimensionId = newDimension;
        this.activeSession = sessionId;
        return sessionId;
    }

    StubPlugin registerSimplePlugin(String pluginId) {
        StubPlugin plugin = new StubPlugin(pluginId);
        runtime.pluginLifecycleHost().registerPlugin(plugin);
        runtime.actionSupportPolicy().registerPluginWhitelist(pluginId, request -> Optional.empty());
        return plugin;
    }

    TargetRef registerTarget(BlockPos3 pos, long instanceVersion, ResourceKey resourceKey) {
        TargetRef target = new TargetRef(activeSession, perception.dimensionId, pos, null, instanceVersion, resourceKey);
        perception.putTarget(target);
        perception.putAccess(target, AccessCapability.VIEW, true, "OK");
        perception.putAccess(target, AccessCapability.OPEN, true, "OK");
        perception.putAccess(target, AccessCapability.EXTRACT, true, "OK");
        perception.putAccess(target, AccessCapability.INSERT, true, "OK");
        perception.putAccess(target, AccessCapability.INTERACT, true, "OK");
        return target;
    }

    TargetTelemetrySnapshot freshTelemetry(
        TargetRef target,
        EvidenceValue<Boolean> active,
        EvidenceValue<Boolean> allowedToWork,
        EvidenceValue<Integer> progressTicks,
        Map<String, EvidenceValue<String>> attributes) {
        SnapshotStamp stamp = new SnapshotStamp(
            target.sessionId(),
            target.dimensionId(),
            TelemetrySource.WAILA_TELEMETRY,
            clock.monotonicNanos(),
            clock.clientTick(),
            1L);
        return new TargetTelemetrySnapshot(
            target,
            stamp,
            EvidenceValue.known(Boolean.TRUE),
            EvidenceValue.known(Boolean.TRUE),
            active,
            allowedToWork,
            EvidenceValue.known(Long.valueOf(1000L)),
            EvidenceValue.known(Long.valueOf(2000L)),
            progressTicks,
            EvidenceValue.notApplicable("idle"),
            attributes);
    }

    static ActionRequest atomicRequest(
        String actionId,
        TaskId taskId,
        TaskGeneration gen,
        String stepId,
        String pluginId,
        ActionKind kind,
        TargetRef target,
        AccessCapability capability,
        ContainerSessionId containerSession,
        EvidenceRequirement evidenceRequirement,
        Set<ResourceKey> resources,
        Map<String, String> params,
        long deadlineNanos) {
        return new ActionRequest(
            new ActionId(actionId),
            taskId,
            gen,
            new StepId(stepId),
            pluginId,
            kind,
            kind.requiredExecutionMode(),
            target,
            capability,
            containerSession,
            evidenceRequirement,
            resources,
            params,
            deadlineNanos);
    }

    static final class FakeClock implements RuntimeClock {

        private long monotonicNanos = 10_000_000_000L;
        private long epochMillis = 1_700_000_000_000L;
        private long clientTick = 100L;

        @Override
        public long monotonicNanos() {
            return monotonicNanos;
        }

        @Override
        public long epochMillis() {
            return epochMillis;
        }

        @Override
        public long clientTick() {
            return clientTick;
        }

        void advanceMs(long millis) {
            monotonicNanos += millis * 1_000_000L;
            epochMillis += millis;
            clientTick += Math.max(1L, millis / 50L);
        }

        void advanceNanos(long nanos) {
            monotonicNanos += nanos;
            epochMillis += nanos / 1_000_000L;
            clientTick++;
        }
    }

    static final class StubDiagnosticsSink implements DiagnosticsSink {

        final List<DiagnosticsEvent> events = new ArrayList<DiagnosticsEvent>();
        final Set<ActionId> activeReservations = new LinkedHashSet<ActionId>();
        final List<ActionId> releasedReservations = new ArrayList<>();
        final List<SessionId> openedWorldSessions = new ArrayList<SessionId>();
        final List<SessionId> closedWorldSessions = new ArrayList<SessionId>();
        final List<TaskId> openedTaskArchives = new ArrayList<TaskId>();
        final Map<TaskId, TaskState> closedTaskArchives = new LinkedHashMap<TaskId, TaskState>();

        DiagnosticsHealthSnapshot health = new DiagnosticsHealthSnapshot(
            DiagnosticsHealthState.HEALTHY,
            0,
            1024,
            0L,
            "");
        boolean allowReservations = true;
        boolean throwOnRecord;
        boolean throwOnArchiveClose;
        boolean throwOnProtection;
        final Map<TaskId, Boolean> protection = new LinkedHashMap<>();
        final Set<TaskId> protectedWhenClosed = new LinkedHashSet<>();

        @Override
        public void markTaskUnresolvedFault(TaskId id, boolean protect) {
            if (throwOnProtection) throw new IllegalStateException("unavailable");
            protection.put(id, protect);
        }

        @Override
        public void openWorldSession(SessionId sessionId, DimensionId dimensionId, long epochMillis) {
            openedWorldSessions.add(sessionId);
        }

        @Override
        public void closeWorldSession(SessionId sessionId, String reason, long epochMillis) {
            closedWorldSessions.add(sessionId);
        }

        @Override
        public void openTaskArchive(TaskId taskId, SessionId sessionId, String pluginId, String title, long epochMillis) {
            openedTaskArchives.add(taskId);
        }

        @Override
        public void closeTaskArchive(
            TaskId taskId,
            TaskState terminalState,
            String rootCauseCode,
            String summaryText,
            long epochMillis) {
            if (throwOnArchiveClose) {
                throw new IllegalStateException("Simulated archive write failure");
            }
            if (Boolean.TRUE.equals(protection.get(taskId))) protectedWhenClosed.add(taskId);
            closedTaskArchives.put(taskId, terminalState);
        }

        @Override
        public void record(DiagnosticsEvent event) {
            if (throwOnRecord) {
                throw new IllegalStateException("Simulated diagnostics sink failure");
            }
            events.add(event);
        }

        @Override
        public void submitSnapshot(FieldSnapshotRequest snapshot) {
            // No-op in runtime unit tests.
        }

        @Override
        public DiagnosticsHealthSnapshot health() {
            return health;
        }

        @Override
        public boolean reserveBudget(ActionId actionId, int estimatedEvents) {
            if (!allowReservations || !health.canAcceptNewActions()) {
                return false;
            }
            activeReservations.add(actionId);
            return true;
        }

        @Override
        public void releaseUnusedReservation(ActionId actionId) {
            releasedReservations.add(actionId);
            activeReservations.remove(actionId);
        }

        @Override
        public Optional<String> activeLogDirectoryPath() {
            return Optional.of("logs/gtnhflow/test-world");
        }

        @Override
        public Optional<String> taskArchiveDirectoryPath(TaskId taskId) {
            return Optional.of("logs/gtnhflow/sessions/" + taskId.value());
        }

        List<DiagnosticsEvent> gateRejectEvents() {
            List<DiagnosticsEvent> result = new ArrayList<DiagnosticsEvent>();
            for (DiagnosticsEvent event : events) {
                if (event.category() == DiagCategory.GATE_REJECT) {
                    result.add(event);
                }
            }
            return result;
        }

        List<DiagnosticsEvent> eventsOfCategory(DiagCategory category) {
            List<DiagnosticsEvent> result = new ArrayList<DiagnosticsEvent>();
            for (DiagnosticsEvent event : events) {
                if (event.category() == category) {
                    result.add(event);
                }
            }
            return result;
        }

        void clearEvents() {
            events.clear();
        }
    }

    static final class StubWorldPerception implements WorldPerception {

        SessionId sessionId;
        DimensionId dimensionId = OVERWORLD;
        BlockPos3 playerPos = new BlockPos3(0, 64, 0);
        final Map<String, TargetRef> targetsByPos = new LinkedHashMap<String, TargetRef>();
        final Map<String, ResourceKey> canonicalKeysByPos = new LinkedHashMap<String, ResourceKey>();
        final Map<String, TargetTelemetrySnapshot> telemetryByPos = new LinkedHashMap<String, TargetTelemetrySnapshot>();
        final Map<String, ContainerInventorySnapshot> inventoryByPos = new LinkedHashMap<String, ContainerInventorySnapshot>();
        final Map<String, SpatialAccessDecision> accessDecisions = new LinkedHashMap<String, SpatialAccessDecision>();
        final Set<BlockPos3> unloadedPositions = new LinkedHashSet<BlockPos3>();

        void putTarget(TargetRef target) {
            targetsByPos.put(posKey(target.dimensionId(), target.position()), target);
            canonicalKeysByPos.put(posKey(target.dimensionId(), target.position()), target.resourceKey());
        }

        void removeTarget(DimensionId dim, BlockPos3 pos) {
            targetsByPos.remove(posKey(dim, pos));
        }

        void putCanonicalResourceKey(DimensionId dim, BlockPos3 pos, ResourceKey canonical) {
            canonicalKeysByPos.put(posKey(dim, pos), canonical);
        }

        void putTelemetry(TargetTelemetrySnapshot snapshot) {
            telemetryByPos.put(posKey(snapshot.targetRef().dimensionId(), snapshot.targetRef().position()), snapshot);
        }

        void putInventory(ContainerInventorySnapshot snapshot) {
            inventoryByPos.put(posKey(snapshot.targetRef().dimensionId(), snapshot.targetRef().position()), snapshot);
        }

        void putAccess(TargetRef target, AccessCapability cap, boolean allowed, String reason) {
            accessDecisions.put(
                accessKey(target.dimensionId(), target.position(), cap),
                new SpatialAccessDecision(cap, allowed, reason, "test-rule"));
        }

        @Override
        public SessionId currentSessionId() {
            return sessionId;
        }

        @Override
        public DimensionId currentDimensionId() {
            return dimensionId;
        }

        @Override
        public Optional<BlockPos3> playerPosition() {
            return Optional.ofNullable(playerPos);
        }

        @Override
        public Optional<TargetRef> resolveTarget(DimensionId dim, BlockPos3 pos, String endpointId) {
            return Optional.ofNullable(targetsByPos.get(posKey(dim, pos)));
        }

        @Override
        public Optional<ResourceKey> canonicalResourceKey(DimensionId dim, BlockPos3 pos) {
            return Optional.ofNullable(canonicalKeysByPos.get(posKey(dim, pos)));
        }

        @Override
        public Optional<TargetTelemetrySnapshot> latestTelemetry(TargetRef targetRef) {
            return Optional.ofNullable(telemetryByPos.get(posKey(targetRef.dimensionId(), targetRef.position())));
        }

        @Override
        public Optional<ContainerInventorySnapshot> latestInventory(
            TargetRef targetRef,
            TelemetrySource minimumTrustSource) {
            ContainerInventorySnapshot snap =
                inventoryByPos.get(posKey(targetRef.dimensionId(), targetRef.position()));
            if (snap == null) {
                return Optional.empty();
            }
            if (snap.stamp().telemetrySource().ordinal() < minimumTrustSource.ordinal()) {
                return Optional.empty();
            }
            return Optional.of(snap);
        }

        @Override
        public List<ContainerInventorySnapshot> knownInventories(DimensionId dim) {
            return new ArrayList<ContainerInventorySnapshot>(inventoryByPos.values());
        }

        @Override
        public Optional<SparseTopologySnapshot> latestTopology(DimensionId dim, BlockPos3 center, int radius) {
            SnapshotStamp stamp = new SnapshotStamp(sessionId, dim, TelemetrySource.CLIENT_WORLD, 0L, 0L, 1L);
            return Optional.of(new SparseTopologySnapshot(
                stamp,
                center,
                center,
                Collections.<BlockPos3, BlockTopologyState>emptyMap(),
                unloadedPositions,
                false));
        }

        @Override
        public SpatialAccessDecision evaluateSpatialAccess(TargetRef targetRef, AccessCapability capability) {
            SpatialAccessDecision decision =
                accessDecisions.get(accessKey(targetRef.dimensionId(), targetRef.position(), capability));
            if (decision == null) {
                return new SpatialAccessDecision(capability, false, "DEFAULT_DENY", "default");
            }
            return decision;
        }

        @Override
        public boolean isAdapterAvailable(String adapterId) {
            return true;
        }

        private static String posKey(DimensionId dim, BlockPos3 pos) {
            return dim.value() + ":" + pos.x() + "," + pos.y() + "," + pos.z();
        }

        private static String accessKey(DimensionId dim, BlockPos3 pos, AccessCapability cap) {
            return posKey(dim, pos) + ":" + cap.name();
        }
    }

    static class StubMotorService implements MotorService {

        MotorReportListener listener;
        MotorPrecheckResult nextPrecheck = new MotorPrecheckResult(true, "OK", "", null);
        Runnable onPrecheckHook;
        Runnable onReleaseHook;
        ActionOutcomeState immediateAtomicState = ActionOutcomeState.CONFIRMED;
        ControlLeaseState immediateLeaseState = ControlLeaseState.ACTIVE;
        ContainerSessionId activeWindow;

        int precheckCalls;
        final List<ActionPermit> executedPermits = new ArrayList<ActionPermit>();
        final List<ControlLease> startedLeases = new ArrayList<ControlLease>();
        final List<String> releasedInputReasons = new ArrayList<String>();

        @Override
        public void setReportListener(MotorReportListener listener) {
            this.listener = listener;
        }

        @Override
        public MotorPrecheckResult evaluateFeasibility(ActionRequest request) {
            precheckCalls++;
            if (onPrecheckHook != null) {
                Runnable hook = onPrecheckHook;
                onPrecheckHook = null;
                hook.run();
            }
            return nextPrecheck;
        }

        @Override
        public MotorExecutionReport executeAtomic(ActionPermit permit) {
            executedPermits.add(permit);
            return new MotorExecutionReport(
                permit.actionId(),
                immediateAtomicState,
                immediateAtomicState == ActionOutcomeState.CONFIRMED ? "OK" : immediateAtomicState.name(),
                "stub-atomic",
                immediateAtomicState == ActionOutcomeState.CONFIRMED ? 1L : 0L,
                permit.containerSessionId().orElse(null),
                Collections.<SlotSnapshot>emptyList(),
                Collections.<SlotSnapshot>emptyList(),
                Collections.singleton(permit.targetRef().resourceKey()),
                false,
                permit.issuedAtMonotonicNanos());
        }

        @Override
        public ControlLeaseReport startOrContinueLease(ControlLease lease) {
            startedLeases.add(lease);
            return new ControlLeaseReport(
                lease.leaseId(),
                lease.taskId(),
                lease.generation(),
                lease.actionKind(),
                immediateLeaseState,
                immediateLeaseState == ControlLeaseState.ACTIVE ? "ACTIVE" : immediateLeaseState.name(),
                "stub-lease",
                new BlockPos3(0, 64, 0),
                new BlockPos3(1, 64, 0),
                new BlockPos3(1, 64, 0),
                Integer.valueOf(0),
                null,
                lease.issuedAtMonotonicNanos());
        }

        @Override
        public void onClientTick(long nowMonotonicNanos) {
            // Driven explicitly by tests.
        }

        @Override
        public void releaseAllSimulatedInputs(String reason) {
            releasedInputReasons.add(reason);
            if (onReleaseHook != null) {
                Runnable hook = onReleaseHook;
                onReleaseHook = null;
                hook.run();
            }
        }

        @Override
        public Optional<ContainerSessionId> activeContainerSession() {
            return Optional.ofNullable(activeWindow);
        }
    }

    static final class StubActiveProbePort implements ActiveProbePort {

        ProbeCompletionListener listener;
        ProbeQuotaDecision quotaDecision = new ProbeQuotaDecision(true, true, false, "OK", "", null);
        ActionOutcomeState dispatchState = ActionOutcomeState.PENDING;
        Runnable onDispatchHook;
        int tickCount;

        final List<ActionPermit> dispatchedProbes = new ArrayList<ActionPermit>();
        final List<SessionId> invalidatedForSessions = new ArrayList<SessionId>();

        @Override
        public void setCompletionListener(ProbeCompletionListener listener) {
            this.listener = listener;
        }

        @Override
        public ProbeQuotaDecision evaluateProbeQuota(TargetRef targetRef, long nowMonotonicNanos) {
            return quotaDecision;
        }

        @Override
        public ProbeDispatchResult dispatchProbe(ActionPermit permit) {
            dispatchedProbes.add(permit);
            if (onDispatchHook != null) {
                Runnable hook = onDispatchHook;
                onDispatchHook = null;
                hook.run();
            }
            return new ProbeDispatchResult(
                permit.actionId(),
                dispatchState,
                dispatchState == ActionOutcomeState.PENDING ? "PENDING" : dispatchState.name(),
                "stub-probe",
                permit.issuedAtMonotonicNanos());
        }

        @Override
        public void onClientTick(long nowMonotonicNanos) {
            tickCount++;
        }

        @Override
        public void invalidateForSessionChange(SessionId newSessionId, DimensionId newDimensionId) {
            invalidatedForSessions.add(newSessionId);
        }
    }

    static final class StubUiSlotRegistry implements UiSlotRegistry {

        final Map<UiEntryKey, UiSlotRegistration> entries = new LinkedHashMap<UiEntryKey, UiSlotRegistration>();

        @Override
        public void register(UiSlotRegistration registration) {
            if (entries.containsKey(registration.key())) {
                throw new IllegalStateException("Duplicate UI entry: " + registration.key());
            }
            entries.put(registration.key(), registration);
        }

        @Override
        public boolean unregister(UiEntryKey key) {
            return entries.remove(key) != null;
        }

        @Override
        public void unregisterAllForPlugin(String pluginId) {
            List<UiEntryKey> toRemove = new ArrayList<UiEntryKey>();
            for (UiEntryKey key : entries.keySet()) {
                if (key.pluginId().equals(pluginId)) {
                    toRemove.add(key);
                }
            }
            for (UiEntryKey key : toRemove) {
                entries.remove(key);
            }
        }

        @Override
        public List<UiSlotRegistration> entries(UiSlotKind slotKind) {
            List<UiSlotRegistration> list = new ArrayList<UiSlotRegistration>();
            for (UiSlotRegistration reg : entries.values()) {
                if (reg.slotKind() == slotKind) {
                    list.add(reg);
                }
            }
            return list;
        }
    }

    static final class StubUiKit implements UiKit {

        I18nService i18n;
        final UiThemeTokens tokens = new UiThemeTokens(
            "test-theme",
            Collections.singletonMap("surface", Integer.valueOf(0xFF202020)),
            1.0f,
            4,
            8,
            1,
            120);

        @Override
        public UiThemeTokens themeTokens() {
            return tokens;
        }

        @Override
        public I18nService i18n() {
            return i18n;
        }
    }

    static final class StubPlugin implements FlowPlugin {

        private final String pluginId;
        FlowPluginContext capturedContext;
        int enableCount;
        int disableCount;

        StubPlugin(String pluginId) {
            this.pluginId = pluginId;
        }

        @Override
        public String pluginId() {
            return pluginId;
        }

        @Override
        public String displayNameKey() {
            return "plugin." + pluginId;
        }

        @Override
        public void onEnable(FlowPluginContext context) {
            this.capturedContext = context;
            this.enableCount++;
        }

        @Override
        public void onDisable() {
            this.disableCount++;
        }
    }

    interface ActionSupplier {

        Optional<ActionRequest> next(TaskExecutionView view);
    }

    static class ScriptedTask implements FlowTask {

        private final TaskId taskId;
        private final String pluginId;
        private final Set<ResourceKey> declaredResources;
        private final List<GateCheck> gateChecks;
        private final ActionSupplier supplier;

        ScriptedTask(
            TaskId taskId,
            String pluginId,
            Set<ResourceKey> declaredResources,
            List<GateCheck> gateChecks,
            ActionSupplier supplier) {
            this.taskId = taskId;
            this.pluginId = pluginId;
            this.declaredResources = declaredResources == null
                ? Collections.<ResourceKey>emptySet()
                : declaredResources;
            this.gateChecks = gateChecks == null ? Collections.<GateCheck>emptyList() : gateChecks;
            this.supplier = supplier;
        }

        @Override
        public TaskId taskId() {
            return taskId;
        }

        @Override
        public String pluginId() {
            return pluginId;
        }

        @Override
        public String title() {
            return "Task " + taskId.value();
        }

        @Override
        public Set<ResourceKey> declaredResources() {
            return declaredResources;
        }

        @Override
        public List<GateCheck> gateChecks() {
            return gateChecks;
        }

        @Override
        public Optional<ActionRequest> nextAction(TaskExecutionView view) {
            return supplier.next(view);
        }
    }
}
