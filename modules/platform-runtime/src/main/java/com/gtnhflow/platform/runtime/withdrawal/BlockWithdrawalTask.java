package com.gtnhflow.platform.runtime.withdrawal;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateCheckContext;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.gate.GateId;
import com.gtnhflow.api.publicapi.gate.GateReason;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.FluidWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.TaskExecutionView;
import com.gtnhflow.api.publicapi.task.Withdrawal;
import com.gtnhflow.api.publicapi.task.WithdrawalService;

/** One interaction per receipt. An unchanged client count or a missing packet never causes a resend. */
final class BlockWithdrawalTask implements Withdrawal {

    private final TaskId id;
    private final String owner;
    private final String prefix = "take-" + UUID.randomUUID() + "-";
    private final StoragePort port;
    private final TargetRef target;
    private final String adapter;
    private final StorageWithdrawalRequest item;
    private final FluidWithdrawalRequest fluid;
    private final CarrierFill carrier;
    private final long quantity;
    private final long dose;
    private SnapshotStamp stamp;
    private ActionRequest pending;
    private long delivered;
    private int step;
    private long waitForLook;
    private final Map<Integer, Long> merges = new LinkedHashMap<>();
    private final Map<Integer, Long> gains = new LinkedHashMap<>();
    private final boolean restricted;

    @Override
    public OptionalLong passiveWaitDeadlineNanos() {
        return waitForLook == 0 ? OptionalLong.empty() : OptionalLong.of(waitForLook);
    }

    BlockWithdrawalTask(String owner, TaskId id, StoragePort port, String adapter, StorageWithdrawalRequest item,
        FluidWithdrawalRequest fluid, CarrierFill carrier, List<SlotSnapshot> allowedMerges) {
        this.owner = owner;
        this.id = id;
        if ((item == null) == (fluid == null) || (fluid == null) != (carrier == null)) {
            throw new IllegalArgumentException("需要一个取物或取液目标");
        }
        this.carrier = carrier;
        this.port = port;
        this.adapter = adapter;
        this.item = item;
        restricted = allowedMerges != null;
        if (restricted) {
            for (SlotSnapshot row : allowedMerges) {
                if (row.slotIndex() >= 36 || !row.itemKey().filter(item.itemKey()::equals).isPresent()
                    || row.count() <= 0 || row.count() > 64 || merges.put(row.slotIndex(), row.count()) != null) {
                    throw new IllegalArgumentException("允许合堆的来源格无效");
                }
            }
        }
        this.fluid = fluid;
        target = item != null ? item.targetRef() : fluid.targetRef();
        stamp = item != null ? item.stamp() : fluid.stamp();
        quantity = item != null ? item.quantity() : fluid.amountMb();
        dose = item != null ? 1 : 1000;
        if (quantity % dose != 0) throw new IllegalArgumentException("请按 1000 mB 的整倍数取液");
    }

    @Override
    public TaskId taskId() {
        return id;
    }

    @Override
    public String pluginId() {
        return owner;
    }

    @Override
    public String title() {
        return "取出 " + quantity + " " + unit();
    }

    @Override
    public boolean inSession(SessionId session) {
        return target.sessionId()
            .equals(session);
    }

    @Override
    public boolean expects(ActionRequest request) {
        return pending != null && pending.equals(request);
    }

    @Override
    public long delivered() {
        return delivered;
    }

