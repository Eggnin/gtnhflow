package com.gtnhflow.platform.diagnostics;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.FieldSnapshotRequest;
import com.gtnhflow.api.publicapi.diagnostics.OpenWindowFieldState;
import com.gtnhflow.api.publicapi.diagnostics.PlayerFieldState;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.ContainerSessionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.FluidSlotSnapshot;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.perception.BlockTopologyState;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;

/**
 * Gson-based JSON serializer/parser for black-box JSONL events, compressed field snapshots, and
 * archive integrity markers. Uses Gson's explicit tree API for full JDK 8–25 and Gson 2.2.4+
 * compatibility with zero reflection into JDK internals.
 *
 * <p>Coordinates remain exact. Equivalence tags may contain arbitrary player text, so only their
 * canonical hash is recorded. The original immutable keys stay intact for in-memory comparisons.
 */
final class DiagnosticsJsonCodec {

    private final Gson compactGson;
    private final Gson prettyGson;

    DiagnosticsJsonCodec() {
        this.compactGson = new GsonBuilder().disableHtmlEscaping().create();
        this.prettyGson = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
    }

    String encodeEventLine(
        DiagnosticsEvent event,
        long authoritativeSequence,
        long archiveSequence,
        boolean lateReceiptForSealedTask) {
        JsonObject root = new JsonObject();
        root.addProperty("schemaVersion", Integer.valueOf(event.schemaVersion()));
        root.addProperty("eventId", event.eventId());
        root.addProperty("sequenceNumber", Long.valueOf(authoritativeSequence));
        if (event.sequenceNumber() > 0L) {
            root.addProperty("callerSequenceNumber", Long.valueOf(event.sequenceNumber()));
        }
        root.addProperty("archiveSequence", Long.valueOf(archiveSequence));
        root.addProperty("epochMillis", Long.valueOf(event.epochMillis()));
        root.addProperty("monotonicNanos", Long.valueOf(event.monotonicNanos()));
        root.addProperty("clientTick", Long.valueOf(event.clientTick()));
        root.addProperty("moduleName", event.moduleName());
        root.addProperty("category", event.category().name());
        root.addProperty("severity", event.severity().name());
        root.addProperty("reasonCode", event.reasonCode());
        root.addProperty("message", event.message());

        if (event.sessionId().isPresent()) {
            root.addProperty("sessionId", event.sessionId().get().value());
        }
        if (event.dimensionId().isPresent()) {
            root.addProperty("dimensionId", Integer.valueOf(event.dimensionId().get().value()));
        }
        if (event.taskId().isPresent()) {
            root.addProperty("taskId", event.taskId().get().value());
        }
        if (event.taskGeneration().isPresent()) {
            root.addProperty("taskGeneration", Long.valueOf(event.taskGeneration().get().value()));
        }
        if (event.stepId().isPresent()) {
            root.addProperty("stepId", event.stepId().get().value());
        }
        if (event.actionId().isPresent()) {
            ActionId actionId = event.actionId().get();
            root.addProperty("actionId", actionId.value());
            if (actionId.previousActionId().isPresent()) {
                root.addProperty("previousActionId", actionId.previousActionId().get().value());
            }
        }
        if (event.correlatedEventId().isPresent()) {
            root.addProperty("correlatedEventId", event.correlatedEventId().get());
        }
        if (lateReceiptForSealedTask) {
            root.addProperty("lateReceiptForSealedTask", Boolean.TRUE);
        }

        Map<String, String> details = event.details();
        if (!details.isEmpty()) {
            JsonObject detailsObj = new JsonObject();
            for (Map.Entry<String, String> entry : details.entrySet()) {
                detailsObj.addProperty(entry.getKey(), entry.getValue());
            }
            root.add("details", detailsObj);
        }
        return compactGson.toJson(root);
    }

