package com.gtnhflow.api.publicapi.model;

import java.util.Objects;

/**
 * Deeply immutable 3D integer block coordinate.
 */
public final class BlockPos3 {

    private final int x;
    private final int y;
    private final int z;

    public BlockPos3(int x, int y, int z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public int z() {
        return z;
    }

    public BlockPos3 offset(BlockFace face) {
        Objects.requireNonNull(face, "face");
        return new BlockPos3(x + face.dx(), y + face.dy(), z + face.dz());
    }

    public BlockPos3 offset(int dx, int dy, int dz) {
        return new BlockPos3(x + dx, y + dy, z + dz);
    }

    public long manhattanDistanceTo(BlockPos3 other) {
        Objects.requireNonNull(other, "other");
        return Math.abs((long) x - (long) other.x)
            + Math.abs((long) y - (long) other.y)
            + Math.abs((long) z - (long) other.z);
    }

    public long distanceSquaredTo(BlockPos3 other) {
        Objects.requireNonNull(other, "other");
        long dx = (long) x - (long) other.x;
        long dy = (long) y - (long) other.y;
        long dz = (long) z - (long) other.z;
        return dx * dx + dy * dy + dz * dz;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof BlockPos3)) {
            return false;
        }
        BlockPos3 other = (BlockPos3) o;
        return x == other.x && y == other.y && z == other.z;
    }

    @Override
    public int hashCode() {
        return Objects.hash(x, y, z);
    }

    @Override
    public String toString() {
        return "(" + x + ", " + y + ", " + z + ")";
    }
}
