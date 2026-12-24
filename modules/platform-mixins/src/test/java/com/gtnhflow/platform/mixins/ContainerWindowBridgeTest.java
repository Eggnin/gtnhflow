package com.gtnhflow.platform.mixins;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.client.C00PacketKeepAlive;
import net.minecraft.network.play.client.C01PacketChatMessage;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.client.C0EPacketClickWindow;
import net.minecraft.network.play.server.S2DPacketOpenWindow;
import net.minecraft.network.play.server.S2FPacketSetSlot;
import net.minecraft.network.play.server.S30PacketWindowItems;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.ContainerWindowHook;
import com.gtnhflow.api.internal.hook.WindowItemCounts;
import com.gtnhflow.api.internal.hook.WindowPresentation;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.model.BlockPos3;

final class ContainerWindowBridgeTest {

    private static GuiContainer screen(Container container) {
        return new GuiContainer(container) {
            @Override protected void drawGuiContainerBackgroundLayer(float partial, int x, int y) {
                Assertions.fail("The hidden candidate must never draw");
            }
        };
    }

    @Test
    void onlyTheExpectedCandidateCanCancelTheInitialScreenWrite() {
        GuiContainer incoming = screen(new StubContainer(0));
        GuiContainer manual = screen(new StubContainer(4));
        StubContainer player = new StubContainer(0);
        List<GuiContainer> held = new ArrayList<>();
        WindowPresentation<GuiContainer> screens = new WindowPresentation<GuiContainer>() {
            @Override public boolean hold(GuiContainer candidate) {
                if (candidate != incoming) return false;
                held.add(candidate);
                return true;
            }
            @Override public GuiContainer inventoryReceiver() { return held.isEmpty() ? null : held.get(0); }
        };
        PlatformMixinHookBinding live = new PlatformMixinHookBinding(e -> Assertions.fail(e.reasonCode()), screens);
        try {
            live.bindContainerHook(new RecordingContainerHook(ContainerHookDecision.PASS_THROUGH));
            Assertions.assertFalse(ContainerWindowBridge.beforeScreenChange(null, incoming, player, player, 1));
            live.bindContainerHook(new RecordingContainerHook(ContainerHookDecision.HOLD_FOR_SYNC));
            Assertions.assertFalse(ContainerWindowBridge.beforeScreenChange(null, manual, player, player, 2));
            Assertions.assertFalse(ContainerWindowBridge.beforeScreenChange(new GuiScreen(), incoming, player, player, 3));
            Assertions.assertTrue(held.isEmpty());
            Assertions.assertTrue(ContainerWindowBridge.beforeScreenChange(null, incoming, player, player, 4));
            Assertions.assertSame(incoming, held.get(0));
            Assertions.assertEquals(0, incoming.inventorySlots.windowId);
            incoming.inventorySlots.windowId = 7;
            Assertions.assertSame(incoming, ContainerWindowBridge.inventoryReceiver(null));
            Assertions.assertSame(manual, ContainerWindowBridge.inventoryReceiver(manual));
        } finally {
            live.unbindAll();
        }
        Assertions.assertNull(ContainerWindowBridge.inventoryReceiver(null));
        Assertions.assertFalse(ContainerWindowBridge.beforeScreenChange(null, incoming, player, player, 5));
    }

    @Test
    void rebindingOrAttachmentFailureLeavesTheIncomingGuiAlone() {
        List<DiagnosticsEvent> errors = new ArrayList<>();
        WindowPresentation<GuiContainer> broken = new WindowPresentation<GuiContainer>() {
            @Override public boolean hold(GuiContainer candidate) { throw new IllegalStateException(); }
            @Override public GuiContainer inventoryReceiver() { throw new IllegalStateException(); }
        };
        PlatformMixinHookBinding live = new PlatformMixinHookBinding(errors::add, broken);
        GuiContainer candidate = screen(new StubContainer(0));
        try {
            live.bindContainerHook(new RecordingContainerHook(ContainerHookDecision.HOLD_FOR_SYNC) {
                @Override public ContainerHookDecision onWindowOpen(ContainerWindowEvent event) {
                    live.unbindAll();
                    return ContainerHookDecision.HOLD_FOR_SYNC;
                }
            });
            Assertions.assertFalse(ContainerWindowBridge.beforeScreenChange(null, candidate, null, null, 1));
            Assertions.assertTrue(errors.isEmpty());
            live.bindContainerHook(new RecordingContainerHook(ContainerHookDecision.HOLD_FOR_SYNC));
            Assertions.assertFalse(ContainerWindowBridge.beforeScreenChange(null, candidate, null, null, 2));
            Assertions.assertNull(ContainerWindowBridge.inventoryReceiver(null));
            Assertions.assertEquals(2, errors.size());
        } finally {
            live.unbindAll();
        }
    }

