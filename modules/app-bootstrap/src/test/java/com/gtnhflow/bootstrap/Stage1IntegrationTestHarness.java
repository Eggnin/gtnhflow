package com.gtnhflow.bootstrap;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnhflow.api.internal.motor.ControlLeaseReport;
import com.gtnhflow.api.internal.motor.ControlLeaseState;
import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.internal.motor.MotorPrecheckResult;
import com.gtnhflow.api.internal.motor.MotorReportListener;
import com.gtnhflow.api.internal.motor.MotorService;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.permit.ControlLease;
import com.gtnhflow.api.internal.probe.ActiveProbePort;
import com.gtnhflow.api.internal.probe.ProbeCompletionListener;
import com.gtnhflow.api.internal.probe.ProbeDispatchResult;
import com.gtnhflow.api.internal.probe.ProbeQuotaDecision;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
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
import com.gtnhflow.api.publicapi.ui.UiEntryKey;
import com.gtnhflow.api.publicapi.ui.UiKit;
import com.gtnhflow.api.publicapi.ui.UiSlotKind;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistration;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistry;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsClock;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.diagnostics.DiagnosticsFileSystem;
import com.gtnhflow.platform.diagnostics.DiagnosticsHealthListener;
import com.gtnhflow.platform.diagnostics.NioDiagnosticsFileSystem;
import com.gtnhflow.platform.runtime.PlatformRuntime;
import com.gtnhflow.platform.runtime.RuntimeClock;
import com.gtnhflow.platform.runtime.RuntimeConfig;

/**
 * Shared Stage 1 end-to-end test harness wiring a real {@link PlatformRuntime} with a real
 * {@link BlackBoxDiagnosticsSink} writing to a temporary archive directory.
 */
final class Stage1IntegrationTestHarness implements AutoCloseable {

