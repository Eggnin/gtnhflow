package com.gtnhflow.feature.crafting;

import static java.util.Collections.emptyList;
import static java.util.Collections.emptyMap;
import static java.util.Collections.emptySet;
import static java.util.Collections.singleton;
import static java.util.Collections.singletonList;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.action.ActionOutcome;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.EvidenceRequirement;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.StepId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding.Role;
import com.gtnhflow.feature.crafting.core.multiblock.MachineCatalog;
import com.gtnhflow.feature.crafting.core.planner.CraftPlan;
import com.gtnhflow.feature.crafting.core.planner.CraftingPlanner;
import com.gtnhflow.feature.crafting.core.planner.Material;
import com.gtnhflow.feature.crafting.core.planner.Recipe;
import com.gtnhflow.feature.crafting.core.planner.RoutePolicy;

class MachineFixture extends CraftingPluginTest.FakeHost implements ConfigService {

    final TaskId id = new TaskId("cycle");
    WorldKey profile = new WorldKey(WorldKey.Mode.SINGLEPLAYER, "world", "player");
    final Map<WorldKey, ConfigSnapshot> profiles = new HashMap<>();
    final Map<BlockPos3, TargetRef> live = new HashMap<>();
    final Map<BlockPos3, TargetTelemetrySnapshot> observations = new HashMap<>();
    final Map<BlockPos3, ContainerInventorySnapshot> windows = new HashMap<>();
    final Map<String, EvidenceValue<String>> flags = new HashMap<>();
    final Map<Integer, MachineCatalog.Model> models = new HashMap<>();
    final Recipe.Requirement press = new Recipe.Requirement("press", 32, 0, false);
    final ItemKey iron = new ItemKey("test:iron", 0);
    final ItemKey plate = new ItemKey("test:plate", 0);
    final Recipe recipe = new Recipe(
        "press",
        Material.item(plate),
        1,
        singletonList(Recipe.Input.consume(Material.item(iron), 2)),
        press,
        10,
        false,
        true);
    final RoutePolicy policy = new RoutePolicy(
        singletonList(press),
        emptySet(),
        emptyMap(),
        emptySet(),
        emptyMap(),
        emptyMap());
    final CraftingPlugin plugin = new CraftingPlugin(
        new CraftingPlanner(singletonList(recipe)),
        500,
        () -> profile,
        (model, sample) -> Optional.ofNullable(models.get(model)));
    final TargetRef root = target(0, 1, "machine");
    final TargetRef input = target(1, 1, "container");
    final TargetRef output = target(2, 1, "container");
    final TargetRef single = target(4, 1, "machine");
    final Map<TargetRef, Role> ports = new LinkedHashMap<>();

    MachineFixture() {
        models.put(1, new MachineCatalog.Model(Role.CONTROLLER, press, 3, 2));
        models.put(2, new MachineCatalog.Model(Role.ITEM_IN, null, 0, 0));
        models.put(3, new MachineCatalog.Model(Role.ITEM_OUT, null, 0, 0));
        models.put(4, new MachineCatalog.Model(Role.SINGLE, press, 0, 0));
        models.put(5, new MachineCatalog.Model(Role.FLUID_OUT, null, 0, 0));
        models.put(6, new MachineCatalog.Model(Role.FLUID_IN, null, 0, 0));
        ports.put(input, Role.ITEM_IN);
        ports.put(output, Role.ITEM_OUT);
        for (String key : new String[] { "hasProblems", "incompleteStructure", "stuttering", "blockedSteamVent" }) {
            flags.put(key, EvidenceValue.known("false"));
        }
        observe(root, 1, true, false);
        observe(input, 2, true, false);
        observe(output, 3, true, false);
        observe(single, 4, true, false);
        stock = inventory(target(10, 1, "container.chest"), SlotSnapshot.occupied(7, iron, 2));
        total = 2;
        plugin.onEnable(this);
    }