    private final HookBindingSlot slot = new HookBindingSlot();
    private final PlatformMixinHookBinding binding = new PlatformMixinHookBinding(
        slot, event -> Assertions.fail(event.reasonCode()));

    @Test
    void unboundBridgeAlwaysPassesThroughAndIgnoresCallbacks() {
        StubContainer container = new StubContainer(5);
        S32PacketConfirmTransaction tx = new S32PacketConfirmTransaction(5, (short) 11, true);

        ContainerWindowBridge.onScreenChange(slot, null, container, null, null, 100L);
        ContainerWindowBridge.onPlayerCloseScreen(slot, container, 200L);
        ContainerWindowBridge.onScreenChange(slot, container, null, container, new StubContainer(0), 300L);
        ContainerWindowBridge.onConfirmTransaction(slot, tx, 400L);
        Assertions.assertEquals(5, container.windowId);
        Assertions.assertTrue(tx.func_148888_e());
    }

    @Test
    void displayOnlyObservesPreStampWindowEvenIfHookRequestsSuppression() {
        RecordingContainerHook hook = new RecordingContainerHook(ContainerHookDecision.SUPPRESS_GUI_OPEN);
        binding.bindContainerHook(hook);

        StubContainer chestContainer = new StubContainer(0);
        ContainerWindowBridge.onScreenChange(slot, null, chestContainer, null, null, 12_345L);

        Assertions.assertEquals(0, chestContainer.windowId);
        Assertions.assertEquals(1, hook.openEvents.size());
        ContainerWindowEvent event = hook.openEvents.get(0);
        Assertions.assertEquals(0, event.windowId());
        Assertions.assertEquals(StubContainer.class.getName(), event.containerTypeName());
        Assertions.assertFalse(event.targetPosition().isPresent());
        Assertions.assertEquals(12_345L, event.receivedAtMonotonicNanos());

        // handleOpenWindow sets the real ID only after displayGUIChest returns.
        chestContainer.windowId = 99;
        Assertions.assertEquals(0, event.windowId());

        // Null container preserves vanilla pass-through without notifying hook
        ContainerWindowBridge.onScreenChange(slot, null, null, null, null, 12_500L);
        Assertions.assertEquals(1, hook.openEvents.size());
    }

    @Test
    void sameContainerRedisplayIsIgnoredButDifferentContainersWithReusedIdAreDistinct() {
        RecordingContainerHook hook = new RecordingContainerHook(ContainerHookDecision.PASS_THROUGH);
        binding.bindContainerHook(hook);
        StubContainer old = new StubContainer(7);
        StubContainer other = new StubContainer(7);
        ContainerWindowBridge.onScreenChange(slot, old, old, old, null, 10L);
        Assertions.assertTrue(hook.closedWindowIds.isEmpty());
        Assertions.assertTrue(hook.openEvents.isEmpty());

        ContainerWindowBridge.onScreenChange(slot, old, other, old, null, 11L);
        Assertions.assertEquals(1, hook.closedWindowIds.size());
        Assertions.assertEquals(7, hook.closedWindowIds.get(0).intValue());
        Assertions.assertEquals(1, hook.openEvents.size());
        Assertions.assertEquals(7, hook.openEvents.get(0).windowId());
    }

