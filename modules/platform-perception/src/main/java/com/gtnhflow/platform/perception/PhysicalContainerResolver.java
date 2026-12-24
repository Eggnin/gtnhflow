package com.gtnhflow.platform.perception;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;

/**
 * Canonical physical resource boundary resolver (specs/platform-perception.md §3.1).
 *
 * <ul>
 *   <li>Connected vanilla double chests merge both halves into one canonical {@link ResourceKey}.</li>
 *   <li>Adjacent normal chests and trapped chests NEVER merge into a double chest.</li>
 *   <li>Physical footprints include both halves of a double chest so spatial authorization evaluates
 *       every half and rejects half-protected double chests as a whole.</li>
 *   <li>Multiple AE2 terminals share a {@link ResourceKey} ONLY when their network identity is
 *       positively proven; unknown-network terminals remain endpoint-scoped and are never blindly
 *       summed.</li>
 * </ul>
 */
public final class PhysicalContainerResolver {

    private final WorldProbeAccess worldAccess;

    public PhysicalContainerResolver(WorldProbeAccess worldAccess) {
        this.worldAccess = Objects.requireNonNull(worldAccess, "worldAccess");
    }

    public Optional<ResolvedPhysicalResource> resolve(DimensionId dimensionId, BlockPos3 position) {
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(position, "position");

        if (!worldAccess.isChunkLoaded(dimensionId, position.x(), position.z())) {
            return Optional.empty();
        }
        Optional<PhysicalBlockInfo> infoOpt = worldAccess.inspectBlock(dimensionId, position);
        if (!infoOpt.isPresent()) {
            return Optional.empty();
        }
        PhysicalBlockInfo info = infoOpt.get();

        // 1. Vanilla normal chest / trapped chest pairing (strict same-category check!)
        if (info.category() == PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST
            || info.category() == PhysicalBlockInfo.ContainerCategory.TRAPPED_CHEST) {
            // A missing adjacent chunk cannot establish that this is a single chest.
            PhysicalBlockInfo other = null;
            for (BlockFace face : BlockFace.values()) {
                if (face.dy() != 0) {
                    continue;
                }
                BlockPos3 neighbor = position.offset(face);
                if (!worldAccess.isChunkLoaded(dimensionId, neighbor.x(), neighbor.z())) {
                    return Optional.empty();
                }
                PhysicalBlockInfo candidate = worldAccess.inspectBlock(dimensionId, neighbor).orElse(null);
                if (candidate != null && candidate.category() == info.category()
                    && candidate.blockRegistryName().equals(info.blockRegistryName())) {
                    if (other != null) {
                        return Optional.empty();
                    }
                    other = candidate;
                }
            }
            if (other != null) {
                BlockPos3 partner = other.position();
                BlockPos3 first = comparePos(position, partner) <= 0 ? position : partner;
                BlockPos3 second = first.equals(position) ? partner : position;
                String namespace = info.category() == PhysicalBlockInfo.ContainerCategory.TRAPPED_CHEST
                    ? "container.double_trapped_chest"
                    : "container.double_chest";
                String canonicalId = formatPos(first) + "+" + formatPos(second);
                List<BlockPos3> footprint = new ArrayList<BlockPos3>(2);
                footprint.add(first);
                footprint.add(second);
                return Optional.of(
                    new ResolvedPhysicalResource(
                        new ResourceKey(namespace, dimensionId, canonicalId),
                        Collections.unmodifiableList(footprint),
                        info,
                        true,
                        info.sharedStorageGroupId().orElse(null),
                        other.instanceToken()));
            }
            String singleNs = info.category() == PhysicalBlockInfo.ContainerCategory.TRAPPED_CHEST
                ? "container.trapped_chest"
                : "container.chest";
            return Optional.of(
                new ResolvedPhysicalResource(
                    new ResourceKey(singleNs, dimensionId, formatPos(position)),
                    Collections.singletonList(position),
                    info,
                    true,
                    info.sharedStorageGroupId().orElse(null)));
        }

        // 2. AE2 terminal: merge ResourceKey ONLY when network identity is verifiably proven!
        if (info.category() == PhysicalBlockInfo.ContainerCategory.AE2_TERMINAL) {
            if (info.provenAe2NetworkId().isPresent()) {
                String netId = info.provenAe2NetworkId().get();
                return Optional.of(
                    new ResolvedPhysicalResource(
                        new ResourceKey("ae2.network", dimensionId, netId),
                        Collections.singletonList(position),
                        info,
                        true,
                        "ae2:" + netId));
            }
            return Optional.of(
                new ResolvedPhysicalResource(
                    new ResourceKey("ae2.terminal_unknown", dimensionId, formatPos(position)),
                    Collections.singletonList(position),
                    info,
                    false,
                    null));
        }

        // 3. Explicit proven shared backing storage group (e.g. proven linked backing storage)
        if (info.sharedStorageGroupId().isPresent()) {
            String groupId = info.sharedStorageGroupId().get();
            return Optional.of(
                new ResolvedPhysicalResource(
                    new ResourceKey("storage.shared", dimensionId, groupId),
                    Collections.singletonList(position),
                    info,
                    true,
                    groupId));
        }

        // 4. Standard single-block physical resource
        String namespace = namespaceForCategory(info.category());
        return Optional.of(
            new ResolvedPhysicalResource(
                new ResourceKey(namespace, dimensionId, formatPos(position)),
                Collections.singletonList(position),
                info,
                !info.adjacentSharedNetworkBus(),
                null));
    }

