package com.gtnhflow.feature.crafting.core.multiblock;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.SpatialAccessDecision;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding.Part;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding.Role;
import com.gtnhflow.feature.crafting.core.planner.Recipe;

/** One session's verified identities. A persisted position alone can never authorize a transfer. */
public final class MachineStation {

    public final WorldKey profile;
    public final MachineBinding binding;
    public final TargetRef controller;
    public final Map<BlockPos3, TargetRef> targets;
    public final Map<BlockPos3, SnapshotStamp> stamps;
    public final MachineCatalog.Model model;
    private final long maxAgeMs;
    private final EvidenceValue<String> energyTier;

    private MachineStation(WorldKey profile, MachineBinding binding, MachineCatalog.Model model,
        Map<BlockPos3, TargetRef> targets, Map<BlockPos3, SnapshotStamp> stamps, long maxAgeMs,
        EvidenceValue<String> energyTier) {
        this.profile = Objects.requireNonNull(profile);
        this.binding = binding;
        this.model = model;
        this.controller = targets.get(binding.position);
        this.targets = Collections.unmodifiableMap(new LinkedHashMap<>(targets));
        this.stamps = Collections.unmodifiableMap(new LinkedHashMap<>(stamps));
        this.maxAgeMs = maxAgeMs;
        this.energyTier = energyTier;
    }

    public long maxAgeMs() { return maxAgeMs; }

    /** Only player-selected targets enter here. No neighbor lookup, inferred port or automatic reassignment. */
    public static MachineStation inspect(WorldKey profile, WorldPerception world, MachineCatalog catalog,
        TargetRef controller, Map<TargetRef, Role> ports, long now, long maxAgeMs) {
        Map<BlockPos3, TargetRef> targets = new LinkedHashMap<>();
        Map<BlockPos3, SnapshotStamp> stamps = new LinkedHashMap<>();
        Map<BlockPos3, Part> parts = new LinkedHashMap<>();
        Map<ResourceKey, BlockPos3> resources = new LinkedHashMap<>();
        TargetTelemetrySnapshot root = sample(world, controller, now, maxAgeMs);
        int id = modelId(root);
        MachineCatalog.Model model = identify(catalog, id, root);
        if (model.role.port()) throw new IllegalArgumentException("请先选择单机或多方块控制器 " + controller.position());
        targets.put(controller.position(), controller);
        stamps.put(controller.position(), root.stamp());
        resources.put(controller.resourceKey(), controller.position());
        for (Map.Entry<TargetRef, Role> entry : ports.entrySet()) {
            TargetRef port = entry.getKey();
            BlockPos3 p = port.position();
            BlockPos3 c = controller.position();
            if (Math.abs((long) p.x() - c.x()) > model.horizontalRadius
                || Math.abs((long) p.z() - c.z()) > model.horizontalRadius
                || Math.abs((long) p.y() - c.y()) > model.verticalRadius) {
                throw new IllegalArgumentException("仓室超出控制器 " + c + " 的结构范围 " + p);
            }
            if (targets.put(p, port) != null || resources.put(port.resourceKey(), p) != null) {
                throw new IllegalArgumentException("仓室与其他目标共享同一资源 " + p);
            }
            TargetTelemetrySnapshot live = sample(world, port, now, maxAgeMs);
            int portId = modelId(live);
            Role actual = identify(catalog, portId, live).role;
            if (!actual.port() || actual != entry.getValue()) {
                throw new IllegalStateException("仓室类型不符 " + p + " 期望 " + entry.getValue() + " 实测 " + actual);
            }
            parts.put(p, new Part(actual, portId));
            stamps.put(p, live.stamp());
        }
        MachineBinding binding = new MachineBinding(controller.dimensionId(), controller.position(),
            new Part(model.role, id), parts);
        return new MachineStation(profile, binding, model, targets, stamps, maxAgeMs, root.attributes().get("energyTier"));
    }

    private static MachineCatalog.Model identify(MachineCatalog catalog, int id, TargetTelemetrySnapshot sample) {
        return catalog.identify(id, sample)
            .orElseThrow(() -> MachineHealth.fault(sample, "无法核对设备类型", "metaTileId=" + id));
    }

    public static MachineStation restore(WorldKey profile, WorldPerception world, MachineCatalog catalog,
        MachineBinding saved, long now, long maxAgeMs) {
        if (!saved.dimension.equals(world.currentDimensionId())) throw new IllegalStateException("设备维度已变化");
        Map<TargetRef, Role> ports = new LinkedHashMap<>();
        saved.ports.forEach((p, part) -> ports.put(resolve(world, p), part.role));
        MachineStation station = inspect(profile, world, catalog, resolve(world, saved.position), ports, now, maxAgeMs);
        checkPart(saved.position, saved.machine, station.binding.machine);
        saved.ports.forEach((p, part) -> checkPart(p, part, station.binding.ports.get(p)));
        return station;
    }

    private static void checkPart(BlockPos3 p, Part saved, Part live) {
        if (live == null || saved.role != live.role || saved.model != live.model) {
            throw new IllegalStateException("设备或仓室已更换，请重新绑定 " + p + " 原型号 " + saved.model);
        }
    }

    private static TargetRef resolve(WorldPerception world, BlockPos3 pos) {
        TargetRef target = world.resolveTarget(world.currentDimensionId(), pos, null)
            .orElseThrow(() -> new IllegalStateException("目标未加载或已移除 " + pos));
        if (!pos.equals(target.position())) throw new IllegalStateException("目标坐标已变化 " + pos);
        return target;
    }