    @Test
    void windowCloseCoversPlayerCloseAndFallbackWithoutDuplicateInventoryClose() {
        RecordingContainerHook hook = new RecordingContainerHook(ContainerHookDecision.PASS_THROUGH);
        binding.bindContainerHook(hook);

        StubContainer playerInv = new StubContainer(0);
        StubContainer serverContainer = new StubContainer(9);

        // 1. Canonical EntityClientPlayerMP.closeScreenNoPacket() path
        ContainerWindowBridge.onPlayerCloseScreen(slot, serverContainer, 1_000L);
        Assertions.assertEquals(1, hook.closedWindowIds.size());
        Assertions.assertEquals(Integer.valueOf(9), hook.closedWindowIds.get(0));
        Assertions.assertEquals(Long.valueOf(1_000L), hook.closedTimestamps.get(0));

        // After closeScreenNoPacket resets openContainer -> inventoryContainer, fallback close MUST NOT double-fire
        ContainerWindowBridge.onScreenChange(slot, serverContainer, null, playerInv, playerInv, 1_010L);
        Assertions.assertEquals(1, hook.closedWindowIds.size());

        // 2. Direct displayGuiScreen replacement without closeScreenNoPacket fires fallback close once
        ContainerWindowBridge.onScreenChange(slot, serverContainer, null, serverContainer, playerInv, 2_000L);
        Assertions.assertEquals(2, hook.closedWindowIds.size());
        Assertions.assertEquals(Integer.valueOf(9), hook.closedWindowIds.get(1));
        Assertions.assertEquals(Long.valueOf(2_000L), hook.closedTimestamps.get(1));

        // 3. Personal inventory container must not trigger duplicate fallback close
        ContainerWindowBridge.onScreenChange(slot, playerInv, null, playerInv, playerInv, 2_500L);
        ContainerWindowBridge.onPlayerCloseScreen(slot, playerInv, 2_501L);
        Assertions.assertEquals(2, hook.closedWindowIds.size());
    }

    @Test
    void confirmTransactionForwardsAcceptedAndRejectedReceiptsAndStopsAfterUnbind() {
        RecordingContainerHook hook = new RecordingContainerHook(ContainerHookDecision.PASS_THROUGH);
        binding.bindContainerHook(hook);

        S32PacketConfirmTransaction accepted = new S32PacketConfirmTransaction(3, (short) 42, true);
        S32PacketConfirmTransaction rejected = new S32PacketConfirmTransaction(3, (short) 43, false);

        ContainerWindowBridge.onConfirmTransaction(slot, accepted, 5_000L);
        ContainerWindowBridge.onConfirmTransaction(slot, rejected, 6_000L);
        ContainerWindowBridge.onConfirmTransaction(slot, null, 6_500L);

        Assertions.assertEquals(2, hook.transactions.size());
        Assertions.assertEquals("w=3,a=42,ok=true,t=5000", hook.transactions.get(0));
        Assertions.assertEquals("w=3,a=43,ok=false,t=6000", hook.transactions.get(1));

        // Unbind stops further forwarding cleanly
        binding.unbindAll();
        ContainerWindowBridge.onConfirmTransaction(slot, accepted, 7_000L);
        ContainerWindowBridge.onScreenChange(slot, null, new StubContainer(3), null, null, 8_000L);
        Assertions.assertEquals(2, hook.transactions.size());
        Assertions.assertEquals(0, hook.openEvents.size());
    }

    @Test
    void onlyBlockFacesAndClickMetadataAreObservedWithoutInspectingItemsOrTitles() {
        List<String> observations = new ArrayList<>();
        PlatformMixinHookBinding live = new PlatformMixinHookBinding(event -> Assertions.fail(event.reasonCode()));
        RecordingContainerHook hook = new RecordingContainerHook(ContainerHookDecision.PASS_THROUGH) {
            @Override
            public void onBlockUseObserved(BlockPos3 position, int face, long now) {
                observations.add(position + "/" + face + "/" + now);
            }

            @Override
            public void onWindowIdObserved(int id, int type, int slots, long now) {
                observations.add(id + "/" + type + "/" + slots + "/" + now);
            }

            @Override
            public void onWindowClickObserved(int id, int index, int button, int mode, short action, long now) {
                observations.add(id + "/" + index + "/" + button + "/" + mode + "/" + action + "/" + now);
            }
        };
        try {
            live.bindContainerHook(hook);
            ContainerWindowBridge.onOutgoingPacket(use(-1, 255), 1);
            ContainerWindowBridge.onOutgoingPacket(use(-1, 0), 2);
            ContainerWindowBridge.onOutgoingPacket(use(256, 1), 3);
            ContainerWindowBridge.onOutgoingPacket(use(64, 6), 4);
            ContainerWindowBridge.onOutgoingPacket(use(64, 5), 5);
            ContainerWindowBridge.onOpenWindow(new S2DPacketOpenWindow(9, 2, "private", 27, true) {
                @Override
                public String func_148902_e() {
                    throw new AssertionError("title");
                }
            }, 6);
            ContainerWindowBridge.onOutgoingPacket(new C0EPacketClickWindow(9, -999, 1, 4, null, (short) -7) {
                @Override
                public ItemStack func_149546_g() {
                    throw new AssertionError("clicked item");
                }
            }, 7);
            Assertions.assertEquals(Arrays.asList("(-1, 64, -1)/5/5", "9/2/27/6", "9/-999/1/4/-7/7"), observations);
            Assertions.assertTrue(hook.openEvents.isEmpty());
            Assertions.assertTrue(hook.transactions.isEmpty());
        } finally {
            live.unbindAll();
        }
    }