    public List<BlockPos3> physicalFootprint(DimensionId dimensionId, BlockPos3 position) {
        Optional<ResolvedPhysicalResource> resolved = resolve(dimensionId, position);
        if (resolved.isPresent()) {
            return resolved.get().footprintBlocks();
        }
        return Collections.emptyList();
    }

    private static int comparePos(BlockPos3 a, BlockPos3 b) {
        if (a.x() != b.x()) {
            return Integer.compare(a.x(), b.x());
        }
        if (a.y() != b.y()) {
            return Integer.compare(a.y(), b.y());
        }
        return Integer.compare(a.z(), b.z());
    }

    private static String formatPos(BlockPos3 pos) {
        return pos.x() + "," + pos.y() + "," + pos.z();
    }

    private static String namespaceForCategory(PhysicalBlockInfo.ContainerCategory category) {
        switch (category) {
            case DIRECT_STORAGE:
                return "storage.direct";
            case GT_SINGLEBLOCK:
            case GT_MULTIBLOCK:
                return "machine";
            case LOCAL_CHEST:
                return "container.local_chest";
            case OTHER_CONTAINER:
                return "container";
            default:
                return "block";
        }
    }

    public static final class ResolvedPhysicalResource {

        private final ResourceKey resourceKey;
        private final List<BlockPos3> footprintBlocks;
        private final PhysicalBlockInfo blockInfo;
        private final boolean networkIndependenceProven;
        private final String sharedBackingGroupId;
        private final long partnerToken;

        public ResolvedPhysicalResource(
            ResourceKey resourceKey,
            List<BlockPos3> footprintBlocks,
            PhysicalBlockInfo blockInfo,
            boolean networkIndependenceProven,
            String sharedBackingGroupId) {
            this(resourceKey, footprintBlocks, blockInfo, networkIndependenceProven, sharedBackingGroupId, 0L);
        }

        private ResolvedPhysicalResource(
            ResourceKey resourceKey,
            List<BlockPos3> footprintBlocks,
            PhysicalBlockInfo blockInfo,
            boolean networkIndependenceProven,
            String sharedBackingGroupId,
            long partnerToken) {
            this.partnerToken = partnerToken;
            this.resourceKey = Objects.requireNonNull(resourceKey, "resourceKey");
            this.footprintBlocks = Collections.unmodifiableList(new ArrayList<BlockPos3>(footprintBlocks));
            this.blockInfo = Objects.requireNonNull(blockInfo, "blockInfo");
            this.networkIndependenceProven = networkIndependenceProven;
            this.sharedBackingGroupId = sharedBackingGroupId;
        }

        long partnerToken() {
            return partnerToken;
        }

        public ResourceKey resourceKey() {
            return resourceKey;
        }

        public List<BlockPos3> footprintBlocks() {
            return footprintBlocks;
        }

        public PhysicalBlockInfo blockInfo() {
            return blockInfo;
        }

        public boolean networkIndependenceProven() {
            return networkIndependenceProven;
        }

        public Optional<String> sharedBackingGroupId() {
            return Optional.ofNullable(sharedBackingGroupId);
        }
    }
}
