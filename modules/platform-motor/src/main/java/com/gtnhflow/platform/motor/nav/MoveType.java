package com.gtnhflow.platform.motor.nav;

import com.gtnhflow.platform.motor.MotorWorldTopology;

/**
 * Legal movement primitives evaluated during A* expansion (specs/platform-motor.md §1).
 *
 * <p>Strictly read-only with respect to world geometry: supports walking, diagonals, stairs/slabs,
 * ladders/vines, safe falls, and player's existing legitimate flight. Never breaks or places blocks.
 */
public enum MoveType {
    TRAVERSE_NORTH(0, 0, -1),
    TRAVERSE_SOUTH(0, 0, 1),
    TRAVERSE_EAST(1, 0, 0),
    TRAVERSE_WEST(-1, 0, 0),

    DIAGONAL_NE(1, 0, -1),
    DIAGONAL_NW(-1, 0, -1),
    DIAGONAL_SE(1, 0, 1),
    DIAGONAL_SW(-1, 0, 1),

    ASCEND_NORTH(0, 1, -1),
    ASCEND_SOUTH(0, 1, 1),
    ASCEND_EAST(1, 1, 0),
    ASCEND_WEST(-1, 1, 0),

    DESCEND_NORTH(0, -1, -1),
    DESCEND_SOUTH(0, -1, 1),
    DESCEND_EAST(1, -1, 0),
    DESCEND_WEST(-1, -1, 0),

    CLIMB_UP(0, 1, 0),
    CLIMB_DOWN(0, -1, 0),

    FLIGHT_UP(0, 1, 0),
    FLIGHT_DOWN(0, -1, 0);

    public final int dx;
    public final int dy;
    public final int dz;

    MoveType(int dx, int dy, int dz) {
        this.dx = dx;
        this.dy = dy;
        this.dz = dz;
    }

    public static final class MoveResult {

        public int x;
        public int y;
        public int z;
        public double cost;

        public void reset() {
            x = 0;
            y = 0;
            z = 0;
            cost = ActionCosts.COST_INF;
        }
    }

    public boolean isHorizontalStairMove() {
        return dy != 0 && (dx != 0 || dz != 0);
    }

    public void evaluate(MotorWorldTopology world, int x, int y, int z, boolean allowFlight, MoveResult out) {
        out.reset();
        switch (this) {
            case TRAVERSE_NORTH:
            case TRAVERSE_SOUTH:
            case TRAVERSE_EAST:
            case TRAVERSE_WEST:
                evalTraverse(world, x, y, z, dx, dz, allowFlight, out);
                break;
            case DIAGONAL_NE:
            case DIAGONAL_NW:
            case DIAGONAL_SE:
            case DIAGONAL_SW:
                evalDiagonal(world, x, y, z, dx, dz, allowFlight, out);
                break;
            case ASCEND_NORTH:
            case ASCEND_SOUTH:
            case ASCEND_EAST:
            case ASCEND_WEST:
                evalAscend(world, x, y, z, dx, dz, out);
                break;
            case DESCEND_NORTH:
            case DESCEND_SOUTH:
            case DESCEND_EAST:
            case DESCEND_WEST:
                evalDescend(world, x, y, z, dx, dz, out);
                break;
            case CLIMB_UP:
                evalClimbUp(world, x, y, z, out);
                break;
            case CLIMB_DOWN:
                evalClimbDown(world, x, y, z, out);
                break;
            case FLIGHT_UP:
                evalFlightVertical(world, x, y, z, 1, allowFlight, out);
                break;
            case FLIGHT_DOWN:
                evalFlightVertical(world, x, y, z, -1, allowFlight, out);
                break;
            default:
                break;
        }
    }

    private static boolean canPassCell(MotorWorldTopology world, int x, int y, int z) {
        return !world.isDangerous(x, y, z) && world.canWalkThrough(x, y, z);
    }

    private static void evalTraverse(
        MotorWorldTopology world,
        int x,
        int y,
        int z,
        int dx,
        int dz,
        boolean allowFlight,
        MoveResult out) {
        int nx = x + dx;
        int nz = z + dz;
        if (!world.isLoaded(nx, nz)) {
            return;
        }
        if (!canPassCell(world, nx, y, nz) || !canPassCell(world, nx, y + 1, nz)) {
            return;
        }
        if (world.isDangerous(nx, y - 1, nz)) {
            return;
        }

        double speedDiv = Math.max(0.5D, world.movementSpeedMultiplier());
        double baseCost = (world.isWater(x, y, z) || world.isWater(nx, y, nz))
            ? ActionCosts.WALK_ONE_IN_WATER_COST
            : ((world.allowSprint() ? ActionCosts.SPRINT_ONE_BLOCK_COST : ActionCosts.WALK_ONE_BLOCK_COST) / speedDiv);

        if (world.canWalkOn(nx, y - 1, nz)) {
            double doorPenalty = (world.isDoorOrGate(nx, y, nz) || world.isDoorOrGate(nx, y + 1, nz)) ? 2.5D : 0.0D;
            double farmlandPenalty = world.isFarmland(nx, y - 1, nz) ? 6.0D : 0.0D;
            out.x = nx;
            out.y = y;
            out.z = nz;
            out.cost = baseCost + doorPenalty + farmlandPenalty;
            return;
        }

        if (allowFlight && world.canPlayerLegallyFly()) {
            out.x = nx;
            out.y = y;
            out.z = nz;
            out.cost = (ActionCosts.SPRINT_ONE_BLOCK_COST * 1.15D) / speedDiv;
            return;
        }

        if (world.isWater(nx, y, nz)) {
            out.x = nx;
            out.y = y;
            out.z = nz;
            out.cost = ActionCosts.WALK_ONE_IN_WATER_COST;
        }
    }

