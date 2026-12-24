package com.gtnhflow.platform.perception;

import java.util.Optional;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.HotbarState;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;

/**
 * Pure Java client main-thread read-only world and adapter bridge so core perception logic remains
 * isolated from Minecraft and third-party mod classes (ARCHITECTURE_RULES.md §2.3 & §3.1).
 */
public interface WorldProbeAccess {

    /** Main-thread passive sampling only. Implementations must check VIEW before decoding contents. */
    default void syncClientVisibleInventories(WorldPerceptionService service) {}

    /** Release any in-progress client decoding when leaving or switching a session. */
    default void discardInventorySamples() {}

    default Optional<StoragePort> storagePort(DimensionId dimension, BlockPos3 pos, String endpoint) {
        return Optional.empty();
    }

    default long heldTerminalToken() { return 0L; }
    default Optional<HotbarState> hotbar() { return Optional.empty(); }
    default int cursorStackLimit(com.gtnhflow.api.publicapi.model.ItemKey key) { return 0; }
    default Optional<CarrierFill> selectedCarrier(FluidKey fluid) { return Optional.empty(); }
    default Optional<CarrierFill> carrierAt(FluidKey fluid,int slot) {
        return selectedCarrier(fluid).filter(value -> slot == -1 || slot == value.slot());
    }

    /** Force a current main-thread copy of already synchronized fields, never a network request. */
    default void sampleDirectStorage(WorldPerceptionService service, BlockPos3 position) {}

    Optional<BlockPos3> playerPosition();

    Optional<BlockPos3> crosshairBlockPosition();

    /** An absent hit alone does not prove where the player is looking. */
    default boolean isConfirmedOffCrosshair(BlockPos3 target) {
        return crosshairBlockPosition().filter(hit -> !hit.equals(target)).isPresent();
    }

    /**
     * Returns {@code true} only if the chunk containing {@code (blockX, blockZ)} is already loaded
     * in {@code dimensionId}. MUST NEVER force chunk loading.
     */
    boolean isChunkLoaded(DimensionId dimensionId, int blockX, int blockZ);

    /**
     * Classifies a single block for sparse topology. Unloaded coordinates MUST return
     * {@link BlockTopologyState#UNLOADED}.
     */
    BlockTopologyState classifyBlock(DimensionId dimensionId, BlockPos3 pos);

    /**
     * Inspects a loaded block and its TileEntity on the client main thread. Returns empty when the
     * chunk is unloaded or the coordinate is air/absent.
     */
    Optional<PhysicalBlockInfo> inspectBlock(DimensionId dimensionId, BlockPos3 pos);

    /**
     * A transport sharing the player's HUD must first prove its reply hook in each session.
     * Only a transport with its own reply path, such as a simulator, can opt out.
     */
    default boolean hasIndependentWailaReplyChannel() {
        return false;
    }

    /**
     * Dispatches a single WAILA TileEntity NBT request for {@code pos} when the WAILA adapter is
     * available and the target TileEntity exists in a loaded chunk.
     */
    boolean sendActiveWailaRequest(DimensionId dimensionId, BlockPos3 pos);

    /** Enumerated by the client tick to report initial and late adapter failures once per session. */
    default Iterable<String> adapterIds() {
        return java.util.Collections.emptyList();
    }

    boolean isAdapterAvailable(String adapterId);

    Optional<String> adapterUnavailableReason(String adapterId);
}
