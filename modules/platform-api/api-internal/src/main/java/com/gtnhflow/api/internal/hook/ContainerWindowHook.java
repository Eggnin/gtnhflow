package com.gtnhflow.api.internal.hook;

import com.gtnhflow.api.publicapi.model.BlockPos3;

/**
 * Restricted hook for container session verification and transaction receipts.
 * The optional observation callbacks are for local diagnostics only. They cannot authorize
 * an action, establish window ownership or confirm an outcome.
 */
public interface ContainerWindowHook {

    ContainerHookDecision onWindowOpen(ContainerWindowEvent event);

    void onWindowClosed(int windowId, long closedAtMonotonicNanos);

    void onTransactionConfirmed(int windowId, short actionNumber, boolean accepted, long receivedAtMonotonicNanos);

    /** Main-thread post-application signals. The receiver must independently verify the live
     * container, target, round, full mapping and cursor. Neither signal grants ownership. */
    default void onWindowContentsApplied(int windowId, int slotCount, long now) {}

    default void onCursorApplied(boolean empty, long now) {}

    /** Fired only after vanilla actually wrote the player inventory on the client thread. */
    default void onInventorySlotApplied(int windowId, int slotIndex, long now) {}

    default void onNativeHandApplied(long now) {}

    /** Applied by the local play handler. No individual signal identifies a block's window. */
    default void onWindowInitialized(int windowId, int type, int slots, long now) {}

    default void onBlockStateApplied(BlockPos3 position, int blockId, int metadata, long now) {}

    default void onBlockActionApplied(BlockPos3 position, int blockId, int action, int value, long now) {}

    default void onBlockUseObserved(BlockPos3 position, int face, long monotonicNanos) {}

    /** An additional use of a held item can open its own screen without a block position. */
    default void onItemUseObserved(long monotonicNanos) {}

    default void onWindowIdObserved(int windowId, int windowType, int containerSlots, long monotonicNanos) {}

    default void onWindowItemsObserved(int windowId, WindowItemCounts counts, long monotonicNanos) {}

    /** The count uses the same encoding as {@link WindowItemCounts}. */
    default void onSlotUpdateObserved(int windowId, int slotIndex, int count, long monotonicNanos) {}

    default void onWindowClickObserved(int windowId, int slotIndex, int button, int mode, short actionNumber,
        long monotonicNanos) {}
}
