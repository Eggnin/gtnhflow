package com.gtnhflow.platform.mixins;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagString;
import net.minecraftforge.common.util.Constants.NBT;

import com.gtnhflow.api.internal.hook.TelemetryHookDecision;
import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;

/** Copies the reply envelope and bounded scalar fields only. Interpretation belongs to perception. */
public final class WailaTelemetryExtractor {

    private static final int ANY_SCALAR = -1;

    private WailaTelemetryExtractor() {}

    public static boolean shouldSuppressHudUpdate(NBTTagCompound tag, long receivedAtMonotonicNanos) {
        return shouldSuppressHudUpdate(MixinHookGateway.activeSlot(), tag, receivedAtMonotonicNanos);
    }

    static boolean shouldSuppressHudUpdate(HookBindingSlot slot, NBTTagCompound tag, long receivedAtMonotonicNanos) {
        // The supplier is evaluated immediately on this thread, within a single binding.
        return slot.dispatchTelemetryPacket(() -> extract(tag, receivedAtMonotonicNanos))
            == TelemetryHookDecision.SUPPRESS_HUD_UPDATE;
    }

    static TelemetryPacketPayload extract(NBTTagCompound tag, long receivedAtMonotonicNanos) {
        // Generic tile NBT may refer to a different position. getInteger also returns zero for a wrong type.
        if (tag == null || !(tag.getTag("WailaX") instanceof NBTTagInt)
            || !(tag.getTag("WailaY") instanceof NBTTagInt)
            || !(tag.getTag("WailaZ") instanceof NBTTagInt)
            || !(tag.getTag("WailaID") instanceof NBTTagString)
            || tag.getString("WailaID").trim().isEmpty()) {
            throw new IllegalArgumentException("Invalid WAILA envelope");
        }

        Map<String, String> fields = new LinkedHashMap<>();
        // Keep all aliases separate. Never traverse inventory lists, item tags or arbitrary keys.
        // The verified provider writes these as longs and an int. A numeric-looking string is invalid.
        copyScalars(tag, fields, NBT.TAG_LONG, "Eu", "MaxEu");
        copyScalars(tag, fields, NBT.TAG_INT, "temperature");
        copyScalars(tag, fields, ANY_SCALAR,
            "isActiveSingleBlock", "mActive", "active", "isActive",
            "isAllowedToWorkSingleBlock", "isAllowedToWork", "mWorks", "allowedToWork",
            "mStoredEnergy", "energyStored", "mStoredSteam", "mMaxEnergy", "energyCapacity", "mMaxSteam",
            "progressSingleBlock", "progress", "mProgresstime", "maxProgressSingleBlock", "maxProgress",
            "mMaxProgresstime", "stutteringSingleBlock", "stuttering", "blockedSteamVentSingleBlock",
            "blockedSteamVent", "incompleteStructure", "hasProblems", "shutDownReasonID", "shutDownReason",
            "efficiency", "boilerTemperature", "boilerMaxTemperature", "isPowered", "isBooting", "mID");
        if ("BaseMetaTileEntity".equals(tag.getString("WailaID"))) copyDisplayFields(tag, fields);
        return new TelemetryPacketPayload(
            tag.getInteger("WailaX"), tag.getInteger("WailaY"), tag.getInteger("WailaZ"),
            tag.getString("WailaID"), fields, receivedAtMonotonicNanos);
    }

    private static void copyDisplayFields(NBTTagCompound root, Map<String, String> fields) {
        copyScalars(root, fields, NBT.TAG_INT, "outputItemLength", "outputFluidLength",
            "mOutputItemsLength", "mOutputFluidsLength");
        copyCompound(root, fields, "outputRecipeFluid", true);
        copyCompound(root, fields, "mOutputFluid", true);
        // Fixed wire budget, independent of all counts supplied by the server.
        for (int i = 0; i < 64; i++) {
            copyCompound(root, fields, "outputRecipeItems" + i, false);
            copyCompound(root, fields, "outputItemStack" + i, false);
            copyCompound(root, fields, "mOutputItem" + i, false);
            copyCompound(root, fields, "mOutputFluids" + i, true);
            copyInt(root, fields, "outputItemCount" + i, "outputItemCount" + i);
            copyInt(root, fields, "outputFluidCount" + i, "outputFluidCount" + i);
            copyName(root, fields, "outputFluidName" + i, "outputFluidName" + i);
        }
    }

    private static void copyCompound(NBTTagCompound root, Map<String, String> fields, String key, boolean fluid) {
        if (!root.hasKey(key, NBT.TAG_COMPOUND)) return;
        NBTTagCompound value = root.getCompoundTag(key);
        if (fluid) {
            copyName(value, fields, "FluidName", key + ".FluidName");
            copyInt(value, fields, "Amount", key + ".Amount");
        } else {
            copyInt(value, fields, "id", key + ".id");
            copyInt(value, fields, "Damage", key + ".Damage");
            copyInt(value, fields, "Count", key + ".Count");
        }
        if (value.hasKey("tag") || value.hasKey("Tag")) fields.put(key + ".tagged", "1");
    }

    private static void copyName(NBTTagCompound tag, Map<String, String> fields, String name, String key) {
        if (!tag.hasKey(name)) return;
        String raw = tag.getString(name);
        fields.put(key, raw.length() <= 128 ? raw : "");
    }

    private static void copyInt(NBTTagCompound tag, Map<String, String> fields, String name, String key) {
        NBTBase value = tag.getTag(name);
        if (value == null) return;
        boolean integral = value.getId() >= NBT.TAG_BYTE && value.getId() <= NBT.TAG_INT;
        fields.put(key, integral ? Integer.toString(tag.getInteger(name)) : "");
    }

    private static void copyScalars(
        NBTTagCompound tag, Map<String, String> fields, int expectedType, String... names) {
        for (String name : names) {
            NBTBase value = tag.getTag(name);
            if (value == null) {
                continue;
            }
            int type = value.getId();
            if (expectedType != ANY_SCALAR && type != expectedType) {
                fields.put(name, "");
            } else if (value instanceof NBTTagString) {
                fields.put(name, tag.getString(name));
            } else if (type >= NBT.TAG_BYTE && type <= NBT.TAG_LONG) {
                fields.put(name, Long.toString(tag.getLong(name)));
            } else if (type == NBT.TAG_FLOAT) {
                fields.put(name, Float.toString(tag.getFloat(name)));
            } else if (type == NBT.TAG_DOUBLE) {
                fields.put(name, Double.toString(tag.getDouble(name)));
            } else {
                // A malformed alias must not be silently ignored in favour of another alias.
                fields.put(name, "");
            }
        }
    }
}
