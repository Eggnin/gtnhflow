package com.gtnhflow.platform.perception.adapter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import net.minecraft.block.Block;
import net.minecraft.block.BlockChest;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.HotbarState;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.perception.StoragePort;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.platform.perception.PerceptionClock;
import com.gtnhflow.platform.perception.PhysicalBlockInfo;
import com.gtnhflow.platform.perception.WorldPerceptionService;
import com.gtnhflow.platform.perception.WorldProbeAccess;

import cpw.mods.fml.common.registry.GameData;

/**
 * Minecraft 1.7.10 client main-thread implementation of {@link WorldProbeAccess} composing all
 * isolated optional mod adapters (WAILA, HoloInventory, FindIt, GT5U, AE2, StorageDrawers, JABBA).
 *
 * <p>Strictly main-thread only: NEVER forces chunk loading, NEVER merges normal chests with
 * trapped chests, and gracefully isolates any missing or signature-mismatched optional mod
 * (ARCHITECTURE_RULES.md §3.1 & §8.2).
 */
public final class Mc1710WorldProbeAccess implements WorldProbeAccess {

    private final Mc1710ItemKeyAdapter itemKeyAdapter;
    private final WailaAdapter wailaAdapter;
    private final HoloInventoryAdapter holoInventoryAdapter;
    private final FindItAdapter findItAdapter;
    private final Gt5uPerceptionAdapter gt5uAdapter;
    private final StorageDrawersAndJabbaAdapter storageDrawersAndJabbaAdapter;
    private final Ae2PerceptionAdapter ae2Adapter;
    private final Ae2TerminalInventoryAdapter terminalInventory = new Ae2TerminalInventoryAdapter();
    private final IronChestWindowAdapter chestWindow = new IronChestWindowAdapter();
    private final HandheldStorage handheld = new HandheldStorage();
    private final FunctionalDrawerAdapter functional = new FunctionalDrawerAdapter();
    private final StandaloneTankAdapter tanks;

    private final Map<String, Supplier<PerceptionAdapterStatus>> adapterStatuses = new LinkedHashMap<>();

    public Mc1710WorldProbeAccess(PerceptionClock clock) {
        this.itemKeyAdapter = new Mc1710ItemKeyAdapter();
        this.wailaAdapter = new WailaAdapter();
        this.holoInventoryAdapter = new HoloInventoryAdapter(itemKeyAdapter);
        this.findItAdapter = new FindItAdapter(clock);
        this.gt5uAdapter = new Gt5uPerceptionAdapter(itemKeyAdapter);
        this.storageDrawersAndJabbaAdapter = new StorageDrawersAndJabbaAdapter(itemKeyAdapter);
        this.ae2Adapter = new Ae2PerceptionAdapter();

        registerStatus(wailaAdapter::status);
        registerStatus(holoInventoryAdapter::status);
        registerStatus(findItAdapter::status);
        registerStatus(gt5uAdapter::status);
        registerStatus(storageDrawersAndJabbaAdapter::drawersStatus);
        registerStatus(storageDrawersAndJabbaAdapter::jabbaStatus);
        registerStatus(ae2Adapter::status);
        registerStatus(terminalInventory::status);
        registerStatus(chestWindow::status);
        registerStatus(handheld::wirelessStatus);
        registerStatus(handheld::cellStatus);
        registerStatus(functional::status);
        tanks = new StandaloneTankAdapter(this::registerStatus);
    }

    private void registerStatus(Supplier<PerceptionAdapterStatus> status) {
        adapterStatuses.put(status.get().adapterId(), status);
    }

    public Mc1710ItemKeyAdapter itemKeyAdapter() {
        return itemKeyAdapter;
    }

    public WailaAdapter wailaAdapter() {
        return wailaAdapter;
    }

    public HoloInventoryAdapter holoInventoryAdapter() {
        return holoInventoryAdapter;
    }

    public FindItAdapter findItAdapter() {
        return findItAdapter;
    }

    public Gt5uPerceptionAdapter gt5uAdapter() {
        return gt5uAdapter;
    }

    public StorageDrawersAndJabbaAdapter storageDrawersAndJabbaAdapter() {
        return storageDrawersAndJabbaAdapter;
    }

    public Ae2PerceptionAdapter ae2Adapter() {
        return ae2Adapter;
    }

    @Override
    public Iterable<String> adapterIds() {
        return java.util.Collections.unmodifiableSet(adapterStatuses.keySet());
    }

    private PerceptionAdapterStatus adapterStatus(String id) {
        Supplier<PerceptionAdapterStatus> status = adapterStatuses.get(id);
        return status == null ? null : status.get();
    }

