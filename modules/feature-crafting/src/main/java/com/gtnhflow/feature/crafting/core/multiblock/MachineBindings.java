package com.gtnhflow.feature.crafting.core.multiblock;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding.Role;

/** Separate the player's durable choice from the exact instances accepted in this session. */
public final class MachineBindings {

    private final String plugin;
    private final ConfigService configs;
    private final Supplier<WorldKey> activeProfile;
    private final WorldPerception world;
    private final MachineCatalog catalog;
    private final long age;
    private final Map<BlockPos3, MachineStation> checked = new HashMap<>();
    private SessionId session;
    private WorldKey profile;

    public MachineBindings(String plugin, ConfigService configs, Supplier<WorldKey> activeProfile,
        WorldPerception world, MachineCatalog catalog, long age) {
        this.plugin = plugin;
        this.configs = configs;
        this.activeProfile = activeProfile;
        this.world = world;
        this.catalog = catalog;
        this.age = age;
    }

    private BindingProfile store() {
        SessionId live = world.currentSessionId();
        if (live == null || world.currentDimensionId() == null) throw new IllegalStateException("没有活动会话");
        WorldKey key = activeProfile.get();
        if (key == null) throw new IllegalStateException("没有活动世界档案");
        if (!live.equals(session)) {
            checked.clear();
            session = live;
            profile = key;
        }
        if (!profile.equals(key)) throw new IllegalStateException("世界档案与当前会话不符");
        return new BindingProfile(configs, plugin, profile, world.currentDimensionId());
    }

    public Map<BlockPos3, MachineBinding> list() {
        return store().bindings();
    }

    public MachineBinding bind(TargetRef controller, Map<TargetRef, Role> ports, long now) {
        BindingProfile store = store();
        MachineStation station = MachineStation.inspect(profile, world, catalog, controller, ports, now, age);
        store.save(station.binding);
        checked.put(controller.position(), station);
        return station.binding;
    }

    public void remove(BlockPos3 controller) {
        store().remove(controller);
        checked.remove(controller);
    }

    public Map<String, MachineStation> select(Set<BlockPos3> selected, long now) {
        Map<BlockPos3, MachineBinding> saved = list();
        Map<String, MachineStation> stations = new LinkedHashMap<>();
        for (BlockPos3 pos : selected) {
            MachineBinding binding = saved.get(pos);
            if (binding == null) throw new IllegalStateException("请先手动绑定机器及仓室 " + pos);
            MachineStation live = MachineStation.restore(profile, world, catalog, binding, now, age);
            MachineStation prior = checked.get(pos);
            if (prior != null && !prior.targets.equals(live.targets)) {
                throw new IllegalStateException("设备或仓室实例已更换，请重新绑定 " + pos);
            }
            if (prior != null) {
                prior.stamps.forEach((part, stamp) -> {
                    if (live.stamps.get(part).version() < stamp.version()
                        || live.stamps.get(part).capturedAtMonotonicNanos() < stamp.capturedAtMonotonicNanos()) {
                        throw new IllegalStateException("设备遥测版本倒退 " + part);
                    }
                });
            }
            live.verify(world, now, true);
            checked.put(pos, live);
            String type = live.model.capability
                .orElseThrow(() -> new IllegalStateException("缺少机器工艺或电压证据 " + pos)).type;
            if (stations.put(type, live) != null) throw new IllegalArgumentException("请为同一工艺明确选择一台设备 " + pos);
        }
        return stations;
    }
}
