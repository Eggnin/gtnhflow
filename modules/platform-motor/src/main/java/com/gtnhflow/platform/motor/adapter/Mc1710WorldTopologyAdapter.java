package com.gtnhflow.platform.motor.adapter;

import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.platform.motor.MotorWorldTopology;

import net.minecraft.block.Block;
import net.minecraft.block.BlockDoor;
import net.minecraft.block.BlockFenceGate;
import net.minecraft.block.BlockSlab;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.material.Material;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.init.Blocks;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

/**
 * Main-thread copy of loaded cells only. Neither the snapshot nor the path contains a World,
 * Chunk, Entity or Block. The planning pass samples a corridor, ticks only the two endpoints.
 */
public final class Mc1710WorldTopologyAdapter implements MotorWorldTopology {

    private static final int AIR = 1;
    private static final int SUPPORT = 2;
    private static final int WATER = 4;
    private static final int STILL = 8;
    private static final int CLIMB = 16;
    private static final int SLAB = 32;
    private static final int STAIR = 64;
    private static final int SOUL = 128;
    private static final int FARM = 256;
    private static final int DOOR = 512;
    private static final int DANGER = 1024;
    private static final int CHEST = 2048;
    private static final int TRAPPED = 4096;
    private static final int BLOCK = 8192;
    private static final int MARGIN = 7;

    private final Region playerRegion;
    private final Region targetRegion;
    private final boolean flying;
    private final boolean stepAssist;
    private final double eyeX;
    private final double eyeY;
    private final double eyeZ;
    private final BlockPos3 target;
    private final double[] liveHitDistances = new double[6];

    private Mc1710WorldTopologyAdapter(World world, EntityPlayerSP player, BlockPos3 hint, int chunkRadius) {
        Vec3 eye = player.getPosition(1.0F);
        eyeX = eye.xCoord;
        eyeY = eye.yCoord;
        eyeZ = eye.zCoord;
        flying = player.capabilities != null && player.capabilities.isFlying && player.capabilities.allowFlying;
        stepAssist = player.stepHeight >= 1.0F;
        BlockPos3 feet = new BlockPos3((int) Math.floor(player.posX),
            (int) Math.floor(player.boundingBox.minY), (int) Math.floor(player.posZ));
        target = hint == null ? feet : hint;
        // A tick must still cover the player and the next step when the target is several chunks away.
        if (chunkRadius >= 4 && Math.abs((long) feet.x() - target.x()) <= 64
            && Math.abs((long) feet.z() - target.z()) <= 64 && target.y() >= 0 && target.y() < 256) {
            playerRegion = new Region(world, feet, target);
            targetRegion = playerRegion;
        } else {
            playerRegion = new Region(world, feet, feet);
            targetRegion = new Region(world, target, target);
        }
        for (BlockFace face : BlockFace.values()) {
            liveHitDistances[face.ordinal()] = liveHitDistance(world, face);
        }
    }

    public static Mc1710WorldTopologyAdapter capture(World world, EntityPlayerSP player, BlockPos3 hint, int chunkRadius) {
        if (world == null || !world.isRemote || world.getChunkProvider() == null || player == null) {
            throw new IllegalStateException("客户端世界不可用");
        }
        return new Mc1710WorldTopologyAdapter(world, player, hint, chunkRadius);
    }

    private static final class Region {
        private final int minX, minY, minZ, width, height, depth;
        private final short[] cells;