    @Override
    public Optional<BlockPos3> playerPosition() {
        Minecraft mc = currentClient();
        if (mc == null || mc.thePlayer == null) {
            return Optional.empty();
        }
        EntityClientPlayerMP player = mc.thePlayer;
        return Optional.of(
            new BlockPos3(
                (int) Math.floor(player.posX),
                (int) Math.floor(player.boundingBox != null ? player.boundingBox.minY : player.posY),
                (int) Math.floor(player.posZ)));
    }

    @Override
    public Optional<BlockPos3> crosshairBlockPosition() {
        Minecraft mc = currentClient();
        if (mc == null || mc.objectMouseOver == null) {
            return Optional.empty();
        }
        MovingObjectPosition mop = mc.objectMouseOver;
        if (mop.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK) {
            return Optional.empty();
        }
        return Optional.of(new BlockPos3(mop.blockX, mop.blockY, mop.blockZ));
    }

    @Override
    public boolean isConfirmedOffCrosshair(BlockPos3 target) {
        Minecraft mc = currentClient();
        MovingObjectPosition hit = mc == null ? null : mc.objectMouseOver;
        if (hit == null || hit.typeOfHit == null) {
            return false;
        }
        // MISS and ENTITY are known non-block hits. A missing ray trace is ambiguous.
        return hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK
            || hit.blockX != target.x() || hit.blockY != target.y() || hit.blockZ != target.z();
    }

    @Override
    public boolean isChunkLoaded(DimensionId dimensionId, int blockX, int blockZ) {
        return loaded(matchingClientWorld(dimensionId), blockX, blockZ);
    }

    // 1.7.10 ChunkProviderClient.chunkExists always returns true. Its provideChunk performs
    // a map lookup only and returns a blank placeholder on a miss. Never call loadChunk.
    static boolean loaded(World world, int x, int z) {
        if (!(world instanceof WorldClient) || !(world.getChunkProvider() instanceof ChunkProviderClient)) {
            return false;
        }
        Chunk chunk = world.getChunkProvider().provideChunk(x >> 4, z >> 4);
        return chunk != null && chunk.isChunkLoaded && !chunk.isEmpty();
    }

    @Override
    public BlockTopologyState classifyBlock(DimensionId dimensionId, BlockPos3 pos) {
        Objects.requireNonNull(pos, "pos");
        WorldClient world = matchingClientWorld(dimensionId);
        if (!loaded(world, pos.x(), pos.z())) {
            return BlockTopologyState.UNLOADED;
        }
        if (pos.y() < 0 || pos.y() > 255) {
            return BlockTopologyState.AIR;
        }
        if (world.isAirBlock(pos.x(), pos.y(), pos.z())) {
            return BlockTopologyState.AIR;
        }
        Block block = world.getBlock(pos.x(), pos.y(), pos.z());
        if (block == null || block == Blocks.air) {
            return BlockTopologyState.AIR;
        }
        TileEntity te = world.getTileEntity(pos.x(), pos.y(), pos.z());
        if (te != null && !te.isInvalid()) {
            return BlockTopologyState.INTERACTABLE;
        }
        AxisAlignedBB collision = block.getCollisionBoundingBoxFromPool(world, pos.x(), pos.y(), pos.z());
        if (collision == null) {
            return BlockTopologyState.PASSABLE_NON_AIR;
        }
        return BlockTopologyState.SOLID;
    }

