package com.gtnhflow.platform.ui.adapter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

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

import com.gtnhflow.api.publicapi.model.NbtDigest;

/** Same canonical wire identity as the 1.7.10 evidence adapter. Never log the payload. */
final class ViewerTag {
    private ViewerTag() {}

    static NbtDigest digest(NBTTagCompound tag) {
        return digest(tag, null);
    }

    static NbtDigest digest(NBTTagCompound tag, NbtDigest previous) {
        if (tag == null || tag.hasNoTags()) {
            return NbtDigest.EMPTY;
        }
        StringBuilder sb = new StringBuilder();
        appendCanonicalCompound(tag, sb);
        String canonical = sb.toString();
        if (canonical.isEmpty()) {
            return NbtDigest.EMPTY;
        }
        // Reuse only after comparing the complete typed payload. A mutable tag can change in place.
        if (previous != null && canonical.equals(previous.canonicalPayload())) return previous;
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
