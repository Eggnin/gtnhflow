package com.gtnhflow.api.publicapi.ui;

import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.model.SlotSnapshot;

/** An immutable display cell. A non-empty drop ID opts into one local selection command. */
public final class UiCell {
    private final String label;
    private final SlotSnapshot slot;
    private final String dropId;

    private UiCell(String label, SlotSnapshot slot, String dropId) {
        this.label = Objects.requireNonNull(label, "label");
        this.slot = slot;
        this.dropId = dropId;
    }

    public static UiCell label(String label) {
        return new UiCell(label, null, null);
    }

    public static UiCell item(String label, SlotSnapshot slot) {
        return new UiCell(label, Objects.requireNonNull(slot, "slot"), null);
    }

    /** A target may start empty. The snapshot is for display only, never a destination inventory. */
    public static UiCell target(String label, SlotSnapshot display, String commandId) {
        String id = Objects.requireNonNull(commandId, "commandId").trim();
        if (id.isEmpty()) throw new IllegalArgumentException("Blank drop ID");
        return new UiCell(label, Objects.requireNonNull(display, "display"), id);
    }

    public String label() { return label; }
    public Optional<SlotSnapshot> slot() { return Optional.ofNullable(slot); }
    public Optional<String> dropId() { return Optional.ofNullable(dropId); }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof UiCell)) return false;
        UiCell other = (UiCell) obj;
        return label.equals(other.label) && Objects.equals(slot, other.slot) && Objects.equals(dropId, other.dropId);
    }

    @Override
    public int hashCode() { return Objects.hash(label, slot, dropId); }
}
