package com.gtnhflow.platform.motor.container;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import com.gtnhflow.api.internal.hook.ContainerHookDecision;
import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.motor.MotorExecutionReport;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.platform.motor.MotorPlayerController;
import com.gtnhflow.platform.motor.MotorReasonCodes;

/** One S30 followed by its cursor S2F. Neither the display callback nor a timer can bind a window. */
public final class AppliedWindowSync {

    public interface Publisher {
        void publish(ContainerSessionId id, List<SlotSnapshot> contents, List<SlotSnapshot> backpack);
    }

    private final MotorPlayerController player;
    private final AtomicExecutionCoordinator coordinator;
    private final WindowTransport transport;
    private Publisher publisher;
    private ContainerSessionId pending;
    private List<SlotSnapshot> contents;
    private List<SlotSnapshot> backpack;
    private long received;
    private boolean opening;
    private boolean cursorReceived;

    public AppliedWindowSync(MotorPlayerController player, AtomicExecutionCoordinator coordinator) {
        this.player = player;
        this.coordinator = coordinator;
        transport = player.windowTransport().orElse(null);
    }

    public void bind(Publisher publisher) {
        this.publisher = publisher;
    }

    public boolean deferDisplay(ContainerWindowEvent event) {
        if (transport == null || !coordinator.canHoldDisplay(event.receivedAtMonotonicNanos())
            || !transport.observeDisplay(event)) return false;
        ChestOpenSequence chest = openingChest();
        if (chest != null) chest.display(event.windowId(), event.receivedAtMonotonicNanos());
        return true;
    }

    private ChestOpenSequence openingChest() {
        return transport != null && coordinator.awaitingOpen() ? transport.chestOpening() : null;
    }

    public MotorExecutionReport blockUse(BlockPos3 position, int face, long now) {
        ChestOpenSequence chest = openingChest();
        if (chest != null && transport.sending()) chest.use(position, face, now);
        return competingAction();
    }

    public void windowInitialized(int id, int type, int slots, long now) {
        ChestOpenSequence chest = openingChest();
        if (chest != null) chest.window(id, type, slots, transport.captureChestWindow(id), now);
    }

    public void blockState(BlockPos3 position, int block, int meta, long now) {
        ChestOpenSequence chest = openingChest();
        if (chest != null) chest.blockState(position, block, meta, now);
    }

    public void blockAction(BlockPos3 position, int block, int action, int users, long now) {
        ChestOpenSequence chest = openingChest();
        if (chest != null) chest.blockAction(position, block, action, users, now);
    }

    public MotorExecutionReport competingAction() {
        if (transport == null || transport.sending() || !inUse()) return null;
        return abort();
    }

    public MotorExecutionReport windowClosed(int id, long now) {
        ChestOpenSequence chest = openingChest();
        if (chest != null && id > 0 && chest.id() == id) return abort();
        return coordinator.onWindowClosed(id, now);
    }

    public MotorExecutionReport contentsApplied(int id, int count, long now) {
        ChestOpenSequence chest = openingChest();
        if (chest != null) {
            chest.contents(id, count, now);
            return null;
        }
        return bindContents(id, count, now);
    }

    private MotorExecutionReport bindContents(int id, int count, long now) {
        if (transport == null || !inUse() || id == 0) return null;
        if (pending != null || publisher == null) return abort();
        opening = coordinator.awaitingOpen();
        if (!opening && !coordinator.awaitingClickResync()) return abort();
        Optional<ContainerWindowEvent> identified = transport.identify(id, count, now);
        if (!identified.isPresent()) return abort();
        if (opening) {
            List<MotorExecutionReport> failures = new ArrayList<>();
            if (coordinator.onWindowOpen(identified.get(), failures) != ContainerHookDecision.SUPPRESS_GUI_OPEN) {
                return failures.isEmpty() ? abort() : failures.get(0);
            }
        }
        pending = coordinator.activeContainerSession().orElse(null);
        if (pending == null || pending.windowId() != id || !transport.matches(id, pending.targetRef())) return abort();
        contents = Collections.unmodifiableList(new ArrayList<>(player.readContainerSlots(id)));
        backpack = Collections.unmodifiableList(new ArrayList<>(player.readPlayerInventorySlots()));
        if (contents.isEmpty() && !transport.networkWindow() || contents.size() + 36 != count || !SlotDeltaVerifier.completeInventory(backpack)
            || !SlotDeltaVerifier.sameLayout(contents, contents)) return abort();
        received = now;
        return null;
    }

