package com.gtnhflow.platform.motor.adapter;

import java.lang.ref.WeakReference;
import java.util.Optional;

import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.platform.motor.container.WindowLayout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;

/** Read-only evidence for an ordinary foreground window. Never enters silent mode or changes focus. */
final class VisibleWindowSource implements WindowLayout.Source {

    static final String TYPE = "com.cleanroommc.modularui.screen.ModularContainer";
    private final Thread clientThread = Thread.currentThread();
    private WeakReference<Container> observed = new WeakReference<>(null);
    private int id;
    private WindowLayout layout;

    @Override
    public boolean recognizes(String type) {
        return TYPE.equals(type);
    }

    private Container current(int windowId) {
        if (Thread.currentThread() != clientThread) throw new IllegalStateException("窗口观察仅限客户端主线程");
        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayer player = mc.thePlayer;
        if (player == null || player.worldObj != mc.theWorld || !(mc.currentScreen instanceof GuiContainer)
            || player.openContainer == null || player.openContainer.windowId != windowId
            || !recognizes(player.openContainer.getClass().getName())
            || ((GuiContainer) mc.currentScreen).inventorySlots != player.openContainer) return null;
        return player.openContainer;
    }

    @Override
    public Optional<WindowLayout> inspect(int windowId, int count) {
        layout = null;
        Container window = current(windowId);
        if (window == null || window.inventorySlots.size() != count) return Optional.empty();
        Optional<BlockPos3> position = ModularUiProtocolAdapter.extractTargetPosition(window);
        if (!position.isPresent()) return Optional.empty();
        Optional<WindowLayout> result = ModularWindowLayout.inspect(window, position.get());
        if (result.isPresent()) {
            observed = new WeakReference<>(window);
            id = windowId;
            layout = result.get();
        }
        return result;
    }

    @Override
    public boolean stillCurrent(WindowLayout expected) {
        Container window = current(id);
        if (window == null || window != observed.get() || expected != layout) return false;
        Optional<WindowLayout> actual = ModularWindowLayout.inspect(window, expected.position());
        return actual.filter(value -> value.count() == expected.count() && value.inputs().equals(expected.inputs())
            && value.outputs().equals(expected.outputs()) && value.backpack().equals(expected.backpack())).isPresent();
    }
}
