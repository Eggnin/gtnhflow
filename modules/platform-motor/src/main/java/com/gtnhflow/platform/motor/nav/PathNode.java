package com.gtnhflow.platform.motor.nav;

/**
 * A* search node carrying binary-heap index for O(log N) decrease-key updates.
 */
final class PathNode {

    final int x;
    final int y;
    final int z;
    final double estimatedCostToGoal;
    double cost;
    double combinedCost;
    PathNode previous;
    MoveType moveFromPrevious;
    int heapPosition;

    PathNode(int x, int y, int z, NavigationGoal goal) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.estimatedCostToGoal = goal.heuristic(x, y, z);
        this.cost = ActionCosts.COST_INF;
        this.combinedCost = ActionCosts.COST_INF;
        this.previous = null;
        this.moveFromPrevious = null;
        this.heapPosition = -1;
    }

    boolean isOpen() {
        return heapPosition != -1;
    }
}
