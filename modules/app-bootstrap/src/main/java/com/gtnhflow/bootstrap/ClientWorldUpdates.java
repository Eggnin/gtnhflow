package com.gtnhflow.bootstrap;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.IWorldAccess;

import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.platform.perception.WorldPerceptionService;

/**
 * WorldClient.setBlock (including inbound single and multi-block packets) notifies IWorldAccess.
 * Forge break/place events alone miss server changes. Never inspect the affected block here.
 */
final class ClientWorldUpdates implements IWorldAccess {

    private final Thread clientThread = Thread.currentThread();
    private final WorldPerceptionService perception;

    ClientWorldUpdates(WorldPerceptionService perception) {
        this.perception = perception;
    }

    @Override
    public void markBlockForUpdate(int x, int y, int z) {
        if (Thread.currentThread() == clientThread && perception.currentDimensionId() != null) {
            perception.notifyBlockChanged(perception.currentDimensionId(), new BlockPos3(x, y, z));
        }
    }

    @Override
    public void markBlockRangeForRenderUpdate(int x, int y, int z, int maxX, int maxY, int maxZ) {
        // S21 and S26 replace chunk data in place without individual block notifications.
        if (Thread.currentThread() == clientThread && perception.currentDimensionId() != null
            && y == 0
            && maxY == 256
            && (x & 15) == 0
            && (z & 15) == 0
            && maxX == x + 15
            && maxZ == z + 15) {
            perception.notifyChunkUnloaded(perception.currentDimensionId(), x >> 4, z >> 4);
        }
    }

    // Lighting, rendering, sound and entity notifications carry no block replacement evidence.
    @Override
    public void markBlockForRenderUpdate(int x, int y, int z) {}

    @Override
    public void playSound(String sound, double x, double y, double z, float volume, float pitch) {}

    @Override
    public void playSoundToNearExcept(EntityPlayer player, String sound, double x, double y, double z, float volume,
        float pitch) {}

    @Override
    public void spawnParticle(String name, double x, double y, double z, double vx, double vy, double vz) {}

    @Override
    public void onEntityCreate(Entity entity) {}

    @Override
    public void onEntityDestroy(Entity entity) {}

    @Override
    public void playRecord(String name, int x, int y, int z) {}

    @Override
    public void broadcastSound(int id, int x, int y, int z, int data) {}

    @Override
    public void playAuxSFX(EntityPlayer player, int id, int x, int y, int z, int data) {}

    @Override
    public void destroyBlockPartially(int id, int x, int y, int z, int progress) {}

    @Override
    public void onStaticEntitiesChanged() {}
}
