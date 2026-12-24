package com.gtnhflow.platform.motor.adapter;

import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.publicapi.action.ActionOutcomeState;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.platform.motor.MotorParameterKeys;
import com.gtnhflow.platform.motor.MotorReasonCodes;
import com.gtnhflow.platform.motor.container.AtomicExecutionCoordinator;
import com.gtnhflow.platform.motor.container.ProtocolAdapter;
import com.gtnhflow.platform.motor.container.ProtocolChannelType;
import com.gtnhflow.platform.motor.container.SlotDeltaVerifier;
import com.jaquadro.minecraft.storagedrawers.api.storage.IDrawerGroup;
import com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityDrawers;
import com.jaquadro.minecraft.storagedrawers.network.BlockClickMessage;

import mcp.mobius.betterbarrels.common.blocks.TileEntityBarrel;
import net.minecraft.tileentity.TileEntity;

/**
 * Type C protocol adapter for non-window direct block storage interactions:
 * StorageDrawers, JABBA barrels, GT5U digital chests, and GT5U fluid tanks
 * (specs/platform-motor.md §3, M02).
 *
 * <p>Strictly verifies net delta on BOTH player inventory and server-synced target storage;
 * updates stock by actual retained quantity rather than assuming handed-over quantity equals
 * added stock.
 */
public final class DirectBlockStorageAdapter implements ProtocolAdapter {

    public static final String ADAPTER_STORAGE_DRAWERS = "storage_drawers";
    public static final String ADAPTER_AIMED_DRAWER = "aimed_drawer";
    public static final String ADAPTER_JABBA_BARREL = "jabba_barrel";
    public static final String ADAPTER_GT_CHEST = "gt_storage_chest";
    public static final String ADAPTER_GT_TANK = "gt_storage_tank";
    public static final String ADAPTER_TANK = "standalone_tank";

    private final String adapterId;
    private final boolean available;

    public DirectBlockStorageAdapter(String adapterId) {
        this(adapterId, false);
    }

    public DirectBlockStorageAdapter(String adapterId, boolean available) {
        this.adapterId = adapterId;
        this.available = available;
    }

    @Override
    public String adapterId() {
        return adapterId;
    }

