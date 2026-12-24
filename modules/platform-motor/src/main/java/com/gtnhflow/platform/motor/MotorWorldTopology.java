package com.gtnhflow.platform.motor;

import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.perception.FaceObstructionState;

/**
 * Read-only immutable snapshot of loaded world topology consumed by pathfinding and eye-line
 * reachability analysis (specs/platform-motor.md §1).
 *
 * <p>Unloaded chunks MUST return {@code false} from {@link #isLoaded(int, int)} and MUST NEVER
 * be treated as passable air.
 */
public interface MotorWorldTopology {

    /**
     * Distinguishes normal chests from trapped chests so adjacent mismatched chests are never
     * paired as a double chest (M05).
     */
    enum ChestKind {
        NONE,
        NORMAL_CHEST,
        TRAPPED_CHEST
    }

    boolean isLoaded(int x, int z);

    boolean canWalkOn(int x, int y, int z);

    boolean canWalkThrough(int x, int y, int z);

    boolean isWater(int x, int y, int z);

    default boolean isStillWater(int x, int y, int z) {
        return isWater(x, y, z);
    }

    boolean isClimbable(int x, int y, int z);

    default boolean isStair(int x, int y, int z) {
        return false;
    }

    default boolean isBottomSlab(int x, int y, int z) {
        return false;
    }

    default boolean isSoulSand(int x, int y, int z) {
        return false;
    }

    default boolean isDoorOrGate(int x, int y, int z) {
        return false;
    }

    boolean isDangerous(int x, int y, int z);

    default boolean isFarmland(int x, int y, int z) {
        return false;
    }

    default double standSurfaceY(int x, int y, int z) {
        return isBottomSlab(x, y - 1, z) ? (y - 0.5D) : (double) y;
    }

    default ChestKind chestKindAt(int x, int y, int z) {
        return ChestKind.NONE;
    }

    /**
     * Returns {@code true} if the block at {@code (x, y, z)} prevents a chest directly below it
     * from opening its lid (e.g. an opaque solid block).
     */
    default boolean blocksChestLidAt(int x, int y, int z) {
        return !canWalkThrough(x, y, z);
    }

    /**
     * Measures direct click/line-of-sight obstruction on the specified face of {@code target}.
     */
    default FaceObstructionState faceObstruction(BlockPos3 target, BlockFace face) {
        BlockPos3 neighbor = target.offset(face);
        if (!isLoaded(neighbor.x(), neighbor.z())) {
            return FaceObstructionState.UNLOADED;
        }
        return canWalkThrough(neighbor.x(), neighbor.y(), neighbor.z())
            ? FaceObstructionState.CLEAR
            : FaceObstructionState.BLOCKED;
    }

    /**
     * Verifies unobstructed line-of-sight from the player's actual eye coordinates to the given
     * face of {@code target} within {@code maxReach}.
     */
    boolean hasLineOfSightToFace(
        double eyeX,
        double eyeY,
        double eyeZ,
        BlockPos3 target,
        BlockFace face,
        double maxReach);

    /**
     * True only when the player currently possesses legitimate flight capability (e.g. creative
     * flight or active powered jetpack/gravi chestplate). Never fabricates movement packets.
     */
    default boolean canPlayerLegallyFly() {
        return false;
    }

    default boolean allowSprint() {
        return true;
    }

    default boolean hasStepAssist() {
        return false;
    }

    default double movementSpeedMultiplier() {
        return 1.0D;
    }

    default int maxSafeFallHeight() {
        return 3;
    }
}
