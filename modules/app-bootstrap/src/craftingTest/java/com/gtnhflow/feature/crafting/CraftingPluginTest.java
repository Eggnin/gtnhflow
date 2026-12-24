package com.gtnhflow.feature.crafting;

import static com.gtnhflow.api.publicapi.action.ActionOutcomeState.CONFIRMED;
import static com.gtnhflow.api.publicapi.action.ActionOutcomeState.NOT_SENT;
import static com.gtnhflow.api.publicapi.action.ActionOutcomeState.PENDING;
import static com.gtnhflow.api.publicapi.action.ActionOutcomeState.REJECTED;
import static com.gtnhflow.api.publicapi.action.ActionOutcomeState.UNKNOWN;
import static java.util.Collections.emptyList;
import static java.util.Collections.emptyMap;
import static java.util.Collections.emptySet;
import static java.util.Collections.singleton;
import static java.util.Collections.singletonList;
import static java.util.Collections.singletonMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsReporter;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateCheckContext;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ConservativeStockSummary;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.perception.SpatialAccessDecision;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.I18nService;
import com.gtnhflow.api.publicapi.task.FlowPluginContext;
import com.gtnhflow.api.publicapi.task.FlowTask;
import com.gtnhflow.api.publicapi.task.TaskExecutionView;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.api.publicapi.task.WithdrawalService;
import com.gtnhflow.api.publicapi.ui.UiKit;
import com.gtnhflow.api.publicapi.ui.UiSlotRegistry;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan;
import com.gtnhflow.feature.crafting.core.planner.CraftingPlanner;
import com.gtnhflow.feature.crafting.core.planner.Material;
import com.gtnhflow.feature.crafting.core.planner.Recipe;
import com.gtnhflow.feature.crafting.core.planner.RoutePolicy;
import com.gtnhflow.platform.runtime.withdrawal.RuntimeWithdrawals;

class CraftingPluginTest {

    private final FakeHost host = new FakeHost();
    private final ItemKey iron = new ItemKey("test:iron", 4, new NbtDigest("hash", "payload"));
    private final Material plate = Material.item(new ItemKey("test:plate", 0));
    private final Recipe.Requirement press = new Recipe.Requirement("press", 32, 0, false);
    private final RoutePolicy policy = new RoutePolicy(
        singletonList(press),
        emptySet(),
        emptyMap(),
        emptySet(),
        emptyMap(),
        emptyMap());
    private final Recipe recipe = new Recipe(
        "press.plate",
        plate,
        1,
        singletonList(Recipe.Input.consume(Material.item(iron), 2)),
        press,
        20,
        false,
        true);
    private final CraftingPlugin plugin = new CraftingPlugin(new CraftingPlanner(singletonList(recipe)), 500);
    private final TargetRef box = target("container.chest");
    private ContainerSessionId window;

    private TargetRef target(String namespace) {
        return new TargetRef(
            host.session,
            host.dim,
            new BlockPos3(1, 2, 3),
            null,
            5,
            new ResourceKey(namespace, host.dim, "1,2,3"));
    }

    @BeforeEach
    void enable() {
        plugin.onEnable(host);
        sync(1, 1, 6);
    }

    private void sync(long version, int slot, int count) {
        host.now += 1000;
        host.stock = new ContainerInventorySnapshot(
            box,
            new SnapshotStamp(host.session, host.dim, TelemetrySource.CONTAINER_SYNC, host.now, 5, version),
            true,
            singletonList(SlotSnapshot.occupied(slot, iron, count)),
            emptyList());
        host.total = count;
    }

    private CraftPlan preview() {
        return plugin.preview(plate, 3, policy, 100, host.now);
    }

    private ActionRequest next() {
        host.request = host.task.nextAction(host)
            .get();
        assertFalse(
            plugin.rejectionReason(host.request)
                .isPresent());
        assertTrue(
            host.task.gateChecks()
                .get(0)
                .evaluate(host)
                .isAllowed());
        return host.request;
    }

    private void receipt(ActionOutcomeState state, long units, ContainerSessionId session) {
        host.outcome = new ActionOutcome(
            host.request.actionId(),
            state,
            "TEST",
            "",
            units,
            singleton(box.resourceKey()),
            host.now,
            session);
    }