    @Override
    public ProtocolChannelType protocolType() {
        return ProtocolChannelType.DIRECT_BLOCK_INTERACTION;
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    @Override
    public boolean isPathVerified(Map<String, String> parameters) {
        String direction = parameters.get(MotorParameterKeys.OPERATION_DIRECTION);
        if (ADAPTER_TANK.equals(adapterId)) return available && MotorParameterKeys.DIR_DIRECT_EXTRACT.equals(direction)
            && FluidTransferVerifier.parse(parameters) != null;
        return available && (!ADAPTER_GT_TANK.equals(adapterId)
            && (MotorParameterKeys.DIR_DIRECT_EXTRACT.equalsIgnoreCase(direction)
                || MotorParameterKeys.DIR_DIRECT_INSERT.equalsIgnoreCase(direction)));
    }

    /**
     * Ported from GTNHRTS {@code StorageDrawerBridge.HitCoordMath}: computes 1x1 / 1x2 / 2x2 /
     * compacting 3-slot drawer face hit UV coordinates.
     */
    public static float[] drawerFaceHitPoint(int side, float u, float v, boolean halfDepth) {
        float near = halfDepth ? 0.5F : 0.02F;
        float far = halfDepth ? 0.5F : 0.98F;
        switch (side) {
            case 0:
                return new float[] { u, near, v };
            case 1:
                return new float[] { u, far, v };
            case 2:
                return new float[] { 1.0F - u, v, near };
            case 3:
                return new float[] { u, v, far };
            case 4:
                return new float[] { near, v, u };
            case 5:
                return new float[] { far, v, 1.0F - u };
            default:
                return new float[] { 0.5F, 0.5F, far };
        }
    }

    @Override
    public Optional<ProtocolEvaluation> evaluateUpdate(ProtocolEvidence evidence) {
        if (ADAPTER_TANK.equals(adapterId)) return FluidTransferVerifier.evaluate(evidence);
        if (ADAPTER_GT_TANK.equals(adapterId) || evidence.parameters().containsKey(MotorParameterKeys.EXPECTED_FLUID_REGISTRY)) {
            return Optional.empty();
        }
        return evaluateItemStorageDelta(evidence);
    }

    private Optional<ProtocolEvaluation> evaluateItemStorageDelta(ProtocolEvidence evidence) {
        ItemKey expectedItem = AtomicExecutionCoordinator.parseItemKey(evidence.parameters());
        long expectedUnits = parseLong(evidence.parameters().get(MotorParameterKeys.EXPECTED_DELTA_UNITS), 0L);
        if (expectedItem == null || expectedUnits <= 0L) {
            return Optional.of(new ProtocolEvaluation(
                ActionOutcomeState.UNKNOWN,
                0L,
                MotorReasonCodes.INVALID_PARAMETERS,
                "Direct block interaction missing expected item or quantity",
                false));
        }

        String direction = evidence.parameters().getOrDefault(
            MotorParameterKeys.OPERATION_DIRECTION,
            MotorParameterKeys.DIR_DIRECT_EXTRACT);

        boolean insert = MotorParameterKeys.DIR_DIRECT_INSERT.equalsIgnoreCase(direction);
        long targetMoved = SlotDeltaVerifier.directionalDelta(
            evidence.beforeTargetSlots(), evidence.afterTargetSlots(), expectedItem, insert, null);
        long playerMoved = SlotDeltaVerifier.directionalDelta(
            evidence.beforePlayerSlots(), evidence.afterPlayerSlots(), expectedItem, !insert, null);
        if (targetMoved >= 0 && playerMoved >= 0 && (targetMoved == 0 || playerMoved == 0)) {
            return Optional.empty();
        }
        if (targetMoved > 0 && playerMoved == targetMoved && targetMoved <= expectedUnits) {
            return Optional.of(new ProtocolEvaluation(ActionOutcomeState.CONFIRMED, targetMoved,
                MotorReasonCodes.DIRECT_BLOCK_CONFIRMED, "已核对设备与背包的实际变化 " + targetMoved, false));
        }
        return Optional.of(new ProtocolEvaluation(ActionOutcomeState.UNKNOWN, 0L,
            MotorReasonCodes.TARGET_MUTATION_CONFLICT, "设备与背包的变化不符", false));
    }

    public static boolean isStorageDrawerTile(Object tileObj) {
        return LiveDirectBridge.isDrawerTile(tileObj);
    }

    public static boolean isJabbaBarrelTile(Object tileObj) {
        return LiveDirectBridge.isJabbaBarrel(tileObj);
    }

    public static Object createDrawerClickPacket(
        int x,
        int y,
        int z,
        int side,
        float hitX,
        float hitY,
        float hitZ,
        boolean shift,
        boolean invertShift) {
        return LiveDirectBridge.newDrawerClickMessage(x, y, z, side, hitX, hitY, hitZ, shift, invertShift);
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

    private static final class LiveDirectBridge {

        private LiveDirectBridge() {}

        static boolean isDrawerTile(Object tile) {
            return tile instanceof TileEntity && (tile instanceof TileEntityDrawers || tile instanceof IDrawerGroup);
        }

        static boolean isJabbaBarrel(Object tile) {
            return tile instanceof TileEntityBarrel;
        }

        static BlockClickMessage newDrawerClickMessage(
            int x,
            int y,
            int z,
            int side,
            float hitX,
            float hitY,
            float hitZ,
            boolean shift,
            boolean invertShift) {
            return new BlockClickMessage(x, y, z, side, hitX, hitY, hitZ, shift, invertShift);
        }
    }
}
