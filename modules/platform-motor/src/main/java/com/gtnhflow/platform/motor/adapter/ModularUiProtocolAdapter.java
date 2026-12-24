package com.gtnhflow.platform.motor.adapter;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.cleanroommc.modularui.factory.PosGuiData;
import com.cleanroommc.modularui.screen.ModularContainer;
import com.cleanroommc.modularui.widgets.slot.ModularSlot;
import com.gtnewhorizons.modularui.common.internal.wrapper.ModularUIContainer;
import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.MotorReasonCodes;
import com.gtnhflow.platform.motor.container.AtomicExecutionCoordinator;
import com.gtnhflow.platform.motor.container.ExactSlotTransfer;
import com.gtnhflow.platform.motor.container.ProtocolAdapter;
import com.gtnhflow.platform.motor.container.ProtocolChannelType;
import com.gtnhflow.platform.motor.container.SlotDeltaVerifier;

import gregtech.api.modularui2.CoverGuiData;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.tileentity.TileEntity;

/**
 * Type B protocol adapter for GT5U ModularUI (MUI1) and ModularUI2 (MUI2) special slots
 * (specs/platform-motor.md §3, M02).
 *
 * <p>Reuses verified GTNHRTS {@code PosGuiData}/{@code CoverGuiData} target coordinate matching
 * so pop-up cover windows or unrelated machine GUIs are never mistaken for the target container.
 */
public final class ModularUiProtocolAdapter implements ProtocolAdapter {

    public static final String ADAPTER_ID = "modularui";
    public static final String ATTR_SERVER_SYNC_ACK = "muiServerSyncAck";
    public static final String ATTR_PANEL_POPUP = "muiIsPopUp";

    private final boolean available;
    private final SlotDeltaVerifier slotDeltaVerifier = new SlotDeltaVerifier();

    public ModularUiProtocolAdapter() {
        this(false);
    }

    public ModularUiProtocolAdapter(boolean available) {
        this.available = available;
    }

    @Override
    public String adapterId() {
        return ADAPTER_ID;
    }