        Region(World world, BlockPos3 start, BlockPos3 end) {
            minX = Math.min(start.x(), end.x()) - MARGIN;
            minZ = Math.min(start.z(), end.z()) - MARGIN;
            minY = Math.max(0, Math.min(start.y(), end.y()) - MARGIN);
            width = Math.abs(start.x() - end.x()) + 2 * MARGIN + 1;
            depth = Math.abs(start.z() - end.z()) + 2 * MARGIN + 1;
            height = Math.max(0, Math.min(256, Math.max(start.y(), end.y()) + MARGIN + 1) - minY);
            cells = new short[width * height * depth];
            for (int cx = minX >> 4; cx <= (minX + width - 1) >> 4; cx++) {
                for (int cz = minZ >> 4; cz <= (minZ + depth - 1) >> 4; cz++) {
                    // ChunkProviderClient.chunkExists always returns true. provideChunk is a cache
                    // lookup and returns an empty placeholder for a missing client chunk.
                    Chunk chunk = world.getChunkProvider().provideChunk(cx, cz);
                    if (chunk == null || !chunk.isChunkLoaded || chunk.isEmpty()
                        || chunk.xPosition != cx || chunk.zPosition != cz) {
                        continue;
                    }
                    for (int x = Math.max(minX, cx << 4); x < Math.min(minX + width, (cx + 1) << 4); x++) {
                        for (int z = Math.max(minZ, cz << 4); z < Math.min(minZ + depth, (cz + 1) << 4); z++) {
                            int base = ((x - minX) * depth + z - minZ) * height;
                            for (int y = 0; y < height; y++) {
                                cells[base + y] = (short) classify(chunk, x & 15, y + minY, z & 15);
                            }
                        }
                    }
                }
            }
        }

        int get(int x, int y, int z) {
            int dx = x - minX, dy = y - minY, dz = z - minZ;
            if (dx < 0 || dy < 0 || dz < 0 || dx >= width || dy >= height || dz >= depth) {
                return 0;
            }
            return cells[(dx * depth + dz) * height + dy];
        }

        private static int classify(Chunk chunk, int x, int y, int z) {
            Block block = chunk.getBlock(x, y, z);
            if (block == Blocks.air) return AIR;
            if (block == null) return DANGER;
            if (block == Blocks.chest) return CHEST;
            if (block == Blocks.trapped_chest) return TRAPPED;
            if (block == Blocks.ladder || block == Blocks.vine) return CLIMB;
            if (block == Blocks.soul_sand) return SUPPORT | SOUL;
            if (block == Blocks.farmland) return SUPPORT | FARM;
            if (block instanceof BlockDoor || block instanceof BlockFenceGate) return DOOR;
            if (block instanceof BlockStairs) return SUPPORT | STAIR;
            if (block instanceof BlockSlab) {
                return SUPPORT | (!block.renderAsNormalBlock() && (chunk.getBlockMetadata(x, y, z) & 8) == 0 ? SLAB : 0);
            }
            Material material = block.getMaterial();
            if (material == Material.water) return WATER | (chunk.getBlockMetadata(x, y, z) == 0 ? STILL : 0);
            if (material == Material.fire || material == Material.lava || material == Material.portal
                || block == Blocks.cactus || block == Blocks.web || block == Blocks.end_portal) {
                return DANGER;
            }
            return block.isNormalCube() && block.getBlockBoundsMaxY() <= 1.0D ? BLOCK | SUPPORT : BLOCK;
        }
    }

    private int at(int x, int y, int z) {
        int value = playerRegion.get(x, y, z);
        return value != 0 ? value : targetRegion.get(x, y, z);
    }

    @Override
    public boolean isLoaded(int x, int z) {
        return playerRegion.get(x, playerRegion.minY, z) != 0 || targetRegion.get(x, targetRegion.minY, z) != 0;
    }

    @Override
    public boolean canWalkOn(int x, int y, int z) {
        return (at(x, y, z) & SUPPORT) != 0;
    }

    @Override
    public boolean canWalkThrough(int x, int y, int z) {
        return (at(x, y, z) & (AIR | WATER | CLIMB)) != 0;
    }

    @Override
    public boolean isWater(int x, int y, int z) {
        return (at(x, y, z) & WATER) != 0;
    }

    @Override
    public boolean isStillWater(int x, int y, int z) {
        return (at(x, y, z) & STILL) != 0;
    }

    @Override
    public boolean isClimbable(int x, int y, int z) {
        return (at(x, y, z) & CLIMB) != 0;
    }

    @Override
    public boolean isStair(int x, int y, int z) {
        return (at(x, y, z) & STAIR) != 0;
    }