    TargetRef target(int x, long version, String namespace) {
        BlockPos3 pos = new BlockPos3(x, 63, -3);
        TargetRef target = new TargetRef(
            session,
            dim,
            pos,
            null,
            version,
            new ResourceKey(namespace, dim, pos.toString()));
        live.put(pos, target);
        return target;
    }

    SnapshotStamp stamp(TelemetrySource source) {
        return new SnapshotStamp(session, dim, source, now, now, now);
    }

    void observe(TargetRef target, int model, boolean allowed, boolean active) {
        Map<String, EvidenceValue<String>> attributes = new HashMap<>(flags);
        if (model != 0) attributes.put("metaTileId", EvidenceValue.known(Integer.toString(model)));
        observations.put(
            target.position(),
            new TargetTelemetrySnapshot(
                target,
                stamp(TelemetrySource.WAILA_TELEMETRY),
                EvidenceValue.known(true),
                EvidenceValue.known(true),
                EvidenceValue.known(active),
                EvidenceValue.known(allowed),
                EvidenceValue.known(0L),
                EvidenceValue.known(1024L),
                EvidenceValue.known(active ? 1 : 0),
                EvidenceValue.known(10),
                attributes));
    }

    ContainerInventorySnapshot inventory(TargetRef target, SlotSnapshot slot) {
        ContainerInventorySnapshot sync = new ContainerInventorySnapshot(
            target,
            stamp(TelemetrySource.CONTAINER_SYNC),
            true,
            singletonList(slot),
            emptyList());
        windows.put(target.position(), sync);
        return sync;
    }

    CraftPlan plan(TargetRef machine) {
        return plugin.previewBound(Material.item(plate), 1, policy, singleton(machine.position()), 100, now);
    }

    public Optional<TargetRef> resolveTarget(DimensionId d, BlockPos3 pos, String endpoint) {
        return Optional.ofNullable(live.get(pos));
    }

    public Optional<TargetTelemetrySnapshot> latestTelemetry(TargetRef target) {
        return Optional.ofNullable(observations.get(target.position()));
    }

    public Optional<ContainerInventorySnapshot> latestInventory(TargetRef target, TelemetrySource min) {
        return Optional.ofNullable(windows.get(target.position()));
    }

    public ConfigService configService() {
        return this;
    }

    public int currentFormatVersion(String namespace) {
        return 1;
    }

    public ConfigSnapshot read(ConfigScope scope, WorldKey world, String namespace) {
        return profiles.getOrDefault(world, new ConfigSnapshot(1, scope, world, namespace, emptyMap()));
    }

    public void write(ConfigSnapshot snapshot) {
        profiles.put(
            snapshot.worldKey()
                .get(),
            snapshot);
    }

    ActionRequest transfer(String action, TargetRef target, boolean load) {
        Map<String, String> params = new HashMap<>();
        params.put("operationDirection", load ? "DIRECT_INSERT" : "DIRECT_EXTRACT");
        params.put("expectedItemRegistry", (load ? iron : plate).registryName());
        params.put("expectedItemMeta", "0");
        params.put("expectedDeltaUnits", load ? "2" : "1");
        params.put(load ? "targetSlot" : "sourceSlot", load ? "0" : "1");
        ActionKind kind = ActionKind.ATOMIC_TRANSFER;
        return new ActionRequest(
            new ActionId(action),
            id,
            generation,
            new StepId(action),
            plugin.pluginId(),
            kind,
            kind.requiredExecutionMode(),
            target,
            load ? AccessCapability.INSERT : AccessCapability.EXTRACT,
            new ContainerSessionId(id, target, 4, 1),
            EvidenceRequirement.NONE,
            singleton(target.resourceKey()),
            params,
            0);
    }

    ActionOutcome receipt(ActionRequest action, long count, ActionOutcomeState state) {
        return new ActionOutcome(
            action.actionId(),
            state,
            "TEST",
            "",
            count,
            action.requiredResources(),
            now,
            state == ActionOutcomeState.CONFIRMED ? action.containerSessionId()
                .get() : null);
    }
}
