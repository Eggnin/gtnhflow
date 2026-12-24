package com.gtnhflow.platform.motor.nav;

/**
 * Tick-calibrated movement costs ported from Baritone / GTNHRTS.
 */
public final class ActionCosts {

    public static final double WALK_ONE_BLOCK_COST = 20.0D / 4.317D;
    public static final double WALK_ONE_IN_WATER_COST = 20.0D / 2.2D;
    public static final double WALK_OFF_BLOCK_COST = WALK_ONE_BLOCK_COST * 0.8D;
    public static final double CENTER_AFTER_FALL_COST = WALK_ONE_BLOCK_COST - WALK_OFF_BLOCK_COST;
    public static final double SPRINT_MULTIPLIER = 0.7692444761225944D;
    public static final double SPRINT_ONE_BLOCK_COST = WALK_ONE_BLOCK_COST * SPRINT_MULTIPLIER;
    public static final double LADDER_UP_ONE_COST = 20.0D / 2.35D;
    public static final double LADDER_DOWN_ONE_COST = 20.0D / 3.0D;
    public static final double JUMP_ONE_BLOCK_COST = 1.1D;
    public static final double SQRT_2 = Math.sqrt(2.0D);
    public static final double COST_INF = 1_000_000.0D;
    public static final double JUMP_TIME = distanceToTicks(1.25D) - distanceToTicks(0.25D);

    private static final double[] FALL_N_BLOCKS_COST = generateFallCosts();

    private ActionCosts() {}

    public static double fallCost(int blocks) {
        if (blocks <= 0) {
            return 0.0D;
        }
        if (blocks < FALL_N_BLOCKS_COST.length) {
            return FALL_N_BLOCKS_COST[blocks];
        }
        return distanceToTicks(blocks);
    }

    private static double[] generateFallCosts() {
        double[] costs = new double[256];
        for (int i = 0; i < costs.length; i++) {
            costs[i] = distanceToTicks(i);
        }
        return costs;
    }

    public static double distanceToTicks(double distance) {
        if (distance <= 0.0D) {
            return 0.0D;
        }
        double remaining = distance;
        int ticks = 0;
        while (remaining > 0.0D) {
            double fallDist = (Math.pow(0.98D, ticks) - 1.0D) * -3.92D;
            if (fallDist > 0.0D && remaining <= fallDist) {
                return ticks + remaining / fallDist;
            }
            remaining -= fallDist;
            ticks++;
        }
        return ticks;
    }
}
