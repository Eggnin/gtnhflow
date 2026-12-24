package com.gtnhflow.bootstrap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Optional;

import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.WorldKey;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.platform.diagnostics.BlackBoxDiagnosticsSink;
import com.gtnhflow.platform.diagnostics.DiagnosticsConfig;
import com.gtnhflow.platform.diagnostics.DiagnosticsHealthListener;
import com.gtnhflow.platform.diagnostics.NioDiagnosticsFileSystem;
import com.gtnhflow.platform.mixins.WailaTelemetryExtractor;
import com.gtnhflow.platform.perception.PhysicalBlockInfo;

import cpw.mods.fml.common.Mod;

class EmbeddedTelemetryTest {

    private long now = 10_000_000_000L;

    @Test
    void standaloneModIsNotRequiredAndPredictionsNeverCreateStockOrActions(@TempDir Path directory) {
        assertFalse(
            GtnhFlowMod.class.getAnnotation(Mod.class)
                .dependencies()
                .contains("OmniOcular"));
        DimensionId dim = new DimensionId(0);
        BlockPos3 pos = SimulatedClient.CHEST;
        SimulatedClient game = new SimulatedClient() {

            @Override
            public Optional<PhysicalBlockInfo> inspectBlock(DimensionId dimension, BlockPos3 block) {
                if (!pos.equals(block)) return Optional.empty();
                return Optional.of(
                    PhysicalBlockInfo.builder(pos)
                        .category(PhysicalBlockInfo.ContainerCategory.GT_SINGLEBLOCK)
                        .tileTypeId("BaseMetaTileEntity")
                        .componentId(27)
                        .instanceToken(instance)
                        .build());
            }
        };
        ClientPlatform.Clock clock = new ClientPlatform.Clock(() -> now);
        try (BlackBoxDiagnosticsSink diagnostics = new BlackBoxDiagnosticsSink(
            DiagnosticsConfig.defaults(directory),
            new NioDiagnosticsFileSystem(),
            clock,
            DiagnosticsHealthListener.noop())) {
            ClientPlatform platform = new ClientPlatform(clock, game, game, diagnostics);
            platform.join(new WorldKey(WorldKey.Mode.SINGLEPLAYER, "demo", "player"), dim, "test");
            try {
                now += 3_000_000_000L;
                platform.tick();
                TargetRef target = platform.perception.resolveTarget(dim, pos, null)
                    .get();
                NBTTagCompound packet = new NBTTagCompound();
                packet.setString("WailaID", "BaseMetaTileEntity");
                packet.setInteger("WailaX", pos.x());
                packet.setInteger("WailaY", pos.y());
                packet.setInteger("WailaZ", pos.z());
                packet.setBoolean("isActiveSingleBlock", true);
                NBTTagCompound item = new NBTTagCompound();
                item.setShort("id", (short) 77);
                item.setShort("Damage", (short) 9);
                item.setInteger("Count", 1024);
                packet.setTag("outputRecipeItems0", item);
                packet.setTag("mOutputItem0", item);
                assertFalse(WailaTelemetryExtractor.shouldSuppressHudUpdate(packet, now));
                item.setInteger("Count", 1);
                platform.tick();
                TargetTelemetrySnapshot live = platform.diagnosticPerception.latestTelemetry(target)
                    .get();
                assertEquals(
                    "1",
                    live.attributes()
                        .get("preview.size")
                        .value()
                        .get());
                assertEquals(
                    "1024",
                    live.attributes()
                        .get("preview.0.count")
                        .value()
                        .get());
                assertTrue(
                    platform.diagnosticPerception.knownInventories(dim)
                        .isEmpty());
                now += 50_000_000L;
                packet.setBoolean("isActiveSingleBlock", false);
                WailaTelemetryExtractor.shouldSuppressHudUpdate(packet, now);
                platform.tick();
                assertFalse(
                    platform.diagnosticPerception.latestTelemetry(target)
                        .get()
                        .attributes()
                        .containsKey("preview.size"));
                assertTrue(
                    platform.runtime.taskKernel()
                        .activeTasks()
                        .isEmpty());
                assertEquals(0, game.opens);
                assertTrue(game.clicks.isEmpty());
            } finally {
                platform.leave("test");
            }
        }
    }
}