    public MotorExecutionReport cursorApplied(boolean empty, long now) {
        ChestOpenSequence chest = openingChest();
        if (chest != null) {
            chest.cursor(empty, now);
            return null;
        }
        ContainerSessionId round = pending;
        if (round == null) return null;
        int id = round.windowId();
        SlotSnapshot cursor = player.readCursorSlot();
        if (now < received || !coordinator.activeContainerSession().filter(round::equals).isPresent()
            || !transport.matches(id, round.targetRef()) || !SlotDeltaVerifier.validCursor(cursor)
            || empty != SlotSnapshot.empty(0).equals(cursor)
            || !SlotDeltaVerifier.sameSlots(contents, player.readContainerSlots(id))
            || !SlotDeltaVerifier.sameSlots(backpack, player.readPlayerInventorySlots())) return abort();
        if (opening && !empty) return abort();
        if (opening && transport.awaitingInventory()) {
            cursorReceived = true;
            return null;
        }
        pending = null;
        cursorReceived = false;
        if (opening && !transport.enterSilentMode(id, round.targetRef())) return abort();
        return coordinator.onWindowItemsSynced(id, contents, backpack, cursor, now);
    }

    public void publishConfirmed(MotorExecutionReport report) {
        if (transport == null || publisher == null || report.state() != ActionOutcomeState.CONFIRMED) return;
        coordinator.verifiedBaseline().filter(s -> report.containerSessionId().filter(s.sessionId()::equals).isPresent())
            .ifPresent(s -> publisher.publish(s.sessionId(), s.containerSlots(), s.playerSlots()));
    }

    /** A physical output can refill while the window is open. Amend exactly one mapped
     * server-written slot, only between transactions, never in place of an initial baseline. */
    public void physicalSlotApplied(int id, int index, long now) {
        ChestOpenSequence chest = openingChest();
        if (chest != null) {
            chest.slot(id, index, now);
            return;
        }
        if (id <= 0 || pending != null || transport == null || !transport.machineWindow() || publisher == null) return;
        ContainerSessionState state = coordinator.verifiedBaseline().orElse(null);
        if (state == null || state.windowId() != id || state.inFlightClickActionId() != null
            || now < state.lastEvidenceNanos() || !transport.matches(id,state.targetRef())
            || !player.backingSlots(id,state.targetRef()).containsValue(index)) return;
        List<SlotSnapshot> next = player.readContainerSlots(id);
        if (!SlotDeltaVerifier.sameLayout(state.containerSlots(),next)
            || !SlotDeltaVerifier.sameSlots(state.playerSlots(),player.readPlayerInventorySlots())
            || !state.cursorSlot().equals(player.readCursorSlot())) return;
        for (SlotSnapshot row : next) {
            if (row.slotIndex() != index && !state.containerSlots().contains(row)) return;
        }
        if (SlotDeltaVerifier.sameSlots(state.containerSlots(),next)) return;
        coordinator.amendMappedSlot(state,next,now);
        publisher.publish(state.sessionId(),state.containerSlots(),state.playerSlots());
    }

    public void releaseIfIdle() {
        if (transport != null && !inUse()) reset();
    }

    public MotorExecutionReport tick(long now) {
        if (transport != null) transport.tick();
        ChestOpenSequence chest = openingChest();
        if (chest != null) {
            if (chest.failed()) return abort();
            if (chest.returnedPosition() == null) return null;
            // A hidden candidate still has no click or close authority.
            if (!transport.captureChestWindow(chest.id())
                || !chest.matchesInitialSlots(player.readContainerSlots(chest.id()), player.readPlayerInventorySlots(), now)
                || !SlotSnapshot.empty(0).equals(player.readCursorSlot())) return abort();
            MotorExecutionReport failure = bindContents(chest.id(), chest.count(), now);
            if (failure != null || pending == null) return failure;
            return cursorApplied(true, now);
        }
        return cursorReceived ? cursorApplied(true, now) : null;
    }

    public void reset() {
        pending = null;
        cursorReceived = false;
        contents = null;
        backpack = null;
        if (transport != null) transport.release();
    }

    public void discardSession() {
        reset();
        if (transport != null) transport.discardSession();
    }

    private boolean inUse() {
        return coordinator.awaitingOpen() || coordinator.activeContainerSession().isPresent();
    }

    private MotorExecutionReport abort() {
        reset();
        return coordinator.onEmergencyOrTakeover(MotorReasonCodes.WINDOW_CHANGED);
    }
}