    @Override
    public Optional<PhysicalBlockInfo> inspectBlock(DimensionId dimensionId, BlockPos3 pos) {
        Objects.requireNonNull(pos, "pos");
        WorldClient world = matchingClientWorld(dimensionId);
        if (!loaded(world, pos.x(), pos.z())) {
            return Optional.empty();
        }
        if (pos.y() < 0 || pos.y() > 255 || world.isAirBlock(pos.x(), pos.y(), pos.z())) {
            return Optional.empty();
        }
        Block block = world.getBlock(pos.x(), pos.y(), pos.z());
        if (block == null || block == Blocks.air) {
            return Optional.empty();
        }
        int meta = world.getBlockMetadata(pos.x(), pos.y(), pos.z());
        String regName = GameData.getBlockRegistry().getNameForObject(block);
        if (regName == null) {
            regName = block.getUnlocalizedName();
        }

        TileEntity te = world.getTileEntity(pos.x(), pos.y(), pos.z());
        String tileTypeId = (te != null && !te.isInvalid()) ? wailaAdapter.extractTileEntityRegistrationId(te) : "";
        long terminal = ae2Adapter.terminalToken(te);
        long instanceToken = computeInstanceToken(block, meta, te) ^ Long.rotateLeft(terminal, 16);
        PhysicalBlockInfo.ContainerCategory category = terminal != 0L
            ? PhysicalBlockInfo.ContainerCategory.AE2_TERMINAL : classifyContainerCategory(block, te);
        String provenAe2NetId = (category == PhysicalBlockInfo.ContainerCategory.AE2_TERMINAL && te != null)
            ? ae2Adapter.provenNetworkId(te).orElse(null)
            : null;
        boolean adjacentStorageBus = ae2Adapter.hasAdjacentStorageBus(world, pos);
        BlockTopologyState topoState = classifyBlock(dimensionId, pos);

        return Optional.of(
            PhysicalBlockInfo.builder(pos)
                .blockRegistryName(regName)
                .blockMeta(meta)
                .componentId(gt5uAdapter.componentId(te))
                .tileTypeId(tileTypeId)
                .instanceToken(instanceToken)
                .category(category)
                .provenAe2NetworkId(provenAe2NetId)
                .adjacentSharedNetworkBus(adjacentStorageBus)
                .independentStorageEndpoints(gt5uAdapter.coverIdentities(te))
                .topologyState(topoState)
                .build());
    }

    @Override
    public boolean sendActiveWailaRequest(DimensionId dimensionId, BlockPos3 pos) {
        WorldClient world = matchingClientWorld(dimensionId);
        if (world == null) {
            return false;
        }
        return wailaAdapter.sendTileEntityRequest(world, pos);
    }

    @Override
    public boolean isAdapterAvailable(String adapterId) {
        PerceptionAdapterStatus status = adapterStatus(adapterId);
        return status != null && status.available();
    }

    @Override
    public Optional<String> adapterUnavailableReason(String adapterId) {
        PerceptionAdapterStatus status = adapterStatus(adapterId);
        if (status == null) {
            return Optional.of("Unknown adapter: " + adapterId);
        }
        return status.available() ? Optional.<String>empty() : Optional.of(status.reasonCode() + ": " + status.detail());
    }

    private int tileOffset;
    private int displayPollTicks;
    private com.gtnhflow.api.publicapi.id.SessionId sampledSession;

    @Override
    public void discardInventorySamples() {
        terminalInventory.discard();
        handheld.token(null);
    }

    @Override
    public long heldTerminalToken() {
        Minecraft client = currentClient();
        return handheld.token(client == null || client.thePlayer == null ? null : client.thePlayer.inventory);
    }

    @Override
    public Optional<HotbarState> hotbar() {
        Minecraft mc = currentClient();
        if (mc == null || mc.thePlayer == null) return Optional.empty();
        net.minecraft.entity.player.InventoryPlayer bag = mc.thePlayer.inventory;
        int empty = bag.currentItem;
        if (bag.getCurrentItem() != null) {
            empty = -1;
            for (int i = 0; i < 9; i++) {
                if (bag.getStackInSlot(i) == null) { empty = i; break; }
            }
        }
        return Optional.of(new HotbarState(bag.currentItem, empty));
    }

    @Override public int cursorStackLimit(com.gtnhflow.api.publicapi.model.ItemKey key) {
        Minecraft client = currentClient();
        if (client == null || client.thePlayer == null) return 0;
        net.minecraft.item.ItemStack stack = client.thePlayer.inventory.getItemStack();
        return itemKeyAdapter.fromItemStack(stack).filter(key::equals).isPresent()
            ? Math.min(64, stack.getMaxStackSize()) : 0;
    }

    @Override
    public Optional<CarrierFill> selectedCarrier(FluidKey fluid) {
        return carrierAt(fluid,-1);
    }

    @Override public Optional<CarrierFill> carrierAt(FluidKey fluid,int slot) {
        Minecraft client = currentClient();
        if (client == null || client.thePlayer == null || client.thePlayer.capabilities.isCreativeMode) {
            return Optional.empty();
        }
        return handheld.conversion(client.thePlayer.inventory, fluid, itemKeyAdapter,slot);
    }