    private static void evalDiagonal(
        MotorWorldTopology world,
        int x,
        int y,
        int z,
        int dx,
        int dz,
        boolean allowFlight,
        MoveResult out) {
        int nx = x + dx;
        int nz = z + dz;
        if (!world.isLoaded(nx, nz) || !world.isLoaded(x + dx, z) || !world.isLoaded(x, z + dz)) {
            return;
        }
        if (world.isDangerous(nx, y - 1, nz)) {
            return;
        }
        boolean supported = world.canWalkOn(nx, y - 1, nz);
        if (!supported && !(allowFlight && world.canPlayerLegallyFly())) {
            return;
        }
        if (!world.canWalkThrough(nx, y, nz) || !world.canWalkThrough(nx, y + 1, nz)) {
            return;
        }
        if (world.isDangerous(nx, y, nz) || world.isDangerous(nx, y + 1, nz)) {
            return;
        }
        // Never diagonally clip through doors/gates (GTNHRTS FIX-066)
        if (world.isDoorOrGate(x, y, z)
            || world.isDoorOrGate(x, y + 1, z)
            || world.isDoorOrGate(nx, y, nz)
            || world.isDoorOrGate(nx, y + 1, nz)
            || world.isDoorOrGate(x + dx, y, z)
            || world.isDoorOrGate(x, y, z + dz)) {
            return;
        }
        boolean sideA = world.canWalkThrough(x + dx, y, z)
            && world.canWalkThrough(x + dx, y + 1, z)
            && !world.isDangerous(x + dx, y, z)
            && !world.isDangerous(x + dx, y + 1, z)
            && !world.isDangerous(x + dx, y - 1, z);
        boolean sideB = world.canWalkThrough(x, y, z + dz)
            && world.canWalkThrough(x, y + 1, z + dz)
            && !world.isDangerous(x, y, z + dz)
            && !world.isDangerous(x, y + 1, z + dz)
            && !world.isDangerous(x, y - 1, z + dz);
        if (!sideA || !sideB) {
            return;
        }

        double speedDiv = Math.max(0.5D, world.movementSpeedMultiplier());
        double step;
        double farmlandPenalty = 0.0D;
        if (supported) {
            step = (world.isWater(x, y, z) || world.isWater(nx, y, nz))
                ? ActionCosts.WALK_ONE_IN_WATER_COST
                : ((world.allowSprint() ? ActionCosts.SPRINT_ONE_BLOCK_COST : ActionCosts.WALK_ONE_BLOCK_COST)
                    / speedDiv);
            farmlandPenalty = world.isFarmland(nx, y - 1, nz) ? 6.0D : 0.0D;
        } else {
            step = (ActionCosts.SPRINT_ONE_BLOCK_COST * 1.15D) / speedDiv;
        }
        out.x = nx;
        out.y = y;
        out.z = nz;
        out.cost = step * ActionCosts.SQRT_2 + farmlandPenalty;
    }

    private static void evalAscend(MotorWorldTopology world, int x, int y, int z, int dx, int dz, MoveResult out) {
        int nx = x + dx;
        int nz = z + dz;
        if (y >= 253 || !world.isLoaded(nx, nz)) {
            return;
        }
        if (world.isClimbable(x, y - 1, z)
            || world.isDangerous(nx, y, nz)
            || (world.isFarmland(nx, y, nz) && !world.isWater(x, y, z))) {
            return;
        }
        if (!world.canWalkOn(x, y - 1, z) && !world.isWater(x, y, z) && !world.isClimbable(x, y, z)) {
            return;
        }
        if (!world.canWalkOn(nx, y, nz)) {
            return;
        }
        boolean fromSlab = world.isBottomSlab(x, y - 1, z);
        boolean toSlab = world.isBottomSlab(nx, y, nz);
        if (fromSlab && !toSlab) {
            return;
        }
        if (!canPassCell(world, x, y + 2, z)
            || !canPassCell(world, nx, y + 1, nz)
            || !canPassCell(world, nx, y + 2, nz)) {
            return;
        }
        double walk = ActionCosts.WALK_ONE_BLOCK_COST / Math.max(0.5D, world.movementSpeedMultiplier());
        double cost = walk;
        if (!toSlab || fromSlab) {
            cost = world.isSoulSand(nx, y, nz) ? 2.0D * walk : Math.max(walk, ActionCosts.JUMP_TIME);
            if (!world.hasStepAssist() && !world.isStair(nx, y, nz)) {
                cost += 2.0D;
            }
        }
        out.x = nx;
        out.y = y + 1;
        out.z = nz;
        out.cost = cost;
    }

