package com.gtnhflow.api.publicapi.diagnostics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

/**
 * Deeply immutable snapshot of player pose, 36-slot main inventory, armor, and cursor state
 * captured on the client main thread for black-box field snapshots (specs/platform-diagnostics.md §3.1).
 */
public final class PlayerFieldState {

    private final DimensionId dimensionId;
    private final BlockPos3 blockPosition;
    private final double exactX;
    private final double exactY;
    private final double exactZ;
    private final float yaw;
    private final float pitch;
    private final int selectedHotbarSlot;
    private final List<SlotSnapshot> mainInventorySlots;
    private final List<SlotSnapshot> armorSlots;
    private final SlotSnapshot cursorSlot;

    public PlayerFieldState(
        DimensionId dimensionId,
        BlockPos3 blockPosition,
        double exactX,
        double exactY,
        double exactZ,
        float yaw,
        float pitch,
        int selectedHotbarSlot,
        List<SlotSnapshot> mainInventorySlots,
        List<SlotSnapshot> armorSlots,
        SlotSnapshot cursorSlot) {
        this.dimensionId = Objects.requireNonNull(dimensionId, "dimensionId");
        this.blockPosition = Objects.requireNonNull(blockPosition, "blockPosition");
        if (!Double.isFinite(exactX) || !Double.isFinite(exactY) || !Double.isFinite(exactZ)) {
            throw new IllegalArgumentException("Player exact coordinates must be finite");
        }
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) {
            throw new IllegalArgumentException("Player orientation yaw/pitch must be finite");
        }
        if (selectedHotbarSlot < 0 || selectedHotbarSlot > 8) {
            throw new IllegalArgumentException("selectedHotbarSlot must be in [0, 8], got " + selectedHotbarSlot);
        }
        this.exactX = exactX;
        this.exactY = exactY;
        this.exactZ = exactZ;
        this.yaw = yaw;
        this.pitch = pitch;
        this.selectedHotbarSlot = selectedHotbarSlot;
        this.mainInventorySlots = copySlots(mainInventorySlots, "mainInventorySlots element");
        this.armorSlots = copySlots(armorSlots, "armorSlots element");
        this.cursorSlot = Objects.requireNonNull(cursorSlot, "cursorSlot");
    }

    public DimensionId dimensionId() {
        return dimensionId;
    }

    public BlockPos3 blockPosition() {
        return blockPosition;
    }

    public double exactX() {
        return exactX;
    }

    public double exactY() {
        return exactY;
    }

    public double exactZ() {
        return exactZ;
    }

    public float yaw() {
        return yaw;
    }

    public float pitch() {
        return pitch;
    }

    public int selectedHotbarSlot() {
        return selectedHotbarSlot;
    }

    public List<SlotSnapshot> mainInventorySlots() {
        return mainInventorySlots;
    }

    public List<SlotSnapshot> armorSlots() {
        return armorSlots;
    }

    public SlotSnapshot cursorSlot() {
        return cursorSlot;
    }

    private static List<SlotSnapshot> copySlots(List<SlotSnapshot> input, String elementName) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyList();
        }
        List<SlotSnapshot> copy = new ArrayList<SlotSnapshot>(input.size());
        for (SlotSnapshot slot : input) {
            copy.add(Objects.requireNonNull(slot, elementName));
        }
        return Collections.unmodifiableList(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PlayerFieldState)) {
            return false;
        }
        PlayerFieldState other = (PlayerFieldState) o;
        return Double.compare(exactX, other.exactX) == 0
            && Double.compare(exactY, other.exactY) == 0
            && Double.compare(exactZ, other.exactZ) == 0
            && Float.compare(yaw, other.yaw) == 0
            && Float.compare(pitch, other.pitch) == 0
            && selectedHotbarSlot == other.selectedHotbarSlot
            && dimensionId.equals(other.dimensionId)
            && blockPosition.equals(other.blockPosition)
            && mainInventorySlots.equals(other.mainInventorySlots)
            && armorSlots.equals(other.armorSlots)
            && cursorSlot.equals(other.cursorSlot);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            dimensionId,
            blockPosition,
            exactX,
            exactY,
            exactZ,
            yaw,
            pitch,
            selectedHotbarSlot,
            mainInventorySlots,
            armorSlots,
            cursorSlot);
    }

    @Override
    public String toString() {
        return "PlayerFieldState{dim=" + dimensionId
            + ", pos=" + blockPosition
            + ", hotbar=" + selectedHotbarSlot
            + ", mainSlots=" + mainInventorySlots.size()
            + "}";
    }
}
