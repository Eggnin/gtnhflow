package com.gtnhflow.platform.motor.container;

import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.publicapi.action.ActionKind;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.ItemKey;

/** Optional main-thread transport for windows whose server id is assigned after GUI creation. */
public interface WindowTransport {

    /** May be thrown only before entering the vanilla send routine. */
    final class NotSent extends RuntimeException {
        public NotSent(String message) { super(message); }
    }

    boolean supports(ActionKind kind, TargetRef target, Map<String, String> parameters);

    /** A display notification is only a candidate. It never authorizes suppression or a click. */
    boolean observeDisplay(ContainerWindowEvent event);

    /** Resolve the actual live inventory after vanilla has applied a full update. */
    Optional<ContainerWindowEvent> identify(int windowId, int slotCount, long now);

    boolean matches(int windowId, TargetRef target);

    /** A candidate without an inventory owner must complete the server's block-use response first. */
    default ChestOpenSequence chestOpening() { return null; }

    default boolean captureChestWindow(int id) { return false; }

    default boolean networkWindow() { return false; }
    default boolean machineWindow() { return false; }
    /** A live window with distinct, verified ordinary input, output and backpack slots. */
    default Optional<WindowLayout> mappedLayout() { return Optional.empty(); }
    default boolean canPlaceFromPlayer(int source, int target) { return false; }
    default long internalCount(ItemKey key) { return -1; }

    default boolean canTakeOne(ItemKey item) { return false; }

    default boolean canFill(Map<String,String> params) { return false; }

    default boolean selectedCarrier(int index, ItemKey key) { return false; }

    default boolean awaitingInventory() { return false; }

    default String verifiedType(String raw) { return raw; }

    default void prepareOpen(TargetRef target, Map<String, String> parameters) {}

    /** Hide only an owned window with a complete verified baseline, before the next task tick. */
    boolean enterSilentMode(int windowId, TargetRef target);

    /** Relinquish the exact owned window without closing it, clicking or clearing the cursor. */
    void release();

    default void tick() {}

    default void discardSession() { release(); }

    /** A competing player request cannot be treated as our own server response. */
    boolean sending();
}