    String encodeFieldSnapshot(
        FieldSnapshotRequest snapshot,
        boolean topologyThrottled,
        String effectiveReusedTopologyId,
        long softBudgetNanos,
        boolean softBudgetExceeded,
        boolean effectiveDegradedSampling) {
        JsonObject root = new JsonObject();
        root.addProperty("schemaVersion", Integer.valueOf(DiagnosticsEvent.CURRENT_SCHEMA_VERSION));
        root.addProperty("snapshotId", snapshot.snapshotId());
        root.add("stamp", encodeStamp(snapshot.stamp()));
        root.addProperty("triggerReason", snapshot.triggerReason());

        if (snapshot.taskId().isPresent()) {
            root.addProperty("taskId", snapshot.taskId().get().value());
        }
        if (snapshot.targetRef().isPresent()) {
            root.add("targetRef", encodeTargetRef(snapshot.targetRef().get()));
        }
        if (snapshot.playerState().isPresent()) {
            root.add("playerState", encodePlayerState(snapshot.playerState().get()));
        }
        if (snapshot.openWindowState().isPresent()) {
            root.add("openWindowState", encodeOpenWindowState(snapshot.openWindowState().get()));
        }

        if (!snapshot.targetTelemetries().isEmpty()) {
            JsonArray arr = new JsonArray();
            for (TargetTelemetrySnapshot telemetry : snapshot.targetTelemetries()) {
                arr.add(encodeTelemetry(telemetry));
            }
            root.add("targetTelemetries", arr);
        }

        if (!snapshot.knownInventories().isEmpty()) {
            JsonArray arr = new JsonArray();
            for (ContainerInventorySnapshot inv : snapshot.knownInventories()) {
                arr.add(encodeInventory(inv));
            }
            root.add("knownInventories", arr);
        }

        root.addProperty("topologyThrottled", Boolean.valueOf(topologyThrottled));
        if (effectiveReusedTopologyId != null && !effectiveReusedTopologyId.isEmpty()) {
            root.addProperty("reusedTopologySnapshotId", effectiveReusedTopologyId);
        }
        if (!topologyThrottled && snapshot.topology().isPresent()) {
            root.add("topology", encodeTopology(snapshot.topology().get()));
        }

        root.addProperty("captureDurationNanos", Long.valueOf(snapshot.captureDurationNanos()));
        root.addProperty("captureDurationMs", Double.valueOf(snapshot.captureDurationNanos() / 1_000_000.0));
        root.addProperty("softBudgetNanos", Long.valueOf(softBudgetNanos));
        root.addProperty("softBudgetExceeded", Boolean.valueOf(softBudgetExceeded));
        root.addProperty("degradedSampling", Boolean.valueOf(effectiveDegradedSampling));

        if (snapshot.deferredSupplementStartNanos().isPresent()) {
            root.addProperty("deferredSupplementStartNanos", snapshot.deferredSupplementStartNanos().get());
        }
        if (snapshot.deferredSupplementEndNanos().isPresent()) {
            root.addProperty("deferredSupplementEndNanos", snapshot.deferredSupplementEndNanos().get());
        }

        Map<String, String> metadata = snapshot.metadata();
        if (!metadata.isEmpty()) {
            JsonObject metaObj = new JsonObject();
            for (Map.Entry<String, String> entry : metadata.entrySet()) {
                metaObj.addProperty(entry.getKey(), entry.getValue());
            }
            root.add("metadata", metaObj);
        }

        return compactGson.toJson(root);
    }

    String encodeArchiveStatus(
        String status,
        String archiveType,
        String entityId,
        String parentSessionId,
        long openedAtEpochMillis,
        Long closedAtEpochMillis,
        long eventCount,
        long gappedEventsCount,
        String gapIntervals,
        boolean incomplete,
        boolean unresolvedFault,
        String reason) {
        JsonObject root = new JsonObject();
        root.addProperty("schemaVersion", Integer.valueOf(DiagnosticsEvent.CURRENT_SCHEMA_VERSION));
        root.addProperty("status", status);
        root.addProperty("archiveType", archiveType);
        root.addProperty("entityId", entityId);
        if (parentSessionId != null && !parentSessionId.isEmpty()) {
            root.addProperty("parentSessionId", parentSessionId);
        }
        root.addProperty("openedAtEpochMillis", Long.valueOf(openedAtEpochMillis));
        if (closedAtEpochMillis != null) {
            root.addProperty("closedAtEpochMillis", closedAtEpochMillis);
        }
        root.addProperty("eventCount", Long.valueOf(eventCount));
        root.addProperty("gappedEventsCount", Long.valueOf(gappedEventsCount));
        if (gapIntervals != null && !gapIntervals.isEmpty()) {
            root.addProperty("gapIntervals", gapIntervals);
        }
        root.addProperty("incomplete", Boolean.valueOf(incomplete));
        root.addProperty("unresolvedFault", Boolean.valueOf(unresolvedFault));
        if (reason != null && !reason.isEmpty()) {
            root.addProperty("reason", reason);
        }
        return prettyGson.toJson(root);
    }

