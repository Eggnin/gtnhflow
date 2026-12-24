package com.gtnhflow.platform.ui.adapter;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagList;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.model.NbtDigest;

class ViewerTagTest {
    @Test
    void canonicalIdentityIncludesTypesOrderAndNestedValuesWithoutMutatingInput() {
        NBTTagCompound tag = new NBTTagCompound();
        NBTTagList list = new NBTTagList();
        list.appendTag(new NBTTagInt(2));
        list.appendTag(new NBTTagInt(5));
        tag.setTag("z", list);
        tag.setInteger("a", 2);
        NbtDigest digest = ViewerTag.digest(tag);
        assertEquals("{1:a:t3=2,1:z:t9=3[t3=5;t3=2;]}", digest.canonicalPayload());
        assertEquals(64, digest.canonicalHash().length());
        assertSame(digest, ViewerTag.digest(tag, digest));
        assertEquals(2, list.tagCount());
        NBTTagCompound copy = new NBTTagCompound();
        copy.setInteger("a", 2);
        copy.setTag("z", list.copy());
        assertEquals(digest, ViewerTag.digest(copy));
        copy.setLong("a", 2);
        assertNotEquals(digest, ViewerTag.digest(copy));
        list.removeTag(1);
        assertNotEquals(digest, ViewerTag.digest(tag, digest));
        assertTrue(ViewerTag.digest(new NBTTagCompound()).isEmpty());
    }
}
