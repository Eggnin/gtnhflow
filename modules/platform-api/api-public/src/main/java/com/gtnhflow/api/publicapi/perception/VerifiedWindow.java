package com.gtnhflow.api.publicapi.perception;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.TelemetrySource;

/** Immutable server baseline of the task's own window. Indices are never inferred from list order. */
public final class VerifiedWindow {

    private final ContainerSessionId window;
    private final TaskGeneration generation;
    private final ContainerInventorySnapshot inventory;
    private final List<SlotSnapshot> backpack;
    private final SlotSnapshot cursor;
    private final Map<Integer, Integer> slotNumbers;

    public VerifiedWindow(ContainerSessionId window, TaskGeneration generation, ContainerInventorySnapshot inventory,
        List<SlotSnapshot> backpack, SlotSnapshot cursor, Map<Integer, Integer> slotNumbers) {
        this.window = Objects.requireNonNull(window);
        this.generation = Objects.requireNonNull(generation);
        this.inventory = Objects.requireNonNull(inventory);
        this.cursor = Objects.requireNonNull(cursor);
        if (!window.targetRef().equals(inventory.targetRef()) || !inventory.slotOrderTrusted()
            || inventory.stamp().telemetrySource() != TelemetrySource.CONTAINER_SYNC
            || !window.targetRef().sessionId().equals(inventory.stamp().sessionId())
            || !window.targetRef().dimensionId().equals(inventory.stamp().dimensionId())) {
            throw new IllegalArgumentException("Window and sync identity differ");
        }
        Set<Integer> slots = new HashSet<>();
        for (SlotSnapshot slot : inventory.itemSlots()) {
            if (!slots.add(slot.slotIndex()) || !slot.isKnown()) throw new IllegalArgumentException("Invalid slot");
        }
        Set<Integer> mapped = new HashSet<>();
        slotNumbers.forEach((index, number) -> {
            if (index < 0 || !slots.contains(number) || !mapped.add(number)) {
                throw new IllegalArgumentException("Invalid backing slot mapping");
            }
        });
        List<SlotSnapshot> ordered = new ArrayList<>(Collections.nCopies(36, null));
        for (SlotSnapshot slot : backpack) {
            if (slot.slotIndex() >= 36 || !slot.isKnown() || ordered.set(slot.slotIndex(), slot) != null) {
                throw new IllegalArgumentException("Invalid player slot");
            }
        }
        if (ordered.contains(null)) throw new IllegalArgumentException("Incomplete player inventory");
        this.backpack = Collections.unmodifiableList(ordered);
        this.slotNumbers = Collections.unmodifiableMap(new LinkedHashMap<>(slotNumbers));
    }

    public ContainerSessionId window() { return window; }
    public TaskGeneration generation() { return generation; }
    public ContainerInventorySnapshot inventory() { return inventory; }
    public List<SlotSnapshot> backpack() { return backpack; }
    public SlotSnapshot cursor() { return cursor; }

    /** Physical backing inventory index to actual container slot number, excluding virtual and player slots. */
    public Map<Integer, Integer> slotNumbers() { return slotNumbers; }
}
