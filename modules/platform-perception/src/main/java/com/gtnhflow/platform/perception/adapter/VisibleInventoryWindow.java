package com.gtnhflow.platform.perception.adapter;

import java.lang.ref.WeakReference;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.platform.perception.WorldPerceptionService;

/** Passive ownership checks only. These observations never establish an automated window session. */
final class VisibleInventoryWindow {

    private WeakReference<Object> window = new WeakReference<>(null);
    private int windowId;
    private TargetRef owner;

    static Container foreground(Minecraft client) {
        Container open = client.thePlayer == null ? null : client.thePlayer.openContainer;
        return open != null && open.windowId > 0 && client.currentScreen instanceof GuiContainer
            && ((GuiContainer) client.currentScreen).inventorySlots == open ? open : null;
    }

    TargetRef authorizedTarget(Minecraft client, WorldPerceptionService service, Container open, TileEntity tile) {
        if (tile == null || tile.isInvalid() || tile.getWorldObj() != client.theWorld
            || !Mc1710WorldProbeAccess.loaded(client.theWorld, tile.xCoord, tile.zCoord)
            || client.theWorld.getTileEntity(tile.xCoord, tile.yCoord, tile.zCoord) != tile) return null;
        BlockPos3 pos = new BlockPos3(tile.xCoord, tile.yCoord, tile.zCoord);
        TargetRef target = service.resolveTarget(service.currentDimensionId(), pos, null).orElse(null);
        if (target == null || !matches(open, open.windowId, target)) return null;
        return service.evaluateSpatialAccess(target, AccessCapability.VIEW).allowed() ? target : null;
    }

    boolean matches(Object current, int id, TargetRef target) {
        if (current == null || id <= 0 || target == null) return false;
        if (window.get() != current) {
            window = new WeakReference<>(current);
            windowId = id;
            owner = target;
        }
        // Replacing a part, changing worlds or rebinding an id cannot retag an existing GUI cache.
        if (windowId != id || !target.equals(owner)) owner = null;
        return owner != null;
    }
}
