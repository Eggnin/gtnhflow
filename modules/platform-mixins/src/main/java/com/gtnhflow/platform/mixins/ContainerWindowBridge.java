package com.gtnhflow.platform.mixins;

import net.minecraft.inventory.Container;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;

import com.gtnhflow.api.internal.hook.ContainerWindowEvent;

/**
 * Stateless client-main-thread forwarding helper invoked by thin early container mixins.
 * Extracts only immutable values without retaining {@link Container}, GUI, or packet references
 * (ARCHITECTURE_RULES.md §2.4 & §3.1).
 */
public final class ContainerWindowBridge {

    private ContainerWindowBridge() {}

    /**
     * Display is notification-only. S2D stamps the server ID after displayGuiScreen returns and supplies
     * no block coordinates. An unverified player GUI must never be cancelled or replace openContainer here.
     */
    public static void onScreenChange(
        Container previousGuiContainer,
        Container incomingContainer,
        Container activeOpenContainer,
        Container playerInventoryContainer,
        long now) {
        onScreenChange(MixinHookGateway.activeSlot(),
            previousGuiContainer, incomingContainer, activeOpenContainer, playerInventoryContainer, now);
    }

    static void onScreenChange(
        HookBindingSlot slot,
        Container previousGuiContainer,
        Container incomingContainer,
        Container activeOpenContainer,
        Container playerInventoryContainer,
        long now) {
        if (!slot.hasContainerHook() || previousGuiContainer == incomingContainer) {
            return;
        }
        // closeScreenNoPacket already notified us if vanilla reset openContainer before display.
        boolean needsClose = previousGuiContainer != null && previousGuiContainer == activeOpenContainer
            && previousGuiContainer != playerInventoryContainer;
        ContainerWindowEvent opening = incomingContainer == null ? null : new ContainerWindowEvent(
            incomingContainer.windowId, incomingContainer.getClass().getName(), null, now);
        slot.dispatchScreenChange(needsClose ? previousGuiContainer.windowId : 0, opening, now);
    }

    public static void onPlayerCloseScreen(Container closingContainer, long closedAtMonotonicNanos) {
        onPlayerCloseScreen(MixinHookGateway.activeSlot(), closingContainer, closedAtMonotonicNanos);
    }

    static void onPlayerCloseScreen(
        HookBindingSlot slot,
        Container closingContainer,
        long closedAtMonotonicNanos) {
        if (!slot.hasContainerHook() || closingContainer == null || closingContainer.windowId <= 0) {
            return;
        }
        slot.dispatchScreenChange(closingContainer.windowId, null, closedAtMonotonicNanos);
    }

    public static void onConfirmTransaction(S32PacketConfirmTransaction packet, long receivedAtMonotonicNanos) {
        onConfirmTransaction(MixinHookGateway.activeSlot(), packet, receivedAtMonotonicNanos);
    }

    static void onConfirmTransaction(
        HookBindingSlot slot,
        S32PacketConfirmTransaction packet,
        long receivedAtMonotonicNanos) {
        if (!slot.hasContainerHook() || packet == null) {
            return;
        }
        slot.dispatchTransactionConfirmed(
            packet.func_148889_c(),
            packet.func_148890_d(),
            packet.func_148888_e(),
            receivedAtMonotonicNanos);
    }
}
