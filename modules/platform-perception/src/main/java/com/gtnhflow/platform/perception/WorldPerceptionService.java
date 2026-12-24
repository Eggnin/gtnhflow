package com.gtnhflow.platform.perception;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

import com.gtnhflow.api.internal.hook.TelemetryHookDecision;
import com.gtnhflow.api.internal.hook.TelemetryPacketHook;
import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;
import com.gtnhflow.api.internal.permit.ActionPermit;
import com.gtnhflow.api.internal.probe.ActiveProbePort;
import com.gtnhflow.api.internal.probe.ProbeCompletionListener;
import com.gtnhflow.api.internal.probe.ProbeDispatchResult;
import com.gtnhflow.api.internal.probe.ProbeQuotaDecision;
import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.HotbarState;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ConservativeStockSummary;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.perception.SpatialAccessDecision;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;
import com.gtnhflow.api.publicapi.service.SessionLifecycleListener;

/**
 * Production facade for {@code platform-perception} implementing {@link WorldPerception},
 * {@link ActiveProbePort}, {@link TelemetryPacketHook}, and {@link SessionLifecycleListener}.
 *
 * <p>Coordinates tiered evidence caching, physical container canonicalization (double chests,
 * trapped chests, AE2 networks), single-flight serial WAILA probing, loaded-chunk sparse topology,
 * and deny-wins / default-deny granular spatial authorization.
 */
