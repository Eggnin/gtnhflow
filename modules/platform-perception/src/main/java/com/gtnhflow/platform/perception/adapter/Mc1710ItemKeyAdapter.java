package com.gtnhflow.platform.perception.adapter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagByteArray;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLong;
import net.minecraft.nbt.NBTTagShort;
import net.minecraft.nbt.NBTTagString;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;

import com.gtnhflow.api.publicapi.model.FluidKey;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.model.NbtDigest;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;

import cpw.mods.fml.common.registry.GameData;

/**
 * Converts Minecraft 1.7.10 {@link ItemStack} and Forge {@link FluidStack} instances into
 * platform-api immutable {@link ItemKey}, {@link FluidKey}, and canonical {@link NbtDigest} values.
 *
 * <p>Never merges items by display name; unknown NBT tags are serialized canonically in sorted key
 * order and hashed with SHA-256 (specs/platform-core.md §1).
 */
public final class Mc1710ItemKeyAdapter {

    SlotSnapshot displaySlot(int index, ItemStack stack) {
        if (stack == null) return SlotSnapshot.empty(index);
        ItemKey key = fromItemStack(stack).orElse(null);
        if (key == null || stack.stackSize < 0) return SlotSnapshot.unknown(index);
        return stack.stackSize == 0 ? SlotSnapshot.zeroQuantity(index, key)
            : SlotSnapshot.occupied(index, key, stack.stackSize);
    }

    public Optional<ItemKey> fromItemStack(ItemStack stack) {
        if (stack == null || stack.getItem() == null) {
            return Optional.empty();
        }
        Item item = stack.getItem();
        String regName = GameData.getItemRegistry().getNameForObject(item);
        if (regName == null || regName.trim().isEmpty()) {
            return Optional.empty();
        }
        int meta = stack.getItemDamage();
        if (meta < 0) {
            return Optional.empty();
        }
        NbtDigest digest = stack.hasTagCompound() ? digestNbt(stack.getTagCompound()) : null;
        return Optional.of(new ItemKey(regName, meta, digest));
    }

    public Optional<FluidKey> fromFluidStack(FluidStack stack) {
        if (stack == null || stack.getFluid() == null) {
            return Optional.empty();
        }
        Fluid fluid = stack.getFluid();
        String name = fluid.getName();
        if (name == null || name.trim().isEmpty()) {
            return Optional.empty();
        }
        NbtDigest digest = stack.tag != null ? digestNbt(stack.tag) : null;
        return Optional.of(new FluidKey(name, digest));
    }

    public NbtDigest digestNbt(NBTTagCompound tag) {
        if (tag == null || tag.hasNoTags()) {
            return NbtDigest.EMPTY;
        }
        StringBuilder sb = new StringBuilder();
        appendCanonicalCompound(tag, sb);
        String canonical = sb.toString();
        if (canonical.isEmpty()) {
            return NbtDigest.EMPTY;
        }
        return new NbtDigest(sha256Hex(canonical), canonical);
    }

    @SuppressWarnings("unchecked")
    private static void appendCanonicalCompound(NBTTagCompound compound, StringBuilder out) {
        Set<String> rawKeys = compound.func_150296_c();
        if (rawKeys == null || rawKeys.isEmpty()) {
            out.append("{}");
            return;
        }
        List<String> keys = new ArrayList<String>(rawKeys);
        Collections.sort(keys);
        out.append('{');
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            String key = keys.get(i);
            out.append(key.length()).append(':').append(key).append(':');
            NBTBase value = compound.getTag(key);
            appendCanonicalTag(value, out);
        }
        out.append('}');
    }

    private static void appendCanonicalTag(NBTBase tag, StringBuilder out) {
        if (tag == null) {
            out.append("null");
            return;
        }
        byte id = tag.getId();
        out.append('t').append(id).append('=');
        if (tag instanceof NBTTagCompound) {
            appendCanonicalCompound((NBTTagCompound) tag, out);
        } else if (tag instanceof NBTTagList) {
            // 1.7.10 exposes no generic element getter. Remove from a private copy in
            // reverse order to keep nested arrays, element types and list boundaries exact.
            NBTTagList copy = (NBTTagList) tag.copy();
            out.append(copy.func_150303_d()).append('[');
            while (copy.tagCount() > 0) {
                appendCanonicalTag(copy.removeTag(copy.tagCount() - 1), out);
                out.append(';');
            }
            out.append(']');
        } else if (tag instanceof NBTTagByte) {
            out.append(((NBTTagByte) tag).func_150290_f());
        } else if (tag instanceof NBTTagShort) {
            out.append(((NBTTagShort) tag).func_150289_e());
        } else if (tag instanceof NBTTagInt) {
            out.append(((NBTTagInt) tag).func_150287_d());
        } else if (tag instanceof NBTTagLong) {
            out.append(((NBTTagLong) tag).func_150291_c());
        } else if (tag instanceof NBTTagFloat) {
            out.append(Float.floatToIntBits(((NBTTagFloat) tag).func_150288_h()));
        } else if (tag instanceof NBTTagDouble) {
            out.append(Double.doubleToLongBits(((NBTTagDouble) tag).func_150286_g()));
        } else if (tag instanceof NBTTagString) {
            String value = ((NBTTagString) tag).func_150285_a_();
            out.append(value.length()).append(':').append(value);
        } else if (tag instanceof NBTTagByteArray) {
            byte[] arr = ((NBTTagByteArray) tag).func_150292_c();
            out.append('[');
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) {
                    out.append(',');
                }
                out.append(arr[i]);
            }
            out.append(']');
        } else if (tag instanceof NBTTagIntArray) {
            int[] arr = ((NBTTagIntArray) tag).func_150302_c();
            out.append('[');
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) {
                    out.append(',');
                }
                out.append(arr[i]);
            }
            out.append(']');
        } else {
            out.append(tag.toString());
        }
    }

    private static String sha256Hex(String payload) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                int v = b & 0xFF;
                if (v < 16) {
                    hex.append('0');
                }
                hex.append(Integer.toHexString(v));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("Required digest unavailable", ex);
        }
    }
}
