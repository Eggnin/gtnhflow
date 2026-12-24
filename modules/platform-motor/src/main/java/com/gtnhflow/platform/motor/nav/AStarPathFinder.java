package com.gtnhflow.platform.motor.nav;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.platform.motor.MotorWorldTopology;

/**
 * Deterministic read-only A* pathfinder ported from GTNHRTS / Baritone (specs/platform-motor.md §1).
 *
 * <p>Operates exclusively on loaded immutable topology snapshots, never treats unloaded chunks as
 * passable air, never breaks or places blocks, and always reports the closest reachable node when
 * the goal is unreachable.
 */
public final class AStarPathFinder {

    private static final double MIN_IMPROVEMENT = 0.01D;
    public static final int DEFAULT_MAX_NODES = 16_384;

    private final BlockPos3 start;
    private final NavigationGoal goal;
    private final MotorWorldTopology topology;
    private final boolean allowFlight;

    public AStarPathFinder(
        BlockPos3 start,
        NavigationGoal goal,
        MotorWorldTopology topology,
        boolean allowFlight) {
        this.start = Objects.requireNonNull(start, "start");
        this.goal = Objects.requireNonNull(goal, "goal");
        this.topology = Objects.requireNonNull(topology, "topology");
        this.allowFlight = allowFlight;
    }

    public static long packNodeKey(int x, int y, int z) {
        return (((long) (x & 0x3FFFFFF)) << 38) | (((long) (z & 0x3FFFFFF)) << 12) | ((long) (y & 0xFFF));
    }

    public PathResult calculate(int maxNodes, Map<Long, Map<Long, Double>> blockedStepCosts) {
        int nodeBudget = Math.max(64, maxNodes);
        Map<Long, Map<Long, Double>> edgePenalties =
            blockedStepCosts == null ? Collections.<Long, Map<Long, Double>>emptyMap() : blockedStepCosts;

        if (!topology.isLoaded(start.x(), start.z())) {
            return new PathResult(
                Collections.singletonList(start),
                Collections.<MoveType>emptyList(),
                goal,
                false,
                true,
                true,
                start,
                0);
        }

        if (goal.isInGoal(start.x(), start.y(), start.z())) {
            return new PathResult(
                Collections.singletonList(start),
                Collections.<MoveType>emptyList(),
                goal,
                true,
                false,
                false,
                start,
                1);
        }

        Map<Long, PathNode> visited = new HashMap<Long, PathNode>(1024);
        PathNode startNode = getOrCreate(visited, start.x(), start.y(), start.z(), packNodeKey(start.x(), start.y(), start.z()));
        startNode.cost = 0.0D;
        startNode.combinedCost = startNode.estimatedCostToGoal;

        BinaryHeapOpenSet openSet = new BinaryHeapOpenSet();
        openSet.insert(startNode);

        BlockPos3 anchor = goal.anchorPosition();
        PathNode closestToGoal = startNode;
        long closestDistSq = start.distanceSquaredTo(anchor);

        MoveType.MoveResult res = new MoveType.MoveResult();
        MoveType[] allMoves = MoveType.values();
        int numNodes = 0;
        boolean touchedUnloadedChunk = false;

        while (!openSet.isEmpty() && numNodes < nodeBudget) {
            PathNode current = openSet.removeLowest();
            numNodes++;

            long curDistSq = distSq(current.x, current.y, current.z, anchor);
            if (curDistSq < closestDistSq) {
                closestDistSq = curDistSq;
                closestToGoal = current;
            }

            boolean currentInDoorway = topology.isDoorOrGate(current.x, current.y, current.z)
                || topology.isDoorOrGate(current.x, current.y + 1, current.z);
            if (!currentInDoorway && goal.isInGoal(current.x, current.y, current.z)) {
                return buildPath(current, true, touchedUnloadedChunk, false, new BlockPos3(current.x, current.y, current.z), numNodes);
            }

            Map<Long, Double> outgoingCosts = edgePenalties.isEmpty()
                ? null
                : edgePenalties.get(packNodeKey(current.x, current.y, current.z));

            for (MoveType move : allMoves) {
                int nx = current.x + move.dx;
                int ny = current.y + move.dy;
                int nz = current.z + move.dz;
                if (ny < 1 || ny > 254) {
                    continue;
                }
                if (!topology.isLoaded(nx, nz)
                    || (move.dx != 0
                        && move.dz != 0
                        && (!topology.isLoaded(current.x + move.dx, current.z)
                            || !topology.isLoaded(current.x, current.z + move.dz)))) {
                    touchedUnloadedChunk = true;
                    continue;
                }

                move.evaluate(topology, current.x, current.y, current.z, allowFlight, res);
                double actionCost = res.cost;
                if (actionCost >= ActionCosts.COST_INF || actionCost <= 0.0D || Double.isNaN(actionCost)) {
                    continue;
                }

                long hash = packNodeKey(res.x, res.y, res.z);
                if (outgoingCosts != null) {
                    Double penalty = outgoingCosts.get(hash);
                    if (penalty != null) {
                        actionCost += penalty.doubleValue();
                    }
                }

                PathNode neighbor = getOrCreate(visited, res.x, res.y, res.z, hash);
                double tentativeCost = current.cost + actionCost;
                if (neighbor.cost - tentativeCost > MIN_IMPROVEMENT) {
                    neighbor.previous = current;
                    neighbor.moveFromPrevious = move;
                    neighbor.cost = tentativeCost;
                    neighbor.combinedCost = tentativeCost + neighbor.estimatedCostToGoal;
                    if (neighbor.isOpen()) {
                        openSet.update(neighbor);
                    } else {
                        openSet.insert(neighbor);
                    }
                }
            }
        }

        BlockPos3 closestPos = new BlockPos3(closestToGoal.x, closestToGoal.y, closestToGoal.z);
        return buildPath(closestToGoal, false, touchedUnloadedChunk, openSet.isEmpty(), closestPos, numNodes);
    }

    private PathNode getOrCreate(Map<Long, PathNode> map, int x, int y, int z, long hash) {
        PathNode node = map.get(hash);
        if (node == null) {
            node = new PathNode(x, y, z, goal);
            map.put(hash, node);
        }
        return node;
    }

    private static long distSq(int x, int y, int z, BlockPos3 target) {
        long dx = (long) x - (long) target.x();
        long dy = (long) y - (long) target.y();
        long dz = (long) z - (long) target.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private PathResult buildPath(
        PathNode endNode,
        boolean reachedGoal,
        boolean touchedUnloadedChunk,
        boolean exhaustedSearch,
        BlockPos3 closestPos,
        int numNodes) {
        List<BlockPos3> positions = new ArrayList<BlockPos3>();
        List<MoveType> moves = new ArrayList<MoveType>();
        PathNode cur = endNode;
        while (cur != null) {
            positions.add(new BlockPos3(cur.x, cur.y, cur.z));
            if (cur.moveFromPrevious != null) {
                moves.add(cur.moveFromPrevious);
            }
            cur = cur.previous;
        }
        Collections.reverse(positions);
        Collections.reverse(moves);
        return new PathResult(
            positions,
            moves,
            goal,
            reachedGoal,
            touchedUnloadedChunk,
            exhaustedSearch,
            closestPos,
            numNodes);
    }
}