    JsonObject parseJsonObjectOrNull(String json) {
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        try {
            JsonElement element = new JsonParser().parse(json);
            return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    byte[] withArchiveProtection(JsonObject status, boolean unresolved) {
        status.addProperty("unresolvedFault", unresolved);
        return prettyGson.toJson(status).getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private JsonObject encodeStamp(SnapshotStamp stamp) {
        JsonObject obj = new JsonObject();
        obj.addProperty("sessionId", stamp.sessionId().value());
        obj.addProperty("dimensionId", Integer.valueOf(stamp.dimensionId().value()));
        obj.addProperty("telemetrySource", stamp.telemetrySource().name());
        obj.addProperty("capturedAtMonotonicNanos", Long.valueOf(stamp.capturedAtMonotonicNanos()));
        obj.addProperty("clientTick", Long.valueOf(stamp.clientTick()));
        obj.addProperty("version", Long.valueOf(stamp.version()));
        return obj;
    }

    private JsonObject encodeBlockPos(BlockPos3 pos) {
        JsonObject obj = new JsonObject();
        obj.addProperty("x", Integer.valueOf(pos.x()));
        obj.addProperty("y", Integer.valueOf(pos.y()));
        obj.addProperty("z", Integer.valueOf(pos.z()));
        return obj;
    }

    private JsonObject encodeResourceKey(ResourceKey key) {
        JsonObject obj = new JsonObject();
        obj.addProperty("namespace", key.namespace());
        obj.addProperty("dimensionId", Integer.valueOf(key.dimensionId().value()));
        obj.addProperty("canonicalId", key.canonicalId());
        return obj;
    }

    private JsonObject encodeTargetRef(TargetRef ref) {
        JsonObject obj = new JsonObject();
        obj.addProperty("sessionId", ref.sessionId().value());
        obj.addProperty("dimensionId", Integer.valueOf(ref.dimensionId().value()));
        obj.add("position", encodeBlockPos(ref.position()));
        if (ref.endpointId().isPresent()) {
            obj.addProperty("endpointId", ref.endpointId().get());
        }
        obj.addProperty("instanceVersion", Long.valueOf(ref.instanceVersion()));
        obj.add("resourceKey", encodeResourceKey(ref.resourceKey()));
        return obj;
    }

    private JsonObject encodePlayerState(PlayerFieldState player) {
        JsonObject obj = new JsonObject();
        obj.addProperty("dimensionId", Integer.valueOf(player.dimensionId().value()));
        obj.add("blockPosition", encodeBlockPos(player.blockPosition()));
        obj.addProperty("exactX", Double.valueOf(player.exactX()));
        obj.addProperty("exactY", Double.valueOf(player.exactY()));
        obj.addProperty("exactZ", Double.valueOf(player.exactZ()));
        obj.addProperty("yaw", Float.valueOf(player.yaw()));
        obj.addProperty("pitch", Float.valueOf(player.pitch()));
        obj.addProperty("selectedHotbarSlot", Integer.valueOf(player.selectedHotbarSlot()));
        obj.add("mainInventorySlots", encodeSlotList(player.mainInventorySlots()));
        obj.add("armorSlots", encodeSlotList(player.armorSlots()));
        obj.add("cursorSlot", encodeSlot(player.cursorSlot()));
        return obj;
    }

    private JsonObject encodeOpenWindowState(OpenWindowFieldState win) {
        JsonObject obj = new JsonObject();
        if (win.containerSessionId().isPresent()) {
            ContainerSessionId csid = win.containerSessionId().get();
            JsonObject csObj = new JsonObject();
            csObj.addProperty("taskId", csid.taskId().value());
            csObj.add("targetRef", encodeTargetRef(csid.targetRef()));
            csObj.addProperty("windowId", Integer.valueOf(csid.windowId()));
            csObj.addProperty("openSequence", Long.valueOf(csid.openSequence()));
            obj.add("containerSessionId", csObj);
        }
        obj.addProperty("windowId", Integer.valueOf(win.windowId()));
        obj.addProperty("containerTypeName", win.containerTypeName());
        obj.add("windowSlots", encodeSlotList(win.windowSlots()));
        return obj;
    }

    private JsonArray encodeSlotList(List<SlotSnapshot> slots) {
        JsonArray arr = new JsonArray();
        for (SlotSnapshot slot : slots) {
            arr.add(encodeSlot(slot));
        }
        return arr;
    }

    private JsonObject encodeSlot(SlotSnapshot slot) {
        JsonObject obj = new JsonObject();
        obj.addProperty("slotIndex", Integer.valueOf(slot.slotIndex()));
        obj.addProperty("presence", slot.presence().name());
        if (slot.itemKey().isPresent()) {
            obj.add("itemKey", encodeItemKey(slot.itemKey().get()));
        }
        obj.addProperty("count", Long.valueOf(slot.count()));
        return obj;
    }

    private JsonObject encodeItemKey(ItemKey item) {
        JsonObject obj = new JsonObject();
        obj.addProperty("registryName", item.registryName());
        obj.addProperty("meta", Integer.valueOf(item.meta()));
        if (item.equivalenceNbt().isPresent()) {
            obj.add("equivalenceNbt", encodeNbtDigest(item.equivalenceNbt().get()));
        }
        return obj;
    }

    private JsonObject encodeFluidSlot(FluidSlotSnapshot tank) {
        JsonObject obj = new JsonObject();
        obj.addProperty("tankIndex", Integer.valueOf(tank.tankIndex()));
        obj.addProperty("presence", tank.presence().name());
        if (tank.fluidKey().isPresent()) {
            FluidKey fk = tank.fluidKey().get();
            JsonObject fObj = new JsonObject();
            fObj.addProperty("registryName", fk.registryName());
            if (fk.equivalenceNbt().isPresent()) {
                fObj.add("equivalenceNbt", encodeNbtDigest(fk.equivalenceNbt().get()));
            }
            obj.add("fluidKey", fObj);
        }
        obj.addProperty("amountMb", Long.valueOf(tank.amountMb()));
        obj.addProperty("capacityMb", Long.valueOf(tank.capacityMb()));
        return obj;
    }

    private JsonObject encodeNbtDigest(NbtDigest nbt) {
        JsonObject obj = new JsonObject();
        obj.addProperty("canonicalHash", nbt.canonicalHash());
        return obj;
    }

    private JsonObject encodeTelemetry(TargetTelemetrySnapshot t) {
        JsonObject obj = new JsonObject();
        obj.add("targetRef", encodeTargetRef(t.targetRef()));
        obj.add("stamp", encodeStamp(t.stamp()));
        obj.add("chunkLoaded", encodeEvidence(t.chunkLoaded()));
        obj.add("targetPresent", encodeEvidence(t.targetPresent()));
        obj.add("active", encodeEvidence(t.active()));
        obj.add("allowedToWork", encodeEvidence(t.allowedToWork()));
        obj.add("energyStored", encodeEvidence(t.energyStored()));
        obj.add("energyCapacity", encodeEvidence(t.energyCapacity()));
        obj.add("progressTicks", encodeEvidence(t.progressTicks()));
        obj.add("maxProgressTicks", encodeEvidence(t.maxProgressTicks()));
        if (!t.attributes().isEmpty()) {
            JsonObject attrs = new JsonObject();
            for (Map.Entry<String, EvidenceValue<String>> entry : t.attributes().entrySet()) {
                attrs.add(entry.getKey(), encodeEvidence(entry.getValue()));
            }
            obj.add("attributes", attrs);
        }
        return obj;
    }

    private JsonObject encodeEvidence(EvidenceValue<?> ev) {
        JsonObject obj = new JsonObject();
        obj.addProperty("state", ev.state().name());
        if (ev.value().isPresent()) {
            Object v = ev.value().get();
            if (v instanceof Boolean) {
                obj.addProperty("value", (Boolean) v);
            } else if (v instanceof Number) {
                obj.addProperty("value", (Number) v);
            } else {
                obj.addProperty("value", String.valueOf(v));
            }
        }
        if (!ev.detail().isEmpty()) {
            obj.addProperty("detail", ev.detail());
        }
        return obj;
    }

    private JsonObject encodeInventory(ContainerInventorySnapshot inv) {
        JsonObject obj = new JsonObject();
        obj.add("targetRef", encodeTargetRef(inv.targetRef()));
        obj.add("stamp", encodeStamp(inv.stamp()));
        obj.addProperty("slotOrderTrusted", Boolean.valueOf(inv.slotOrderTrusted()));
        obj.add("itemSlots", encodeSlotList(inv.itemSlots()));
        JsonArray fluids = new JsonArray();
        for (FluidSlotSnapshot f : inv.fluidSlots()) {
            fluids.add(encodeFluidSlot(f));
        }
        obj.add("fluidSlots", fluids);
        return obj;
    }

    private JsonObject encodeTopology(SparseTopologySnapshot topo) {
        JsonObject obj = new JsonObject();
        obj.add("stamp", encodeStamp(topo.stamp()));
        obj.add("minBound", encodeBlockPos(topo.minBound()));
        obj.add("maxBound", encodeBlockPos(topo.maxBound()));
        obj.addProperty("degradedPartial", Boolean.valueOf(topo.degradedPartial()));

        JsonObject cells = new JsonObject();
        for (Map.Entry<BlockPos3, BlockTopologyState> entry : topo.nonAirCells().entrySet()) {
            BlockPos3 pos = entry.getKey();
            cells.addProperty(pos.x() + "," + pos.y() + "," + pos.z(), entry.getValue().name());
        }
        obj.add("nonAirCells", cells);

        Set<BlockPos3> unloaded = topo.unloadedBoundaryCells();
        JsonArray unloadedArr = new JsonArray();
        for (BlockPos3 pos : unloaded) {
            unloadedArr.add(encodeBlockPos(pos));
        }
        obj.add("unloadedBoundaryCells", unloadedArr);
        return obj;
    }
}