    @Override
    public ProtocolChannelType protocolType() {
        return ProtocolChannelType.CUSTOM_PACKET_ADAPTER;
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    @Override
    public boolean isPathVerified(Map<String, String> parameters) {
        if (ExactSlotTransfer.requested(parameters)) return available && ExactSlotTransfer.valid(parameters);
        String direction = parameters.get(MotorParameterKeys.OPERATION_DIRECTION);
        return available && (MotorParameterKeys.DIR_WITHDRAW.equalsIgnoreCase(direction) && parameters.containsKey(MotorParameterKeys.SOURCE_SLOT));
    }

    @Override
    public Optional<ProtocolEvaluation> evaluateUpdate(ProtocolEvidence evidence) {
        Map<String, String> attrs = evidence.protocolAttributes();
        if ("true".equalsIgnoreCase(attrs.get(ATTR_PANEL_POPUP))) {
            return Optional.of(new ProtocolEvaluation(
                ActionOutcomeState.UNKNOWN,
                0L,
                MotorReasonCodes.WINDOW_TYPE_MISMATCH,
                "MUI2 pop-up sub-panel cannot reuse standard container slot clicks",
                false));
        }

        if (!"true".equalsIgnoreCase(attrs.get(ATTR_SERVER_SYNC_ACK))) {
            return Optional.empty();
        }

        if (ExactSlotTransfer.requested(evidence.parameters())) return ExactSlotTransfer.evaluate(evidence);
        Integer sourceSlot = parseOptionalInt(evidence.parameters().get(MotorParameterKeys.SOURCE_SLOT));
        Integer targetSlot = parseOptionalInt(evidence.parameters().get(MotorParameterKeys.TARGET_SLOT));
        ItemKey expectedItem = AtomicExecutionCoordinator.parseItemKey(evidence.parameters());
        long expectedUnits = parseLong(evidence.parameters().get(MotorParameterKeys.EXPECTED_DELTA_UNITS), 1L);
        String direction = evidence.parameters().getOrDefault(
            MotorParameterKeys.OPERATION_DIRECTION,
            MotorParameterKeys.DIR_WITHDRAW);

        SlotDeltaVerifier.TransferExpectation expectation = new SlotDeltaVerifier.TransferExpectation(
            direction,
            sourceSlot,
            targetSlot,
            expectedItem,
            expectedUnits);

        SlotDeltaVerifier.VerificationResult result = slotDeltaVerifier.verifyContainerClick(
            expectation,
            evidence.beforeTargetSlots(),
            evidence.afterTargetSlots(),
            evidence.beforePlayerSlots(),
            evidence.afterPlayerSlots(),
            evidence.beforeCursor(),
            evidence.afterCursor(),
            false);

        String code = result.state() == ActionOutcomeState.CONFIRMED
            ? MotorReasonCodes.CUSTOM_PROTOCOL_CONFIRMED
            : result.reasonCode();
        return Optional.of(new ProtocolEvaluation(
            result.state(),
            result.verifiedUnits(),
            code,
            "MUI protocol sync: " + result.message(),
            result.unrelatedMutationObserved()));
    }

    /**
     * Resolves the authoritative block coordinate from a live MUI2 {@code ModularContainer}
     * (rejecting pop-up cover windows, ported from GTNHRTS {@code GtStorageTank}/{@code GtItemHolder}).
     */
    public static Optional<BlockPos3> extractTargetPosition(Object containerObj) {
        return LiveMuiBridge.extractTargetPosition(containerObj);
    }

    public static boolean isModularUiContainer(Object containerObj) {
        return LiveMuiBridge.isModularUiContainer(containerObj);
    }

    public static Map<Integer, Integer> backingSlots(Object container, BlockPos3 position) {
        return LiveMuiBridge.backingSlots(container, position);
    }

    private static Integer parseOptionalInt(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(Integer.parseInt(raw.trim()));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static long parseLong(String raw, long fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static final class LiveMuiBridge {

        private LiveMuiBridge() {}

        static Map<Integer, Integer> backingSlots(Object container, BlockPos3 position) {
            if (!(container instanceof ModularContainer) || ((ModularContainer) container).getGuiData() instanceof CoverGuiData
                || !extractTargetPosition(container).filter(position::equals).isPresent()) return Collections.emptyMap();
            Container current = (Container) container;
            Map<Integer, Integer> mapping = new LinkedHashMap<>();
            for (int i = 0; i < current.inventorySlots.size(); i++) {
                Slot slot = (Slot) current.inventorySlots.get(i);
                if (slot == null || slot.slotNumber != i) return Collections.emptyMap();
                if (ModularSlot.isPlayerSlot(slot)) continue;
                if (!(slot instanceof ModularSlot)) return Collections.emptyMap();
                ModularSlot actual = (ModularSlot) slot;
                if (actual.isPhantom() || !actual.func_111238_b()) continue;
                if (slot.getSlotIndex() < 0 || mapping.put(slot.getSlotIndex(), i) != null) return Collections.emptyMap();
            }
            return Collections.unmodifiableMap(mapping);
        }

        static boolean isModularUiContainer(Object obj) {
            if (!(obj instanceof Container)) {
                return false;
            }
            if (obj instanceof ModularContainer) {
                return true;
            }
            return obj instanceof ModularUIContainer;
        }

        static Optional<BlockPos3> extractTargetPosition(Object obj) {
            if (!(obj instanceof ModularContainer)) {
                return Optional.empty();
            }
            ModularContainer mc = (ModularContainer) obj;
            if (mc.getGuiData() instanceof CoverGuiData) {
                CoverGuiData coverData = (CoverGuiData) mc.getGuiData();
                if (coverData.isPopUp()) {
                    return Optional.empty();
                }
                TileEntity te = coverData.getTileEntity();
                return te == null
                    ? Optional.<BlockPos3>empty()
                    : Optional.of(new BlockPos3(te.xCoord, te.yCoord, te.zCoord));
            }
            if (mc.getGuiData() instanceof PosGuiData) {
                PosGuiData posData = (PosGuiData) mc.getGuiData();
                return Optional.of(new BlockPos3(posData.getX(), posData.getY(), posData.getZ()));
            }
            return Optional.empty();
        }
    }
}
