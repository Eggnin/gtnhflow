package com.gtnhflow.platform.runtime.withdrawal;

import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.perception.CarrierFill;
import com.gtnhflow.api.publicapi.perception.StoragePort;

final class StorageParameters {

    private StorageParameters() {}

    static Map<String, String> move(StoragePort port) {
        Map<String, String> parameters = new LinkedHashMap<>();
        port.face()
            .ifPresent(face -> parameters.put("interactFace", face.name()));
        if (port.kind() == StoragePort.Kind.CHEST || port.kind() == StoragePort.Kind.LOCAL_CHEST) {
            parameters.put("requireOpenLid", "true");
        }
        return parameters;
    }

    static void item(Map<String, String> params, ItemKey key, long units) {
        params.put("expectedItemRegistry", key.registryName());
        params.put("expectedItemMeta", Integer.toString(key.meta()));
        key.equivalenceNbt()
            .ifPresent(tag -> {
                params.put("expectedItemNbtHash", tag.canonicalHash());
                params.put("expectedItemNbtPayload", tag.canonicalPayload());
            });
        params.put("expectedDeltaUnits", Long.toString(units));
    }

    static void carrier(Map<String, String> params, CarrierFill fill) {
        item(params, fill.filled(), fill.amountMb());
        params.put(
            "emptyRegistry",
            fill.empty()
                .registryName());
        params.put(
            "emptyMeta",
            Integer.toString(
                fill.empty()
                    .meta()));
        fill.empty()
            .equivalenceNbt()
            .ifPresent(tag -> {
                params.put("emptyTagHash", tag.canonicalHash());
                params.put("emptyTagPayload", tag.canonicalPayload());
            });
        params.put("carrierSlot", Integer.toString(fill.slot()));
        params.put("carrierCount", Integer.toString(fill.count()));
        params.put(
            "expectedFluidRegistry",
            fill.fluid()
                .registryName());
        params.put("expectedFluidDeltaMb", Integer.toString(fill.amountMb()));
    }
}
