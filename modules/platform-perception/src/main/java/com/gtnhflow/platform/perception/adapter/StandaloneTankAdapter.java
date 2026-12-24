package com.gtnhflow.platform.perception.adapter;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidTankInfo;
import net.minecraftforge.fluids.IFluidHandler;
import net.minecraftforge.fluids.IFluidTank;

import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;

/** Passive client observations. Never simulates a fill/drain or reads adjacent tanks. */
final class StandaloneTankAdapter {
    private final Map<String, OptionalBridge<Reader>> readers = new LinkedHashMap<>();

    StandaloneTankAdapter(Consumer<Supplier<PerceptionAdapterStatus>> register) {
        for (LocalStorageTypes.Tank type : LocalStorageTypes.Tank.values()) {
            OptionalBridge<Reader> bridge = new OptionalBridge<>("tank." + type.mod, type.mod,
                () -> new Reader(type));
            readers.put(type.tile, bridge);
            register.accept(bridge::status);
        }
    }

    boolean supports(TileEntity tile) {
        OptionalBridge<Reader> bridge = readers.get(tile.getClass().getName());
        return bridge != null && bridge.status().available();
    }

    FluidSlotSnapshot read(TileEntity tile, Mc1710ItemKeyAdapter keys) {
        return readers.get(tile.getClass().getName()).read(reader -> {
            FluidTankInfo info = reader.localInfo(tile);
            if (info == null || info.capacity < 0) return FluidSlotSnapshot.unknown(0);
            if (info.fluid == null) return FluidSlotSnapshot.empty(0, info.capacity);
            if (info.fluid.amount < 0 || info.fluid.amount > info.capacity || info.fluid.getFluid() == null) {
                return FluidSlotSnapshot.unknown(0);
            }
            if (info.fluid.amount == 0) return FluidSlotSnapshot.empty(0, info.capacity);
            return keys.fromFluidStack(info.fluid)
                .map(key -> FluidSlotSnapshot.occupied(0, key, info.fluid.amount, info.capacity))
                .orElseGet(() -> FluidSlotSnapshot.unknown(0));
        }, FluidSlotSnapshot.unknown(0));
    }

    private static final class Reader {
        private final Field localTank;

        Reader(LocalStorageTypes.Tank type) {
            try {
                // 7.1.66 exposes this public cell. Its getTankInfo instead reports the whole column.
                Class<?> tile = Class.forName(type.tile, false, getClass().getClassLoader());
                localTank = type.column ? tile.getField("tank") : null;
                if (type.column ? !IFluidTank.class.isAssignableFrom(localTank.getType())
                    : !IFluidHandler.class.isAssignableFrom(tile)) {
                    throw new IllegalStateException("独立储罐接口不匹配");
                }
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("缺少独立储罐公开接口", ex);
            }
        }

        FluidTankInfo localInfo(TileEntity tile) {
            if (localTank != null) {
                try {
                    return ((IFluidTank) localTank.get(tile)).getInfo();
                } catch (IllegalAccessException ex) {
                    throw new IllegalStateException("无法读取单节储罐", ex);
                }
            }
            FluidTankInfo[] tanks = ((IFluidHandler) tile).getTankInfo(ForgeDirection.UNKNOWN);
            return tanks != null && tanks.length == 1 ? tanks[0] : null;
        }
    }
}