    private static void evalDescend(MotorWorldTopology world, int x, int y, int z, int dx, int dz, MoveResult out) {
        int nx = x + dx;
        int nz = z + dz;
        if (y <= 2 || !world.isLoaded(nx, nz) || world.isClimbable(x, y - 1, z)) {
            return;
        }
        if (!canPassCell(world, nx, y - 1, nz)
            || !canPassCell(world, nx, y, nz)
            || !canPassCell(world, nx, y + 1, nz)) {
            return;
        }
        double edge = ActionCosts.WALK_OFF_BLOCK_COST * (world.isSoulSand(x, y - 1, z) ? 2.0D : 1.0D);
        if (world.canWalkOn(nx, y - 2, nz)) {
            if (world.isClimbable(nx, y - 1, nz)
                || world.isDangerous(nx, y - 2, nz)
                || world.isFarmland(nx, y - 2, nz)) {
                return;
            }
            out.x = nx;
            out.y = y - 1;
            out.z = nz;
            out.cost = edge + Math.max(ActionCosts.fallCost(1), ActionCosts.CENTER_AFTER_FALL_COST);
            return;
        }
        if (!world.canWalkThrough(nx, y - 2, nz) || world.isDangerous(nx, y - 2, nz)) {
            return;
        }
        int fallStart = y;
        double cost = edge;
        for (int level = y - 3; level >= 1; level--) {
            int distance = fallStart - level;
            if (world.isDangerous(nx, level, nz)) {
                return;
            }
            if (world.isWater(nx, level, nz)) {
                if (world.isStillWater(nx, level, nz)
                    && world.canWalkThrough(nx, level, nz)
                    && world.canWalkOn(nx, level - 1, nz)
                    && !world.isDangerous(nx, level - 1, nz)) {
                    out.x = nx;
                    out.y = level;
                    out.z = nz;
                    out.cost = cost + ActionCosts.fallCost(distance);
                }
                return;
            }
            if (distance <= 11 && world.isClimbable(nx, level, nz)) {
                cost += ActionCosts.fallCost(distance - 1) + ActionCosts.LADDER_DOWN_ONE_COST;
                fallStart = level;
                continue;
            }
            if (world.canWalkThrough(nx, level, nz)) {
                continue;
            }
            if (world.canWalkOn(nx, level, nz)
                && !world.isBottomSlab(nx, level, nz)
                && !world.isFarmland(nx, level, nz)
                && (distance - 1) <= world.maxSafeFallHeight()) {
                out.x = nx;
                out.y = level + 1;
                out.z = nz;
                out.cost = cost + ActionCosts.fallCost(distance);
            }
            return;
        }
    }

    private static void evalClimbUp(MotorWorldTopology world, int x, int y, int z, MoveResult out) {
        if (y >= 254) {
            return;
        }
        if (world.isClimbable(x, y, z) || world.isClimbable(x, y + 1, z)) {
            if (!world.isDangerous(x, y + 2, z) && world.canWalkThrough(x, y + 2, z)) {
                out.x = x;
                out.y = y + 1;
                out.z = z;
                out.cost = ActionCosts.LADDER_UP_ONE_COST;
            }
        }
    }

    private static void evalClimbDown(MotorWorldTopology world, int x, int y, int z, MoveResult out) {
        if (y <= 1) {
            return;
        }
        if (world.isClimbable(x, y - 1, z) && !world.isDangerous(x, y - 1, z)) {
            out.x = x;
            out.y = y - 1;
            out.z = z;
            out.cost = ActionCosts.LADDER_DOWN_ONE_COST;
        }
    }

    private static void evalFlightVertical(
        MotorWorldTopology world,
        int x,
        int y,
        int z,
        int dy,
        boolean allowFlight,
        MoveResult out) {
        if (!allowFlight || !world.canPlayerLegallyFly()) {
            return;
        }
        int ny = y + dy;
        if (ny < 2 || ny > 253) {
            return;
        }
        if (dy > 0) {
            if (!world.canWalkThrough(x, ny + 1, z) || world.isDangerous(x, ny + 1, z)) {
                return;
            }
        } else {
            if (!world.canWalkThrough(x, ny, z) || world.isDangerous(x, ny, z)) {
                return;
            }
        }
        out.x = x;
        out.y = ny;
        out.z = z;
        out.cost = dy > 0 ? 4.2D : 3.2D;
    }
}
