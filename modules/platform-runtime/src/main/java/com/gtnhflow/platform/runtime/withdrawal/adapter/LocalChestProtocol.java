package com.gtnhflow.platform.runtime.withdrawal.adapter;

import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnhflow.api.publicapi.perception.StoragePort;

/** Wire identity only. G06 independently verifies the loaded mod, inventory and actual window. */
public final class LocalChestProtocol {

    private LocalChestProtocol() {}

    public static String blockAdapter(StoragePort.Kind kind) {
        switch (kind) {
            case DRAWER:
                return "storage_drawers";
            case AIMED_DRAWER:
                return "aimed_drawer";
            case FLUID_DRAWER:
                return "standalone_tank";
            case BARREL:
                return "jabba_barrel";
            case TANK:
                return "standalone_tank";
            default:
                throw new IllegalArgumentException("没有匹配的方块交互方式");
        }
    }

    public static Map<String, String> opening(StoragePort port) {
        Map<String, String> result = new LinkedHashMap<>();
        result.put("expectedContainerType", type(port.kind()));
        if (port.kind() == StoragePort.Kind.TERMINAL || port.kind() == StoragePort.Kind.HANDHELD) {
            result.put("receiptTimeoutMs", "10000");
        }
        port.face()
            .ifPresent(side -> result.put("interactFace", side.name()));
        result.put(
            "storagePort",
            port.kind()
                .name());
        return result;
    }

    private static String type(StoragePort.Kind kind) {
        switch (kind) {
            case LOCAL_CHEST:
                return "cpw.mods.ironchest.ContainerIronChest";
            case CHEST:
                return "net.minecraft.inventory.ContainerChest";
            case OUTPUT:
                return "com.gtnewhorizons.modularui.common.internal.wrapper.ModularUIContainer";
            case COVER:
            case TANK_WINDOW:
                return "com.cleanroommc.modularui.screen.ModularContainer";
            case TERMINAL:
            case HANDHELD:
                return "appeng.container.implementations.ContainerMEMonitorable";
            default:
                throw new IllegalArgumentException("该来源没有已识别的容器窗口");
        }
    }
}
