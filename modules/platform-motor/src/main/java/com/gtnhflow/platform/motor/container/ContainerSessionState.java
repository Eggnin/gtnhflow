package com.gtnhflow.platform.motor.container;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

/**
 * Mutable client-main-thread state of the currently bound motor container session
 * (specs/platform-motor.md §2).
 */
public final class ContainerSessionState {

    private final ContainerSessionId sessionId;
    private final TaskGeneration generation;
    private SlotSnapshot confirmedPickup;
    private int pickupOrigin = -1;
    private int playerSource = -1;
    private int inputDestination = -1;
    private int carrierOrigin = -1;
    private long lastEvidenceNanos;
    private long baselineVersion;
    private long baselineTick;
    private final String containerTypeName;
    private final TargetRef targetRef;
    private boolean ownedByMotor;
    private boolean baselineSynced;
    private List<SlotSnapshot> containerSlots;
    private List<SlotSnapshot> playerSlots;
    private SlotSnapshot cursorSlot;
    private ActionId inFlightClickActionId;

    public ContainerSessionState(
        ContainerSessionId sessionId,
        TaskGeneration generation,
        String containerTypeName,
        TargetRef targetRef, long openedAtNanos) {
        this.sessionId = Objects.requireNonNull(sessionId, "sessionId");
        this.generation = Objects.requireNonNull(generation, "generation");
        this.containerTypeName = containerTypeName == null ? "" : containerTypeName;
        this.targetRef = Objects.requireNonNull(targetRef, "targetRef");
        this.ownedByMotor = true;
        this.lastEvidenceNanos = openedAtNanos;
        this.baselineSynced = false;
        this.containerSlots = Collections.emptyList();
        this.playerSlots = Collections.emptyList();
        this.cursorSlot = SlotSnapshot.unknown(0);
    }

    public ContainerSessionId sessionId() {
        return sessionId;
    }

    public TaskGeneration generation() {
        return generation;
    }

    void confirmPickup(SlotSnapshot cursor, int origin) {
        confirmedPickup = cursor;
        pickupOrigin = origin;
        playerSource = -1;
        inputDestination = -1;
    }

    void confirmPlayerPickup(SlotSnapshot cursor, int source, int destination) {
        confirmPickup(cursor, -1);
        playerSource = source;
        inputDestination = destination;
    }

    boolean canDeposit(int source, int destination, SlotSnapshot cursor) {
        return source >= 0 && destination >= 0 && playerSource == source && inputDestination == destination
            && ownsCursor(cursor);
    }

    boolean canDistribute(int origin, SlotSnapshot cursor) {
        return origin >= 0 && playerSource == origin && inputDestination == -1 && ownsCursor(cursor);
    }

    boolean canReturnTo(int origin, SlotSnapshot cursor) {
        return pickupOrigin == origin && ownsCursor(cursor);
    }

    boolean ownsCursor(SlotSnapshot cursor) {
        return confirmedPickup != null && confirmedPickup.equals(cursor) && cursor.equals(cursorSlot);
    }

    void rememberCarrier(int slot) { carrierOrigin = slot; }
    boolean returningCarrier(int slot) { return carrierOrigin == slot && slot >= 0; }

    public int windowId() {
        return sessionId.windowId();
    }

    public long openSequence() {
        return sessionId.openSequence();
    }

    public String containerTypeName() {
        return containerTypeName;
    }

    public TargetRef targetRef() {
        return targetRef;
    }

    public boolean isOwnedByMotor() {
        return ownedByMotor;
    }

    public void relinquishOwnership() {
        this.ownedByMotor = false;
    }

    public boolean isBaselineSynced() {
        return baselineSynced;
    }

    long lastEvidenceNanos() {
        return lastEvidenceNanos;
    }

    long baselineVersion() { return baselineVersion; }
    long baselineTick() { return baselineTick; }

    void invalidateBaseline() {
        baselineSynced = false;
        confirmedPickup = null;
    }

    public void updateBaseline(List<SlotSnapshot> containerSlots, List<SlotSnapshot> playerSlots,
        SlotSnapshot cursorSlot, long receivedAtNanos) {
        updateBaseline(containerSlots, playerSlots, cursorSlot, receivedAtNanos, 0L);
    }

    void updateBaseline(List<SlotSnapshot> containerSlots, List<SlotSnapshot> playerSlots,
        SlotSnapshot cursorSlot, long receivedAtNanos, long tick) {
        baselineVersion++;
        baselineTick = tick;
        this.lastEvidenceNanos = receivedAtNanos;
        this.containerSlots = copySlots(containerSlots);
        this.playerSlots = copySlots(playerSlots);
        this.cursorSlot = Objects.requireNonNull(cursorSlot, "cursorSlot");
        if (cursorSlot.count() == 0) carrierOrigin = -1;
        if (!cursorSlot.equals(confirmedPickup)) {
            confirmedPickup = null;
        }
        this.baselineSynced = true;
    }

    public List<SlotSnapshot> containerSlots() {
        return containerSlots;
    }

    public List<SlotSnapshot> playerSlots() {
        return playerSlots;
    }

    public SlotSnapshot cursorSlot() {
        return cursorSlot;
    }

    public ActionId inFlightClickActionId() {
        return inFlightClickActionId;
    }

    public void setInFlightClickActionId(ActionId actionId) {
        this.inFlightClickActionId = actionId;
    }

    private static List<SlotSnapshot> copySlots(List<SlotSnapshot> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(new ArrayList<SlotSnapshot>(input));
    }
}