    private void start() {
        host.stock = new ContainerInventorySnapshot(
            box,
            new SnapshotStamp(host.session, host.dim, TelemetrySource.HOLO_CACHE, host.now, 2, 1),
            false,
            host.stock.itemSlots(),
            emptyList());
        CraftPlan plan = preview();
        assertEquals(CraftPlan.Status.ESTIMATE, plan.root.status);
        assertNull(host.task);
        plugin.submitPreparation(plan, host.now);
        assertEquals(ActionKind.MOVE_TO_TARGET, next().actionKind());
        receipt(CONFIRMED, 0, null);
        assertEquals(ActionKind.OPEN_CONTAINER, next().actionKind());
        window = new ContainerSessionId(host.task.taskId(), box, 5, 1);
    }

    private ActionRequest click() {
        start();
        receipt(CONFIRMED, 0, window);
        sync(2, 17, 6);
        return next();
    }

    @Test
    void neverCountsAliasesTwice() {
        host.extra.add(host.stock);
        host.extra.add(
            new ContainerInventorySnapshot(
                target("container"),
                host.stock.stamp(),
                true,
                host.stock.itemSlots(),
                emptyList()));
        host.total = 100;
        CraftPlan result = plugin.preview(plate, 5, policy, 100, host.now);
        assertEquals(singletonMap(Material.item(iron), 4L), result.missing);
        assertTrue(host.codes.contains("UNSUPPORTED_CONTAINER"));
        assertTrue(host.codes.contains("DUPLICATE_RESOURCE"));
        assertTrue(host.codes.contains("PLAN_SHORTAGE"));
        assertThrows(IllegalStateException.class, () -> plugin.submitPreparation(result, host.now));
        assertNull(host.task);
    }

    @Test
    void conflictingAliasesAreExcludedRatherThanTakingFirstOrLargest() {
        host.extra.add(
            new ContainerInventorySnapshot(
                box,
                host.stock.stamp(),
                true,
                singletonList(SlotSnapshot.occupied(1, iron, 5)),
                emptyList()));
        CraftPlan plan = preview();
        assertFalse(plan.ready());
        assertTrue(plan.reservations.isEmpty());
        assertTrue(host.codes.contains("CONFLICTING_STOCK"));
    }

    @Test
    void displayCacheCanSelectOnlyTheTargetAndNeverThePhysicalSlot() {
        host.stock = new ContainerInventorySnapshot(
            box,
            new SnapshotStamp(host.session, host.dim, TelemetrySource.HOLO_CACHE, host.now, 2, 1),
            false,
            host.stock.itemSlots(),
            emptyList());
        CraftPlan estimate = preview();
        assertEquals(CraftPlan.Status.ESTIMATE, estimate.root.status);
        assertFalse(estimate.ready());
        plugin.submitPreparation(estimate, host.now);
        assertEquals(ActionKind.MOVE_TO_TARGET, next().actionKind());
        receipt(CONFIRMED, 0, null);
        assertFalse(
            next().parameters()
                .containsKey("sourceSlot"));
        receipt(CONFIRMED, 0, new ContainerSessionId(host.task.taskId(), box, 5, 1));
        sync(2, 17, 6);
        ActionRequest transfer = next();
        assertEquals(
            "17",
            transfer.parameters()
                .get("sourceSlot"));
        assertEquals(
            TelemetrySource.CONTAINER_SYNC,
            transfer.evidenceRequirement()
                .minimumInventoryTrustSource()
                .get());
    }

    @Test
    void displayOnlyCannotConfirmOrReplaceTheWindowSync() {
        host.stock = new ContainerInventorySnapshot(
            box,
            new SnapshotStamp(host.session, host.dim, TelemetrySource.HOLO_CACHE, host.now, 2, 1),
            false,
            host.stock.itemSlots(),
            emptyList());
        plugin.submitPreparation(preview(), host.now);
        next();
        receipt(CONFIRMED, 0, null);
        next();
        receipt(CONFIRMED, 0, new ContainerSessionId(host.task.taskId(), box, 5, 1));
        assertThrows(IllegalStateException.class, () -> host.task.nextAction(host));
    }