    @Override
    public Map<Integer, Long> receivedSlots() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(gains));
    }

    private void recordGain(ActionOutcome outcome) {
        int changed = -1;
        for (int i = 0; i < 36; i++) {
            if (!outcome.affectedResources().contains(new ResourceKey("player", new DimensionId(0), "slot:" + i))) continue;
            if (changed >= 0) throw new IllegalStateException("单件入包对应多个背包格");
            changed = i;
        }
        if (changed < 0) throw new IllegalStateException("没有已核实的实际入包格");
        gains.merge(changed, 1L, Math::addExact);
        merges.merge(changed, 1L, Math::addExact);
    }

    @Override
    public String unit() {
        return item == null ? "mB" : "个";
    }

    @Override
    public Set<ResourceKey> declaredResources() {
        return Collections.singleton(target.resourceKey());
    }

    private boolean matches(WorldPerception world, long now, SnapshotStamp expected, long left) {
        if (!world.storagePort(target)
            .filter(port::equals)
            .isPresent()
            || !world.evaluateSpatialAccess(target, AccessCapability.VIEW)
                .allowed()
            || !world.evaluateSpatialAccess(target, AccessCapability.EXTRACT)
                .allowed())
            return false;
        ContainerInventorySnapshot current = world.latestInventory(target, TelemetrySource.CLIENT_WORLD)
            .orElse(null);
        return item != null
            ? new StorageWithdrawalRequest(target, expected, item.itemKey(), left)
                .matchesSelection(current, now, WithdrawalService.DISPLAY_AGE_MS)
            : new FluidWithdrawalRequest(target, expected, fluid.fluidKey(), left)
                .matches(current, now, WithdrawalService.DISPLAY_AGE_MS);
    }

    @Override
    public List<GateCheck> gateChecks() {
        final ActionRequest request = pending;
        final SnapshotStamp evidence = stamp;
        final long left = quantity - delivered;
        return Collections.singletonList(new GateCheck() {

            @Override
            public String pluginId() {
                return owner;
            }

            @Override
            public String ruleId() {
                return "block_source";
            }

            @Override
            public GateDecision evaluate(GateCheckContext context) {
                if (context.request()
                    .equals(request) && matches(context.perception(), context.nowMonotonicNanos(), evidence, left)) {
                    return GateDecision.allow(GateId.G05, Collections.emptyList());
                }
                return GateDecision.reject(
                    GateId.G05,
                    Collections.emptyList(),
                    new GateReason(GateId.G05, "storage.source_changed", "设备、数量或授权已变化", Collections.emptyMap()));
            }
        });
    }

    @Override
    public Optional<ActionRequest> nextAction(TaskExecutionView view) {
        if (!inSession(view.sessionId())) throw new IllegalStateException("会话已变化");
        if (pending == null || pending.actionKind() == ActionKind.MOVE_TO_TARGET && !pending.generation()
            .equals(view.generation())) {
            return issue(view, ActionKind.MOVE_TO_TARGET, AccessCapability.VIEW, StorageParameters.move(port));
        }
        ActionOutcome outcome = view.lastOutcome()
            .filter(
                o -> o.actionId()
                    .equals(pending.actionId()))
            .orElseThrow(() -> new IllegalStateException("没有匹配的回执"));
        if (outcome.state() == ActionOutcomeState.NOT_SENT || outcome.state() == ActionOutcomeState.REJECTED)
            return Optional.empty();
        if (outcome.state() != ActionOutcomeState.CONFIRMED) throw new IllegalStateException("取物效果待核对");
        if (pending.actionKind() == ActionKind.ATOMIC_TRANSFER) {
            if (outcome.verifiedUnits() != dose) throw new IllegalStateException("实收数量不符");
            if (item != null) recordGain(outcome);
            delivered += dose;
            if (delivered == quantity) return Optional.empty();
            SnapshotStamp next = view.perception()
                .latestInventory(target, TelemetrySource.CLIENT_WORLD)
                .orElseThrow(() -> new IllegalStateException("缺少下一步设备库存"))
                .stamp();
            if (next.version() <= stamp.version()) throw new IllegalStateException("取物后的设备库存没有刷新");
            stamp = next;
        }
        Map<String, String> params = new LinkedHashMap<>(StorageParameters.move(port));
        if (port.kind() == StoragePort.Kind.AIMED_DRAWER && pending.actionKind() == ActionKind.MOVE_TO_TARGET) {
            StorageParameters.item(params, item.itemKey(), 1);
            params.put("adapterId", adapter);
            params.put("aimAtInventorySlot", "true");
            return issue(view, ActionKind.LOOK_AT_TARGET, AccessCapability.VIEW, params);
        }
        if (pending.actionKind() == ActionKind.LOOK_AT_TARGET && waitForLook == 0) {
            // Let the next ordinary player update deliver the real orientation before the click.
            waitForLook = view.nowMonotonicNanos() + 2_000_000_000L;
            return Optional.empty();
        }
        waitForLook = 0;
        params.put("protocolType", "DIRECT_BLOCK_INTERACTION");
        params.put("operationDirection", "DIRECT_EXTRACT");
        params.put("adapterId", adapter);
        if (item != null) {
            StorageParameters.item(params, item.itemKey(), dose);
            if (restricted) params.put("restrictMerges", "true");
            merges.forEach((slot, count) -> params.put("mergeBefore." + slot, Long.toString(count)));
            if (delivered > 0) params.put("continuedExtraction", "true");
        } else {
            CarrierFill fill = view.perception()
                .selectedCarrier(fluid.fluidKey())
                .orElseThrow(() -> new IllegalStateException("请手持适用的空容器"));
            if (fill.slot() != carrier.slot() || !fill.empty()
                .equals(carrier.empty())
                || !fill.filled()
                    .equals(carrier.filled())
                || fill.count() != carrier.count() - delivered / dose
                || fill.count() < (quantity - delivered) / dose
                || fill.amountMb() != dose) {
                throw new IllegalStateException("手持容器不足或单个容量不符");
            }
            StorageParameters.carrier(params, fill);
        }
        return issue(view, ActionKind.ATOMIC_TRANSFER, AccessCapability.EXTRACT, params);
    }

    private Optional<ActionRequest> issue(TaskExecutionView view, ActionKind kind, AccessCapability capability,
        Map<String, String> params) {
        String name = prefix + kind.name() + "-" + (++step);
        pending = new ActionRequest(
            new ActionId(id.value() + "-" + name),
            id,
            view.generation(),
            new StepId(name),
            pluginId(),
            kind,
            kind.requiredExecutionMode(),
            target,
            capability,
            null,
            new EvidenceRequirement(
                Collections.emptySet(),
                WithdrawalService.DISPLAY_AGE_MS,
                TelemetrySource.CLIENT_WORLD,
                false),
            declaredResources(),
            params,
            0);
        return Optional.of(pending);
    }
}
