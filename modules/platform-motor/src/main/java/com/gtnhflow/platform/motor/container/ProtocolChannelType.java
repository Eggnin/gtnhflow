package com.gtnhflow.platform.motor.container;

/**
 * Three MC 1.7.10 interaction & receipt verification protocol categories
 * (specs/platform-motor.md §3).
 */
public enum ProtocolChannelType {
    /**
     * Type A: Standard Minecraft {@code Container} clicks confirmed via
     * {@code S32PacketConfirmTransaction} and post-rejection {@code S30/S2F} resync.
     */
    VANILLA_CONTAINER_S32,

    /**
     * Type B: Mod custom-packet containers (AE2 terminals, GT5U ModularUI/MUI2 special slots,
     * NEI native overlay transfers) verified by correlated server state + slot/inventory/cursor deltas.
     */
    CUSTOM_PACKET_ADAPTER,

    /**
     * Type C: Non-window direct block interactions (StorageDrawers, JABBA barrels, GT digital chests
     * and fluid tanks) verified by net delta on player inventory and target storage state.
     */
    DIRECT_BLOCK_INTERACTION;

    public static ProtocolChannelType parseOrDefault(String raw, ProtocolChannelType fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        try {
            return ProtocolChannelType.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }
}