public final class WorldPerceptionService
    implements WorldPerception, ActiveProbePort, TelemetryPacketHook, SessionLifecycleListener {

    private final PerceptionConfig config;
    private final PerceptionClock clock;
    private final WorldProbeAccess worldAccess;
    private final ConfigService configService;
    private final DiagnosticsSink diagnosticsSink;

    private final PhysicalContainerResolver containerResolver;
    private final EvidenceTierStore evidenceStore;
    private final WailaActiveProbeController probeController;
    private final SparseTopologyCache topologyCache;
    private final SpatialAccessEvaluator spatialAccessEvaluator;

    private SpatialAccessPolicy activeSpatialPolicy = SpatialAccessPolicy.empty();
    private final java.util.Set<String> reportedAdapters = new java.util.HashSet<String>();
    private long eventSequence;
    private ContainerSessionId syncedWindow;
    private final HeldStorage held = new HeldStorage();
    private ContainerInventorySnapshot auxiliaryWindow;
    private OptionalInt emptyDestination = OptionalInt.empty();
    private java.util.function.Predicate<TargetRef> temporaryView = ref -> false;
    private java.util.function.Predicate<TargetRef> temporaryWithdrawal = ref -> false;
    private java.util.function.Predicate<TargetRef> temporaryWindow = ref -> false;

    public void bindWindowAccess(java.util.function.Predicate<TargetRef> allowed) {
        temporaryWindow = Objects.requireNonNull(allowed);
    }

    private boolean singleWindow(TargetRef ref) {
        return ref != null && !ref.endpointId().isPresent() && "machine".equals(ref.resourceKey().namespace())
            && resolveTarget(ref.dimensionId(), ref.position(), null).filter(ref::equals).isPresent()
            && worldAccess.inspectBlock(ref.dimensionId(), ref.position())
                .filter(info -> info.category() == PhysicalBlockInfo.ContainerCategory.GT_SINGLEBLOCK).isPresent();
    }

    public boolean mayGrantLocalWindow(TargetRef ref) {
        if (activeSpatialPolicy.isParseDegradedFailClosed() || !singleWindow(ref)) return false;
        for (AccessCapability capability : new AccessCapability[] {
            AccessCapability.VIEW, AccessCapability.OPEN, AccessCapability.INSERT, AccessCapability.EXTRACT }) {
            if (!spatialAccessEvaluator.evaluate(activeSpatialPolicy, ref, capability, cell -> true).allowed()) return false;
        }
        return true;
    }

    public void bindWithdrawalAccess(java.util.function.Predicate<TargetRef> allowed) {
        temporaryWithdrawal = Objects.requireNonNull(allowed);
    }
    private java.util.function.Predicate<BlockPos3> hasViewPosition = pos -> false;
    private java.util.function.BiConsumer<TargetRef, Boolean> changeView;

    /** Host-only wiring. Neither the mutation callback nor the grant set is in WorldPerception. */
    public void bindStorageViews(java.util.function.Predicate<TargetRef> contains,
        java.util.function.BiConsumer<TargetRef, Boolean> change, java.util.function.Predicate<BlockPos3> hasPosition) {
        temporaryView = Objects.requireNonNull(contains);
        changeView = Objects.requireNonNull(change);
        hasViewPosition = Objects.requireNonNull(hasPosition);
    }

    public String changeStorageView(TargetRef ref, boolean allow) {
        if (changeView == null || ref == null || ref.endpointId().isPresent()
            || !resolveTarget(ref.dimensionId(), ref.position(), null).filter(ref::equals).isPresent()) {
            return "目标已变化或卸载，请重新选择";
        }
        if (!allow) {
            changeView.accept(ref, false);
            return canView(ref) ? "已撤销临时查看，原有区域授权仍有效" : "已撤销本次查看";
        }
        PhysicalBlockInfo info = worldAccess.inspectBlock(ref.dimensionId(), ref.position()).orElse(null);
        if (info == null) return "目标未加载";
        switch (info.category()) {
            case NORMAL_CHEST:
            case TRAPPED_CHEST:
            case DIRECT_STORAGE:
            case LOCAL_CHEST:
                break;
            case AE2_TERMINAL:
                if (!isAdapterAvailable("ae2_terminal_inventory")) {
                    return "终端库存读取不可用，请检查模组版本与感知诊断";
                }
                break;
            default:
                return "未识别独立存储或缺少安全的只读接口";
        }
        SpatialAccessDecision decision = spatialAccessEvaluator.evaluate(activeSpatialPolicy, ref,
            AccessCapability.VIEW, cell -> true);
        if (!decision.allowed()) return "查看受区域或目标规则限制";
        changeView.accept(ref, true);
        if (info.category() == PhysicalBlockInfo.ContainerCategory.AE2_TERMINAL) {
            return canView(ref) ? "本次已允许查看，请打开此终端以读取库存估算" : "未能授权此终端";
        }
        return canView(ref) ? "本次已允许查看，等待客户端同步" : "已授权此半箱，请另选另一半授权";
    }

    /** The command host supplies the player gesture. Check policy before the runtime records it. */
    public boolean mayGrantLocalWithdrawal(TargetRef ref) {
        if (ref == null || activeSpatialPolicy.isParseDegradedFailClosed()) return false;
        StoragePort port = storagePort(ref).orElse(null);
        if (port == null) return false;
        if (port.kind() == StoragePort.Kind.LOCAL_CHEST && !isAdapterAvailable("iron_chest_window")) return false;
        for (AccessCapability capability : new AccessCapability[] {
            AccessCapability.VIEW, AccessCapability.OPEN, AccessCapability.EXTRACT, AccessCapability.INSERT }) {
            if (capability == AccessCapability.INSERT && port.kind() != StoragePort.Kind.LOCAL_CHEST
                && port.kind() != StoragePort.Kind.COVER && port.kind() != StoragePort.Kind.CHEST
                && port.kind() != StoragePort.Kind.TANK_WINDOW && port.kind() != StoragePort.Kind.OUTPUT) continue;
            SpatialAccessDecision decision = port.kind() == StoragePort.Kind.HANDHELD
                ? spatialAccessEvaluator.evaluateHeld(activeSpatialPolicy, ref.dimensionId(), playerPosition().orElse(null), capability)
                : spatialAccessEvaluator.evaluate(activeSpatialPolicy, ref, capability, cell -> true);
            if (!decision.allowed()) return false;
        }
        return true;
    }

    public WorldPerceptionService(
        PerceptionConfig config,
        PerceptionClock clock,
        WorldProbeAccess worldAccess,
        ConfigService configService,
        DiagnosticsSink diagnosticsSink) {
        this.config = Objects.requireNonNull(config, "config");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.worldAccess = Objects.requireNonNull(worldAccess, "worldAccess");
        this.configService = configService;
        this.diagnosticsSink = diagnosticsSink;

        this.containerResolver = new PhysicalContainerResolver(worldAccess);
        this.evidenceStore = new EvidenceTierStore(clock, worldAccess, containerResolver);
        this.probeController = new WailaActiveProbeController(
            config,
            clock,
            worldAccess,
            evidenceStore,
            diagnosticsSink);
        this.topologyCache = new SparseTopologyCache(config, clock, worldAccess);
        this.spatialAccessEvaluator = new SpatialAccessEvaluator(containerResolver);
    }

    // -------------------------------------------------------------------------
    //  SessionLifecycleListener
    // -------------------------------------------------------------------------

    @Override
    public void onSessionStarted(SessionId sessionId, DimensionId dimensionId, long epochMillis) {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(dimensionId, "dimensionId");
        invalidateForSessionChange(sessionId, dimensionId);
    }

    @Override
    public void onSessionInvalidated(SessionId previousSessionId, String reason, long epochMillis) {
        if (Objects.equals(previousSessionId, currentSessionId())) {
            invalidateForSessionChange(null, null);
        }
    }

    // -------------------------------------------------------------------------
    //  WorldPerception (Read-only Public Contract)
    // -------------------------------------------------------------------------

    @Override
    public SessionId currentSessionId() {
        return evidenceStore.currentSessionId();
    }

    @Override
    public DimensionId currentDimensionId() {
        return evidenceStore.currentDimensionId();
    }

    @Override
    public Optional<BlockPos3> playerPosition() {
        return worldAccess.playerPosition();
    }

    @Override
    public Optional<TargetRef> resolveTarget(DimensionId dimensionId, BlockPos3 position, String endpointId) {
        if ("held".equals(endpointId)) return heldStorageTarget().filter(t ->
            t.dimensionId().equals(dimensionId) && t.position().equals(position));
        return evidenceStore.resolveTarget(dimensionId, position, endpointId);
    }

    @Override public Optional<CarrierFill> selectedCarrier(FluidKey fluid) {
        return currentSessionId() == null ? Optional.empty() : worldAccess.selectedCarrier(fluid);
    }

    @Override public Optional<CarrierFill> carrierAt(FluidKey fluid, int slot) {
        return currentSessionId() == null ? Optional.empty() : worldAccess.carrierAt(fluid,slot);
    }

    @Override public Optional<TargetRef> heldStorageTarget() {
        return held.resolve(worldAccess, currentSessionId(), currentDimensionId());
    }

    @Override public Optional<HotbarState> hotbar() {
        return currentSessionId() == null ? Optional.empty() : worldAccess.hotbar();
    }

    private boolean current(TargetRef target) {
        return HeldStorage.isHeld(target) ? heldStorageTarget().filter(target::equals).isPresent()
            : evidenceStore.isCurrent(target);
    }

    @Override public Optional<StoragePort> storagePort(TargetRef target) {
        if (target == null || !current(target)) return Optional.empty();
        if (HeldStorage.isHeld(target)) return Optional.of(new StoragePort(StoragePort.Kind.HANDHELD, null));
        if (!target.endpointId().isPresent()) {
            switch (target.resourceKey().namespace()) {
                case "container.chest": case "container.trapped_chest":
                case "container.double_chest": case "container.double_trapped_chest":
                    return Optional.of(new StoragePort(StoragePort.Kind.CHEST, null));
                case "container.local_chest":
                    return Optional.of(new StoragePort(StoragePort.Kind.LOCAL_CHEST, null));
                default: break;
            }
        }
        return worldAccess.storagePort(target.dimensionId(), target.position(), target.endpointId().orElse(null));
    }

    public Optional<ContainerInventorySnapshot> sampleDirectStorage(BlockPos3 position) {
        if (currentSessionId() == null) return Optional.empty();
        TargetRef target = resolveTarget(currentDimensionId(), position, null).filter(this::canView).orElse(null);
        if (target == null) return Optional.empty();
        worldAccess.sampleDirectStorage(this, position);
        return latestInventory(target, TelemetrySource.CLIENT_WORLD)
            .filter(snapshot -> snapshot.stamp().telemetrySource() == TelemetrySource.CLIENT_WORLD);
    }

    @Override
    public Optional<ResourceKey> canonicalResourceKey(DimensionId dimensionId, BlockPos3 position) {
        return evidenceStore.canonicalResourceKey(dimensionId, position);
    }

    @Override
    public Optional<TargetTelemetrySnapshot> latestTelemetry(TargetRef targetRef) {
        if (HeldStorage.isHeld(targetRef)) return Optional.empty();
        return evidenceStore.latestTelemetry(targetRef);
    }

    @Override
    public Optional<ContainerInventorySnapshot> latestInventory(
        TargetRef targetRef,
        TelemetrySource minimumTrustSource) {
        if (minimumTrustSource == TelemetrySource.CONTAINER_SYNC && auxiliaryWindow != null
            && auxiliaryWindow.targetRef().equals(targetRef) && current(targetRef) && canView(targetRef)) {
            return Optional.of(auxiliaryWindow);
        }
        if (HeldStorage.isHeld(targetRef)) {
            return canView(targetRef) && EvidenceTierStore.meetsMinimumInventoryTrust(TelemetrySource.CLIENT_WORLD,
                minimumTrustSource) ? held.display() : Optional.empty();
        }
        return canView(targetRef) ? evidenceStore.latestInventory(targetRef, minimumTrustSource)
            .filter(snapshot -> canView(snapshot.targetRef())) : Optional.empty();
    }

    /** Reject ungranted coordinates before resolving and tracking a live tile. */
    public boolean maySampleInventory(DimensionId dimension, BlockPos3 pos, String endpoint) {
        if (hasViewPosition.test(pos)) {
            return resolveTarget(dimension, pos, endpoint).filter(this::canView).isPresent();
        }
        for (SpatialAccessRule rule : activeSpatialPolicy.rules()) {
            if (rule.effect() == SpatialAccessRule.RuleEffect.ALLOW && rule.matches(dimension, pos, endpoint)
                && rule.capabilities().contains(AccessCapability.VIEW)) {
                return resolveTarget(dimension, pos, endpoint).filter(this::canView).isPresent();
            }
        }
        return false;
    }

    private boolean canView(TargetRef target) {
        return evaluateSpatialAccess(target, AccessCapability.VIEW).allowed();
    }

    @Override
    public List<ContainerInventorySnapshot> knownInventories(DimensionId dimensionId) {
        return withPortable(evidenceStore.knownInventories(dimensionId, this::canView), dimensionId);
    }

    private List<ContainerInventorySnapshot> withPortable(List<ContainerInventorySnapshot> base, DimensionId dim) {
        ContainerInventorySnapshot mobile = held.display().filter(s -> dim.equals(s.targetRef().dimensionId())
            && canView(s.targetRef())).orElse(null);
        if (mobile == null) return base;
        List<ContainerInventorySnapshot> result = new ArrayList<>(base);
        result.add(mobile);
        return Collections.unmodifiableList(result);
    }

    /**
     * Read-only host query for a requested amount in the current dimension. Each result is an
     * alternative, never a batch. Filter access before merging physical aliases so a view-only
     * entrance cannot hide a usable one. The caller still needs a supported protocol and G01-G07.
     */
    @Override
    public List<StorageWithdrawalRequest> windowWithdrawalCandidates(ItemKey item, long quantity, long maxAgeMs) {
        Objects.requireNonNull(item, "item");
        if (quantity <= 0 || maxAgeMs <= 0) {
            throw new IllegalArgumentException("需要正数的取物数量和库存有效期");
        }
        DimensionId dimension = currentDimensionId();
        if (dimension == null) return Collections.emptyList();
        List<ContainerInventorySnapshot> inventories = evidenceStore.knownInventories(dimension, target ->
            canView(target) && evaluateSpatialAccess(target, AccessCapability.OPEN).allowed()
                && evaluateSpatialAccess(target, AccessCapability.EXTRACT).allowed());
        long now = clock.monotonicNanos();
        List<StorageWithdrawalRequest> matches = new ArrayList<>();
        for (ContainerInventorySnapshot source : withPortable(inventories, dimension)) {
            if (!evaluateSpatialAccess(source.targetRef(), AccessCapability.EXTRACT).allowed()
                || !evaluateSpatialAccess(source.targetRef(), AccessCapability.OPEN).allowed()) continue;
            StorageWithdrawalRequest request = new StorageWithdrawalRequest(source.targetRef(), source.stamp(), item, quantity);
            if (!request.matchesSelection(source, now, maxAgeMs)) continue;
            if (source.slotOrderTrusted()) {
                if (source.itemSlots().stream().anyMatch(slot -> !slot.isKnown())) continue;
                if (!"container.local_chest".equals(source.targetRef().resourceKey().namespace())
                    && !request.uniqueWholeStackSlot(source, now, maxAgeMs).isPresent()) continue;
            }
            matches.add(request);
        }
        return Collections.unmodifiableList(matches);
    }

    @Override
    public Optional<SparseTopologySnapshot> latestTopology(DimensionId dimensionId, BlockPos3 center, int radius) {
        if (currentSessionId() == null || !currentDimensionId().equals(dimensionId)) {
            return Optional.empty();
        }
        Optional<SparseTopologySnapshot> snapshotOpt =
            topologyCache.latestTopology(currentSessionId(), dimensionId, center, radius);
        if (snapshotOpt.isPresent() && snapshotOpt.get().degradedPartial()
            && snapshotOpt.get().stamp().clientTick() == clock.clientTick()) {
            Map<String, String> details = new LinkedHashMap<String, String>();
            details.put("center", center.toString());
            details.put("radius", String.valueOf(radius));
            details.put("budgetNanos", String.valueOf(config.topologySoftBudgetNanos()));
            recordPerceptionEvent(
                DiagSeverity.WARN,
                "TOPOLOGY_SOFT_BUDGET_DEGRADED",
                "拓扑采样超过软预算，仅发布已确认范围，后续帧继续采集",
                details);
        }
        return snapshotOpt;
    }

    @Override
    public SpatialAccessDecision evaluateSpatialAccess(TargetRef targetRef, AccessCapability capability) {
        if (!targetRef.sessionId().equals(currentSessionId()) || !targetRef.dimensionId().equals(currentDimensionId())) {
            return new SpatialAccessDecision(capability, false, "SESSION_STALE", "session");
        }
        if (HeldStorage.isHeld(targetRef)) {
            boolean allowed = !activeSpatialPolicy.isParseDegradedFailClosed() && current(targetRef)
                && temporaryWithdrawal.test(targetRef) && (capability == AccessCapability.VIEW
                    || capability == AccessCapability.OPEN || capability == AccessCapability.EXTRACT);
            return allowed ? spatialAccessEvaluator.evaluateHeld(activeSpatialPolicy, currentDimensionId(),
                playerPosition().orElse(null), capability)
                : new SpatialAccessDecision(capability, false, "DEFAULT_DENY", "held");
        }
        return spatialAccessEvaluator.evaluate(activeSpatialPolicy, targetRef, capability, cell -> {
            if (!hasViewPosition.test(cell)) return false;
            TargetRef live = resolveTarget(targetRef.dimensionId(), cell, targetRef.endpointId().orElse(null)).orElse(null);
            if (live == null || (cell.equals(targetRef.position()) && !live.equals(targetRef))) return false;
            if (capability == AccessCapability.VIEW) return temporaryView.test(live);
            if (temporaryWindow.test(live) && singleWindow(live)) {
                return canView(live) && (capability == AccessCapability.OPEN || capability == AccessCapability.SELECT_HOTBAR || capability == AccessCapability.INSERT
                    || capability == AccessCapability.EXTRACT);
            }
            if (capability == AccessCapability.INTERACT || !temporaryWithdrawal.test(live)) return false;
            StoragePort port = storagePort(live).orElse(null);
            if (port == null || !canView(live)) return false;
            return capability == AccessCapability.OPEN || capability == AccessCapability.EXTRACT
                || capability == AccessCapability.INSERT && (port.kind() == StoragePort.Kind.LOCAL_CHEST
                    || port.kind() == StoragePort.Kind.CHEST || port.kind() == StoragePort.Kind.COVER
                    || port.kind() == StoragePort.Kind.TANK_WINDOW || port.kind() == StoragePort.Kind.OUTPUT);
        });
    }

    @Override
    public boolean isAdapterAvailable(String adapterId) {
        if (adapterId == null || adapterId.trim().isEmpty()) {
            return false;
        }
        return worldAccess.isAdapterAvailable(adapterId.trim());
    }

    // -------------------------------------------------------------------------
    //  ActiveProbePort & TelemetryPacketHook
    // -------------------------------------------------------------------------

    @Override
    public void setCompletionListener(ProbeCompletionListener listener) {
        probeController.setCompletionListener(listener);
    }

    @Override
    public ProbeQuotaDecision evaluateProbeQuota(TargetRef targetRef, long nowMonotonicNanos) {
        return probeController.evaluateProbeQuota(targetRef, nowMonotonicNanos);
    }

    @Override
    public ProbeDispatchResult dispatchProbe(ActionPermit permit) {
        return probeController.dispatchProbe(permit);
    }

    @Override
    public void onClientTick(long nowMonotonicNanos) {
        probeController.onClientTick(nowMonotonicNanos);
        if (currentSessionId() != null) {
            worldAccess.syncClientVisibleInventories(this);
            for (String id : worldAccess.adapterIds()) {
                if (!worldAccess.isAdapterAvailable(id) && reportedAdapters.add(id)) {
                    reportAdapterDegradation(id, "ADAPTER_UNAVAILABLE",
                        worldAccess.adapterUnavailableReason(id).orElse("适配器不可用"));
                }
            }
        }
    }

    @Override
    public void invalidateForSessionChange(SessionId newSessionId, DimensionId newDimensionId) {
        // Both the runtime probe port and the lifecycle listener may report the same transition.
        if (Objects.equals(currentSessionId(), newSessionId) && Objects.equals(currentDimensionId(), newDimensionId)) {
            return;
        }
        reportedAdapters.clear();
        held.clear();
        notifyWindowInvalidated();
        // A SessionId carries no world profile. Wait for the new profile's explicit binding.
        activeSpatialPolicy = SpatialAccessPolicy.empty();
        if (newSessionId != null && newDimensionId != null) {
            evidenceStore.onSessionStarted(newSessionId, newDimensionId);
        } else {
            evidenceStore.onSessionInvalidated(currentSessionId());
        }
        topologyCache.invalidateForSessionChange();
        probeController.invalidateForSessionChange(newSessionId, newDimensionId);
        worldAccess.discardInventorySamples();
    }

    @Override
    public TelemetryHookDecision onTelemetryPacketReceived(TelemetryPacketPayload payload) {
        return probeController.onTelemetryPacketReceived(payload);
    }

    // -------------------------------------------------------------------------
    //  Main-Thread Ingestion, Policy & World Mutation Entry Points
    // -------------------------------------------------------------------------

    public void setSpatialAccessPolicy(SpatialAccessPolicy policy) {
        this.activeSpatialPolicy = policy == null ? SpatialAccessPolicy.empty() : policy;
        if (this.activeSpatialPolicy.isParseDegradedFailClosed()) {
            Map<String, String> details = new LinkedHashMap<String, String>();
            details.put("error", this.activeSpatialPolicy.policyErrorDetail());
            recordPerceptionEvent(
                DiagSeverity.WARN,
                "SPATIAL_POLICY_PARSE_ERROR",
                "空间权限配置无效，已拒绝访问",
                details);
        }
    }

    public void reloadSpatialPolicyFromConfig(WorldKey worldKey) {
        if (configService == null || worldKey == null || currentSessionId() == null) {
            this.activeSpatialPolicy = SpatialAccessPolicy.empty();
            return;
        }
        try {
            ConfigSnapshot snapshot = configService.read(
                ConfigScope.WORLD_PROFILE,
                worldKey,
                SpatialAccessPolicyCodec.CONFIG_NAMESPACE);
            if (snapshot == null || snapshot.scope() != ConfigScope.WORLD_PROFILE
                || !worldKey.equals(snapshot.worldKey().orElse(null))
                || !SpatialAccessPolicyCodec.CONFIG_NAMESPACE.equals(snapshot.namespace())
                || snapshot.formatVersion() != configService.currentFormatVersion(SpatialAccessPolicyCodec.CONFIG_NAMESPACE)) {
                setSpatialAccessPolicy(SpatialAccessPolicy.failClosed("世界档案或配置格式不匹配"));
                return;
            }
            setSpatialAccessPolicy(SpatialAccessPolicyCodec.decode(snapshot));
        } catch (RuntimeException ex) {
            setSpatialAccessPolicy(
                SpatialAccessPolicy.failClosed(
                    ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage()));
        }
    }

    public void ingestFindItHints(DimensionId dimensionId, ItemKey queriedItem, List<BlockPos3> candidatePositions) {
        evidenceStore.recordFindItHints(dimensionId, queriedItem, candidatePositions, clock.monotonicNanos());
    }

    public List<FindItHintRecord> findItHintsFor(DimensionId dimensionId, ItemKey queriedItem) {
        return evidenceStore.findItHintsFor(dimensionId, queriedItem);
    }

    public Optional<ContainerInventorySnapshot> ingestHoloInventoryCache(
        DimensionId dimensionId,
        BlockPos3 position,
        List<SlotSnapshot> itemSlots,
        List<FluidSlotSnapshot> fluidSlots) {
        return evidenceStore.recordHoloInventoryCache(
            dimensionId,
            position,
            itemSlots,
            fluidSlots,
            clock.monotonicNanos());
    }

    public Optional<ContainerInventorySnapshot> ingestClientWorldInventory(
        DimensionId dimensionId,
        BlockPos3 position,
        String endpointId,
        List<SlotSnapshot> itemSlots,
        List<FluidSlotSnapshot> fluidSlots) {
        return evidenceStore.recordClientWorldInventory(
            dimensionId,
            position,
            endpointId,
            itemSlots,
            fluidSlots,
            clock.monotonicNanos());
    }

    /** Recheck the selected instance and VIEW after decoding an already visible client window. */
    public Optional<ContainerInventorySnapshot> ingestVisibleInventory(
        TargetRef target, List<SlotSnapshot> items, List<FluidSlotSnapshot> fluids) {
        if (!current(target) || !canView(target)) return Optional.empty();
        if (HeldStorage.isHeld(target)) return held.update(target, stamp(TelemetrySource.CLIENT_WORLD), items, fluids);
        return ingestClientWorldInventory(target.dimensionId(), target.position(),
            target.endpointId().orElse(null), items, fluids);
    }

    public Optional<ContainerInventorySnapshot> ingestAuthoritativeContainerSync(
        TargetRef targetRef,
        List<SlotSnapshot> itemSlots,
        List<FluidSlotSnapshot> fluidSlots) {
        syncedWindow = null;
        emptyDestination = OptionalInt.empty();
        return evidenceStore.recordAuthoritativeContainerSync(
            targetRef,
            itemSlots,
            fluidSlots,
            clock.monotonicNanos());
    }

    /** Delivered only by the verified motor path. Never expose the player's full inventory. */
    public void ingestVerifiedWindow(ContainerSessionId window, List<SlotSnapshot> contents,
        List<SlotSnapshot> backpack) {
        notifyWindowInvalidated();
        if (backpack.size() != 36 || !canView(window.targetRef()) || !current(window.targetRef())) return;
        boolean[] empty = new boolean[36];
        boolean[] seen = new boolean[36];
        for (SlotSnapshot slot : backpack) {
            int index = slot.slotIndex();
            if (index >= 36 || seen[index] || !slot.isKnown() || slot.presence() == SlotPresence.ZERO_QUANTITY) return;
            seen[index] = true;
            empty[index] = slot.presence() == SlotPresence.EMPTY;
        }
        StoragePort.Kind kind = storagePort(window.targetRef()).map(StoragePort::kind).orElse(null);
        if (kind == StoragePort.Kind.TERMINAL || kind == StoragePort.Kind.HANDHELD
            || kind == StoragePort.Kind.OUTPUT || kind == StoragePort.Kind.TANK_WINDOW) {
            // Physical machine slots and the contents of a network or bulk store are different records.
            auxiliaryWindow = new ContainerInventorySnapshot(window.targetRef(), stamp(TelemetrySource.CONTAINER_SYNC),
                true, contents, Collections.emptyList());
        } else {
            if (!ingestAuthoritativeContainerSync(window.targetRef(), contents, Collections.emptyList()).isPresent()) return;
            ingestClientWorldInventory(window.targetRef().dimensionId(), window.targetRef().position(),
                window.targetRef().endpointId().orElse(null), contents, Collections.emptyList());
        }
        syncedWindow = window;
        for (int index = 9; index < 36; index++) {
            if (empty[index]) {
                emptyDestination = OptionalInt.of(index);
                break;
            }
        }
    }

    @Override
    public OptionalInt emptyBackpackSlot(ContainerSessionId window) {
        return syncedWindow != null && syncedWindow.equals(window) && canView(window.targetRef())
            && current(window.targetRef()) ? emptyDestination : OptionalInt.empty();
    }

    @Override public int cursorStackLimit(ContainerSessionId window, ItemKey item) {
        return syncedWindow != null && syncedWindow.equals(window) && canView(window.targetRef())
            && current(window.targetRef()) ? worldAccess.cursorStackLimit(item) : 0;
    }

    private SnapshotStamp stamp(TelemetrySource source) {
        return new SnapshotStamp(currentSessionId(), currentDimensionId(), source, clock.monotonicNanos(),
            clock.clientTick(), evidenceStore.nextSnapshotVersion());
    }

    /** Call on the client thread on close, replacement or loss of window ownership. */
    public void notifyWindowInvalidated() {
        auxiliaryWindow = null;
        syncedWindow = null;
        emptyDestination = OptionalInt.empty();
        evidenceStore.invalidateContainerSync();
    }

    public void ingestClientWorldTelemetry(TargetTelemetrySnapshot snapshot) {
        evidenceStore.recordClientWorldTelemetry(snapshot);
    }

    @Override
    public ConservativeStockSummary summarizeConservativeStock(
        DimensionId dimensionId,
        TelemetrySource minimumTrustSource,
        long maxFreshnessMs) {
        ConservativeStockSummary base = evidenceStore.summarizeConservativeStock(
            dimensionId,
            minimumTrustSource,
            maxFreshnessMs,
            clock.monotonicNanos(), this::canView);
        return held.display().filter(s -> dimensionId.equals(s.targetRef().dimensionId()) && canView(s.targetRef())
            && EvidenceTierStore.meetsMinimumInventoryTrust(s.stamp().telemetrySource(), minimumTrustSource)
            && (maxFreshnessMs <= 0 || s.stamp().freshnessMs(clock.monotonicNanos()) <= maxFreshnessMs))
            .map(s -> HeldStorage.include(base, s)).orElse(base);
    }

    public void notifyBlockChanged(DimensionId dimensionId, BlockPos3 position) {
        evidenceStore.invalidatePosition(dimensionId, position);
        topologyCache.invalidateOnWorldMutation();
    }

    public void notifyChunkUnloaded(DimensionId dimensionId, int chunkX, int chunkZ) {
        evidenceStore.invalidateChunk(dimensionId, chunkX, chunkZ);
        topologyCache.invalidateOnWorldMutation();
    }

    public boolean hasInFlightProbe() {
        return probeController.hasInFlightProbe();
    }

    public boolean isInProbeDiscardWindow() {
        return probeController.isInDiscardWindow(clock.monotonicNanos());
    }

    public void reportAdapterDegradation(String adapterId, String reasonCode, String detail) {
        Map<String, String> details = new LinkedHashMap<String, String>();
        details.put("adapterId", adapterId == null ? "" : adapterId);
        details.put("detail", detail == null ? "" : detail);
        recordPerceptionEvent(
            DiagSeverity.WARN,
            reasonCode == null || reasonCode.trim().isEmpty() ? "ADAPTER_UNAVAILABLE" : reasonCode,
            "已停用不可用的感知适配器 " + adapterId,
            details);
    }

    private void recordPerceptionEvent(
        DiagSeverity severity,
        String reasonCode,
        String message,
        Map<String, String> details) {
        if (diagnosticsSink == null) {
            return;
        }
        try {
            long seq = ++eventSequence;
            DiagnosticsEvent.Builder builder = DiagnosticsEvent.builder(
                "perception-svc-" + seq,
                "platform-perception",
                DiagCategory.PERCEPTION_EVENT,
                severity)
                .sequenceNumber(seq)
                .epochMillis(clock.epochMillis())
                .monotonicNanos(clock.monotonicNanos())
                .clientTick(clock.clientTick())
                .reasonCode(reasonCode)
                .message(message)
                .details(details);
            SessionId sessionId = currentSessionId();
            DimensionId dimensionId = currentDimensionId();
            if (sessionId != null) {
                builder.sessionId(sessionId);
            }
            if (dimensionId != null) {
                builder.dimensionId(dimensionId);
            }
            diagnosticsSink.record(builder.build());
        } catch (RuntimeException ignored) {
            // Diagnostics failure must never destabilize perception.
        }
    }
}
