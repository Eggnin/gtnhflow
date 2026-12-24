package com.gtnhflow.platform.perception;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;

/**
 * Pure immutable description of a loaded world block and its optional TileEntity extracted on the
 * client main thread by {@link WorldProbeAccess}.
 */
public final class PhysicalBlockInfo {

    public enum ContainerCategory {
        NONE,
        NORMAL_CHEST,
        TRAPPED_CHEST,
        LOCAL_CHEST,
        DIRECT_STORAGE,
        AE2_TERMINAL,
        GT_SINGLEBLOCK,
        GT_MULTIBLOCK,
        OTHER_CONTAINER
    }

    private final BlockPos3 position;
    private final String blockRegistryName;
    private final int blockMeta;
    private final int componentId;
    private final String tileTypeId;
    private final long instanceToken;
    private final ContainerCategory category;
    private final BlockPos3 connectedChestPartner;
    private final String provenAe2NetworkId;
    private final boolean adjacentSharedNetworkBus;
    private final String sharedStorageGroupId;
    private final Map<String, Long> independentStorageEndpoints;
    private final BlockTopologyState topologyState;

    private PhysicalBlockInfo(Builder builder) {
        this.position = Objects.requireNonNull(builder.position, "position");
        this.blockRegistryName = builder.blockRegistryName == null ? "" : builder.blockRegistryName.trim();
        this.blockMeta = Math.max(0, builder.blockMeta);
        this.componentId = builder.componentId;
        this.tileTypeId = builder.tileTypeId == null ? "" : builder.tileTypeId.trim();
        this.instanceToken = builder.instanceToken;
        this.category = Objects.requireNonNull(builder.category, "category");
        this.connectedChestPartner = builder.connectedChestPartner;
        this.provenAe2NetworkId = normalizeOptional(builder.provenAe2NetworkId);
        this.adjacentSharedNetworkBus = builder.adjacentSharedNetworkBus;
        this.sharedStorageGroupId = normalizeOptional(builder.sharedStorageGroupId);
        this.independentStorageEndpoints = builder.independentStorageEndpoints.isEmpty() ? Collections.emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(builder.independentStorageEndpoints));
        this.topologyState = Objects.requireNonNull(builder.topologyState, "topologyState");
    }

    public static Builder builder(BlockPos3 position) {
        return new Builder(position);
    }

    public BlockPos3 position() {
        return position;
    }

    public String blockRegistryName() {
        return blockRegistryName;
    }

    public int blockMeta() {
        return blockMeta;
    }

    /** Positive client-visible component model, zero when the local instance cannot identify it. */
    public int componentId() {
        return componentId;
    }

    public String tileTypeId() {
        return tileTypeId;
    }

    public boolean hasTileEntity() {
        return !tileTypeId.isEmpty();
    }

    public long instanceToken() {
        return instanceToken;
    }

    public ContainerCategory category() {
        return category;
    }

    public Optional<BlockPos3> connectedChestPartner() {
        return Optional.ofNullable(connectedChestPartner);
    }

    public Optional<String> provenAe2NetworkId() {
        return Optional.ofNullable(provenAe2NetworkId);
    }

    public boolean adjacentSharedNetworkBus() {
        return adjacentSharedNetworkBus;
    }

    public Optional<String> sharedStorageGroupId() {
        return Optional.ofNullable(sharedStorageGroupId);
    }

    /** Physically separate inventories attached to this host, indexed by endpoint and instance. */
    public Map<String, Long> independentStorageEndpoints() {
        return independentStorageEndpoints;
    }

    public BlockTopologyState topologyState() {
        return topologyState;
    }

    private static String normalizeOptional(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PhysicalBlockInfo)) {
            return false;
        }
        PhysicalBlockInfo other = (PhysicalBlockInfo) o;
        return blockMeta == other.blockMeta
            && componentId == other.componentId
            && instanceToken == other.instanceToken
            && adjacentSharedNetworkBus == other.adjacentSharedNetworkBus
            && position.equals(other.position)
            && blockRegistryName.equals(other.blockRegistryName)
            && tileTypeId.equals(other.tileTypeId)
            && category == other.category
            && Objects.equals(connectedChestPartner, other.connectedChestPartner)
            && Objects.equals(provenAe2NetworkId, other.provenAe2NetworkId)
            && Objects.equals(sharedStorageGroupId, other.sharedStorageGroupId)
            && independentStorageEndpoints.equals(other.independentStorageEndpoints)
            && topologyState == other.topologyState;
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            position,
            blockRegistryName,
            blockMeta,
            componentId,
            tileTypeId,
            instanceToken,
            category,
            connectedChestPartner,
            provenAe2NetworkId,
            adjacentSharedNetworkBus,
            sharedStorageGroupId,
            independentStorageEndpoints,
            topologyState);
    }

    public static final class Builder {

        private final BlockPos3 position;
        private String blockRegistryName = "";
        private int blockMeta;
        private int componentId;
        private String tileTypeId = "";
        private long instanceToken = 1L;
        private ContainerCategory category = ContainerCategory.NONE;
        private BlockPos3 connectedChestPartner;
        private String provenAe2NetworkId;
        private boolean adjacentSharedNetworkBus;
        private String sharedStorageGroupId;
        private Map<String, Long> independentStorageEndpoints = Collections.emptyMap();
        private BlockTopologyState topologyState = BlockTopologyState.SOLID;

        private Builder(BlockPos3 position) {
            this.position = Objects.requireNonNull(position, "position");
        }

        public Builder blockRegistryName(String value) {
            this.blockRegistryName = value;
            return this;
        }

        public Builder blockMeta(int value) {
            this.blockMeta = value;
            return this;
        }

        public Builder componentId(int value) {
            this.componentId = Math.max(0, value);
            return this;
        }

        public Builder tileTypeId(String value) {
            this.tileTypeId = value;
            return this;
        }

        public Builder instanceToken(long value) {
            this.instanceToken = value;
            return this;
        }

        public Builder category(ContainerCategory value) {
            this.category = value;
            return this;
        }

        public Builder connectedChestPartner(BlockPos3 value) {
            this.connectedChestPartner = value;
            return this;
        }

        public Builder provenAe2NetworkId(String value) {
            this.provenAe2NetworkId = value;
            return this;
        }

        public Builder adjacentSharedNetworkBus(boolean value) {
            this.adjacentSharedNetworkBus = value;
            return this;
        }

        public Builder sharedStorageGroupId(String value) {
            this.sharedStorageGroupId = value;
            return this;
        }

        public Builder independentStorageEndpoints(Map<String, Long> endpoints) {
            this.independentStorageEndpoints = Objects.requireNonNull(endpoints);
            return this;
        }

        public Builder topologyState(BlockTopologyState value) {
            this.topologyState = value;
            return this;
        }

        public PhysicalBlockInfo build() {
            return new PhysicalBlockInfo(this);
        }
    }
}