    @Test
    void futureExpiredOrUnknownSlotsCannotSupply() {
        sync(2, 0, 6);
        host.now--;
        assertFalse(preview().ready());
        host.now += 600_000_000L;
        assertFalse(preview().ready());
        sync(3, 0, 6);
        host.stock = new ContainerInventorySnapshot(
            box,
            host.stock.stamp(),
            true,
            java.util.Arrays.asList(SlotSnapshot.occupied(0, iron, 6), SlotSnapshot.unknown(1)),
            emptyList());
        assertFalse(preview().ready());
    }

    @Test
    void viewingStockDoesNotAuthorizeOpeningForExtraction() {
        CraftPlan plan = preview();
        host.canExtract = false;
        assertThrows(IllegalStateException.class, () -> plugin.submitPreparation(plan, host.now));
        assertTrue(host.codes.contains("ACCESS_DENIED"));
        assertNull(host.task);
    }

    @Test
    void revokingExtractionBeforeG05PreventsOpening() {
        start();
        host.canExtract = false;
        assertFalse(
            host.task.gateChecks()
                .get(0)
                .evaluate(host)
                .isAllowed());
    }

    @Test
    void stockDropBeforeSubmissionBlocksAndRecordsReason() {
        CraftPlan plan = preview();
        sync(2, 0, 5);
        assertThrows(IllegalStateException.class, () -> plugin.submitPreparation(plan, host.now));
        assertTrue(host.codes.contains("STOCK_CHANGED"));
        assertNull(host.task);
    }

    @Test
    void cannotOpenOverAnExistingSyncOrUseStaleSelectionAcrossReloadOrSession() {
        sync(2, 0, 7);
        CraftPlan plan = preview();
        assertTrue(plan.ready());
        assertThrows(IllegalStateException.class, () -> plugin.submitPreparation(plan, host.now));
        sync(3, 0, 6);
        CraftPlan old = preview();
        plugin.onDisable();
        plugin.onEnable(host);
        assertThrows(IllegalStateException.class, () -> plugin.submitPreparation(old, host.now));
        CraftPlan latest = preview();
        host.session = new SessionId("reconnected");
        assertThrows(IllegalStateException.class, () -> plugin.submitPreparation(latest, host.now));
        assertNull(host.task);
    }

    @Test
    void openOneVerifiedTransferThenCloseIsOnlyPreparation() {
        ActionRequest click = click();
        assertEquals(ActionKind.CONTAINER_CLICK, click.actionKind());
        assertEquals(
            "PICKUP_TO_CURSOR",
            click.parameters()
                .get("operationDirection"));
        assertEquals(
            "17",
            click.parameters()
                .get("sourceSlot"));
        assertEquals(
            "6",
            click.parameters()
                .get("expectedDeltaUnits"));
        assertEquals(
            "4",
            click.parameters()
                .get("expectedItemMeta"));
        assertEquals(
            "payload",
            click.parameters()
                .get("expectedItemNbtPayload"));
        assertEquals(
            window,
            click.containerSessionId()
                .get());
        receipt(CONFIRMED, 6, window);
        sync(3, 17, 1);
        ActionRequest place = next();
        assertEquals(
            "PLACE_FROM_CURSOR",
            place.parameters()
                .get("operationDirection"));
        assertEquals(
            "9",
            place.parameters()
                .get("targetSlot"));
        receipt(CONFIRMED, 6, window);
        sync(4, 17, 1);
        ActionRequest close = next();
        assertEquals(ActionKind.CLOSE_CONTAINER, close.actionKind());
        assertEquals(host.generation, close.generation());
        assertNotEquals(click.actionId(), close.actionId());
        receipt(CONFIRMED, 0, null);
        assertFalse(
            host.task.nextAction(host)
                .isPresent());
        assertFalse(
            host.task.nextAction(host)
                .isPresent());
    }