    @Override
    public Optional<StoragePort> storagePort(DimensionId dim, BlockPos3 pos, String endpoint) {
        WorldClient world = matchingClientWorld(dim);
        if (!loaded(world, pos.x(), pos.z())) return Optional.empty();
        TileEntity tile = world.getTileEntity(pos.x(), pos.y(), pos.z());
        if (tile == null || tile.isInvalid()) return Optional.empty();
        if (endpoint != null) {
            if (!gt5uAdapter.coverIdentities(tile).containsKey(endpoint)) return Optional.empty();
            int side = endpoint.charAt(endpoint.length() - 1) - '0';
            return Optional.of(new StoragePort(StoragePort.Kind.COVER, BlockFace.values()[side]));
        }
        if (ae2Adapter.isTerminalHost(tile)) {
            return Optional.of(new StoragePort(StoragePort.Kind.TERMINAL, ae2Adapter.terminalSide(tile).orElse(null)));
        }
        if (tanks.supports(tile)) return Optional.of(new StoragePort(StoragePort.Kind.TANK, null));
        Optional<StoragePort> drawer = functional.port(tile);
        if (drawer.isPresent()) return drawer;
        Optional<StoragePort> gt = gt5uAdapter.storagePort(tile);
        return gt.isPresent() ? gt : storageDrawersAndJabbaAdapter.port(tile);
    }

    @Override
    public void sampleDirectStorage(WorldPerceptionService service, BlockPos3 position) {
        DimensionId dim = service.currentDimensionId();
        WorldClient world = matchingClientWorld(dim);
        if (!loaded(world, position.x(), position.z())) return;
        TileEntity tile = world.getTileEntity(position.x(), position.y(), position.z());
        if (tile != null && !tile.isInvalid()) sampleTile(service, dim, position, tile);
    }

    /**
     * Synchronizes passive client-visible HoloInventory display cache and direct client-synced
     * containers (GT digital chests/tanks, StorageDrawers, JABBA barrels) into
     * {@link WorldPerceptionService} on the client main thread.
     */
    @Override
    public void syncClientVisibleInventories(WorldPerceptionService perceptionService) {
        Objects.requireNonNull(perceptionService, "perceptionService");
        DimensionId dim = perceptionService.currentDimensionId();
        WorldClient world = matchingClientWorld(dim);
        if (world == null) {
            return;
        }

        // Observe slot changes even while the player's terminal GUI is closed.
        heldTerminalToken();
        terminalInventory.sample(currentClient(), perceptionService, ae2Adapter, itemKeyAdapter);
        chestWindow.sample(currentClient(), perceptionService, itemKeyAdapter);

        // 1. Ingest HoloInventory display-only cache (always slotOrderTrusted = false).
        boolean baseline = !perceptionService.currentSessionId().equals(sampledSession);
        if (baseline) {
            sampledSession = perceptionService.currentSessionId();
            tileOffset = 0;
            displayPollTicks = 0;
        }
        if (displayPollTicks-- <= 0 && holoInventoryAdapter.isAvailable()) {
            displayPollTicks = 9;
            List<HoloInventoryAdapter.HoloEntry> entries = holoInventoryAdapter.readDimensionDisplayCache(dim, pos -> {
                if (baseline || !perceptionService.maySampleInventory(dim, pos, null)) {
                    return false;
                }
                // Display caches cannot establish ownership of a private or remote backing inventory.
                Block block = world.getBlock(pos.x(), pos.y(), pos.z());
                TileEntity tile = world.getTileEntity(pos.x(), pos.y(), pos.z());
                return tile != null && !tile.isInvalid() && (block == Blocks.chest || block == Blocks.trapped_chest
                    || isIronChest(tile));
            });
            for (HoloInventoryAdapter.HoloEntry entry : entries) {
                if (isChunkLoaded(dim, entry.position().x(), entry.position().z())) {
                    perceptionService.ingestHoloInventoryCache(
                        dim,
                        entry.position(),
                        entry.itemSlots(),
                        entry.fluidSlots());
                }
            }
        }

        // 2. Ingest direct client-synced containers from loaded TileEntities (never loads chunks).
        @SuppressWarnings("unchecked")
        List<Object> loadedTiles = world.loadedTileEntityList;
        if (loadedTiles == null) {
            return;
        }
        int budget = Math.min(32, loadedTiles.size());
        for (int i = 0; i < budget; i++) {
            if (tileOffset >= loadedTiles.size()) {
                tileOffset = 0;
            }
            Object raw = loadedTiles.get(tileOffset++);
            if (!(raw instanceof TileEntity)) {
                continue;
            }
            TileEntity te = (TileEntity) raw;
            if (te.isInvalid()) {
                continue;
            }
            BlockPos3 pos = new BlockPos3(te.xCoord, te.yCoord, te.zCoord);
            if (!isChunkLoaded(dim, pos.x(), pos.z()) || world.getTileEntity(pos.x(), pos.y(), pos.z()) != te) {
                continue;
            }
            sampleTile(perceptionService, dim, pos, te);
        }
    }

