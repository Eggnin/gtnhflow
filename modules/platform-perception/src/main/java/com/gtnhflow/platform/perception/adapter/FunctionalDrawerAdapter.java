package com.gtnhflow.platform.perception.adapter;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidStack;

import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.StoragePort;

import cpw.mods.fml.common.Loader;

/** Functional Storage 1.2.5 public storage API. Controllers, linked and adaptive views are not independent bins. */
final class FunctionalDrawerAdapter {

    private static final String ROOT = "com.hfstudio.functionalstorage.";
    private final OptionalBridge<Reader> bridge = new OptionalBridge<>(
        "functional_drawers",
        "functionalstorage",
        Reader::new);

    PerceptionAdapterStatus status() {
        return bridge.status();
    }

    Optional<StoragePort> port(TileEntity tile) {
        if (tile == null || tile.isInvalid() || !status().available()) return Optional.empty();
        StoragePort.Kind kind;
        switch (tile.getClass()
            .getName()) {
            case ROOT + "common.tile.WoodDrawerTile":
            case ROOT + "common.tile.FramedDrawerTile":
            case ROOT + "common.tile.compact.CompactingDrawerTile":
                kind = StoragePort.Kind.AIMED_DRAWER;
                break;
            case ROOT + "common.tile.FluidDrawerTile":
                kind = StoragePort.Kind.FLUID_DRAWER;
                break;
            default:
                return Optional.empty();
        }
        return bridge.read(r -> r.port(tile, kind), Optional.empty());
    }

    Optional<Gt5uPerceptionAdapter.DirectStorageRead> read(TileEntity tile, Mc1710ItemKeyAdapter keys) {
        return port(tile).flatMap(
            port -> bridge.read(
                r -> Optional.of(r.read(tile, keys, port.kind() == StoragePort.Kind.FLUID_DRAWER)),
                Optional.empty()));
    }

    private static final class Reader {

        private final Method face, creative, items, fluids, count, snapshot, capacity, item, fluid, amount;

        Reader() {
            if (!"1.2.5".equals(
                Loader.instance()
                    .getIndexedModList()
                    .get("functionalstorage")
                    .getVersion())) {
                throw new IllegalStateException("未验证的 Functional Storage 版本");
            }
            try {
                ClassLoader loader = getClass().getClassLoader();
                Class<?> tile = Class.forName(ROOT + "common.tile.base.ControllableDrawerTile", false, loader);
                Class<?> block = Class.forName(ROOT + "common.block.base.DrawerBlock", false, loader);
                Class<?> storage = Class.forName(ROOT + "api.storage.IStorageHandler", false, loader);
                face = block.getMethod("getFrontFacing", int.class);
                creative = tile.getMethod("isCreative");
                items = tile.getMethod("getItemHandler");
                fluids = tile.getMethod("getFluidHandler");
                count = storage.getMethod("getStorageCount");
                snapshot = storage.getMethod("getSnapshot", int.class);
                capacity = storage.getMethod("getCapacity", int.class);
                item = Class.forName(ROOT + "api.storage.BigItemStack", false, loader)
                    .getMethod("getTemplate");
                fluid = Class.forName(ROOT + "api.storage.BigFluidStack", false, loader)
                    .getMethod("getTemplate");
                amount = Class.forName(ROOT + "api.storage.StorageSnapshot", false, loader)
                    .getMethod("getAmount");
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("抽屉公开接口不匹配", failure);
            }
        }

        Optional<StoragePort> port(TileEntity tile, StoragePort.Kind kind) {
            try {
                ForgeDirection dir = (ForgeDirection) face.invoke(null, tile.getBlockMetadata());
                if (dir == ForgeDirection.UNKNOWN || Boolean.TRUE.equals(creative.invoke(tile)))
                    return Optional.empty();
                return Optional.of(new StoragePort(kind, BlockFace.values()[dir.ordinal()]));
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("抽屉方向不可用", failure);
            }
        }

        Gt5uPerceptionAdapter.DirectStorageRead read(TileEntity tile, Mc1710ItemKeyAdapter keys, boolean liquid) {
            try {
                Object handler = (liquid ? fluids : items).invoke(tile);
                if (handler == null) throw new IllegalStateException("抽屉存储不可用");
                int size = (Integer) count.invoke(handler);
                if (size < 1 || size > 4) throw new IllegalStateException("不支持的抽屉布局");
                List<SlotSnapshot> inventory = new ArrayList<>();
                List<FluidSlotSnapshot> tanks = new ArrayList<>();
                for (int i = 0; i < size; i++) {
                    Object row = snapshot.invoke(handler, i);
                    long stored = (Long) amount.invoke(row);
                    if (liquid) {
                        long limit = (Long) capacity.invoke(handler, i);
                        FluidKey key = keys.fromFluidStack((FluidStack) fluid.invoke(row))
                            .orElse(null);
                        if (limit < 0 || stored < 0 || stored > limit || stored > 0 && key == null)
                            tanks.add(FluidSlotSnapshot.unknown(i));
                        else tanks.add(
                            stored == 0 ? FluidSlotSnapshot.empty(i, limit)
                                : FluidSlotSnapshot.occupied(i, key, stored, limit));
                    } else {
                        ItemKey key = keys.fromItemStack((ItemStack) item.invoke(row))
                            .orElse(null);
                        if (stored < 0 || stored > 0 && key == null) inventory.add(SlotSnapshot.unknown(i));
                        else inventory.add(stored == 0 ? SlotSnapshot.empty(i) : SlotSnapshot.occupied(i, key, stored));
                    }
                }
                return new Gt5uPerceptionAdapter.DirectStorageRead(inventory, tanks);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("抽屉读取失败", failure);
            }
        }
    }
}