    @Test
    void checksTheLatestSyncAgainAtG05() {
        click();
        GateCheck rule = host.task.gateChecks()
            .get(0);
        sync(3, 18, 6);
        GateDecision decision = rule.evaluate(host);
        assertFalse(decision.isAllowed());
        assertEquals(GateId.G05, decision.decidedAtGate());
    }

    @Test
    void cannotClickThePreOpenSnapshot() {
        start();
        receipt(CONFIRMED, 0, window);
        assertThrows(IllegalStateException.class, () -> host.task.nextAction(host));
        assertFalse(
            host.task.nextAction(host)
                .isPresent());
    }

    @Test
    void noReplayOnUnknownRejectedOrNotSent() {
        for (ActionOutcomeState state : new ActionOutcomeState[] { UNKNOWN, REJECTED, NOT_SENT }) {
            CraftingPluginTest scenario = new CraftingPluginTest();
            scenario.enable();
            scenario.click();
            scenario.receipt(state, 0, null);
            assertFalse(
                scenario.host.task.nextAction(scenario.host)
                    .isPresent());
            assertFalse(
                scenario.host.task.nextAction(scenario.host)
                    .isPresent());
        }
    }

    @Test
    void prematurePendingCallbackCannotAdvance() {
        click();
        receipt(PENDING, 0, null);
        assertThrows(IllegalStateException.class, () -> host.task.nextAction(host));
        assertFalse(
            host.task.nextAction(host)
                .isPresent());
    }

    @Test
    void partialOrMismatchedReceiptNeverReissuesClick() {
        click();
        receipt(CONFIRMED, 5, window);
        assertThrows(IllegalStateException.class, () -> host.task.nextAction(host));
        assertFalse(
            host.task.nextAction(host)
                .isPresent());
    }

    @Test
    void differentWindowSequenceIsNotConfirmation() {
        click();
        receipt(CONFIRMED, 6, new ContainerSessionId(host.task.taskId(), box, 5, 2));
        assertThrows(IllegalStateException.class, () -> host.task.nextAction(host));
    }

    @Test
    void g02RejectsUnrecognizedTargetEvenWithValidTransferParameters() {
        ActionRequest click = click();
        ActionRequest other = new ActionRequest(
            click.actionId(),
            click.taskId(),
            click.generation(),
            click.stepId(),
            click.pluginId(),
            click.actionKind(),
            click.executionMode(),
            target("container"),
            click.requiredCapability(),
            window,
            click.evidenceRequirement(),
            emptySet(),
            click.parameters(),
            0);
        assertEquals(
            "UNSUPPORTED_CONTAINER",
            plugin.rejectionReason(other)
                .get());
    }

