package com.gtnhflow.feature.crafting.core.multiblock;

import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding.Role;

/** No inference from elapsed ticks, the client model or the absence of a fault flag. */
public final class MachineHealth {

    private MachineHealth() {}

    public static boolean running(TargetTelemetrySnapshot sample, Role role) {
        if (!required(sample, sample.allowedToWork(), "允许工作")) throw fault(sample, "机器已停用", "allowedToWork=false");
        if (role == Role.CONTROLLER) {
            if (flag(sample, "incompleteStructure", true)) throw fault(sample, "多方块未成型", "incompleteStructure=true");
            if (flag(sample, "hasProblems", true)) throw fault(sample, "机器需要维护", "hasProblems=true");
        }
        if (flag(sample, "blockedSteamVent", role == Role.SINGLE)) {
            throw fault(sample, "蒸汽排气堵塞", "blockedSteamVent=true");
        }
        if (flag(sample, "stuttering", role == Role.SINGLE)) {
            if (sample.energyStored().isKnown() && sample.energyStored().value().get() <= 0) {
                throw fault(sample, "机器卡顿，储能不足", "energyStored=" + sample.energyStored().value().get());
            }
            throw fault(sample, "机器卡顿，原因未确认", "stuttering=true");
        }
        return required(sample, sample.active(), "运行状态");
    }

    private static boolean flag(TargetTelemetrySnapshot sample, String field, boolean mandatory) {
        EvidenceValue<String> value = sample.attributes().get(field);
        if (!mandatory && (value == null || value.isNotApplicable())) return false;
        String text = required(sample, value, field);
        if ("true".equals(text)) return true;
        if ("false".equals(text)) return false;
        throw fault(sample, "遥测字段格式无效", field);
    }

    static <T> T required(TargetTelemetrySnapshot sample, EvidenceValue<T> value, String field) {
        if (value == null || !value.isKnown()) {
            throw fault(sample, "设备证据不可用", field + "=" + (value == null ? "UNKNOWN" : value.state()));
        }
        return value.value().get();
    }

    static IllegalStateException fault(TargetTelemetrySnapshot sample, String message, String measured) {
        return new IllegalStateException(message + " " + sample.targetRef().position() + " " + measured);
    }
}