    private static C08PacketPlayerBlockPlacement use(int y, int face) {
        return new C08PacketPlayerBlockPlacement(-1, y, -1, face, null, 0, 0, 0) {
            @Override
            public ItemStack func_149574_g() {
                throw new AssertionError("held item");
            }
        };
    }

    @Test
    void copiesOnlyCountsBeforePacketReuseAndPreservesCursorAndZero() {
        List<WindowItemCounts> snapshots = new ArrayList<>();
        List<String> updates = new ArrayList<>();
        PlatformMixinHookBinding live = new PlatformMixinHookBinding(event -> Assertions.fail(event.reasonCode()));
        try {
            live.bindContainerHook(new RecordingContainerHook(ContainerHookDecision.PASS_THROUGH) {
                @Override
                public void onWindowItemsObserved(int id, WindowItemCounts counts, long now) {
                    Assertions.assertEquals(8, id);
                    Assertions.assertEquals(11L, now);
                    snapshots.add(counts);
                }

                @Override
                public void onSlotUpdateObserved(int id, int index, int count, long now) {
                    updates.add(id + "/" + index + "/" + count + "/" + now);
                }
            });
            S30PacketWindowItems items = new S30PacketWindowItems(8, Arrays.asList(null, null, null, null));
            ItemStack[] stacks = items.func_148910_d();
            stacks[1] = new ItemStack((Item) null, 0);
            stacks[2] = new ItemStack((Item) null, -1);
            stacks[3] = new ItemStack((Item) null, 17);
            ContainerWindowBridge.onWindowItems(items, 11);
            Assertions.assertEquals(-1, stacks[2].stackSize);
            ContainerWindowBridge.onSetSlot(new S2FPacketSetSlot(-1, -1, stacks[3]), 12);
            ContainerWindowBridge.onSetSlot(new S2FPacketSetSlot(8, 2, stacks[2]), 13);
            ContainerWindowBridge.onSetSlot(new S2FPacketSetSlot(8, 1, stacks[1]), 14);
            ContainerWindowBridge.onSetSlot(new S2FPacketSetSlot(8, 0, null), 15);
            stacks[3].stackSize = 99;
            stacks[1] = null;
            WindowItemCounts counts = snapshots.get(0);
            Assertions.assertEquals(4, counts.size());
            Assertions.assertEquals(WindowItemCounts.EMPTY, counts.countAt(0));
            Assertions.assertEquals(0, counts.countAt(1));
            Assertions.assertEquals(WindowItemCounts.UNKNOWN, counts.countAt(2));
            Assertions.assertEquals(17, counts.countAt(3));
            Assertions.assertEquals(Arrays.asList("-1/-1/17/12", "8/2/-2/13", "8/1/0/14", "8/0/-1/15"), updates);
        } finally {
            live.unbindAll();
        }
    }

