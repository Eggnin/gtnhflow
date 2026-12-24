package com.gtnhflow.platform.runtime.withdrawal;

import java.util.List;
import java.util.Objects;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.perception.FluidWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.task.BackpackDelivery;
import com.gtnhflow.api.publicapi.task.Withdrawal;
import com.gtnhflow.api.publicapi.task.WithdrawalService;
import com.gtnhflow.platform.runtime.withdrawal.adapter.LocalChestProtocol;

/** Creates intent producers only. All steps are scheduled through the caller's ordinary task gates. */
public final class RuntimeWithdrawals implements WithdrawalService {
    private final String owner;
    private final WorldPerception world;

    public RuntimeWithdrawals(String owner, WorldPerception world) {
        this.owner = Objects.requireNonNull(owner);
        this.world = Objects.requireNonNull(world);
    }

    @Override
    public Withdrawal take(TaskId id, StorageWithdrawalRequest selection, List<BackpackDelivery> destinations) {
        return create(id, selection, destinations, null);
    }

    @Override
    public Withdrawal direct(TaskId id, StorageWithdrawalRequest selection, List<SlotSnapshot> allowedMerges) {
        return create(id, selection, java.util.Collections.emptyList(), Objects.requireNonNull(allowedMerges));
    }

    private Withdrawal create(TaskId id, StorageWithdrawalRequest selection, List<BackpackDelivery> destinations,
        List<SlotSnapshot> allowedMerges) {
        if (!selection.targetRef().sessionId().equals(world.currentSessionId())) throw new IllegalStateException("取物会话已变化");
        StoragePort port = world.storagePort(selection.targetRef())
            .orElseThrow(() -> new IllegalArgumentException("来源已变化或无法识别"));
        if (selection.stamp()
            .telemetrySource() == TelemetrySource.CONTAINER_SYNC) {
            throw new IllegalArgumentException("请先关闭当前窗口并重新选择");
        }
        boolean eligible = world
            .windowWithdrawalCandidates(selection.itemKey(), selection.quantity(), DISPLAY_AGE_MS)
            .stream()
            .anyMatch(
                candidate -> candidate.targetRef()
                    .equals(selection.targetRef())
                    && candidate.stamp()
                        .equals(selection.stamp()));
        if (!eligible) throw new IllegalStateException("库存不足、已过期或未获授权，请重新查看箱子");
        switch (port.kind()) {
            case DRAWER:
            case AIMED_DRAWER:
            case BARREL:
                if (!destinations.isEmpty()) throw new IllegalArgumentException("直接交互不能指定背包落点");
                return new BlockWithdrawalTask(owner, id, port,
                    LocalChestProtocol.blockAdapter(port.kind()),
                    selection,
                    null,
                    null, allowedMerges);
            case TANK:
            case FLUID_DRAWER:
            case TANK_WINDOW:
                throw new IllegalArgumentException("储罐请按 mB 取液");
            default:
                if (allowedMerges != null) throw new IllegalArgumentException("该入口不属于直接取物设备");
                return new WithdrawalTask(owner, id, selection, port, LocalChestProtocol.opening(port), destinations);
        }
    }

    @Override
    public Withdrawal fill(TaskId id, FluidWithdrawalRequest selection) {
        if (!selection.targetRef().sessionId().equals(world.currentSessionId())) throw new IllegalStateException("取液会话已变化");
        StoragePort port = world.storagePort(selection.targetRef())
            .orElseThrow(() -> new IllegalArgumentException("储罐已变化或无法识别"));
        if (!world.evaluateSpatialAccess(selection.targetRef(), AccessCapability.EXTRACT)
            .allowed()
            || !world.latestInventory(selection.targetRef(), TelemetrySource.CLIENT_WORLD)
                .filter(
                    i -> i.stamp()
                        .equals(selection.stamp()))
                .isPresent()) {
            throw new IllegalArgumentException("储罐库存或授权已变化");
        }
        CarrierFill carrier = world.carrierAt(selection.fluidKey(), selection.carrierSlot())
            .orElseThrow(() -> new IllegalArgumentException("请手持匹配的空流体单元或取水用空桶"));
        if (selection.amountMb() % carrier.amountMb() != 0
            || selection.amountMb() / carrier.amountMb() > carrier.count()) {
            throw new IllegalArgumentException("请按每个空容器 1000 mB 的准确容量选择数量");
        }
        boolean terminal = port.kind() == StoragePort.Kind.TERMINAL || port.kind() == StoragePort.Kind.HANDHELD;
        if (!terminal && !world.selectedCarrier(selection.fluidKey())
            .filter(c -> c.slot() == carrier.slot())
            .isPresent()) {
            throw new IllegalArgumentException("从储罐取液时，请手持指定的空容器");
        }
        if (terminal && (selection.carrierSlot() < 0 || carrier.count() != 1 || selection.amountMb() != 1000)) {
            throw new IllegalArgumentException("终端取液请在末尾指定快捷栏位置，该格只放一个空容器，每次 1000 mB");
        }
        if (terminal || port.kind() == StoragePort.Kind.TANK_WINDOW) {
            return new TankWindowTask(owner, id, selection, carrier, port, LocalChestProtocol.opening(port));
        } else if (port.kind() == StoragePort.Kind.TANK || port.kind() == StoragePort.Kind.FLUID_DRAWER) {
            if (port.kind() == StoragePort.Kind.FLUID_DRAWER && carrier.count() != 1) {
                throw new IllegalArgumentException("流体抽屉会处理整叠，请手持单个空容器");
            }
            return new BlockWithdrawalTask(owner, id, port,
                LocalChestProtocol.blockAdapter(port.kind()),
                null,
                selection,
                carrier, null);
        } else {
            throw new IllegalArgumentException("此入口没有核实过的直接取液协议");
        }
    }
}
