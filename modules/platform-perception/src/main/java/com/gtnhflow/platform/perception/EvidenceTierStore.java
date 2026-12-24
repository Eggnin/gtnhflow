package com.gtnhflow.platform.perception;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockFace;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.SlotPresence;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ConservativeStockSummary;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;

/**
 * Tiered evidence store isolating {@code FINDIT_HINT}, {@code HOLO_CACHE}, {@code CLIENT_WORLD},
 * {@code WAILA_TELEMETRY}, and {@code CONTAINER_SYNC} into separate provenance buckets
 * (specs/platform-perception.md §1, P01).
 *
 * <ul>
 *   <li>Display caches ({@code HOLO_CACHE}) always enforce {@code slotOrderTrusted = false} and
 *       can never overwrite or masquerade as authoritative {@code CONTAINER_SYNC}.</li>
 *   <li>Reading cached snapshots never mutates {@code capturedAtMonotonicNanos}.</li>
 *   <li>Block/TileEntity replacement, chunk unload, or session transitions immediately invalidate
 *       affected cached entries.</li>
 *   <li>Shared physical resources (e.g. double chest halves, proven same AE2 network) and
 *       unproven-independent sources are deduplicated so stock is never double-counted.</li>
 * </ul>
 */
public final class EvidenceTierStore {

    private final PerceptionClock clock;
    private final WorldProbeAccess worldAccess;
    private final PhysicalContainerResolver containerResolver;
    private final RecentWorldChanges changes = new RecentWorldChanges();

    private final Map<CoordKey, TrackedBlockIdentity> trackedIdentities =
        new LinkedHashMap<CoordKey, TrackedBlockIdentity>();

    // Strictly separated evidence buckets by TelemetrySource tier.
    private final Map<ItemKey, List<FindItHintRecord>> findItHints =
        new LinkedHashMap<ItemKey, List<FindItHintRecord>>();
    private final Map<CoordKey, StoredInventory> holoInventoryBucket =
        new LinkedHashMap<CoordKey, StoredInventory>();
    private final Map<CoordKey, StoredInventory> clientWorldInventoryBucket =
        new LinkedHashMap<CoordKey, StoredInventory>();
    private final Map<CoordKey, StoredInventory> containerSyncBucket =
        new LinkedHashMap<CoordKey, StoredInventory>();

    private final Map<CoordKey, TargetTelemetrySnapshot> wailaTelemetryBucket =
        new LinkedHashMap<CoordKey, TargetTelemetrySnapshot>();
    private final Map<CoordKey, TargetTelemetrySnapshot> clientWorldTelemetryBucket =
        new LinkedHashMap<CoordKey, TargetTelemetrySnapshot>();

    private SessionId activeSessionId;
    private DimensionId activeDimensionId;
    private long snapshotVersionCounter;
    private long nextInstanceVersion;

