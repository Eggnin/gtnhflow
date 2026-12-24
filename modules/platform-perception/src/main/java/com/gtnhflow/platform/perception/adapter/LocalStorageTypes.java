package com.gtnhflow.platform.perception.adapter;

/**
 * Tank identities and column distinction adapted from GTNHRTS 08c8fb45
 * compat/UnifiedStorageBridge.StandaloneFluidTankPolicy (LGPL-3.0, see docs/storage.md).
 * No generic handler, private field search or machine inventory fallback.
 */
final class LocalStorageTypes {
    private LocalStorageTypes() {}

    enum Tank {
        DRUM("com.rwtema.extrautils.tileentity.TileEntityDrum", "ExtraUtilities", false),
        ENDER_IO("crazypants.enderio.machine.tank.TileTank", "EnderIO", false),
        STANDARD_COLUMN("buildcraft.factory.TileTank", "BuildCraft|Factory", true),
        IRON("com.indemnity83.irontank.tile.TileIronTank", "irontank", true);

        final String tile;
        final String mod;
        final boolean column;

        Tank(String tile, String mod, boolean column) {
            this.tile = tile;
            this.mod = mod;
            this.column = column;
        }
    }

    static boolean ironChest(String type) {
        // Exact base tile or a known 6.1.13 variant. Minecarts and unrelated inventories are excluded.
        switch (type) {
            case "cpw.mods.ironchest.TileEntityIronChest":
            case "cpw.mods.ironchest.TileEntityCopperChest":
            case "cpw.mods.ironchest.TileEntityCrystalChest":
            case "cpw.mods.ironchest.TileEntityDarkSteelChest":
            case "cpw.mods.ironchest.TileEntityDiamondChest":
            case "cpw.mods.ironchest.TileEntityDirtChest":
            case "cpw.mods.ironchest.TileEntityGoldChest":
            case "cpw.mods.ironchest.TileEntityNetheriteChest":
            case "cpw.mods.ironchest.TileEntityObsidianChest":
            case "cpw.mods.ironchest.TileEntitySilverChest":
            case "cpw.mods.ironchest.TileEntitySteelChest":
                return true;
            default:
                return false;
        }
    }
}