    private static void access(WorldPerception world, TargetRef target, AccessCapability capability) {
        SpatialAccessDecision decision = world.evaluateSpatialAccess(target, capability);
        if (decision == null || decision.capability() != capability || !decision.allowed()) {
            throw new IllegalStateException("设备缺少授权 " + target.position() + " " + capability);
        }
    }

    private static void checkIdentity(WorldPerception world, TargetRef target) {
        if (!target.sessionId().equals(world.currentSessionId()) || !target.dimensionId().equals(world.currentDimensionId())
            || !target.dimensionId().equals(target.resourceKey().dimensionId()) || target.endpointId().isPresent()
            || !target.equals(resolve(world, target.position()))) {
            throw new IllegalStateException("设备实例、会话或维度已变化，请重新绑定 " + target.position());
        }
        access(world, target, AccessCapability.VIEW);
    }

    /** Wait passively only for missing or expired telemetry. Fresh data still has to pass the full gates. */
    public boolean awaitingTelemetry(WorldPerception world, long now) {
        checkIdentity(world, controller);
        return !world.latestTelemetry(controller).filter(live -> live.stamp().freshnessMs(now) <= maxAgeMs).isPresent();
    }

    private static TargetTelemetrySnapshot sample(WorldPerception world, TargetRef target, long now, long age) {
        checkIdentity(world, target);
        TargetTelemetrySnapshot sample = world.latestTelemetry(target)
            .orElseThrow(() -> new IllegalStateException("缺少设备遥测 " + target.position()));
        SnapshotStamp stamp = sample.stamp();
        if (!target.equals(sample.targetRef()) || !target.sessionId().equals(stamp.sessionId())
            || !target.dimensionId().equals(stamp.dimensionId()) || stamp.telemetrySource() != TelemetrySource.WAILA_TELEMETRY) {
            throw new IllegalStateException("设备遥测归属不符 " + target.position());
        }
        if (age <= 0 || now < stamp.capturedAtMonotonicNanos() || now - stamp.capturedAtMonotonicNanos() < 0
            || stamp.freshnessMs(now) > age) {
            throw MachineHealth.fault(sample, "设备遥测过期或时间无效", "ageMs=" + stamp.freshnessMs(now));
        }
        if (!MachineHealth.required(sample, sample.chunkLoaded(), "区块加载")
            || !MachineHealth.required(sample, sample.targetPresent(), "目标存在")) {
            throw MachineHealth.fault(sample, "区块未加载或目标不存在", "present=false");
        }
        return sample;
    }

    private static int modelId(TargetTelemetrySnapshot sample) {
        String text = MachineHealth.required(sample, sample.attributes().get("metaTileId"), "metaTileId");
        try {
            int model = Integer.parseInt(text);
            if (model > 0) return model;
        } catch (NumberFormatException invalid) {
            throw new IllegalStateException("设备型号格式无效 " + sample.targetRef().position(), invalid);
        }
        throw MachineHealth.fault(sample, "设备型号未知", "metaTileId<=0");
    }

    /** Recheck every part even when the next step only needs a single bus. */
    public TargetTelemetrySnapshot verify(WorldPerception world, long now, boolean requireIdle) {
        TargetTelemetrySnapshot root = verifyPart(world, controller, binding.machine, now);
        if (!Objects.equals(energyTier, root.attributes().get("energyTier"))) {
            throw MachineHealth.fault(root, "机器供电档位已变化", "energyTier");
        }
        boolean running = MachineHealth.running(root, binding.machine.role);
        if (requireIdle && running) throw MachineHealth.fault(root, "机器已有任务", "active=true");
        if (requireIdle && root.progressTicks().isKnown() && root.progressTicks().value().get() != 0) {
            throw MachineHealth.fault(root, "机器仍有未完成工序", "progress=" + root.progressTicks().value().get());
        }
        for (Map.Entry<BlockPos3, Part> entry : binding.ports.entrySet()) {
            verifyPart(world, targets.get(entry.getKey()), entry.getValue(), now);
        }
        return root;
    }

    private TargetTelemetrySnapshot verifyPart(WorldPerception world, TargetRef target, Part part, long now) {
        TargetTelemetrySnapshot live = sample(world, target, now, maxAgeMs);
        SnapshotStamp before = stamps.get(target.position());
        if (live.stamp().version() < before.version()
            || live.stamp().capturedAtMonotonicNanos() < before.capturedAtMonotonicNanos()
            || modelId(live) != part.model) {
            throw MachineHealth.fault(live, "型号变化或旧证据，请重新核对绑定", "version=" + live.stamp().version());
        }
        if (part.role != Role.CONTROLLER) {
            access(world, target, AccessCapability.OPEN);
            if (part.role == Role.SINGLE || part.role.input()) access(world, target, AccessCapability.INSERT);
            if (part.role == Role.SINGLE || !part.role.input()) access(world, target, AccessCapability.EXTRACT);
        }
        return live;
    }

    public boolean accepts(Recipe recipe) {
        if (!model.capability.isPresent() || !model.capability.get().meets(recipe.requirement)) return false;
        if (binding.machine.role == Role.SINGLE) return true;
        for (Recipe.Input input : recipe.inputs) {
            if (!binding.has(input.material.isFluid() ? Role.FLUID_IN : Role.ITEM_IN)) return false;
        }
        return binding.has(recipe.output.isFluid() ? Role.FLUID_OUT : Role.ITEM_OUT);
    }
}