    @Test
    void rebindDuringExtractionDropsTheObservationEvenForTheSameHookInstance() {
        PlatformMixinHookBinding live = new PlatformMixinHookBinding(event -> Assertions.fail(event.reasonCode()));
        RecordingContainerHook hook = new RecordingContainerHook(ContainerHookDecision.PASS_THROUGH) {
            @Override
            public void onWindowIdObserved(int id, int type, int slots, long now) {
                Assertions.fail("crossed session boundary");
            }
        };
        try {
            live.bindContainerHook(hook);
            ContainerWindowBridge.onOpenWindow(new S2DPacketOpenWindow(2, 0, "", 9, false) {
                @Override
                public int func_148898_f() {
                    live.unbindAll();
                    live.bindContainerHook(hook);
                    return super.func_148898_f();
                }
            }, 11);
        } finally {
            live.unbindAll();
        }
    }

    @Test
    void filtersPriorityTrafficBeforeThreadCheckAndIsolatesExtractionAndHookFailures() {
        List<DiagnosticsEvent> errors = new ArrayList<>();
        PlatformMixinHookBinding live = new PlatformMixinHookBinding(errors::add);
        S2FPacketSetSlot broken = new S2FPacketSetSlot() {
            @Override
            public ItemStack func_149174_e() {
                throw new NoSuchMethodError("private");
            }
        };
        try {
            ContainerWindowBridge.onSetSlot(broken, 0);
            live.bindContainerHook(new RecordingContainerHook(ContainerHookDecision.PASS_THROUGH) {
                @Override
                public void onSlotUpdateObserved(int id, int index, int count, long now) {
                    throw new IllegalStateException("private");
                }
            });
            CompletableFuture.runAsync(() -> {
                ContainerWindowBridge.onOutgoingPacket(new C00PacketKeepAlive() {
                    @Override
                    public int func_149460_c() {
                        throw new AssertionError("keep alive");
                    }
                }, 1);
                ContainerWindowBridge.onOutgoingPacket(new C01PacketChatMessage("private") {
                    @Override
                    public String func_149439_c() {
                        throw new AssertionError("chat");
                    }

                    @Override
                    public String serialize() {
                        throw new AssertionError("serialized chat");
                    }
                }, 2);
                ContainerWindowBridge.onSetSlot(broken, 3);
            }).join();
            Assertions.assertEquals(1, errors.size());
            Assertions.assertEquals("MIXIN_WRONG_THREAD", errors.get(0).reasonCode());
            ContainerWindowBridge.onSetSlot(broken, 4);
            ContainerWindowBridge.onSetSlot(new S2FPacketSetSlot(1, 2, null), 5);
            Assertions.assertEquals(3, errors.size());
            Assertions.assertTrue(errors.get(1).message().contains("NoSuchMethodError"));
            Assertions.assertTrue(errors.get(2).message().contains("IllegalStateException"));
            errors.forEach(error -> Assertions.assertFalse(error.message().contains("private")));
        } finally {
            live.unbindAll();
        }
    }

    private static final class StubContainer extends Container {

        StubContainer(int windowId) {
            this.windowId = windowId;
        }

        @Override
        public boolean canInteractWith(EntityPlayer player) {
            return true;
        }
    }

    private static class RecordingContainerHook implements ContainerWindowHook {

        private final ContainerHookDecision openDecision;
        final List<ContainerWindowEvent> openEvents = new ArrayList<ContainerWindowEvent>();
        final List<Integer> closedWindowIds = new ArrayList<Integer>();
        final List<Long> closedTimestamps = new ArrayList<Long>();
        final List<String> transactions = new ArrayList<String>();

        RecordingContainerHook(ContainerHookDecision openDecision) {
            this.openDecision = openDecision;
        }

        @Override
        public ContainerHookDecision onWindowOpen(ContainerWindowEvent event) {
            openEvents.add(event);
            return openDecision;
        }

        @Override
        public void onWindowClosed(int windowId, long closedAtMonotonicNanos) {
            closedWindowIds.add(Integer.valueOf(windowId));
            closedTimestamps.add(Long.valueOf(closedAtMonotonicNanos));
        }

        @Override
        public void onTransactionConfirmed(
            int windowId,
            short actionNumber,
            boolean accepted,
            long receivedAtMonotonicNanos) {
            transactions.add(
                "w=" + windowId + ",a=" + actionNumber + ",ok=" + accepted + ",t=" + receivedAtMonotonicNanos);
        }
    }
}
