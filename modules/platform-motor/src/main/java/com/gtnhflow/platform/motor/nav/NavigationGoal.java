package com.gtnhflow.platform.motor.nav;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.platform.motor.MotorWorldTopology;

/**
 * Pure navigation goal abstraction for {@link AStarPathFinder}.
 */
public interface NavigationGoal {

    boolean isInGoal(int x, int y, int z);

    double heuristic(int x, int y, int z);

    BlockPos3 anchorPosition();

    default boolean isInGoal(BlockPos3 pos) {
        return isInGoal(pos.x(), pos.y(), pos.z());
    }

    // GTNHRTS 0.1.16 Goal.canStopAt: use the same stopping rule in search and live execution.
    // Vantage membership is a planning hint only. Live interaction still requires an actual eye ray.
    static boolean canStopAt(MotorWorldTopology world, int x, int y, int z, boolean allowFlight) {
        if (y < 1 || y > 254 || !world.isLoaded(x, z) || world.isDangerous(x, y - 1, z)) {
            return false;
        }
        for (int level = y; level <= y + 1; level++) {
            if (world.isDoorOrGate(x, level, z) || world.isDangerous(x, level, z)
                || !world.canWalkThrough(x, level, z)) {
                return false;
            }
        }
        return world.canWalkOn(x, y - 1, z) || world.isClimbable(x, y, z) || world.isStillWater(x, y, z)
            || (allowFlight && world.canPlayerLegallyFly());
    }

    static NavigationGoal exact(BlockPos3 target) {
        return new ExactBlockGoal(target);
    }

    static NavigationGoal vantageSet(BlockPos3 targetAnchor, Collection<BlockPos3> standPositions) {
        return new VantageSetGoal(targetAnchor, standPositions);
    }

    static double octileHeuristic(int dx, int dy, int dz) {
        int adx = Math.abs(dx);
        int adz = Math.abs(dz);
        int minXZ = Math.min(adx, adz);
        int maxXZ = Math.max(adx, adz);
        double horiz = ((maxXZ - minXZ) + minXZ * ActionCosts.SQRT_2) * ActionCosts.SPRINT_ONE_BLOCK_COST;
        double vert = dy > 0 ? dy * ActionCosts.JUMP_TIME : ActionCosts.fallCost(-dy);
        return horiz + vert;
    }

    final class ExactBlockGoal implements NavigationGoal {

        private final BlockPos3 target;

        public ExactBlockGoal(BlockPos3 target) {
            this.target = Objects.requireNonNull(target, "target");
        }

        @Override
        public boolean isInGoal(int x, int y, int z) {
            return x == target.x() && y == target.y() && z == target.z();
        }

        @Override
        public double heuristic(int x, int y, int z) {
            return octileHeuristic(target.x() - x, target.y() - y, target.z() - z);
        }

        @Override
        public BlockPos3 anchorPosition() {
            return target;
        }
    }

    final class VantageSetGoal implements NavigationGoal {

        private final BlockPos3 anchor;
        private final Set<BlockPos3> standPositions;

        public VantageSetGoal(BlockPos3 anchor, Collection<BlockPos3> standPositions) {
            this.anchor = Objects.requireNonNull(anchor, "anchor");
            Objects.requireNonNull(standPositions, "standPositions");
            if (standPositions.isEmpty()) {
                throw new IllegalArgumentException("standPositions must not be empty");
            }
            this.standPositions = new LinkedHashSet<BlockPos3>(standPositions);
        }

        @Override
        public boolean isInGoal(int x, int y, int z) {
            for (BlockPos3 pos : standPositions) {
                if (pos.x() == x && pos.y() == y && pos.z() == z) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public double heuristic(int x, int y, int z) {
            double best = Double.POSITIVE_INFINITY;
            for (BlockPos3 pos : standPositions) {
                double h = octileHeuristic(pos.x() - x, pos.y() - y, pos.z() - z);
                if (h < best) {
                    best = h;
                }
            }
            return best;
        }

        @Override
        public BlockPos3 anchorPosition() {
            return anchor;
        }
    }
}
