package com.gtnhflow.platform.perception;

import java.util.Objects;

import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;

/**
 * Candidate container coordinate clue sourced from FindIt ({@link TelemetrySource#FINDIT_HINT}).
 *
 * <p>Hints only identify candidate container coordinates and MUST NEVER be used alone to prove
 * exact inventory counts, slot indices, or access authorization (specs/platform-perception.md §1).
 */
public final class FindItHintRecord {

    private final ItemKey queriedItem;
    private final BlockPos3 candidatePosition;
    private final SnapshotStamp stamp;

    public FindItHintRecord(ItemKey queriedItem, BlockPos3 candidatePosition, SnapshotStamp stamp) {
        this.queriedItem = Objects.requireNonNull(queriedItem, "queriedItem");
        this.candidatePosition = Objects.requireNonNull(candidatePosition, "candidatePosition");
        this.stamp = Objects.requireNonNull(stamp, "stamp");
        if (stamp.telemetrySource() != TelemetrySource.FINDIT_HINT) {
            throw new IllegalArgumentException(
                "FindItHintRecord requires TelemetrySource.FINDIT_HINT, got " + stamp.telemetrySource());
        }
    }

    public ItemKey queriedItem() {
        return queriedItem;
    }

    public BlockPos3 candidatePosition() {
        return candidatePosition;
    }

    public SnapshotStamp stamp() {
        return stamp;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof FindItHintRecord)) {
            return false;
        }
        FindItHintRecord other = (FindItHintRecord) o;
        return queriedItem.equals(other.queriedItem)
            && candidatePosition.equals(other.candidatePosition)
            && stamp.equals(other.stamp);
    }

    @Override
    public int hashCode() {
        return Objects.hash(queriedItem, candidatePosition, stamp);
    }
}
