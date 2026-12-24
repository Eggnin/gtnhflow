package com.gtnhflow.platform.perception.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import net.minecraft.nbt.NBTTagByteArray;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

import org.junit.jupiter.api.Test;

final class Mc1710ItemKeyAdapterTest {

    private final Mc1710ItemKeyAdapter keys = new Mc1710ItemKeyAdapter();

    @Test
    void scalarListsPreserveBoundariesAndDoNotModifyTheGameTag() {
        NBTTagCompound one = tag("a,b");
        NBTTagCompound two = tag("a", "b");
        NBTTagCompound original = (NBTTagCompound) two.copy();
        assertNotEquals(keys.digestNbt(one), keys.digestNbt(two));
        assertEquals(original, two);
    }

    @Test
    void nestedArrayContentsMatterButCompoundKeyOrderDoesNot() {
        NBTTagCompound first = new NBTTagCompound();
        first.setInteger("b", 2);
        first.setInteger("a", 1);
        NBTTagCompound other = new NBTTagCompound();
        other.setInteger("a", 1);
        other.setInteger("b", 2);
        assertEquals(keys.digestNbt(first), keys.digestNbt(other));
        NBTTagList a = new NBTTagList();
        NBTTagList b = new NBTTagList();
        a.appendTag(new NBTTagByteArray(new byte[] { 1, 2 }));
        b.appendTag(new NBTTagByteArray(new byte[] { 1, 3 }));
        first.setTag("list", a);
        other.setTag("list", b);
        assertNotEquals(keys.digestNbt(first), keys.digestNbt(other));
    }

    private static NBTTagCompound tag(String... values) {
        NBTTagCompound compound = new NBTTagCompound();
        NBTTagList list = new NBTTagList();
        for (String value : values) {
            list.appendTag(new NBTTagString(value));
        }
        compound.setTag("values", list);
        return compound;
    }
}
