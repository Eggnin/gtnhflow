package com.gtnhflow.platform.perception;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;
import com.gtnhflow.platform.perception.adapter.omniocular.OmniOcularData;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.EvidenceState;
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;

/**
 * Parses verified WAILA NBT key-value payloads into deeply immutable {@link TargetTelemetrySnapshot}
 * instances with strict epistemic semantics (specs/platform-perception.md §2.4).
 *
 * <ul>
 *   <li>Missing keys NEVER imply "normal" or "structure formed"; they remain {@code UNKNOWN}.</li>
 *   <li>{@code isAllowedToWork == false} reports machine disabled without assuming a soft mallet.</li>
 *   <li>{@code stuttering == true} distinguishes blocked steam vent vs low energy only when the
 *       supporting fields are explicitly present; otherwise marks stuttering cause {@code UNKNOWN}.</li>
 * </ul>
 */
public final class WailaTelemetryParser {

    private WailaTelemetryParser() {}

    public static TargetTelemetrySnapshot parse(
        TargetRef targetRef,
        SnapshotStamp stamp,
        PhysicalBlockInfo liveBlock,
        TelemetryPacketPayload payload) {
        Objects.requireNonNull(targetRef, "targetRef");
        Objects.requireNonNull(stamp, "stamp");
        Objects.requireNonNull(liveBlock, "liveBlock");
        Objects.requireNonNull(payload, "payload");

        Map<String, String> fields = payload.extractedFields();

        EvidenceValue<Boolean> active = parseBoolean(
            fields,
            "isActiveSingleBlock",
            "mActive",
            "active",
            "isActive");

        // GT5U BaseMetaTileEntity writes !mWorks to its save tag. OmniOcular can include
        // that tag in the very same WAILA reply as the positive isAllowedToWork flag.
        boolean gt = liveBlock.category() == PhysicalBlockInfo.ContainerCategory.GT_SINGLEBLOCK
            || liveBlock.category() == PhysicalBlockInfo.ContainerCategory.GT_MULTIBLOCK;
        EvidenceValue<Boolean> allowedToWork = allowedToWork(fields, gt);

        // Extended save data can contain both counters even on an electric-only device.
        EvidenceValue<Long> energyStored = gt ? parseLong(fields, "Eu", "mStoredEnergy", "energyStored")
            : parseLong(fields, "Eu", "mStoredEnergy", "energyStored", "mStoredSteam");
        EvidenceValue<Long> energyCapacity = gt ? parseLong(fields, "MaxEu", "mMaxEnergy", "energyCapacity")
            : parseLong(fields, "MaxEu", "mMaxEnergy", "energyCapacity", "mMaxSteam");

        EvidenceValue<Integer> progressTicks = parseInteger(
            fields,
            "progressSingleBlock",
            "progress",
            "mProgresstime");

        EvidenceValue<Integer> maxProgressTicks = parseInteger(
            fields,
            "maxProgressSingleBlock",
            "maxProgress",
            "mMaxProgresstime");

        Map<String, EvidenceValue<String>> attributes = new LinkedHashMap<String, EvidenceValue<String>>();
        attributes.put("tileTypeId", EvidenceValue.known(payload.tileTypeId()));
        if (gt) {
            copyStringAttributeIfPresent(fields, attributes, "mStoredSteam", "steamStored");
            copyStringAttributeIfPresent(fields, attributes, "mMaxSteam", "steamCapacity");
            if (active.isKnown() && active.value().get()) {
                OmniOcularData.project(fields, attributes,
                    liveBlock.category() == PhysicalBlockInfo.ContainerCategory.GT_MULTIBLOCK);
            }
        }

        // Machine disabled semantic: NEVER assume soft mallet without direct evidence.
        if (allowedToWork.isKnown() && Boolean.FALSE.equals(allowedToWork.value().orElse(null))) {
            attributes.put("machineState", EvidenceValue.known("DISABLED"));
            attributes.put("disabledCause", EvidenceValue.unknown("machine_disabled_cause_unverified"));
        }

        // Stuttering semantic: correlate with blockedSteamVent and stored energy only when reported.
        EvidenceValue<Boolean> stuttering = parseBoolean(fields, "stutteringSingleBlock", "stuttering");
        EvidenceValue<Boolean> blockedVent = parseBoolean(fields, "blockedSteamVentSingleBlock", "blockedSteamVent");
        if (stuttering.state() == EvidenceState.CONFLICTING) {
            attributes.put("stuttering", EvidenceValue.conflicting(stuttering.detail()));
        }
        if (stuttering.isKnown()) {
            attributes.put("stuttering", EvidenceValue.known(String.valueOf(stuttering.value().get())));
            if (Boolean.TRUE.equals(stuttering.value().get())) {
                if (blockedVent.isKnown() && Boolean.TRUE.equals(blockedVent.value().get())) {
                    attributes.put("stutteringCause", EvidenceValue.known("STEAM_VENT_BLOCKED"));
                } else if (energyStored.isKnown() && energyStored.value().get().longValue() <= 0L) {
                    attributes.put("stutteringCause", EvidenceValue.known("INSUFFICIENT_ENERGY"));
                } else {
                    attributes.put("stutteringCause", EvidenceValue.unknown("stuttering_cause_unverified"));
                }
            }
        }
        if (blockedVent.state() == EvidenceState.CONFLICTING) {
            attributes.put("blockedSteamVent", EvidenceValue.conflicting(blockedVent.detail()));
        }
        if (blockedVent.isKnown()) {
            attributes.put("blockedSteamVent", EvidenceValue.known(String.valueOf(blockedVent.value().get())));
        }

        // Multiblock maintenance & structure fields: strictly never default missing to false/formed!
        boolean isMultiblock = liveBlock.category() == PhysicalBlockInfo.ContainerCategory.GT_MULTIBLOCK;
        EvidenceValue<Boolean> incompleteStructure = parseBoolean(fields, "incompleteStructure");
        EvidenceValue<Boolean> hasProblems = parseBoolean(fields, "hasProblems");
        if (incompleteStructure.isKnown()) {
            attributes.put(
                "incompleteStructure",
                EvidenceValue.known(String.valueOf(incompleteStructure.value().get())));
        } else if (!isMultiblock && liveBlock.category() == PhysicalBlockInfo.ContainerCategory.GT_SINGLEBLOCK) {
            attributes.put("incompleteStructure", EvidenceValue.notApplicable("singleblock_machine"));
        } else if (isMultiblock) {
            attributes.put("incompleteStructure", EvidenceValue.unknown("waila_field_missing"));
        }

        if (hasProblems.isKnown()) {
            attributes.put("hasProblems", EvidenceValue.known(String.valueOf(hasProblems.value().get())));
        } else if (!isMultiblock && liveBlock.category() == PhysicalBlockInfo.ContainerCategory.GT_SINGLEBLOCK) {
            attributes.put("hasProblems", EvidenceValue.notApplicable("singleblock_machine"));
        } else if (isMultiblock) {
            attributes.put("hasProblems", EvidenceValue.unknown("waila_field_missing"));
        }

        // Optional shutdown reason, efficiency, boiler temperature, AE2 channel status.
        copyStringAttributeIfPresent(fields, attributes, "shutDownReasonID", "shutDownReasonID");
        copyStringAttributeIfPresent(fields, attributes, "shutDownReason", "shutDownReason");
        copyStringAttributeIfPresent(fields, attributes, "efficiency", "efficiency");
        copyStringAttributeIfPresent(fields, attributes, "temperature", "temperature");
        copyStringAttributeIfPresent(fields, attributes, "boilerTemperature", "boilerTemperature");
        copyStringAttributeIfPresent(fields, attributes, "boilerMaxTemperature", "boilerMaxTemperature");
        copyStringAttributeIfPresent(fields, attributes, "isPowered", "isPowered");
        copyStringAttributeIfPresent(fields, attributes, "isBooting", "isBooting");
        if (fields.containsKey("mID")) {
            EvidenceValue<Integer> model = parseInteger(fields, "mID");
            attributes.put("metaTileId", model.isKnown() && model.value().get() > 0
                ? EvidenceValue.known(model.value().get().toString()) : EvidenceValue.unknown("invalid_model_id"));
        }
        // The local tile can identify its model even when the provider only reports live status.
        // Preserve the provenance separately. A disagreement must invalidate both identities.
        if (liveBlock.componentId() > 0) {
            String model = Integer.toString(liveBlock.componentId());
            EvidenceValue<String> reported = attributes.get("metaTileId");
            if (reported != null && (!reported.isKnown() || !reported.value().filter(model::equals).isPresent())) {
                attributes.put("metaTileId", EvidenceValue.conflicting("local_model_mismatch"));
            } else if (reported == null) {
                attributes.put("metaTileId", EvidenceValue.known(model));
                attributes.put("metaTileIdSource", EvidenceValue.known("CLIENT_WORLD"));
            }
        }

        // Only explicitly mapped fields may satisfy gate requirements. Never let a raw
        // packet override derived attributes (for example machineState or disabledCause).
        return new TargetTelemetrySnapshot(
            targetRef,
            stamp,
            EvidenceValue.known(Boolean.TRUE),
            EvidenceValue.known(Boolean.TRUE),
            active,
            allowedToWork,
            energyStored,
            energyCapacity,
            progressTicks,
            maxProgressTicks,
            attributes);
    }

