package com.gtnhflow.platform.perception.adapter;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

final class LocalStorageTypesTest {
    @Test
    void recognizesOnlyLocalChestTilesAndSeparatesColumnTankCells() {
        assertTrue(LocalStorageTypes.ironChest("cpw.mods.ironchest.TileEntityCrystalChest"));
        assertFalse(LocalStorageTypes.ironChest("other.TileEntityCrystalChest"));
        assertTrue(LocalStorageTypes.Tank.STANDARD_COLUMN.column);
        assertTrue(LocalStorageTypes.Tank.IRON.column);
        assertFalse(LocalStorageTypes.Tank.DRUM.column);
        assertFalse(LocalStorageTypes.Tank.ENDER_IO.column);
        for (LocalStorageTypes.Tank type : LocalStorageTypes.Tank.values()) {
            assertNotEquals("buildcraft.transport.TileGenericPipe", type.tile);
            assertNotEquals("crazypants.enderio.machine.vat.TileVat", type.tile);
        }
    }
}
