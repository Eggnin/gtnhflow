package com.gtnhflow.feature.crafting.core.multiblock;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;

/** Player selection only. Session targets, instance versions and access grants never enter the profile. */
public final class MachineBinding {

    public enum Role {
        SINGLE, CONTROLLER, ITEM_IN, ITEM_OUT, FLUID_IN, FLUID_OUT;

        public boolean input() {
            return this == ITEM_IN || this == FLUID_IN;
        }

        public boolean port() {
            return this != SINGLE && this != CONTROLLER;
        }
    }

    public static final class Part {
        public final Role role;
        public final int model;

        public Part(Role role, int model) {
            this.role = Objects.requireNonNull(role);
            if (model <= 0) throw new IllegalArgumentException("无效的设备型号");
            this.model = model;
        }
    }

    public final DimensionId dimension;
    public final BlockPos3 position;
    public final Part machine;
    public final Map<BlockPos3, Part> ports;

    public MachineBinding(DimensionId dimension, BlockPos3 position, Part machine, Map<BlockPos3, Part> ports) {
        this.dimension = Objects.requireNonNull(dimension);
        this.position = Objects.requireNonNull(position);
        this.machine = Objects.requireNonNull(machine);
        this.ports = Collections.unmodifiableMap(new LinkedHashMap<>(ports));
        if (machine.role.port() || (machine.role == Role.SINGLE && !ports.isEmpty())) {
            throw new IllegalArgumentException("单机不接受外接仓室，仓室不能作为控制器 " + position);
        }
        boolean input = false;
        boolean output = false;
        for (Map.Entry<BlockPos3, Part> entry : this.ports.entrySet()) {
            Role role = entry.getValue().role;
            if (!role.port() || Objects.requireNonNull(entry.getKey()).equals(position)) {
                throw new IllegalArgumentException("仓室与控制器位置或类型冲突 " + entry.getKey());
            }
            if (role.input()) input = true;
            else output = true;
        }
        if (machine.role == Role.CONTROLLER && (!input || !output)) {
            throw new IllegalArgumentException("请手动绑定控制器的输入和输出仓室 " + position);
        }
    }

    public boolean has(Role role) {
        return ports.values().stream().anyMatch(port -> port.role == role);
    }
}