    private void sampleTile(WorldPerceptionService perceptionService, DimensionId dim, BlockPos3 pos, TileEntity te) {
        // An endpoint may be granted even when the base tile is denied by default.
        Map<Integer, List<SlotSnapshot>> coverChests = gt5uAdapter.readItemHolderCovers(
            te, side -> perceptionService.maySampleInventory(dim, pos, Gt5uPerceptionAdapter.coverEndpoint(side)));
        coverChests.forEach((side, slots) -> perceptionService.ingestClientWorldInventory(
            dim, pos, Gt5uPerceptionAdapter.coverEndpoint(side), slots, java.util.Collections.emptyList()));
        if (!perceptionService.maySampleInventory(dim, pos, null)) {
            return;
        }

        if (tanks.supports(te)) {
            perceptionService.ingestClientWorldInventory(dim, pos, null, java.util.Collections.emptyList(),
                java.util.Collections.singletonList(tanks.read(te, itemKeyAdapter)));
            return;
        }
        Optional<Gt5uPerceptionAdapter.DirectStorageRead> gtDirect = gt5uAdapter.readDirectStorage(te);
        if (!gtDirect.isPresent()) gtDirect = functional.read(te,itemKeyAdapter);
        if (gtDirect.isPresent()) {
            perceptionService.ingestClientWorldInventory(
                dim,
                pos,
                null,
                gtDirect.get().itemSlots(),
                gtDirect.get().fluidSlots());
            return;
        }

        Optional<List<SlotSnapshot>> drawerOrBarrel = storageDrawersAndJabbaAdapter.readDirectSlots(te);
        if (drawerOrBarrel.isPresent()) {
            perceptionService.ingestClientWorldInventory(
                dim,
                pos,
                null,
                drawerOrBarrel.get(),
                java.util.Collections.<FluidSlotSnapshot>emptyList());
        }
    }

    private PhysicalBlockInfo.ContainerCategory classifyContainerCategory(Block block, TileEntity te) {
        if (block instanceof BlockChest) {
            // Strict separation: BlockChest.field_149956_a == 1 is trapped chest, 0 is normal chest.
            int chestType = ((BlockChest) block).field_149956_a;
            if (block == Blocks.trapped_chest || chestType == 1) {
                return PhysicalBlockInfo.ContainerCategory.TRAPPED_CHEST;
            }
            return PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST;
        }
        if (te == null || te.isInvalid()) {
            return PhysicalBlockInfo.ContainerCategory.NONE;
        }
        Optional<PhysicalBlockInfo.ContainerCategory> gtCategory = gt5uAdapter.classifyTileEntity(te);
        if (gtCategory.isPresent()) {
            return gtCategory.get();
        }
        if (tanks.supports(te) || storageDrawersAndJabbaAdapter.isDirectStorageTile(te) || functional.port(te).isPresent()) {
            return PhysicalBlockInfo.ContainerCategory.DIRECT_STORAGE;
        }
        if (isIronChest(te)) {
            return PhysicalBlockInfo.ContainerCategory.LOCAL_CHEST;
        }
        if (te instanceof IInventory) {
            return PhysicalBlockInfo.ContainerCategory.OTHER_CONTAINER;
        }
        return PhysicalBlockInfo.ContainerCategory.NONE;
    }

    private static boolean isIronChest(TileEntity tile) {
        return LocalStorageTypes.ironChest(tile.getClass().getName());
    }

    private long computeInstanceToken(Block block, int meta, TileEntity te) {
        long blockHash = (((long) System.identityHashCode(block)) << 32) ^ (meta & 0xFFFFL);
        if (te != null && !te.isInvalid()) {
            // A GT host can replace its inner machine without changing block, metadata or host.
            return blockHash ^ (((long) System.identityHashCode(te)) * 0x9E3779B97F4A7C15L)
                ^ Long.rotateLeft(gt5uAdapter.machineToken(te), 16); // Keep serial changes separate from block metadata.
        }
        return blockHash;
    }

    private final Thread clientThread = Thread.currentThread();

    private Minecraft currentClient() {
        if (Thread.currentThread() != clientThread) {
            throw new IllegalStateException("World access requires the client thread");
        }
        return Minecraft.getMinecraft();
    }

    private WorldClient matchingClientWorld(DimensionId dimensionId) {
        if (dimensionId == null) {
            return null;
        }
        Minecraft mc = currentClient();
        if (mc == null || mc.theWorld == null || mc.theWorld.provider == null) {
            return null;
        }
        return mc.theWorld.provider.dimensionId == dimensionId.value() ? mc.theWorld : null;
    }
}
