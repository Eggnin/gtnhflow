package com.gtnhflow.api.publicapi.perception;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;

/**
 * Sparse non-air immutable block topology shared between navigation and diagnostic captures
 * (specs/platform-perception.md §3, specs/platform-diagnostics.md §3).
 */
public final class SparseTopologySnapshot {

    private final SnapshotStamp stamp;
    private final BlockPos3 minBound;
    private final BlockPos3 maxBound;
    private final Map<BlockPos3, BlockTopologyState> nonAirCells;
    private final Set<BlockPos3> unloadedBoundaryCells;
    private final boolean degradedPartial;

    public SparseTopologySnapshot(
        SnapshotStamp stamp,
        BlockPos3 minBound,
        BlockPos3 maxBound,
        Map<BlockPos3, BlockTopologyState> nonAirCells,
        Set<BlockPos3> unloadedBoundaryCells,
        boolean degradedPartial) {
        this.stamp = Objects.requireNonNull(stamp, "stamp");
        this.minBound = Objects.requireNonNull(minBound, "minBound");
        this.maxBound = Objects.requireNonNull(maxBound, "maxBound");
        if (minBound.x() > maxBound.x() || minBound.y() > maxBound.y() || minBound.z() > maxBound.z()) {
            throw new IllegalArgumentException("Inverted topology bounds");
        }
        this.nonAirCells = copyCells(nonAirCells);
        this.unloadedBoundaryCells = copyBoundary(unloadedBoundaryCells);
        this.degradedPartial = degradedPartial;
    }

    public SnapshotStamp stamp() {
        return stamp;
    }

    public BlockPos3 minBound() {
        return minBound;
    }

    public BlockPos3 maxBound() {
        return maxBound;
    }

    public Map<BlockPos3, BlockTopologyState> nonAirCells() {
        return nonAirCells;
    }

    public Set<BlockPos3> unloadedBoundaryCells() {
        return unloadedBoundaryCells;
    }

    public boolean degradedPartial() {
        return degradedPartial;
    }

    /** The published box is inclusive, even for a partial capture covering only its center. */
    public boolean contains(BlockPos3 pos) {
        Objects.requireNonNull(pos, "pos");
        return pos.x() >= minBound.x() && pos.x() <= maxBound.x()
            && pos.y() >= minBound.y() && pos.y() <= maxBound.y()
            && pos.z() >= minBound.z() && pos.z() <= maxBound.z();
    }

    /** Only an absent cell inside the published, loaded volume is known to be air. */
    public BlockTopologyState stateAt(BlockPos3 pos) {
        if (!contains(pos)) {
            return BlockTopologyState.OUT_OF_BOUNDS;
        }
        if (unloadedBoundaryCells.contains(pos)) {
            return BlockTopologyState.UNLOADED;
        }
        BlockTopologyState state = nonAirCells.get(pos);
        return state != null ? state : BlockTopologyState.AIR;
    }

    private static Map<BlockPos3, BlockTopologyState> copyCells(Map<BlockPos3, BlockTopologyState> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<BlockPos3, BlockTopologyState> copy = new LinkedHashMap<BlockPos3, BlockTopologyState>(input.size());
        for (Map.Entry<BlockPos3, BlockTopologyState> entry : input.entrySet()) {
            copy.put(
                Objects.requireNonNull(entry.getKey(), "nonAirCells key"),
                Objects.requireNonNull(entry.getValue(), "nonAirCells value"));
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Set<BlockPos3> copyBoundary(Set<BlockPos3> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptySet();
        }
        Set<BlockPos3> copy = new LinkedHashSet<BlockPos3>(input.size());
        for (BlockPos3 pos : input) {
            copy.add(Objects.requireNonNull(pos, "unloadedBoundaryCells element"));
        }
        return Collections.unmodifiableSet(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SparseTopologySnapshot)) {
            return false;
        }
        SparseTopologySnapshot other = (SparseTopologySnapshot) o;
        return degradedPartial == other.degradedPartial
            && stamp.equals(other.stamp)
            && minBound.equals(other.minBound)
            && maxBound.equals(other.maxBound)
            && nonAirCells.equals(other.nonAirCells)
            && unloadedBoundaryCells.equals(other.unloadedBoundaryCells);
    }

    @Override
    public int hashCode() {
        return Objects.hash(stamp, minBound, maxBound, nonAirCells, unloadedBoundaryCells, degradedPartial);
    }

    @Override
    public String toString() {
        return "SparseTopologySnapshot{min=" + minBound
            + ", max=" + maxBound
            + ", nonAir=" + nonAirCells.size()
            + ", unloaded=" + unloadedBoundaryCells.size()
            + ", degraded=" + degradedPartial
            + "}";
    }
}