    /** A recording public-contract fixture. It never issues a permit or simulates a live server. */
    static class FakeHost
        implements FlowPluginContext, TaskKernel, WorldPerception, TaskExecutionView, GateCheckContext {

        SessionId session = new SessionId("first");
        final DimensionId dim = new DimensionId(0);
        TaskGeneration generation = TaskGeneration.INITIAL;
        long now = 1000;
        long total;
        boolean canExtract = true;
        ContainerInventorySnapshot stock;
        final List<ContainerInventorySnapshot> extra = new ArrayList<>();
        final List<String> codes = new ArrayList<>();
        ActionRequest request;
        FlowTask task;
        ActionOutcome outcome;

        public WithdrawalService withdrawals() {
            return new RuntimeWithdrawals("feature-crafting", this);
        }

        public Optional<StoragePort> storagePort(TargetRef target) {
            return target.resourceKey()
                .namespace()
                .equals("container.chest") ? Optional.of(new StoragePort(StoragePort.Kind.CHEST, null))
                    : Optional.empty();
        }

        public List<StorageWithdrawalRequest> windowWithdrawalCandidates(ItemKey item, long quantity, long maxAge) {
            return singletonList(new StorageWithdrawalRequest(stock.targetRef(), stock.stamp(), item, quantity));
        }

        public java.util.OptionalInt emptyBackpackSlot(ContainerSessionId window) {
            return java.util.OptionalInt.of(9);
        }

        public TaskSnapshot submitTask(FlowTask task) {
            assertNull(this.task);
            this.task = task;
            return new TaskSnapshot(
                task.taskId(),
                generation,
                task.pluginId(),
                TaskState.QUEUED,
                task.title(),
                null,
                null,
                now);
        }

        public List<ContainerInventorySnapshot> knownInventories(DimensionId dimension) {
            List<ContainerInventorySnapshot> items = new ArrayList<>();
            items.add(stock);
            items.addAll(extra);
            return items;
        }

        public ConservativeStockSummary summarizeConservativeStock(DimensionId dim, TelemetrySource min, long age) {
            assertEquals(TelemetrySource.HOLO_CACHE, min);
            return new ConservativeStockSummary(
                singletonMap(
                    stock.itemSlots()
                        .get(0)
                        .itemKey()
                        .get(),
                    total),
                emptyMap(),
                emptySet(),
                emptySet(),
                singleton(
                    stock.targetRef()
                        .resourceKey()),
                0);
        }

        public Optional<ContainerInventorySnapshot> latestInventory(TargetRef target, TelemetrySource min) {
            return Optional.of(stock);
        }

        public DiagnosticsReporter diagnosticsSink() {
            return event -> codes.add(event.reasonCode());
        }

        public SessionId currentSessionId() {
            return session;
        }

        public SessionId sessionId() {
            return session;
        }

        public DimensionId currentDimensionId() {
            return dim;
        }

        public TaskGeneration generation() {
            return generation;
        }

        public long nowMonotonicNanos() {
            return now;
        }

        public ActionRequest request() {
            return request;
        }

        public Optional<ActionOutcome> lastOutcome() {
            return Optional.ofNullable(outcome);
        }

        public boolean isPreviewOnly() {
            return false;
        }

        public TaskKernel taskKernel() {
            return this;
        }

        public WorldPerception worldPerception() {
            return this;
        }

        public WorldPerception perception() {
            return this;
        }

        public List<TaskSnapshot> activeTasks() {
            return emptyList();
        }

        public ConfigService configService() {
            throw new AssertionError();
        }

        public I18nService i18nService() {
            throw new AssertionError();
        }

        public UiSlotRegistry uiSlotRegistry() {
            throw new AssertionError();
        }

        public UiKit uiKit() {
            throw new AssertionError();
        }

        public Optional<TaskSnapshot> taskSnapshot(TaskId taskId) {
            throw new AssertionError();
        }

        public void pauseTask(TaskId taskId, String reason) {
            throw new AssertionError();
        }

        public void resumeTask(TaskId taskId) {
            throw new AssertionError();
        }

        public void cancelTask(TaskId taskId, String reason) {
            throw new AssertionError();
        }

        public void triggerEmergencyStop(String reason) {
            throw new AssertionError();
        }

        public boolean isEmergencyStopped() {
            throw new AssertionError();
        }

        public boolean resetEmergencyStop(String confirmation) {
            throw new AssertionError();
        }

        public List<UnresolvedRestriction> unresolvedRestrictions() {
            throw new AssertionError();
        }

        public boolean reconcileAndClearRestriction(ResourceKey resource, String note) {
            throw new AssertionError();
        }

        public GateDecision previewGates(ActionRequest request, List<GateCheck> checks) {
            throw new AssertionError();
        }

        public Optional<BlockPos3> playerPosition() {
            throw new AssertionError();
        }

        public Optional<TargetRef> resolveTarget(DimensionId d, BlockPos3 p, String e) {
            throw new AssertionError();
        }

        public Optional<ResourceKey> canonicalResourceKey(DimensionId d, BlockPos3 p) {
            throw new AssertionError();
        }

        public Optional<TargetTelemetrySnapshot> latestTelemetry(TargetRef target) {
            throw new AssertionError();
        }

        public Optional<SparseTopologySnapshot> latestTopology(DimensionId d, BlockPos3 p, int radius) {
            throw new AssertionError();
        }

        public SpatialAccessDecision evaluateSpatialAccess(TargetRef t, AccessCapability c) {
            return new SpatialAccessDecision(c, c != AccessCapability.EXTRACT || canExtract, "", "test");
        }

        public boolean isAdapterAvailable(String id) {
            throw new AssertionError();
        }
    }
}
