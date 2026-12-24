package com.gtnhflow.api.publicapi.diagnostics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

/**
 * Deeply immutable snapshot of the currently open container window and all its slots for
 * black-box diagnostic capture (specs/platform-diagnostics.md §3.1).
 */
public final class OpenWindowFieldState {

    private final ContainerSessionId containerSessionId;
    private final int windowId;
    private final String containerTypeName;
    private final List<SlotSnapshot> windowSlots;

    public OpenWindowFieldState(
        ContainerSessionId containerSessionId,
        int windowId,
        String containerTypeName,
        List<SlotSnapshot> windowSlots) {
        this.containerSessionId = containerSessionId;
        this.windowId = windowId;
        this.containerTypeName = containerTypeName == null ? "" : containerTypeName;
        this.windowSlots = copySlots(windowSlots);
    }

    public Optional<ContainerSessionId> containerSessionId() {
        return Optional.ofNullable(containerSessionId);
    }

    public int windowId() {
        return windowId;
    }

    public String containerTypeName() {
        return containerTypeName;
    }

    public List<SlotSnapshot> windowSlots() {
        return windowSlots;
    }

    private static List<SlotSnapshot> copySlots(List<SlotSnapshot> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyList();
        }
        List<SlotSnapshot> copy = new ArrayList<SlotSnapshot>(input.size());
        for (SlotSnapshot slot : input) {
            copy.add(Objects.requireNonNull(slot, "windowSlots element"));
        }
        return Collections.unmodifiableList(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof OpenWindowFieldState)) {
            return false;
        }
        OpenWindowFieldState other = (OpenWindowFieldState) o;
        return windowId == other.windowId
            && Objects.equals(containerSessionId, other.containerSessionId)
            && containerTypeName.equals(other.containerTypeName)
            && windowSlots.equals(other.windowSlots);
    }

    @Override
    public int hashCode() {
        return Objects.hash(containerSessionId, windowId, containerTypeName, windowSlots);
    }

    @Override
    public String toString() {
        return "OpenWindowFieldState{windowId=" + windowId
            + ", type='" + containerTypeName + "'"
            + ", slots=" + windowSlots.size()
            + "}";
    }
}
