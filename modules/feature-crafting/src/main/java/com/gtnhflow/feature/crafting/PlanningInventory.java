package com.gtnhflow.feature.crafting;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.ConservativeStockSummary;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.feature.crafting.core.executor.SupplyPlan;
import com.gtnhflow.feature.crafting.core.planner.Material;

/** Client-thread snapshot. Display totals are provisional and carry no physical slot mapping. */
final class PlanningInventory {

    final SessionId session;
    final DimensionId dimension;
    final Map<ResourceKey, ContainerInventorySnapshot> sources;
    final Map<ResourceKey, Map<Material, Long>> stock;

    PlanningInventory(WorldPerception world, long now, long maxAgeMs, BiConsumer<String, String> skipped) {
        session = Objects.requireNonNull(world.currentSessionId(), "没有活动会话");
        dimension = Objects.requireNonNull(world.currentDimensionId(), "没有活动维度");
        ConservativeStockSummary summary = world.summarizeConservativeStock(
            dimension, TelemetrySource.HOLO_CACHE, maxAgeMs);
        Map<ResourceKey, ContainerInventorySnapshot> accepted = new LinkedHashMap<>();
        Map<ResourceKey, Map<Material, Long>> counts = new LinkedHashMap<>();
        Set<ResourceKey> conflicts = new HashSet<>();
        Map<Material, Long> available = new LinkedHashMap<>();
        summary.safeItemCounts().forEach((item, count) -> available.put(Material.item(item), count));
        for (ContainerInventorySnapshot snapshot : world.knownInventories(dimension)) {
            TargetRef target = snapshot.targetRef();
            ResourceKey key = target.resourceKey();
            SnapshotStamp stamp = snapshot.stamp();
            if (!SupplyPlan.supported(world, target)) {
                skipped.accept("UNSUPPORTED_CONTAINER", "跳过尚未接入备料的容器 " + target.position());
                continue;
            }
            boolean display = stamp.telemetrySource() == TelemetrySource.HOLO_CACHE
                || stamp.telemetrySource() == TelemetrySource.CLIENT_WORLD;
            boolean synced = stamp.telemetrySource() == TelemetrySource.CONTAINER_SYNC && snapshot.slotOrderTrusted();
            if (!session.equals(target.sessionId()) || !session.equals(stamp.sessionId())
                || !dimension.equals(target.dimensionId()) || !dimension.equals(stamp.dimensionId())
                || !dimension.equals(key.dimensionId()) || (!display && !synced)
                || now < stamp.capturedAtMonotonicNanos()
                || now - stamp.capturedAtMonotonicNanos() < 0 || stamp.freshnessMs(now) > maxAgeMs
                || !summary.countedResources().contains(key)) {
                skipped.accept("UNVERIFIED_STOCK", "缺少新鲜且可归属的库存同步 " + target.position());
                continue;
            }
            if (accepted.containsKey(key)) {
                ContainerInventorySnapshot earlier = accepted.get(key);
                if (!snapshot.itemSlots().equals(earlier.itemSlots())) {
                    conflicts.add(key);
                    skipped.accept("CONFLICTING_STOCK", "同一来源库存冲突，排除该来源 " + target.position());
                } else {
                    skipped.accept("DUPLICATE_RESOURCE", "已统计同一库存 " + target.position());
                }
                continue;
            }
            Set<Integer> indices = new HashSet<>();
            Map<Material, Long> amounts = new LinkedHashMap<>();
            boolean valid = true;
            for (SlotSnapshot slot : snapshot.itemSlots()) {
                if (!slot.isKnown() || !indices.add(slot.slotIndex())) {
                    valid = false;
                    break;
                }
                if (slot.count() > 0) amounts.merge(Material.item(slot.itemKey().get()), slot.count(), Math::addExact);
            }
            if (!valid) {
                skipped.accept("INVALID_SLOTS", "存在未知或重复槽位 " + target.position());
                continue;
            }
            accepted.put(key, snapshot);
            counts.put(key, amounts);
        }
        accepted.keySet().removeAll(conflicts);
        counts.keySet().removeAll(conflicts);
        counts.replaceAll((key, amounts) -> {
            amounts.replaceAll((material, count) -> {
                long limit = available.getOrDefault(material, 0L);
                long allowed = Math.min(count, limit);
                available.put(material, limit - allowed);
                return allowed;
            });
            return Collections.unmodifiableMap(amounts);
        });
        sources = Collections.unmodifiableMap(accepted);
        stock = Collections.unmodifiableMap(counts);
    }
}
