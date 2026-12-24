/*
 * Adapted from OmniOcular-Unofficial 1.7.2, me.exz.omniocular.waila.TileEntityHandler
 * (Epix and contributors, Apache-2.0). Modified for GTNH Flow: client body only,
 * verified immutable data and native display rules, no NBT provider or script engine.
 * See META-INF/gtnhflow/omniocular/NOTICE.txt and LICENSE.txt.
 */
package com.gtnhflow.platform.perception.adapter.omniocular;

import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;

import mcp.mobius.waila.api.IWailaConfigHandler;
import mcp.mobius.waila.api.IWailaDataAccessor;
import mcp.mobius.waila.api.IWailaDataProvider;
import mcp.mobius.waila.api.impl.ModuleRegistrar;

final class TileEntityHandler implements IWailaDataProvider, OmniOcularData.Names {

    private final OmniOcular display;

    private TileEntityHandler(OmniOcular display) {
        this.display = display;
    }

    static void register(OmniOcular display) {
        ModuleRegistrar registrar = ModuleRegistrar.instance();
        List<IWailaDataProvider> providers = registrar.bodyBlockProviders.get(Block.class);
        if (providers == null || providers.stream().noneMatch(TileEntityHandler.class::isInstance)) {
            registrar.registerBodyProvider(new TileEntityHandler(display), Block.class);
        }
    }

    @Override
    public List<String> getWailaBody(ItemStack stack, List<String> tooltip, IWailaDataAccessor accessor,
        IWailaConfigHandler config) {
        if (!display.canRead()) return tooltip;
        try {
            Minecraft mc = Minecraft.getMinecraft();
            MovingObjectPosition hit = mc.objectMouseOver;
            if (hit == null || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK
                || mc.theWorld == null || mc.thePlayer == null || accessor.getWorld() != mc.theWorld
                || accessor.getPlayer() != mc.thePlayer || mc.theWorld.provider == null) return tooltip;
            TileEntity tile = accessor.getTileEntity();
            if (tile == null || tile.isInvalid() || tile.getWorldObj() != mc.theWorld
                || tile.xCoord != hit.blockX || tile.yCoord != hit.blockY || tile.zCoord != hit.blockZ
                || !mc.theWorld.blockExists(hit.blockX, hit.blockY, hit.blockZ)
                || mc.theWorld.getTileEntity(hit.blockX, hit.blockY, hit.blockZ) != tile) return tooltip;
            BlockPos3 pos = new BlockPos3(hit.blockX, hit.blockY, hit.blockZ);
            DimensionId dimension = new DimensionId(mc.theWorld.provider.dimensionId);
            tooltip.addAll(display.preview(dimension, pos, this));
        } catch (RuntimeException | LinkageError error) {
            display.disable(error);
        }
        return tooltip;
    }

    @Override
    public String item(int id, int meta) {
        Item item = Item.getItemById(id);
        if (item == null || meta < 0 || Item.getIdFromItem(item) != id) return null;
        return new ItemStack(item, 1, meta).getDisplayName();
    }

    @Override
    public String fluid(String name) {
        Fluid fluid = FluidRegistry.getFluid(name);
        return fluid == null ? null : fluid.getLocalizedName(new FluidStack(fluid, 1000));
    }

    @Override
    public ItemStack getWailaStack(IWailaDataAccessor accessor, IWailaConfigHandler config) {
        return null;
    }

    @Override
    public List<String> getWailaHead(ItemStack stack, List<String> tooltip, IWailaDataAccessor accessor,
        IWailaConfigHandler config) {
        return tooltip;
    }

    @Override
    public List<String> getWailaTail(ItemStack stack, List<String> tooltip, IWailaDataAccessor accessor,
        IWailaConfigHandler config) {
        return tooltip;
    }

    @Override
    public NBTTagCompound getNBTData(EntityPlayerMP player, TileEntity te, NBTTagCompound tag, World world,
        int x, int y, int z) {
        return tag;
    }
}
