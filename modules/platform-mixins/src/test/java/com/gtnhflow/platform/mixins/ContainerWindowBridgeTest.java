package com.gtnhflow.platform.mixins;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.ContainerWindowHook;

final class ContainerWindowBridgeTest {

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

    private static final class StubContainer extends Container {

        StubContainer(int windowId) {
            this.windowId = windowId;
        }

        @Override
        public boolean canInteractWith(EntityPlayer player) {
            return true;
        }
    }

    private static final class RecordingContainerHook implements ContainerWindowHook {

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
