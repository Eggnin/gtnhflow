package com.gtnhflow.platform.motor.nav;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import com.gtnhflow.api.publicapi.model.BlockPos3;

/**
 * Immutable path calculation outcome returned by {@link AStarPathFinder}, preserving the closest
 * reachable position and unloaded-chunk boundary flag even when the goal cannot be reached.
 */
public final class PathResult {

    private final List<BlockPos3> positions;
    private final List<MoveType> moves;
    private final NavigationGoal goal;
    private final boolean reachedGoal;
    private final boolean touchedUnloadedChunk;
    private final boolean exhaustedSearch;
    private final BlockPos3 closestPosition;
    private final int nodesExplored;

    public PathResult(
        List<BlockPos3> positions,
        List<MoveType> moves,
        NavigationGoal goal,
        boolean reachedGoal,
        boolean touchedUnloadedChunk,
        boolean exhaustedSearch,
        BlockPos3 closestPosition,
        int nodesExplored) {
        this.positions = Collections.unmodifiableList(new ArrayList<BlockPos3>(Objects.requireNonNull(positions, "positions")));
        this.moves = Collections.unmodifiableList(new ArrayList<MoveType>(Objects.requireNonNull(moves, "moves")));
        this.goal = Objects.requireNonNull(goal, "goal");
        this.reachedGoal = reachedGoal;
        this.touchedUnloadedChunk = touchedUnloadedChunk;
        this.exhaustedSearch = exhaustedSearch;
        this.closestPosition = Objects.requireNonNull(closestPosition, "closestPosition");
        this.nodesExplored = nodesExplored;
    }

    public List<BlockPos3> positions() {
        return positions;
    }

    public List<MoveType> moves() {
        return moves;
    }

    public NavigationGoal goal() {
        return goal;
    }

    public boolean reachedGoal() {
        return reachedGoal;
    }

    public boolean touchedUnloadedChunk() {
        return touchedUnloadedChunk;
    }

    public boolean exhaustedSearch() {
        return exhaustedSearch;
    }

    public BlockPos3 closestPosition() {
        return closestPosition;
    }

    public int nodesExplored() {
        return nodesExplored;
    }

    public int length() {
        return positions.size();
    }

    public BlockPos3 destination() {
        return positions.isEmpty() ? closestPosition : positions.get(positions.size() - 1);
    }
}
