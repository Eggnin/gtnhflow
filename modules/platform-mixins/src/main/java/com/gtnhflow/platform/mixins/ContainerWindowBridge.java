package com.gtnhflow.platform.mixins;

import net.minecraft.block.Block;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.client.C0EPacketClickWindow;
import net.minecraft.network.play.server.S23PacketBlockChange;
import net.minecraft.network.play.server.S24PacketBlockAction;
import net.minecraft.network.play.server.S2DPacketOpenWindow;
import net.minecraft.network.play.server.S2FPacketSetSlot;
import net.minecraft.network.play.server.S30PacketWindowItems;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;

import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.WindowItemCounts;
import com.gtnhflow.api.publicapi.model.BlockPos3;

/**
 * Stateless client-main-thread forwarding helper invoked by thin early container mixins.
 * Extracts only immutable values without retaining {@link Container}, GUI, or packet references
 * (ARCHITECTURE_RULES.md §2.4 & §3.1).
 */
public final class ContainerWindowBridge {

    private ContainerWindowBridge() {}

    public static void onOutgoingPacket(Packet packet, long now) {
        // Even Netty's priority keep-alive reply goes through this method. Filter before checking the thread.
        if (packet instanceof C08PacketPlayerBlockPlacement) {
            C08PacketPlayerBlockPlacement use = (C08PacketPlayerBlockPlacement) packet;
            MixinHookGateway.activeSlot().dispatchObservation(() -> {
                int face = use.func_149568_f();
                int y = use.func_149571_d();
                // Air use has face 255 and y -1. Block Y is an unsigned byte on the wire.
                if (face == 255) return hook -> hook.onItemUseObserved(now);
                if (face < 0 || face > 5 || y < 0 || y > 255) {
                    return null;
                }
                BlockPos3 position = new BlockPos3(use.func_149576_c(), y, use.func_149570_e());
                return hook -> hook.onBlockUseObserved(position, face, now);
            });
        } else if (packet instanceof C0EPacketClickWindow) {
            C0EPacketClickWindow click = (C0EPacketClickWindow) packet;
            MixinHookGateway.activeSlot().dispatchObservation(() -> {
                int id = click.func_149548_c();
                int slot = click.func_149544_d();
                int button = click.func_149543_e();
                int mode = click.func_149542_h();
                short action = click.func_149547_f();
                return hook -> hook.onWindowClickObserved(id, slot, button, mode, action, now);
            });
        }
    }

    public static void onOpenWindow(S2DPacketOpenWindow packet, long now) {
        MixinHookGateway.activeSlot().dispatchObservation(() -> {
            int id = packet.func_148901_c();
            int type = packet.func_148899_d();
            int slots = packet.func_148898_f();
            return hook -> {
                hook.onWindowInitialized(id, type, slots, now);
                hook.onWindowIdObserved(id, type, slots, now);
            };
        });
    }

    public static void afterBlockChange(S23PacketBlockChange packet, long now) {
        MixinHookGateway.activeSlot().dispatchObservation(() -> {
            BlockPos3 pos = new BlockPos3(packet.func_148879_d(), packet.func_148878_e(), packet.func_148877_f());
            int block = Block.getIdFromBlock(packet.func_148880_c());
            int meta = packet.func_148881_g();
            return hook -> hook.onBlockStateApplied(pos, block, meta, now);
        });
    }

    public static void afterBlockAction(S24PacketBlockAction packet, long now) {
        MixinHookGateway.activeSlot().dispatchObservation(() -> {
            BlockPos3 pos = new BlockPos3(packet.func_148867_d(), packet.func_148866_e(), packet.func_148865_f());
            int block = Block.getIdFromBlock(packet.func_148868_c());
            int action = packet.func_148869_g();
            int value = packet.func_148864_h();
            return hook -> hook.onBlockActionApplied(pos, block, action, value, now);
        });
    }