    @Override
    public boolean isBottomSlab(int x, int y, int z) {
        return (at(x, y, z) & SLAB) != 0;
    }

    @Override
    public boolean isSoulSand(int x, int y, int z) {
        return (at(x, y, z) & SOUL) != 0;
    }

    @Override
    public boolean isFarmland(int x, int y, int z) {
        return (at(x, y, z) & FARM) != 0;
    }

    @Override
    public boolean isDoorOrGate(int x, int y, int z) {
        return (at(x, y, z) & DOOR) != 0;
    }

    @Override
    public boolean isDangerous(int x, int y, int z) {
        int cell = at(x, y, z);
        return cell == 0 || (cell & DANGER) != 0;
    }

    @Override
    public ChestKind chestKindAt(int x, int y, int z) {
        int cell = at(x, y, z);
        if (cell == CHEST) return ChestKind.NORMAL_CHEST;
        if (cell == TRAPPED) return ChestKind.TRAPPED_CHEST;
        return ChestKind.NONE;
    }

    @Override
    public boolean blocksChestLidAt(int x, int y, int z) {
        return at(x, y, z) != AIR;
    }

    private double liveHitDistance(World world, BlockFace face) {
        double x = target.x() + 0.5D + face.dx() * 0.25D;
        double y = target.y() + 0.5D + face.dy() * 0.25D;
        double z = target.z() + 0.5D + face.dz() * 0.25D;
        if (Math.abs(x - eyeX) > MARGIN || Math.abs(y - eyeY) > MARGIN || Math.abs(z - eyeZ) > MARGIN) {
            return Double.POSITIVE_INFINITY;
        }
        for (int bx = (int) Math.floor(Math.min(x, eyeX)); bx <= Math.floor(Math.max(x, eyeX)); bx++) {
            for (int bz = (int) Math.floor(Math.min(z, eyeZ)); bz <= Math.floor(Math.max(z, eyeZ)); bz++) {
                if (!isLoaded(bx, bz)) return Double.POSITIVE_INFINITY;
            }
        }
        // The client ray trace mutates the start vector. Keep only the observed side and distance.
        MovingObjectPosition hit = world.rayTraceBlocks(Vec3.createVectorHelper(eyeX, eyeY, eyeZ),
            Vec3.createVectorHelper(x, y, z), false);
        if (hit == null || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK
            || hit.blockX != target.x() || hit.blockY != target.y() || hit.blockZ != target.z()
            || hit.sideHit != face.ordinal() || hit.hitVec == null) {
            return Double.POSITIVE_INFINITY;
        }
        return hit.hitVec.distanceTo(Vec3.createVectorHelper(eyeX, eyeY, eyeZ));
    }

    @Override
    public boolean hasLineOfSightToFace(double x, double y, double z, BlockPos3 pos, BlockFace face, double maxReach) {
        if (!target.equals(pos) || !Double.isFinite(maxReach) || maxReach <= 0 || !isLoaded(pos.x(), pos.z())) {
            return false;
        }
        if (x == eyeX && y == eyeY && z == eyeZ) {
            return liveHitDistances[face.ordinal()] <= maxReach;
        }
        // Candidate standing positions only. The actual player ray must pass again at arrival.
        double dx = pos.x() + 0.5D + face.dx() * 0.5D - x;
        double dy = pos.y() + 0.5D + face.dy() * 0.5D - y;
        double dz = pos.z() + 0.5D + face.dz() * 0.5D - z;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length > maxReach || dx * face.dx() + dy * face.dy() + dz * face.dz() >= 0) return false;
        int steps = (int) Math.ceil(length * 16);
        for (int i = 0; i < steps; i++) {
            double t = (double) i / steps;
            if (at((int) Math.floor(x + t * dx), (int) Math.floor(y + t * dy),
                (int) Math.floor(z + t * dz)) != AIR) return false;
        }
        return true;
    }

    @Override
    public boolean canPlayerLegallyFly() {
        return flying;
    }

    @Override
    public boolean hasStepAssist() {
        return stepAssist;
    }
}