    private static EvidenceValue<Boolean> allowedToWork(Map<String, String> fields, boolean gt) {
        if (!gt || !fields.containsKey("mWorks")) {
            return parseBoolean(fields, "isAllowedToWorkSingleBlock", "isAllowedToWork", "mWorks", "allowedToWork");
        }
        EvidenceValue<Boolean> disabled = parseBoolean(fields, "mWorks");
        if (!disabled.isKnown()) return disabled;
        Map<String, String> normalized = new LinkedHashMap<>(fields);
        normalized.put("mWorks", Boolean.toString(!disabled.value().get()));
        return parseBoolean(normalized, "isAllowedToWorkSingleBlock", "isAllowedToWork", "mWorks", "allowedToWork");
    }

    private static EvidenceValue<Boolean> parseBoolean(Map<String, String> fields, String... keys) {
        return readAliases(fields, raw -> {
            String text = raw.toLowerCase(Locale.ROOT);
            if ("true".equals(text) || "1".equals(text)) {
                return Boolean.TRUE;
            }
            if ("false".equals(text) || "0".equals(text)) {
                return Boolean.FALSE;
            }
            throw new IllegalArgumentException("Invalid boolean");
        }, keys);
    }

    private static EvidenceValue<Long> parseLong(Map<String, String> fields, String... keys) {
        return readAliases(fields, Long::valueOf, keys);
    }

    private static EvidenceValue<Integer> parseInteger(Map<String, String> fields, String... keys) {
        return readAliases(fields, Integer::valueOf, keys);
    }

    private static <T> EvidenceValue<T> readAliases(
        Map<String, String> fields, Function<String, T> parse, String... keys) {
        T value = null;
        for (String key : keys) {
            String raw = fields.get(key);
            if (raw == null) {
                continue;
            }
            T next;
            try {
                next = parse.apply(raw.trim());
            } catch (IllegalArgumentException ex) {
                return EvidenceValue.unknown("unparseable:" + key);
            }
            if (value != null && !value.equals(next)) {
                return EvidenceValue.conflicting("waila_alias_conflict:" + key);
            }
            value = next;
        }
        return value == null ? EvidenceValue.unknown("waila_field_missing") : EvidenceValue.known(value);
    }

    private static void copyStringAttributeIfPresent(
        Map<String, String> source,
        Map<String, EvidenceValue<String>> target,
        String sourceKey,
        String targetKey) {
        String raw = source.get(sourceKey);
        if (raw != null && !raw.trim().isEmpty()) {
            target.put(targetKey, EvidenceValue.known(raw.trim()));
        }
    }
}