    static final WorldKey DEFAULT_WORLD = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "stage1-world", "tester");
    static final DimensionId OVERWORLD = new DimensionId(0);
    static final DimensionId NETHER = new DimensionId(-1);
    static final String DEFAULT_PLUGIN_ID = "stage1-sample-plugin";

    final SharedClock clock = new SharedClock();
    final FaultInjectingFileSystem fileSystem = new FaultInjectingFileSystem(new NioDiagnosticsFileSystem());
    final BlackBoxDiagnosticsSink diagnostics;
    final StubWorldPerception perception = new StubWorldPerception();
    final StubMotorService motor = new StubMotorService();
    final StubActiveProbePort probePort = new StubActiveProbePort();
    final StubUiSlotRegistry uiSlots = new StubUiSlotRegistry();
    final StubUiKit uiKit = new StubUiKit();
    final PlatformRuntime runtime;

    SessionId activeSession;

    Stage1IntegrationTestHarness(Path logRoot, DiagnosticsConfig diagnosticsConfig, RuntimeConfig runtimeConfig,
        DiagnosticsHealthListener healthListener, boolean registerDefaultPlugin,
        boolean alsoAddDiagnosticsAsSessionListener) {
        DiagnosticsConfig effectiveDiagConfig = diagnosticsConfig != null ? diagnosticsConfig
            : DiagnosticsConfig.defaults(logRoot);
        RuntimeConfig effectiveRuntimeConfig = runtimeConfig != null ? runtimeConfig : RuntimeConfig.defaults();

        this.diagnostics = new BlackBoxDiagnosticsSink(
            effectiveDiagConfig,
            fileSystem,
            clock,
            healthListener != null ? healthListener : DiagnosticsHealthListener.noop());

        this.runtime = new PlatformRuntime(
            clock,
            effectiveRuntimeConfig,
            perception,
            motor,
            probePort,
            diagnostics,
            uiSlots,
            uiKit,
            null);
        this.uiKit.i18n = runtime.i18nService();

        if (alsoAddDiagnosticsAsSessionListener) {
            // Mirrors app-bootstrap wiring where BlackBoxDiagnosticsSink is both DiagnosticsSink
            // and SessionLifecycleListener (must never double-open world session directories).
            runtime.sessionManager()
                .addListener(diagnostics);
        }

        if (registerDefaultPlugin) {
            runtime.pluginLifecycleHost()
                .registerPlugin(new MinimalPlugin(DEFAULT_PLUGIN_ID));
            runtime.actionSupportPolicy()
                .registerPluginWhitelist(DEFAULT_PLUGIN_ID, request -> Optional.empty());
        }
    }

    SessionId joinWorld(WorldKey worldKey, DimensionId dim) {
        SessionId id = runtime.sessionManager()
            .onWorldJoined(worldKey, dim);
        perception.sessionId = id;
        perception.dimensionId = dim;
        this.activeSession = id;
        return id;
    }

    SessionId switchDimension(DimensionId dim) {
        SessionId id = runtime.sessionManager()
            .onDimensionChanged(dim);
        perception.sessionId = id;
        perception.dimensionId = dim;
        this.activeSession = id;
        return id;
    }

    TargetRef registerAuthorizedTarget(BlockPos3 pos, long instanceVersion, ResourceKey resourceKey) {
        TargetRef target = new TargetRef(
            activeSession,
            perception.dimensionId,
            pos,
            null,
            instanceVersion,
            resourceKey);
        perception.putTarget(target);
        for (AccessCapability cap : AccessCapability.values()) {
            perception.putAccess(target, cap, true, "OK");
        }
        return target;
    }

    TargetTelemetrySnapshot freshTelemetry(TargetRef target, boolean allowedToWork) {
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
            EvidenceValue.known(Boolean.TRUE),
            EvidenceValue.known(Boolean.valueOf(allowedToWork)),
            EvidenceValue.known(Long.valueOf(1024L)),
            EvidenceValue.known(Long.valueOf(2048L)),
            EvidenceValue.notApplicable("idle"),
            EvidenceValue.notApplicable("idle"),
            Collections.<String, EvidenceValue<String>>emptyMap());
    }

    static ActionRequest request(String actionId, TaskId taskId, TaskGeneration generation, String stepId,
        String pluginId, ActionKind kind, TargetRef target, AccessCapability capability,
        EvidenceRequirement evidenceRequirement, Map<String, String> params) {
        return new ActionRequest(
            new ActionId(actionId),
            taskId,
            generation,
            new StepId(stepId),
            pluginId,
            kind,
            kind.requiredExecutionMode(),
            target,
            capability,
            null,
            evidenceRequirement,
            Collections.singleton(target.resourceKey()),
            params,
            0L);
    }

    static List<Path> listSubdirectories(Path parent) throws IOException {
        if (!Files.isDirectory(parent)) {
            return Collections.emptyList();
        }
        List<Path> dirs = new ArrayList<Path>();
        try (Stream<Path> stream = Files.list(parent)) {
            stream.filter(Files::isDirectory)
                .sorted()
                .forEach(dirs::add);
        }
        return dirs;
    }

    static List<JsonObject> readJsonLines(Path jsonl) throws IOException {
        List<String> lines = Files.readAllLines(jsonl, StandardCharsets.UTF_8);
        List<JsonObject> objects = new ArrayList<JsonObject>(lines.size());
        JsonParser parser = new JsonParser();
        for (String line : lines) {
            if (!line.trim()
                .isEmpty()) {
                objects.add(
                    parser.parse(line)
                        .getAsJsonObject());
            }
        }
        return objects;
    }

    static String readUtf8(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    @Override
    public void close() {
        diagnostics.close();
    }

    interface ActionSupplier {

        Optional<ActionRequest> next(TaskExecutionView view);
    }

    static final class ScriptedTask implements FlowTask {

        private final TaskId taskId;
        private final String pluginId;
        private final String title;
        private final Set<ResourceKey> resources;
        private final List<GateCheck> gateChecks;
        private final ActionSupplier supplier;

        ScriptedTask(TaskId taskId, String pluginId, String title, Set<ResourceKey> resources,
            ActionSupplier supplier) {
            this.taskId = taskId;
            this.pluginId = pluginId;
            this.title = title;
            this.resources = resources == null ? Collections.<ResourceKey>emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<ResourceKey>(resources));
            this.gateChecks = Collections.emptyList();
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
            return title;
        }

        @Override
        public Set<ResourceKey> declaredResources() {
            return resources;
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

    static final class MinimalPlugin implements FlowPlugin {

        private final String pluginId;

        FlowPluginContext context;

        MinimalPlugin(String pluginId) {
            this.pluginId = pluginId;
        }

        @Override
        public String pluginId() {
            return pluginId;
        }

        @Override
        public String displayNameKey() {
            return "plugin." + pluginId + ".name";
        }

        @Override
        public void onEnable(FlowPluginContext context) {
            this.context = context;
        }

        @Override
        public void onDisable() {
            context = null;
        }
    }

    static final class SharedClock implements RuntimeClock, DiagnosticsClock {

        private final AtomicLong epochMillis = new AtomicLong(1_766_536_000_000L);
        private final AtomicLong monotonicNanos = new AtomicLong(10_000_000_000L);
        private final AtomicLong clientTick = new AtomicLong(100L);

        @Override
        public long monotonicNanos() {
            return monotonicNanos.get();
        }

        @Override
        public long epochMillis() {
            return epochMillis.get();
        }

        @Override
        public long clientTick() {
            return clientTick.get();
        }

        void advanceMs(long millis) {
            epochMillis.addAndGet(millis);
            monotonicNanos.addAndGet(millis * 1_000_000L);
            clientTick.addAndGet(Math.max(1L, millis / 50L));
        }
    }

    static final class FaultInjectingFileSystem implements DiagnosticsFileSystem {

        private final DiagnosticsFileSystem delegate;
        private final AtomicBoolean failWrites = new AtomicBoolean(false);

        FaultInjectingFileSystem(DiagnosticsFileSystem delegate) {
            this.delegate = delegate;
        }

        void setFailWrites(boolean fail) {
            failWrites.set(fail);
        }

        @Override
        public void createDirectories(Path directory) throws IOException {
            if (failWrites.get()) {
                throw new IOException("Injected disk failure during createDirectories");
            }
            delegate.createDirectories(directory);
        }

        @Override
        public OutputStream openAppend(Path file) throws IOException {
            if (failWrites.get()) {
                throw new IOException("Injected disk failure during openAppend");
            }
            return delegate.openAppend(file);
        }

        @Override
        public void writeBytes(Path file, byte[] content) throws IOException {
            if (failWrites.get()) {
                throw new IOException("Injected disk failure during writeBytes");
            }
            delegate.writeBytes(file, content);
        }

        @Override
        public byte[] readBytes(Path file) throws IOException {
            return delegate.readBytes(file);
        }

        @Override
        public boolean exists(Path path) {
            return delegate.exists(path);
        }

        @Override
        public boolean isDirectory(Path path) {
            return delegate.isDirectory(path);
        }

        @Override
        public List<Path> listDirectories(Path parent) throws IOException {
            return delegate.listDirectories(parent);
        }

        @Override
        public long directorySizeBytes(Path directory) throws IOException {
            return delegate.directorySizeBytes(directory);
        }

        @Override
        public void deleteRecursively(Path directory) throws IOException {
            delegate.deleteRecursively(directory);
        }
    }

    static final class StubWorldPerception implements WorldPerception {

        SessionId sessionId;
        DimensionId dimensionId = OVERWORLD;
        BlockPos3 playerPos = new BlockPos3(0, 64, 0);
        boolean adaptersAvailable = true;

        final Map<String, TargetRef> targetsByPos = new LinkedHashMap<String, TargetRef>();
        final Map<String, ResourceKey> canonicalKeysByPos = new LinkedHashMap<String, ResourceKey>();
        final Map<String, TargetTelemetrySnapshot> telemetryByPos = new LinkedHashMap<String, TargetTelemetrySnapshot>();
        final Map<String, SpatialAccessDecision> accessDecisions = new LinkedHashMap<String, SpatialAccessDecision>();

        void putTarget(TargetRef target) {
            String key = posKey(target.dimensionId(), target.position());
            targetsByPos.put(key, target);
            canonicalKeysByPos.put(key, target.resourceKey());
        }

        void putTelemetry(TargetTelemetrySnapshot snapshot) {
            telemetryByPos.put(
                posKey(
                    snapshot.targetRef()
                        .dimensionId(),
                    snapshot.targetRef()
                        .position()),
                snapshot);
        }

        void putAccess(TargetRef target, AccessCapability cap, boolean allowed, String reason) {
            accessDecisions.put(
                posKey(target.dimensionId(), target.position()) + ":" + cap.name(),
                new SpatialAccessDecision(cap, allowed, reason, "stage1-rule"));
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
        public Optional<ContainerInventorySnapshot> latestInventory(TargetRef targetRef,
            TelemetrySource minimumTrustSource) {
            return Optional.empty();
        }

        @Override
        public List<ContainerInventorySnapshot> knownInventories(DimensionId dim) {
            return Collections.emptyList();
        }

        @Override
        public Optional<SparseTopologySnapshot> latestTopology(DimensionId dim, BlockPos3 center, int radius) {
            SnapshotStamp stamp = new SnapshotStamp(sessionId, dim, TelemetrySource.CLIENT_WORLD, 0L, 0L, 1L);
            return Optional.of(
                new SparseTopologySnapshot(
                    stamp,
                    center,
                    center,
                    Collections.<BlockPos3, BlockTopologyState>emptyMap(),
                    Collections.<BlockPos3>emptySet(),
                    false));
        }

        @Override
        public SpatialAccessDecision evaluateSpatialAccess(TargetRef targetRef, AccessCapability capability) {
            SpatialAccessDecision decision = accessDecisions
                .get(posKey(targetRef.dimensionId(), targetRef.position()) + ":" + capability.name());
            return decision != null ? decision
                : new SpatialAccessDecision(capability, false, "DEFAULT_DENY", "default");
        }

        @Override
        public boolean isAdapterAvailable(String adapterId) {
            return adaptersAvailable;
        }

        private static String posKey(DimensionId dim, BlockPos3 pos) {
            return dim.value() + ":" + pos.x() + "," + pos.y() + "," + pos.z();
        }
    }

    static final class StubMotorService implements MotorService {

        MotorReportListener listener;
        ActionOutcomeState immediateAtomicState = ActionOutcomeState.CONFIRMED;
        ControlLeaseState immediateLeaseState = ControlLeaseState.ACTIVE;

        final List<ActionPermit> executedPermits = new ArrayList<ActionPermit>();
        final List<ControlLease> startedLeases = new ArrayList<ControlLease>();
        final List<String> releasedInputReasons = new ArrayList<String>();

        @Override
        public void setReportListener(MotorReportListener listener) {
            this.listener = listener;
        }

        @Override
        public MotorPrecheckResult evaluateFeasibility(ActionRequest request) {
            return new MotorPrecheckResult(true, "OK", "", null);
        }

        @Override
        public MotorExecutionReport executeAtomic(ActionPermit permit) {
            executedPermits.add(permit);
            return new MotorExecutionReport(
                permit.actionId(),
                immediateAtomicState,
                immediateAtomicState == ActionOutcomeState.CONFIRMED ? "OK" : immediateAtomicState.name(),
                "stage1-motor",
                immediateAtomicState == ActionOutcomeState.CONFIRMED ? 1L : 0L,
                permit.containerSessionId()
                    .orElse(null),
                Collections.<SlotSnapshot>emptyList(),
                Collections.<SlotSnapshot>emptyList(),
                Collections.singleton(
                    permit.targetRef()
                        .resourceKey()),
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
                "stage1-lease",
                new BlockPos3(0, 64, 0),
                lease.targetRef()
                    .position(),
                lease.targetRef()
                    .position(),
                Integer.valueOf(0),
                null,
                lease.issuedAtMonotonicNanos());
        }

        @Override
        public void onClientTick(long nowMonotonicNanos) {
            // Driven deterministically by tests.
        }

        @Override
        public void releaseAllSimulatedInputs(String reason) {
            releasedInputReasons.add(reason);
        }

        @Override
        public Optional<ContainerSessionId> activeContainerSession() {
            return Optional.empty();
        }
    }

    static final class StubActiveProbePort implements ActiveProbePort {

        ProbeCompletionListener listener;
        ProbeQuotaDecision quotaDecision = new ProbeQuotaDecision(true, true, false, "OK", "", null);
        ActionOutcomeState dispatchState = ActionOutcomeState.CONFIRMED;
        Runnable onDispatchHook;

        final List<ActionPermit> dispatchedProbes = new ArrayList<ActionPermit>();
        final List<SessionId> invalidatedSessions = new ArrayList<SessionId>();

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
                dispatchState.name(),
                "stage1-probe",
                permit.issuedAtMonotonicNanos());
        }

        @Override
        public void onClientTick(long nowMonotonicNanos) {
            // Driven deterministically by tests.
        }

        @Override
        public void invalidateForSessionChange(SessionId newSessionId, DimensionId newDimensionId) {
            invalidatedSessions.add(newSessionId);
        }
    }

    static final class StubUiSlotRegistry implements UiSlotRegistry {

        final Map<UiEntryKey, UiSlotRegistration> entries = new LinkedHashMap<UiEntryKey, UiSlotRegistration>();

        @Override
        public void register(UiSlotRegistration registration) {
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
                if (key.pluginId()
                    .equals(pluginId)) {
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
            "stage1-theme",
            Collections.singletonMap("surface", Integer.valueOf(0xFF1E1E24)),
            1.0f,
            4,
            8,
            1,
            150);

        @Override
        public UiThemeTokens themeTokens() {
            return tokens;
        }

        @Override
        public I18nService i18n() {
            return i18n;
        }
    }
}
