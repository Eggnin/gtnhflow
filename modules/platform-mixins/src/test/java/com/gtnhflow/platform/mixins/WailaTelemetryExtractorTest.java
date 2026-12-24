package com.gtnhflow.platform.mixins;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.TelemetryHookDecision;
import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;

final class WailaTelemetryExtractorTest {

    private final HookBindingSlot slot = new HookBindingSlot();
    private final List<DiagnosticsEvent> errors = new ArrayList<>();
    private final PlatformMixinHookBinding binding = new PlatformMixinHookBinding(slot, errors::add);
    private final List<TelemetryPacketPayload> seen = new ArrayList<>();

    private static NBTTagCompound reply(int x) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setInteger("WailaX", x);
        tag.setInteger("WailaY", 72);
        tag.setInteger("WailaZ", -45);
        tag.setString("WailaID", "gt.blockmachines");
        return tag;
    }

    @Test
    void copiesBoundedOutputNumbersOnlyAndNeverCarriesItemTagsOrInventory() {
        NBTTagCompound root = reply(4);
        root.setString("WailaID", "BaseMetaTileEntity");
        NBTTagCompound item = new NBTTagCompound();
        item.setShort("id", (short) 123);
        item.setShort("Damage", (short) 42);
        item.setInteger("Count", 1024);
        NBTTagCompound privateData = new NBTTagCompound();
        privateData.setString("display", "PRIVATE");
        item.setTag("tag", privateData);
        root.setTag("outputRecipeItems1", item);
        root.setTag("outputItems0", item);
        root.setTag("mOutputItem64", item);
        root.setTag("mOutputItem3", item);
        root.setTag("outputItemStack0", item);
        root.setInteger("outputItemCount0", 50000);
        root.setInteger("outputItemLength", 1);
        root.setTag("Inventory", privateData);
        NBTTagCompound fluid = new NBTTagCompound();
        fluid.setString("FluidName", "steam");
        fluid.setInteger("Amount", 1700);
        root.setTag("outputRecipeFluid", fluid);
        Map<String, String> fields = WailaTelemetryExtractor.extract(root, 2).extractedFields();
        item.setInteger("Count", 7);
        Assertions.assertEquals("1024", fields.get("outputRecipeItems1.Count"));
        Assertions.assertEquals("123", fields.get("mOutputItem3.id"));
        Assertions.assertEquals("42", fields.get("outputItemStack0.Damage"));
        Assertions.assertEquals("50000", fields.get("outputItemCount0"));
        Assertions.assertEquals("1", fields.get("outputRecipeItems1.tagged"));
        Assertions.assertEquals("1700", fields.get("outputRecipeFluid.Amount"));
        Assertions.assertEquals("steam", fields.get("outputRecipeFluid.FluidName"));
        Assertions.assertFalse(fields.containsKey("outputItems0.id"));
        Assertions.assertFalse(fields.containsKey("mOutputItem64.id"));
        Assertions.assertFalse(fields.toString().contains("PRIVATE"));
        Assertions.assertFalse(fields.toString().contains("Inventory"));
    }

    @Test
    void copiesOnlyRecognizedTopLevelScalarsAndPreservesConflictingAliases() {
        NBTTagCompound root = reply(100);
        root.setInteger("x", -1);
        root.setString("id", "unrelated");
        root.setBoolean("isAllowedToWorkSingleBlock", true);
        root.setBoolean("isAllowedToWork", false);
        root.setShort("mID", (short) 500);
        root.setInteger("mProgresstime", 120);
        root.setLong("mStoredEnergy", Long.MAX_VALUE);
        root.setFloat("efficiency", 95.5f);
        root.setDouble("boilerTemperature", 1.25d);
        root.setString("shutDownReasonID", "offline");
        root.setString("machineState", "forged");
        root.setByteArray("flags", new byte[] { 1, 2, 3 });
        root.setIntArray("ports", new int[] { 10, 20 });
        NBTTagList entries = new NBTTagList();
        entries.appendTag(reply(200));
        root.setTag("entries", entries);
        NBTTagCompound nested = new NBTTagCompound();
        nested.setBoolean("hasProblems", true);
        root.setTag("sub", nested);

        TelemetryPacketPayload payload = WailaTelemetryExtractor.extract(root, 99_999L);
        root.setInteger("WailaX", 7);
        root.setString("WailaID", "changed");
        root.setInteger("mProgresstime", 999);
        Assertions.assertEquals(100, payload.x());
        Assertions.assertEquals(72, payload.y());
        Assertions.assertEquals(-45, payload.z());
        Assertions.assertEquals("gt.blockmachines", payload.tileTypeId());
        Assertions.assertEquals(99_999L, payload.receivedAtMonotonicNanos());

        Map<String, String> fields = payload.extractedFields();
        Assertions.assertEquals(8, fields.size());
        Assertions.assertEquals("1", fields.get("isAllowedToWorkSingleBlock"));
        Assertions.assertEquals("0", fields.get("isAllowedToWork"));
        Assertions.assertEquals("500", fields.get("mID"));
        Assertions.assertEquals("120", fields.get("mProgresstime"));
        Assertions.assertEquals(Long.toString(Long.MAX_VALUE), fields.get("mStoredEnergy"));
        Assertions.assertEquals("95.5", fields.get("efficiency"));
        Assertions.assertEquals("1.25", fields.get("boilerTemperature"));
        Assertions.assertEquals("offline", fields.get("shutDownReasonID"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> fields.put("inject", "nope"));
    }

    @Test
    void copiesExactEnergyAndTemperatureKeysWithoutInferringMeaningOrLosingPrecision() {
        NBTTagCompound root = reply(1);
        root.setLong("Eu", 9_007_199_254_740_993L);
        root.setLong("MaxEu", Long.MAX_VALUE);
        root.setLong("mStoredEnergy", 10L);
        root.setInteger("temperature", 450);
        root.setInteger("EU", 500);
        root.setInteger("maxEU", 600);
        root.setInteger("eut", 20);
        root.setString("stutteringCause", "forged");
        Map<String, String> fields = WailaTelemetryExtractor.extract(root, 1L).extractedFields();
        Assertions.assertEquals(4, fields.size());
        Assertions.assertEquals("9007199254740993", fields.get("Eu"));
        Assertions.assertEquals("9223372036854775807", fields.get("MaxEu"));
        Assertions.assertEquals("10", fields.get("mStoredEnergy"));
        Assertions.assertEquals("450", fields.get("temperature"));
    }

    @Test
    void numericLookingStringsCannotStandInForTypedMeasurements() {
        NBTTagCompound root = reply(0);
        root.setString("Eu", "123");
        root.setString("MaxEu", "456");
        root.setString("temperature", "450");
        root.setLong("mStoredEnergy", 123L);
        Map<String, String> fields = WailaTelemetryExtractor.extract(root, 1L).extractedFields();
        Assertions.assertEquals("", fields.get("Eu"));
        Assertions.assertEquals("", fields.get("MaxEu"));
        Assertions.assertEquals("", fields.get("temperature"));
        Assertions.assertEquals("123", fields.get("mStoredEnergy"));
    }

    @Test
    void malformedScalarStaysInvalidEvenBesideAnApparentlyValidAlias() {
        NBTTagCompound root = reply(2);
        root.setTag("isActiveSingleBlock", new NBTTagCompound());
        root.setBoolean("active", true);
        Map<String, String> fields = WailaTelemetryExtractor.extract(root, 1L).extractedFields();
        Assertions.assertEquals("", fields.get("isActiveSingleBlock"));
        Assertions.assertEquals("1", fields.get("active"));
    }

    @Test
    void genericTileTagsMissingNamesAndWrongTypesNeverReachHookOrSuppressHud() {
        binding.bindTelemetryHook(payload -> {
            seen.add(payload);
            return TelemetryHookDecision.SUPPRESS_HUD_UPDATE;
        });
        NBTTagCompound generic = new NBTTagCompound();
        generic.setInteger("x", 3);
        generic.setInteger("y", 65);
        generic.setInteger("z", 9);
        generic.setString("id", "Chest");
        NBTTagCompound missing = reply(0);
        missing.removeTag("WailaZ");
        NBTTagCompound wrongType = reply(0);
        wrongType.setString("WailaY", "72");
        NBTTagCompound wrongId = reply(0);
        wrongId.setInteger("WailaID", 1);
        NBTTagCompound blank = reply(0);
        blank.setString("WailaID", "  ");
        for (NBTTagCompound tag : new NBTTagCompound[] { generic, missing, wrongType, wrongId, blank }) {
            Assertions.assertFalse(WailaTelemetryExtractor.shouldSuppressHudUpdate(slot, tag, 500L));
        }
        Assertions.assertFalse(WailaTelemetryExtractor.shouldSuppressHudUpdate(slot, null, 501L));
        Assertions.assertEquals(6, errors.size());
        for (DiagnosticsEvent error : errors) {
            Assertions.assertEquals("MIXIN_TELEMETRY_FAILED", error.reasonCode());
        }
        Assertions.assertTrue(seen.isEmpty());
    }

    @Test
    void onlyExplicitSuppressionBlocksHudAndOriginalPacketIsUntouched() {
        NBTTagCompound active = reply(50);
        NBTTagCompound crosshair = reply(10);
        Assertions.assertFalse(WailaTelemetryExtractor.shouldSuppressHudUpdate(slot, active, 1L));
        binding.bindTelemetryHook(payload -> {
            seen.add(payload);
            return payload.x() == 50 ? TelemetryHookDecision.SUPPRESS_HUD_UPDATE : TelemetryHookDecision.PASS_THROUGH;
        });
        Assertions.assertTrue(WailaTelemetryExtractor.shouldSuppressHudUpdate(slot, active, 2L));
        Assertions.assertFalse(WailaTelemetryExtractor.shouldSuppressHudUpdate(slot, crosshair, 3L));
        Assertions.assertEquals(reply(50), active);
        Assertions.assertEquals(reply(10), crosshair);
        Assertions.assertEquals(2, seen.size());
        Assertions.assertEquals(50, seen.get(0).x());
        Assertions.assertEquals(10, seen.get(1).x());

        binding.bindTelemetryHook(payload -> null);
        Assertions.assertFalse(WailaTelemetryExtractor.shouldSuppressHudUpdate(slot, active, 4L));
        binding.unbindAll();
        Assertions.assertFalse(WailaTelemetryExtractor.shouldSuppressHudUpdate(slot, new NBTTagCompound(), 5L));
        Assertions.assertTrue(errors.isEmpty());
    }

    @Test
    void extraAndNestedKeysCannotCrowdOutRequiredFields() {
        NBTTagCompound root = reply(0);
        for (int i = 0; i < 600; i++) {
            root.setInteger("k" + i, i);
        }
        NBTTagCompound cursor = root;
        for (int i = 0; i < 32; i++) {
            NBTTagCompound child = new NBTTagCompound();
            child.setInteger("progress", i);
            cursor.setTag("sub", child);
            cursor = child;
        }
        root.setInteger("progress", 600);
        Assertions.assertEquals(Collections.singletonMap("progress", "600"),
            WailaTelemetryExtractor.extract(root, 42L).extractedFields());
    }
}
