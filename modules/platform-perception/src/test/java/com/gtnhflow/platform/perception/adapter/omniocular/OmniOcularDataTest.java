package com.gtnhflow.platform.perception.adapter.omniocular;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.TelemetryPacketPayload;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.platform.perception.PhysicalBlockInfo;
import com.gtnhflow.platform.perception.WailaTelemetryParser;

class OmniOcularDataTest {

    private final Map<String, String> data = new LinkedHashMap<>();
    private final BlockPos3 pos = new BlockPos3(2, 64, 3);
    private final DimensionId dim = new DimensionId(0);
    private final SessionId session = new SessionId("s");
    private final TargetRef target = target(session, 1);
    private final OmniOcularData.Names names = new OmniOcularData.Names() {
        public String item(int id, int meta) { return "local-" + id + "-" + meta; }
        public String fluid(String name) { return "steam".equals(name) ? "蒸汽" : null; }
    };

    private TargetRef target(SessionId id, long version) {
        return new TargetRef(id, dim, pos, null, version, new ResourceKey("machine", dim, "a"));
    }

    private TargetTelemetrySnapshot sample(boolean multi) {
        PhysicalBlockInfo block = PhysicalBlockInfo.builder(pos).componentId(123)
            .category(multi ? PhysicalBlockInfo.ContainerCategory.GT_MULTIBLOCK : PhysicalBlockInfo.ContainerCategory.GT_SINGLEBLOCK)
            .tileTypeId("BaseMetaTileEntity").build();
        SnapshotStamp stamp = new SnapshotStamp(session, dim, TelemetrySource.WAILA_TELEMETRY, 100, 2, 3);
        return WailaTelemetryParser.parse(target, stamp, block, new TelemetryPacketPayload(
            pos.x(), pos.y(), pos.z(), "BaseMetaTileEntity", data, 100));
    }

    private void item(String key, int meta, int count) {
        data.put(key + ".id", "101");
        data.put(key + ".Damage", Integer.toString(meta));
        data.put(key + ".Count", Integer.toString(count));
    }

    private List<String> lines(boolean multi) {
        return OmniOcularData.lines(sample(multi).attributes(), names);
    }

    @Test
    void nativeSingleUsesSparsePendingSlotsNeverActualInventoryOrDuplicateSave() {
        data.put("isActiveSingleBlock", "true");
        item("outputItems0", 2, 65);
        item("outputRecipeItems1", 2, 3);
        item("outputRecipeItems5", 2, 4);
        item("mOutputItem1", 2, 3);
        data.put("outputRecipeFluid.FluidName", "steam");
        data.put("outputRecipeFluid.Amount", "1250");
        List<String> lines = lines(false);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).contains("local-101-2 §e× 7"));
        assertTrue(lines.get(1).contains("蒸汽 §b1250 mB"));
    }

    @Test
    void nativeControllerUsesIntCountAndLongTotalsEvenIfVanillaByteWrapped() {
        data.put("isActive", "1");
        data.put("outputItemLength", "2");
        item("outputItemStack0", 4, -1);
        item("outputItemStack1", 4, 0);
        data.put("outputItemCount0", "2147483647");
        data.put("outputItemCount1", "256");
        data.put("outputFluidLength", "1");
        data.put("outputFluidCount0", "2000");
        data.put("outputFluidName0", "steam");
        data.put("mOutputItemsLength", "1");
        item("mOutputItem0", 4, 5);
        List<String> lines = lines(true);
        assertEquals(2, lines.size());
        assertTrue(lines.get(0).contains("2147483903"));
        assertTrue(lines.get(1).contains("2000 mB"));
    }

    @Test
    void extendedSaveOnlyHandlesHolesAndKeepsDifferentVariantsSeparate() {
        data.put("mActive", "1");
        data.put("mOutputItemsLength", "5");
        item("mOutputItem0", 1, 3);
        item("mOutputItem2", 3, 3);
        item("mOutputItem3", 3, 1);
        data.put("mOutputItem3.tagged", "1");
        data.put("mOutputFluidsLength", "2");
        data.put("mOutputFluids1.FluidName", "steam");
        data.put("mOutputFluids1.Amount", "2400");
        assertEquals(4, lines(true).size());
        assertTrue(lines(true).get(2).contains("含标签"));
        assertTrue(lines(true).get(3).contains("2400 mB"));
    }

    @Test
    void idleMissingOrConflictingActivityCannotAdvertiseStock() {
        item("mOutputItem0", 2, 3);
        assertTrue(lines(false).isEmpty());
        data.put("mActive", "0");
        assertTrue(lines(false).isEmpty());
        data.put("isActiveSingleBlock", "true");
        assertTrue(lines(false).isEmpty());
    }

    @Test
    void largeOrMalformedReportsAreBoundedAndMarkedPartial() {
        data.put("mActive", "1");
        data.put("outputItemLength", "2147483647");
        item("outputItemStack0", 1, 2);
        data.put("outputItemCount0", "bad");
        item("mOutputItem0", 2, 3);
        assertEquals(1, lines(true).size());
        assertTrue(lines(true).get(0).contains("不完整"));
    }

    @Test
    void invalidSessionInstanceTimeOrModelNeverReusesCachedHud() {
        data.put("mActive", "1");
        TargetTelemetrySnapshot live = sample(false);
        assertTrue(OmniOcular.valid(live, target, 200));
        assertFalse(OmniOcular.valid(live, target(new SessionId("s2"), 1), 200));
        assertFalse(OmniOcular.valid(live, target(session, 2), 200));
        assertFalse(OmniOcular.valid(live, target, 90));
        assertFalse(OmniOcular.valid(live, target, 3_000_000_000L));
        data.put("mID", "124");
        assertFalse(OmniOcular.valid(sample(false), target, 200));
    }

    @Test
    void noSecondProviderWithEitherStandaloneModOrMissingWaila() {
        assertTrue(OmniOcular.useEmbedded(true, false, false));
        assertFalse(OmniOcular.useEmbedded(true, true, false));
        assertFalse(OmniOcular.useEmbedded(true, false, true));
        assertFalse(OmniOcular.useEmbedded(false, false, false));
    }
}