    public EvidenceTierStore(
        PerceptionClock clock,
        WorldProbeAccess worldAccess,
        PhysicalContainerResolver containerResolver) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.worldAccess = Objects.requireNonNull(worldAccess, "worldAccess");
        this.containerResolver = Objects.requireNonNull(containerResolver, "containerResolver");
    }

    public void onSessionStarted(SessionId sessionId, DimensionId dimensionId) {
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(dimensionId, "dimensionId");
        clearAll();
        this.activeSessionId = sessionId;
        this.activeDimensionId = dimensionId;
    }

    public void onSessionInvalidated(SessionId previousSessionId) {
        if (previousSessionId == null || previousSessionId.equals(this.activeSessionId)) {
            clearAll();
            this.activeSessionId = null;
            this.activeDimensionId = null;
        }
    }

    private boolean active(DimensionId dimensionId) {
        return activeSessionId != null && activeDimensionId.equals(dimensionId);
    }

    boolean isCurrent(TargetRef ref) {
        return ref.sessionId().equals(activeSessionId)
            && resolveTarget(ref.dimensionId(), ref.position(), ref.endpointId().orElse(null))
                .filter(ref::equals).isPresent();
    }

    public SessionId currentSessionId() {
        return activeSessionId;
    }

    public DimensionId currentDimensionId() {
        return activeDimensionId;
    }

    public long nextSnapshotVersion() {
        snapshotVersionCounter++;
        return snapshotVersionCounter;
    }

    public Optional<TargetRef> resolveTarget(DimensionId dimensionId, BlockPos3 position, String endpointId) {
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(position, "position");
        if (!active(dimensionId)) {
            return Optional.empty();
        }
        if (!worldAccess.isChunkLoaded(dimensionId, position.x(), position.z())) {
            invalidatePosition(dimensionId, position);
            return Optional.empty();
        }
        Optional<PhysicalContainerResolver.ResolvedPhysicalResource> resolvedOpt =
            containerResolver.resolve(dimensionId, position);
        if (!resolvedOpt.isPresent()) {
            invalidatePosition(dimensionId, position);
            return Optional.empty();
        }

        PhysicalContainerResolver.ResolvedPhysicalResource resolved = resolvedOpt.get();
        long instanceVersion = syncTrackedIdentity(dimensionId, position, resolved);
        return Optional.of(
            new TargetRef(
                activeSessionId,
                dimensionId,
                position,
                endpointId,
                instanceVersion,
                resolved.resourceKey()));
    }

    public Optional<ResourceKey> canonicalResourceKey(DimensionId dimensionId, BlockPos3 position) {
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(position, "position");
        return resolveTarget(dimensionId, position, null).map(TargetRef::resourceKey);
    }

    /** Resolve first: this lookup may itself reveal a same-type replacement. */
    Optional<TargetRef> resolveTelemetryTarget(DimensionId dim, BlockPos3 pos, long receivedAt) {
        return resolveTarget(dim, pos, null).filter(ref -> !changes.changedSince(pos, receivedAt));
    }

    // -------------------------------------------------------------------------
    //  Tiered Ingestion Methods (strict bucket separation)
    // -------------------------------------------------------------------------

    public void recordFindItHints(
        DimensionId dimensionId,
        ItemKey queriedItem,
        List<BlockPos3> candidatePositions,
        long capturedAtMonotonicNanos) {
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(queriedItem, "queriedItem");
        if (!active(dimensionId)) {
            return;
        }
        if (candidatePositions == null || candidatePositions.isEmpty()) {
            findItHints.remove(queriedItem);
            return;
        }
        SnapshotStamp stamp = new SnapshotStamp(
            activeSessionId,
            dimensionId,
            TelemetrySource.FINDIT_HINT,
            capturedAtMonotonicNanos,
            clock.clientTick(),
            nextSnapshotVersion());
        List<FindItHintRecord> records = new ArrayList<FindItHintRecord>(candidatePositions.size());
        Set<BlockPos3> dedup = new LinkedHashSet<BlockPos3>();
        for (BlockPos3 pos : candidatePositions) {
            if (pos != null && dedup.add(pos)) {
                records.add(new FindItHintRecord(queriedItem, pos, stamp));
            }
        }
        findItHints.put(queriedItem, records);
    }

    public List<FindItHintRecord> findItHintsFor(DimensionId dimensionId, ItemKey itemKey) {
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(itemKey, "itemKey");
        if (!active(dimensionId)) {
            return Collections.emptyList();
        }
        List<FindItHintRecord> stored = findItHints.get(itemKey);
        if (stored == null || stored.isEmpty()) {
            return Collections.emptyList();
        }
        List<FindItHintRecord> valid = new ArrayList<FindItHintRecord>(stored.size());
        for (FindItHintRecord record : stored) {
            if (record.stamp().sessionId().equals(activeSessionId)
                && record.stamp().dimensionId().equals(dimensionId)) {
                valid.add(record);
            }
        }
        return Collections.unmodifiableList(valid);
    }

    public Optional<ContainerInventorySnapshot> recordHoloInventoryCache(
        DimensionId dimensionId,
        BlockPos3 position,
        List<SlotSnapshot> itemSlots,
        List<FluidSlotSnapshot> fluidSlots,
        long capturedAtMonotonicNanos) {
        return recordInventoryInternal(
            dimensionId,
            position,
            null,
            TelemetrySource.HOLO_CACHE,
            false,
            itemSlots,
            fluidSlots,
            capturedAtMonotonicNanos,
            holoInventoryBucket);
    }

    public Optional<ContainerInventorySnapshot> recordClientWorldInventory(
        DimensionId dimensionId,
        BlockPos3 position,
        String endpointId,
        List<SlotSnapshot> itemSlots,
        List<FluidSlotSnapshot> fluidSlots,
        long capturedAtMonotonicNanos) {
        return recordInventoryInternal(
            dimensionId,
            position,
            endpointId,
            TelemetrySource.CLIENT_WORLD,
            false,
            itemSlots,
            fluidSlots,
            capturedAtMonotonicNanos,
            clientWorldInventoryBucket);
    }

    public Optional<ContainerInventorySnapshot> recordAuthoritativeContainerSync(
        TargetRef targetRef,
        List<SlotSnapshot> itemSlots,
        List<FluidSlotSnapshot> fluidSlots,
        long capturedAtMonotonicNanos) {
        Objects.requireNonNull(targetRef, "targetRef");
        if (!active(targetRef.dimensionId()) || !activeSessionId.equals(targetRef.sessionId())) {
            return Optional.empty();
        }
        Optional<TargetRef> liveOpt = resolveTarget(
            targetRef.dimensionId(),
            targetRef.position(),
            targetRef.endpointId().orElse(null));
        if (!liveOpt.filter(targetRef::equals).isPresent()) {
            return Optional.empty();
        }
        Optional<PhysicalContainerResolver.ResolvedPhysicalResource> resolvedOpt =
            containerResolver.resolve(targetRef.dimensionId(), targetRef.position());
        if (!resolvedOpt.isPresent()) {
            return Optional.empty();
        }
        TargetRef liveRef = liveOpt.get();
        SnapshotStamp stamp = new SnapshotStamp(
            activeSessionId,
            liveRef.dimensionId(),
            TelemetrySource.CONTAINER_SYNC,
            capturedAtMonotonicNanos,
            clock.clientTick(),
            nextSnapshotVersion());
        ContainerInventorySnapshot snapshot = new ContainerInventorySnapshot(
            liveRef,
            stamp,
            true,
            itemSlots,
            fluidSlots);
        CoordKey key = new CoordKey(liveRef);
        // The client has a single active window. Never keep a previous window's trusted slots.
        containerSyncBucket.clear();
        containerSyncBucket.put(key, new StoredInventory(snapshot, resolvedOpt.get()));
        return Optional.of(snapshot);
    }

    public boolean recordWailaTelemetry(TargetTelemetrySnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (activeSessionId == null || !activeSessionId.equals(snapshot.stamp().sessionId())) {
            return false;
        }
        if (snapshot.stamp().telemetrySource() != TelemetrySource.WAILA_TELEMETRY) {
            throw new IllegalArgumentException(
                "Expected TelemetrySource.WAILA_TELEMETRY, got " + snapshot.stamp().telemetrySource());
        }
        CoordKey key = new CoordKey(snapshot.targetRef());
        return recordNewer(wailaTelemetryBucket, key, snapshot);
    }

    public void recordClientWorldTelemetry(TargetTelemetrySnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (activeSessionId == null || !activeSessionId.equals(snapshot.stamp().sessionId())) {
            return;
        }
        if (snapshot.stamp().telemetrySource() != TelemetrySource.CLIENT_WORLD) {
            throw new IllegalArgumentException(
                "Expected TelemetrySource.CLIENT_WORLD, got " + snapshot.stamp().telemetrySource());
        }
        CoordKey key = new CoordKey(snapshot.targetRef());
        recordNewer(clientWorldTelemetryBucket, key, snapshot);
    }

    // -------------------------------------------------------------------------
    //  Read Queries (never refresh capturedAtMonotonicNanos!)
    // -------------------------------------------------------------------------

    private boolean recordNewer(
        Map<CoordKey, TargetTelemetrySnapshot> bucket, CoordKey key, TargetTelemetrySnapshot snapshot) {
        if (!isCurrent(snapshot.targetRef()) || !active(snapshot.stamp().dimensionId())) {
            return false;
        }
        TargetTelemetrySnapshot previous = bucket.get(key);
        if (previous == null || snapshot.stamp().capturedAtMonotonicNanos() > previous.stamp().capturedAtMonotonicNanos()
            || (snapshot.stamp().capturedAtMonotonicNanos() == previous.stamp().capturedAtMonotonicNanos()
                && snapshot.stamp().version() > previous.stamp().version())) {
            bucket.put(key, snapshot);
            return true;
        }
        return false;
    }

    public Optional<TargetTelemetrySnapshot> latestTelemetry(TargetRef targetRef) {
        if (!isCurrent(targetRef)) {
            return Optional.empty();
        }
        CoordKey key = new CoordKey(targetRef);
        TargetTelemetrySnapshot waila = wailaTelemetryBucket.get(key);
        return Optional.ofNullable(waila != null ? waila : clientWorldTelemetryBucket.get(key));
    }

    public Optional<ContainerInventorySnapshot> latestInventory(
        TargetRef targetRef,
        TelemetrySource minimumTrustSource) {
        Objects.requireNonNull(targetRef, "targetRef");
        Objects.requireNonNull(minimumTrustSource, "minimumTrustSource");
        if (!active(targetRef.dimensionId()) || !activeSessionId.equals(targetRef.sessionId())) {
            return Optional.empty();
        }
        if (!worldAccess.isChunkLoaded(targetRef.dimensionId(), targetRef.position().x(), targetRef.position().z())) {
            invalidatePosition(targetRef.dimensionId(), targetRef.position());
            return Optional.empty();
        }
        Optional<PhysicalContainerResolver.ResolvedPhysicalResource> resolvedOpt =
            containerResolver.resolve(targetRef.dimensionId(), targetRef.position());
        if (!resolvedOpt.isPresent()) {
            invalidatePosition(targetRef.dimensionId(), targetRef.position());
            return Optional.empty();
        }
        long liveVersion = syncTrackedIdentity(targetRef.dimensionId(), targetRef.position(), resolvedOpt.get());
        if (liveVersion != targetRef.instanceVersion() || !targetRef.resourceKey().equals(resolvedOpt.get().resourceKey())) {
            return Optional.empty();
        }
        List<BlockPos3> lookupBlocks = resolvedOpt.get().footprintBlocks();
        StoredInventory best = null;
        for (BlockPos3 pos : lookupBlocks) {
            CoordKey key = new CoordKey(targetRef.dimensionId(), pos, targetRef.endpointId().orElse(null));
            // The other half may have been independently replaced since its snapshot.
            if (!pos.equals(targetRef.position()) && !resolveTarget(key.dimensionId, pos, key.endpointId).isPresent()) {
                continue;
            }
            best = pickPreferredInventory(
                best,
                validInventoryOrNull(containerSyncBucket.get(key), targetRef.dimensionId(), targetRef.resourceKey()),
                minimumTrustSource);
            best = pickPreferredInventory(
                best,
                validInventoryOrNull(clientWorldInventoryBucket.get(key), targetRef.dimensionId(), targetRef.resourceKey()),
                minimumTrustSource);
            best = pickPreferredInventory(
                best,
                validInventoryOrNull(holoInventoryBucket.get(key), targetRef.dimensionId(), targetRef.resourceKey()),
                minimumTrustSource);
        }

        if (best == null) {
            return Optional.empty();
        }
        // Extra safety: CONTAINER_SYNC minimum trust strictly requires slotOrderTrusted == true.
        if (minimumTrustSource == TelemetrySource.CONTAINER_SYNC && !best.snapshot.slotOrderTrusted()) {
            return Optional.empty();
        }
        return Optional.of(best.snapshot);
    }

    /**
     * Returns deduplicated inventory snapshots in {@code dimensionId}:
     * <ul>
     *   <li>Aliases of the same inventory emit one snapshot. Independent attachments retain their
     *       own snapshots and still share the host's physical lock.</li>
     *   <li>Unproven AE2 terminals stay distinct. Only the stock summary combines their item-wise maxima.</li>
     * </ul>
     */
    public List<ContainerInventorySnapshot> knownInventories(
        DimensionId dimensionId, Predicate<TargetRef> visible) {
        Objects.requireNonNull(dimensionId, "dimensionId");
        if (!active(dimensionId)) {
            return Collections.emptyList();
        }
        List<StoredInventory> deduped = collectDeduplicatedValidInventories(
            dimensionId, snapshot -> visible.test(snapshot.targetRef()));
        List<ContainerInventorySnapshot> out = new ArrayList<ContainerInventorySnapshot>(deduped.size());
        for (StoredInventory entry : deduped) {
            out.add(entry.snapshot);
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * Computes conservative, non-double-counted item and fluid counts across loaded containers in
     * {@code dimensionId} (P01).
     *
     * <p>Expired snapshots (where {@code freshnessMs(now) > maxFreshnessMs}) and snapshots below
     * {@code minimumTrustSource} are excluded. When both local containers and an AE2 terminal exist
     * without proven disjointness (or a container has an adjacent shared network bus), overlapping
     * items take {@code max(localSum, networkCount)} rather than blindly summing.
     */
    public ConservativeStockSummary summarizeConservativeStock(
        DimensionId dimensionId,
        TelemetrySource minimumTrustSource,
        long maxFreshnessMs,
        long nowMonotonicNanos, Predicate<TargetRef> visible) {
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(minimumTrustSource, "minimumTrustSource");
        if (!active(dimensionId)) {
            return new ConservativeStockSummary(
                Collections.<ItemKey, Long>emptyMap(),
                Collections.<FluidKey, Long>emptyMap(),
                Collections.<ItemKey>emptySet(),
                Collections.<FluidKey>emptySet(),
                Collections.<ResourceKey>emptySet(),
                0);
        }

        // An expired higher-trust view must not hide a fresh estimate when estimates are allowed.
        List<StoredInventory> eligible = collectDeduplicatedValidInventories(dimensionId, snapshot ->
            visible.test(snapshot.targetRef())
                && meetsMinimumInventoryTrust(snapshot.stamp().telemetrySource(), minimumTrustSource)
                && (minimumTrustSource != TelemetrySource.CONTAINER_SYNC || snapshot.slotOrderTrusted())
                && (maxFreshnessMs <= 0L || snapshot.stamp().freshnessMs(nowMonotonicNanos) <= maxFreshnessMs));

        // Deduplicate further by sharedBackingGroupId when explicitly proven.
        Map<String, StoredInventory> bySharedGroup = new LinkedHashMap<String, StoredInventory>();
        List<StoredInventory> ungrouped = new ArrayList<StoredInventory>();
        int deduplicatedCount = 0;

        for (StoredInventory entry : eligible) {
            Optional<String> sharedGroup = entry.physical.sharedBackingGroupId();
            if (sharedGroup.isPresent() && !entry.independentEndpoint()) {
                StoredInventory existing = bySharedGroup.get(sharedGroup.get());
                if (existing == null) {
                    bySharedGroup.put(sharedGroup.get(), entry);
                } else {
                    deduplicatedCount++;
                    bySharedGroup.put(sharedGroup.get(), pickHigherPriority(existing, entry));
                }
            } else {
                ungrouped.add(entry);
            }
        }

        List<StoredInventory> finalSources = new ArrayList<StoredInventory>(bySharedGroup.size() + ungrouped.size());
        finalSources.addAll(bySharedGroup.values());
        finalSources.addAll(ungrouped);

        Map<ItemKey, Long> localItems = new LinkedHashMap<ItemKey, Long>();
        Map<ItemKey, Long> networkItems = new LinkedHashMap<ItemKey, Long>();
        Map<FluidKey, Long> localFluids = new LinkedHashMap<FluidKey, Long>();
        Map<FluidKey, Long> networkFluids = new LinkedHashMap<FluidKey, Long>();
        Set<ResourceKey> countedResources = new LinkedHashSet<ResourceKey>();

        Set<ItemKey> overlapItems = new LinkedHashSet<ItemKey>();
        Set<FluidKey> overlapFluids = new LinkedHashSet<FluidKey>();
        for (StoredInventory source : finalSources) {
            countedResources.add(source.physical.resourceKey());
            PhysicalBlockInfo.ContainerCategory cat = source.physical.blockInfo().category();
            boolean independent = source.independentEndpoint()
                || cat == PhysicalBlockInfo.ContainerCategory.NORMAL_CHEST
                || cat == PhysicalBlockInfo.ContainerCategory.TRAPPED_CHEST
                || cat == PhysicalBlockInfo.ContainerCategory.LOCAL_CHEST
                || cat == PhysicalBlockInfo.ContainerCategory.DIRECT_STORAGE;
            // An arbitrary handler can be a proxy. Keep one per-key maximum across unproven views.
            accumulateItems(source.snapshot, independent ? localItems : networkItems, independent, overlapItems);
            accumulateFluids(source.snapshot, independent ? localFluids : networkFluids, independent, overlapFluids);
        }

        Map<ItemKey, Long> safeItems = new LinkedHashMap<ItemKey, Long>();
        Set<ItemKey> allItemKeys = new LinkedHashSet<ItemKey>();
        allItemKeys.addAll(localItems.keySet());
        allItemKeys.addAll(networkItems.keySet());

        for (ItemKey item : allItemKeys) {
            long local = localItems.containsKey(item) ? localItems.get(item).longValue() : 0L;
            long net = networkItems.containsKey(item) ? networkItems.get(item).longValue() : 0L;
            if (local > 0L && net > 0L) {
                // Unproven independence: NEVER blindly add local + AE2 network counts!
                safeItems.put(item, Long.valueOf(Math.max(local, net)));
                overlapItems.add(item);
            } else {
                safeItems.put(item, Long.valueOf(safeAdd(local, net)));
            }
        }

        Map<FluidKey, Long> safeFluids = new LinkedHashMap<FluidKey, Long>();
        Set<FluidKey> allFluidKeys = new LinkedHashSet<FluidKey>();
        allFluidKeys.addAll(localFluids.keySet());
        allFluidKeys.addAll(networkFluids.keySet());

        for (FluidKey fluid : allFluidKeys) {
            long local = localFluids.containsKey(fluid) ? localFluids.get(fluid).longValue() : 0L;
            long net = networkFluids.containsKey(fluid) ? networkFluids.get(fluid).longValue() : 0L;
            if (local > 0L && net > 0L) {
                safeFluids.put(fluid, Long.valueOf(Math.max(local, net)));
                overlapFluids.add(fluid);
            } else {
                safeFluids.put(fluid, Long.valueOf(safeAdd(local, net)));
            }
        }

        return new ConservativeStockSummary(
            safeItems,
            safeFluids,
            overlapItems,
            overlapFluids,
            countedResources,
            deduplicatedCount);
    }

    // -------------------------------------------------------------------------
    //  Invalidation
    // -------------------------------------------------------------------------

    public void invalidateContainerSync() {
        containerSyncBucket.clear();
    }

    public void invalidatePosition(DimensionId dimensionId, BlockPos3 position) {
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(position, "position");
        if (!active(dimensionId)) {
            return;
        }
        long now = clock.monotonicNanos();
        changes.blockChanged(position, now);
        if (!findItHints.isEmpty()) {
            removeHints(dimensionId, position::equals);
        }
        if (trackedIdentities.isEmpty()) {
            return;
        }
        invalidateTracked(dimensionId, position, now);
        // Only the opened half may ever have been resolved. Check the four possible owners
        // of this cell, without reading a world which may already have unloaded the partner.
        for (BlockFace face : BlockFace.values()) {
            if (face.dy() == 0) {
                BlockPos3 neighbor = position.offset(face);
                TrackedBlockIdentity owner = trackedIdentities.get(new CoordKey(dimensionId, neighbor));
                if (owner != null && owner.footprint.contains(position)) {
                    invalidateTracked(dimensionId, neighbor, now);
                }
            }
        }
    }

    private void invalidateTracked(DimensionId dim, BlockPos3 pos, long now) {
        TrackedBlockIdentity removed = trackedIdentities.remove(new CoordKey(dim, pos));
        if (removed != null) {
            for (BlockPos3 cell : removed.footprint) {
                changes.blockChanged(cell, now);
                trackedIdentities.remove(new CoordKey(dim, cell));
                clearEvidence(dim, cell);
            }
        }
    }

    private void clearEvidence(DimensionId dim, BlockPos3 pos) {
        java.util.function.Predicate<CoordKey> here = key -> key.dimensionId.equals(dim) && key.position.equals(pos);
        holoInventoryBucket.keySet().removeIf(here);
        clientWorldInventoryBucket.keySet().removeIf(here);
        containerSyncBucket.keySet().removeIf(here);
        wailaTelemetryBucket.keySet().removeIf(here);
        clientWorldTelemetryBucket.keySet().removeIf(here);
    }

    private void removeHints(DimensionId dim, java.util.function.Predicate<BlockPos3> matches) {
        findItHints.values().forEach(hints -> hints.removeIf(hint ->
            hint.stamp().dimensionId().equals(dim) && matches.test(hint.candidatePosition())));
        findItHints.values().removeIf(List::isEmpty);
    }

    public void invalidateChunk(DimensionId dimensionId, int chunkX, int chunkZ) {
        Objects.requireNonNull(dimensionId, "dimensionId");
        if (!active(dimensionId)) {
            return;
        }
        long now = clock.monotonicNanos();
        changes.chunkChanged(chunkX, chunkZ, now);
        removeHints(dimensionId, p -> (p.x() >> 4) == chunkX && (p.z() >> 4) == chunkZ);
        for (Map.Entry<CoordKey, TrackedBlockIdentity> entry : new ArrayList<>(trackedIdentities.entrySet())) {
            if (entry.getKey().dimensionId.equals(dimensionId)) {
                for (BlockPos3 cell : entry.getValue().footprint) {
                    if ((cell.x() >> 4) == chunkX && (cell.z() >> 4) == chunkZ) {
                        invalidateTracked(dimensionId, entry.getKey().position, now);
                        break;
                    }
                }
            }
        }
    }

    public void clearAll() {
        changes.clear();
        trackedIdentities.clear();
        findItHints.clear();
        holoInventoryBucket.clear();
        clientWorldInventoryBucket.clear();
        containerSyncBucket.clear();
        wailaTelemetryBucket.clear();
        clientWorldTelemetryBucket.clear();
    }

    // -------------------------------------------------------------------------
    //  Internal Helpers
    // -------------------------------------------------------------------------

    private Optional<ContainerInventorySnapshot> recordInventoryInternal(
        DimensionId dimensionId,
        BlockPos3 position,
        String endpointId,
        TelemetrySource source,
        boolean slotOrderTrusted,
        List<SlotSnapshot> itemSlots,
        List<FluidSlotSnapshot> fluidSlots,
        long capturedAtMonotonicNanos,
        Map<CoordKey, StoredInventory> targetBucket) {
        Objects.requireNonNull(dimensionId, "dimensionId");
        Objects.requireNonNull(position, "position");
        if (!active(dimensionId)) {
            return Optional.empty();
        }
        Optional<PhysicalContainerResolver.ResolvedPhysicalResource> resolvedOpt =
            containerResolver.resolve(dimensionId, position);
        if (!resolvedOpt.isPresent()) {
            return Optional.empty();
        }
        PhysicalContainerResolver.ResolvedPhysicalResource resolved = resolvedOpt.get();
        long instanceVersion = syncTrackedIdentity(dimensionId, position, resolved);
        TargetRef targetRef = new TargetRef(
            activeSessionId,
            dimensionId,
            position,
            endpointId,
            instanceVersion,
            resolved.resourceKey());
        // Re-reading the same client fields is not a new sync. Retain the original stamp and selection.
        if (source == TelemetrySource.CLIENT_WORLD) {
            StoredInventory previous = targetBucket.get(new CoordKey(targetRef));
            if (previous != null && previous.snapshot.targetRef().equals(targetRef)
                && previous.snapshot.itemSlots().equals(itemSlots) && previous.snapshot.fluidSlots().equals(fluidSlots)) {
                return Optional.of(previous.snapshot);
            }
        }
        SnapshotStamp stamp = new SnapshotStamp(
            activeSessionId,
            dimensionId,
            source,
            capturedAtMonotonicNanos,
            clock.clientTick(),
            nextSnapshotVersion());
        // Display caches MUST NEVER claim trusted slot order!
        boolean enforcedTrustedOrder = (source == TelemetrySource.CONTAINER_SYNC) && slotOrderTrusted;
        ContainerInventorySnapshot snapshot = new ContainerInventorySnapshot(
            targetRef,
            stamp,
            enforcedTrustedOrder,
            itemSlots,
            fluidSlots);
        targetBucket.put(new CoordKey(targetRef), new StoredInventory(snapshot, resolved));
        return Optional.of(snapshot);
    }

    private long syncTrackedIdentity(
        DimensionId dim, BlockPos3 pos, PhysicalContainerResolver.ResolvedPhysicalResource resolved) {
        CoordKey key = new CoordKey(dim, pos);
        TrackedBlockIdentity existing = trackedIdentities.get(key);
        if (existing != null && existing.matches(resolved)) {
            return existing.instanceVersion;
        }
        if (existing != null) {
            invalidatePosition(dim, pos);
        }
        // Never restart a coordinate at version 1 after a chunk unload or identical replacement.
        TrackedBlockIdentity created = new TrackedBlockIdentity(resolved, ++nextInstanceVersion);
        trackedIdentities.put(key, created);
        return created.instanceVersion;
    }

    private List<StoredInventory> collectDeduplicatedValidInventories(
        DimensionId dimensionId, Predicate<ContainerInventorySnapshot> eligible) {
        Set<CoordKey> allCoords = new LinkedHashSet<CoordKey>();
        collectCoordsForDimension(containerSyncBucket, dimensionId, allCoords);
        collectCoordsForDimension(clientWorldInventoryBucket, dimensionId, allCoords);
        collectCoordsForDimension(holoInventoryBucket, dimensionId, allCoords);

        Map<ResourceKey, StoredInventory> byResourceKey = new LinkedHashMap<ResourceKey, StoredInventory>();
        List<StoredInventory> attachments = new ArrayList<>();

        for (CoordKey key : allCoords) {
            if (!worldAccess.isChunkLoaded(dimensionId, key.position.x(), key.position.z())) {
                invalidatePosition(dimensionId, key.position);
                continue;
            }
            Optional<PhysicalContainerResolver.ResolvedPhysicalResource> resolvedOpt =
                containerResolver.resolve(dimensionId, key.position);
            if (!resolvedOpt.isPresent()) {
                invalidatePosition(dimensionId, key.position);
                continue;
            }
            PhysicalContainerResolver.ResolvedPhysicalResource resolved = resolvedOpt.get();
            long liveVersion = syncTrackedIdentity(dimensionId, key.position, resolved);
            ResourceKey resKey = resolved.resourceKey();

            StoredInventory candidate = null;
            candidate = pickPreferredInventory(
                candidate,
                validInventoryForVersion(containerSyncBucket.get(key), dimensionId, resKey, liveVersion, eligible),
                TelemetrySource.HOLO_CACHE);
            candidate = pickPreferredInventory(
                candidate,
                validInventoryForVersion(clientWorldInventoryBucket.get(key), dimensionId, resKey, liveVersion, eligible),
                TelemetrySource.HOLO_CACHE);
            candidate = pickPreferredInventory(
                candidate,
                validInventoryForVersion(holoInventoryBucket.get(key), dimensionId, resKey, liveVersion, eligible),
                TelemetrySource.HOLO_CACHE);
            if (candidate == null) {
                continue;
            }
            StoredInventory updated = new StoredInventory(candidate.snapshot, resolved);

            // CoordKey already selected exactly one evidence tier for this physical face.
            if (updated.independentEndpoint()) {
                attachments.add(updated);
                continue;
            }

            StoredInventory existing = byResourceKey.get(resKey);
            if (existing == null) {
                byResourceKey.put(resKey, updated);
            } else {
                byResourceKey.put(resKey, pickHigherPriority(existing, updated));
            }
        }

        // Preserve each unproven terminal as a distinct candidate. Stock aggregation below
        // compares per-item maxima across those views and never adds their overlapping counts.
        List<StoredInventory> result = new ArrayList<>(byResourceKey.values());
        result.addAll(attachments);
        return result;
    }

    private StoredInventory validInventoryOrNull(
        StoredInventory candidate,
        DimensionId expectedDim,
        ResourceKey expectedResourceKey) {
        if (candidate == null) {
            return null;
        }
        SnapshotStamp stamp = candidate.snapshot.stamp();
        if (!activeSessionId.equals(stamp.sessionId()) || !expectedDim.equals(stamp.dimensionId())) {
            return null;
        }
        if (!expectedResourceKey.equals(candidate.snapshot.targetRef().resourceKey())) {
            return null;
        }
        return candidate;
    }

    private StoredInventory validInventoryForVersion(
        StoredInventory candidate,
        DimensionId expectedDim,
        ResourceKey expectedResourceKey,
        long liveVersion,
        Predicate<ContainerInventorySnapshot> eligible) {
        StoredInventory base = validInventoryOrNull(candidate, expectedDim, expectedResourceKey);
        if (base == null) {
            return null;
        }
        if (base.snapshot.targetRef().instanceVersion() != liveVersion || !eligible.test(base.snapshot)) {
            return null;
        }
        return base;
    }

    private static StoredInventory pickPreferredInventory(
        StoredInventory current,
        StoredInventory candidate,
        TelemetrySource minimumTrustSource) {
        if (candidate == null) {
            return current;
        }
        if (!meetsMinimumInventoryTrust(candidate.snapshot.stamp().telemetrySource(), minimumTrustSource)) {
            return current;
        }
        if (current == null) {
            return candidate;
        }
        return pickHigherPriority(current, candidate);
    }

    /**
     * CONTAINER_SYNC always wins. For a local chest the two client estimates can arrive in
     * either order as the player opens and closes the window. Compare those by capture time.
     */
    private static StoredInventory pickHigherPriority(StoredInventory a, StoredInventory b) {
        int rankA = inventoryTrustRank(a.snapshot.stamp().telemetrySource());
        int rankB = inventoryTrustRank(b.snapshot.stamp().telemetrySource());
        boolean localEstimates = a.physical.blockInfo().category() == PhysicalBlockInfo.ContainerCategory.LOCAL_CHEST
            && b.physical.blockInfo().category() == PhysicalBlockInfo.ContainerCategory.LOCAL_CHEST
            && !a.snapshot.slotOrderTrusted() && !b.snapshot.slotOrderTrusted();
        if (rankA != rankB && !localEstimates) {
            return rankA > rankB ? a : b;
        }
        long tsA = a.snapshot.stamp().capturedAtMonotonicNanos();
        long tsB = b.snapshot.stamp().capturedAtMonotonicNanos();
        if (tsA != tsB) {
            return tsA > tsB ? a : b;
        }
        return a.snapshot.stamp().version() >= b.snapshot.stamp().version() ? a : b;
    }

    public static boolean meetsMinimumInventoryTrust(TelemetrySource actual, TelemetrySource minimum) {
        if (minimum == TelemetrySource.WAILA_TELEMETRY) {
            return actual == TelemetrySource.WAILA_TELEMETRY || actual == TelemetrySource.CONTAINER_SYNC;
        }
        return inventoryTrustRank(actual) >= inventoryTrustRank(minimum);
    }

    private static int inventoryTrustRank(TelemetrySource source) {
        switch (source) {
            case FINDIT_HINT:
                return 0;
            case HOLO_CACHE:
                return 1;
            case WAILA_TELEMETRY:
            case CLIENT_WORLD:
                return 2;
            case CONTAINER_SYNC:
                return 3;
            default:
                return -1;
        }
    }

    private static void accumulateItems(
        ContainerInventorySnapshot snapshot,
        Map<ItemKey, Long> accumulator,
        boolean sumAcrossSources, Set<ItemKey> overlaps) {
        Map<ItemKey, Long> perSnapshot = new LinkedHashMap<ItemKey, Long>();
        for (SlotSnapshot slot : snapshot.itemSlots()) {
            if (slot.presence() == SlotPresence.OCCUPIED && slot.itemKey().isPresent() && slot.count() > 0L) {
                ItemKey key = slot.itemKey().get();
                long prev = perSnapshot.containsKey(key) ? perSnapshot.get(key).longValue() : 0L;
                perSnapshot.put(key, Long.valueOf(safeAdd(prev, slot.count())));
            }
        }
        for (Map.Entry<ItemKey, Long> entry : perSnapshot.entrySet()) {
            ItemKey key = entry.getKey();
            long snapCount = entry.getValue().longValue();
            long existing = accumulator.containsKey(key) ? accumulator.get(key).longValue() : 0L;
            if (!sumAcrossSources && existing > 0L) overlaps.add(key);
            long merged = sumAcrossSources ? safeAdd(existing, snapCount) : Math.max(existing, snapCount);
            accumulator.put(key, Long.valueOf(merged));
        }
    }

    private static void accumulateFluids(
        ContainerInventorySnapshot snapshot,
        Map<FluidKey, Long> accumulator,
        boolean sumAcrossSources, Set<FluidKey> overlaps) {
        Map<FluidKey, Long> perSnapshot = new LinkedHashMap<FluidKey, Long>();
        for (FluidSlotSnapshot slot : snapshot.fluidSlots()) {
            if (slot.presence() == SlotPresence.OCCUPIED && slot.fluidKey().isPresent() && slot.amountMb() > 0L) {
                FluidKey key = slot.fluidKey().get();
                long prev = perSnapshot.containsKey(key) ? perSnapshot.get(key).longValue() : 0L;
                perSnapshot.put(key, Long.valueOf(safeAdd(prev, slot.amountMb())));
            }
        }
        for (Map.Entry<FluidKey, Long> entry : perSnapshot.entrySet()) {
            FluidKey key = entry.getKey();
            long snapAmt = entry.getValue().longValue();
            long existing = accumulator.containsKey(key) ? accumulator.get(key).longValue() : 0L;
            if (!sumAcrossSources && existing > 0L) overlaps.add(key);
            long merged = sumAcrossSources ? safeAdd(existing, snapAmt) : Math.max(existing, snapAmt);
            accumulator.put(key, Long.valueOf(merged));
        }
    }

    private static long safeAdd(long a, long b) {
        if (Long.MAX_VALUE - a < b) {
            return Long.MAX_VALUE;
        }
        return a + b;
    }

    private static void collectCoordsForDimension(
        Map<CoordKey, ?> bucket,
        DimensionId dim,
        Set<CoordKey> out) {
        for (CoordKey key : bucket.keySet()) {
            if (key.dimensionId.equals(dim)) {
                out.add(key);
            }
        }
    }

    private static final class CoordKey {

        private final DimensionId dimensionId;
        private final BlockPos3 position;

        private final String endpointId;

        private CoordKey(TargetRef target) {
            this(target.dimensionId(), target.position(), target.endpointId().orElse(null));
        }

        private CoordKey(DimensionId dimensionId, BlockPos3 position) {
            this(dimensionId, position, null);
        }

        private CoordKey(DimensionId dimensionId, BlockPos3 position, String endpointId) {
            this.endpointId = endpointId;
            this.dimensionId = dimensionId;
            this.position = position;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof CoordKey)) {
                return false;
            }
            CoordKey other = (CoordKey) o;
            return dimensionId.equals(other.dimensionId) && position.equals(other.position)
                && Objects.equals(endpointId, other.endpointId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(dimensionId, position, endpointId);
        }
    }

    private static final class TrackedBlockIdentity {

        private final long token;
        private final long partnerToken;
        private final Map<String, Long> endpoints;
        private final ResourceKey resourceKey;
        private final List<BlockPos3> footprint;
        private final long instanceVersion;

        private TrackedBlockIdentity(PhysicalContainerResolver.ResolvedPhysicalResource physical, long version) {
            token = physical.blockInfo().instanceToken();
            partnerToken = physical.partnerToken();
            endpoints = physical.blockInfo().independentStorageEndpoints();
            resourceKey = physical.resourceKey();
            footprint = physical.footprintBlocks();
            instanceVersion = version;
        }

        private boolean matches(PhysicalContainerResolver.ResolvedPhysicalResource physical) {
            return token == physical.blockInfo().instanceToken() && partnerToken == physical.partnerToken()
                && endpoints.equals(physical.blockInfo().independentStorageEndpoints())
                && resourceKey.equals(physical.resourceKey());
        }
    }

    private static final class StoredInventory {

        private final ContainerInventorySnapshot snapshot;
        private final PhysicalContainerResolver.ResolvedPhysicalResource physical;

        private boolean independentEndpoint() {
            return snapshot.targetRef().endpointId().filter(physical.blockInfo().independentStorageEndpoints()::containsKey)
                .isPresent();
        }

        private StoredInventory(
            ContainerInventorySnapshot snapshot,
            PhysicalContainerResolver.ResolvedPhysicalResource physical) {
            this.snapshot = snapshot;
            this.physical = physical;
        }
    }
}