    public static void onWindowItems(S30PacketWindowItems packet, long now) {
        MixinHookGateway.activeSlot().dispatchObservation(() -> {
            int id = packet.func_148911_c();
            ItemStack[] stacks = packet.func_148910_d();
            int[] counts = new int[stacks.length];
            for (int i = 0; i < stacks.length; i++) {
                counts[i] = count(stacks[i]);
            }
            WindowItemCounts snapshot = new WindowItemCounts(counts);
            return hook -> hook.onWindowItemsObserved(id, snapshot, now);
        });
    }

    public static void onSetSlot(S2FPacketSetSlot packet, long now) {
        MixinHookGateway.activeSlot().dispatchObservation(() -> {
            int id = packet.func_149175_c();
            int slot = packet.func_149173_d();
            int count = count(packet.func_149174_e());
            return hook -> hook.onSlotUpdateObserved(id, slot, count, now);
        });
    }

    private static int count(ItemStack stack) {
        if (stack == null) {
            return WindowItemCounts.EMPTY;
        }
        return stack.stackSize < 0 ? WindowItemCounts.UNKNOWN : stack.stackSize;
    }

    public static void afterWindowItems(S30PacketWindowItems packet, long now) {
        MixinHookGateway.activeSlot().dispatchObservation(() -> {
            int id = packet.func_148911_c();
            int count = packet.func_148910_d().length;
            return hook -> hook.onWindowContentsApplied(id, count, now);
        });
    }

    public static void afterSetSlot(S2FPacketSetSlot packet, long now) {
        MixinHookGateway.activeSlot().dispatchObservation(() -> {
            if (packet.func_149175_c() != -1 || packet.func_149173_d() != -1) return null;
            boolean empty = packet.func_149174_e() == null;
            return hook -> hook.onCursorApplied(empty, now);
        });
    }

    public static void afterInventorySlot(S2FPacketSetSlot packet, long now) {
        MixinHookGateway.activeSlot().dispatchObservation(() -> {
            int id = packet.func_149175_c();
            int slot = packet.func_149173_d();
            return hook -> hook.onInventorySlotApplied(id, slot, now);
        });
    }

    public static void afterNativeHand(long now) {
        MixinHookGateway.activeSlot().dispatchObservation(() -> hook -> hook.onNativeHandApplied(now));
    }

    /** Called at the screen write, after Forge cancellation/replacement and before focus changes. */
    public static boolean beforeScreenChange(GuiScreen previous, GuiScreen next, Container active,
        Container inventory, long now) {
        GuiContainer incoming = next instanceof GuiContainer ? (GuiContainer) next : null;
        return screenChange(MixinHookGateway.activeSlot(),
            previous instanceof GuiContainer ? ((GuiContainer) previous).inventorySlots : null,
            incoming == null ? null : incoming.inventorySlots, active, inventory, now,
            previous == null ? incoming : null);
    }

    /** A visible player screen always retains priority. Never replace Minecraft.currentScreen for packets. */
    public static GuiScreen inventoryReceiver(GuiScreen visible) {
        return visible == null ? MixinHookGateway.activeSlot().inventoryReceiver() : visible;
    }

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
        screenChange(slot, previousGuiContainer, incomingContainer, activeOpenContainer, playerInventoryContainer, now, null);
    }

    private static boolean screenChange(HookBindingSlot slot, Container previousGuiContainer,
        Container incomingContainer, Container activeOpenContainer, Container playerInventoryContainer, long now,
        GuiContainer candidate) {
        if (!slot.hasContainerHook() || previousGuiContainer == incomingContainer) {
            return false;
        }
        // closeScreenNoPacket already notified us if vanilla reset openContainer before display.
        boolean needsClose = previousGuiContainer != null && previousGuiContainer == activeOpenContainer
            && previousGuiContainer != playerInventoryContainer;
        ContainerWindowEvent opening = incomingContainer == null ? null : new ContainerWindowEvent(
            incomingContainer.windowId, incomingContainer.getClass().getName(), null, now);
        return slot.dispatchScreenChange(needsClose ? previousGuiContainer.windowId : 0, opening, now, candidate);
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
        slot.dispatchScreenChange(closingContainer.windowId, null, closedAtMonotonicNanos, null);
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
