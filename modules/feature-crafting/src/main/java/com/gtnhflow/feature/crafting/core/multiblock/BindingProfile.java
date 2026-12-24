package com.gtnhflow.feature.crafting.core.multiblock;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.service.ConfigScope;
import com.gtnhflow.api.publicapi.service.ConfigService;
import com.gtnhflow.api.publicapi.service.ConfigSnapshot;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding.Part;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding.Role;

/** One complete machine per entry, following the GTNHRTS MultiblockBinding layout. */
public final class BindingProfile {

    private final ConfigService configs;
    private final String plugin;
    private final WorldKey world;
    private final DimensionId dimension;
    private final String prefix;

    public BindingProfile(ConfigService configs, String plugin, WorldKey world, DimensionId dimension) {
        this.configs = configs;
        this.plugin = plugin;
        this.world = world;
        this.dimension = dimension;
        prefix = "machines.v1." + dimension.value() + ".";
    }

    private ConfigSnapshot read() {
        ConfigSnapshot snapshot = configs.read(ConfigScope.PLUGIN_PROFILE, world, plugin);
        if (!snapshot.worldKey().filter(world::equals).isPresent() || snapshot.scope() != ConfigScope.PLUGIN_PROFILE
            || !plugin.equals(snapshot.namespace()) || snapshot.formatVersion() != configs.currentFormatVersion(plugin)) {
            throw new IllegalStateException("绑定档案的世界、命名空间或版本不符");
        }
        return snapshot;
    }

    public Map<BlockPos3, MachineBinding> bindings() {
        return decode(read().entries());
    }

    public void save(MachineBinding binding) {
        if (!dimension.equals(binding.dimension)) throw new IllegalArgumentException("不能跨维度绑定设备");
        StringBuilder text = new StringBuilder(encode(binding.machine));
        binding.ports.forEach((p, part) -> text.append(';').append(key(p)).append(':').append(encode(part)));
        write(binding.position, text.toString());
    }

    public void remove(BlockPos3 position) {
        write(position, null);
    }

    private void write(BlockPos3 position, String value) {
        ConfigSnapshot snapshot = read();
        Map<String, String> entries = new LinkedHashMap<>(snapshot.entries());
        if (value == null) entries.remove(prefix + key(position));
        else entries.put(prefix + key(position), value);
        decode(entries);
        configs.write(new ConfigSnapshot(snapshot.formatVersion(), ConfigScope.PLUGIN_PROFILE, world, plugin, entries));
    }

    private Map<BlockPos3, MachineBinding> decode(Map<String, String> entries) {
        Map<BlockPos3, MachineBinding> result = new LinkedHashMap<>();
        Set<BlockPos3> occupied = new HashSet<>();
        entries.forEach((name, value) -> {
            if (!name.startsWith(prefix)) return;
            BlockPos3 controller = parse(name.substring(prefix.length()));
            String[] parts = value.split(";", -1);
            Map<BlockPos3, Part> ports = new LinkedHashMap<>();
            reserve(occupied, controller);
            for (int i = 1; i < parts.length; i++) {
                String[] port = parts[i].split(":", 2);
                if (port.length != 2) throw new IllegalArgumentException("仓室档案损坏 " + controller);
                BlockPos3 pos = parse(port[0]);
                reserve(occupied, pos);
                ports.put(pos, decodePart(port[1]));
            }
            result.put(controller, new MachineBinding(dimension, controller, decodePart(parts[0]), ports));
        });
        return Collections.unmodifiableMap(result);
    }

    private static void reserve(Set<BlockPos3> occupied, BlockPos3 pos) {
        if (!occupied.add(pos)) throw new IllegalArgumentException("仓室已绑定或坐标重复 " + pos);
    }

    private static String key(BlockPos3 p) {
        return p.x() + "," + p.y() + "," + p.z();
    }

    private static BlockPos3 parse(String text) {
        String[] xyz = text.split(",", -1);
        if (xyz.length != 3) throw new IllegalArgumentException("绑定坐标格式错误");
        BlockPos3 pos = new BlockPos3(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2]));
        if (!key(pos).equals(text)) throw new IllegalArgumentException("绑定坐标格式错误");
        return pos;
    }

    private static String encode(Part part) {
        return part.role.name() + ":" + part.model;
    }

    private static Part decodePart(String value) {
        String[] fields = value.split(":", -1);
        if (fields.length != 2) throw new IllegalArgumentException("设备档案格式错误");
        return new Part(Role.valueOf(fields[0]), Integer.parseInt(fields[1]));
    }
}
