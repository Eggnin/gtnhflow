package com.gtnhflow.platform.perception.adapter.omniocular;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.EvidenceValue;
import com.gtnhflow.api.publicapi.model.SnapshotStamp;
import com.gtnhflow.api.publicapi.model.TelemetrySource;
import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.api.publicapi.perception.WorldPerception;
import com.gtnhflow.platform.perception.PerceptionClock;

import cpw.mods.fml.common.Loader;

/** Client-only facade. No provider classes are linked unless the WAILA bridge is actually needed. */
public final class OmniOcular {

    private final Thread clientThread = Thread.currentThread();
    private final WorldPerception perception;
    private final PerceptionClock clock;
    private final Consumer<String> warning;
    private TargetTelemetrySnapshot cached;
    private List<String> lines = Collections.emptyList();
    private boolean disabled;

    OmniOcular(WorldPerception perception, PerceptionClock clock, Consumer<String> warning) {
        this.perception = perception;
        this.clock = clock;
        this.warning = warning;
    }

    public static void install(WorldPerception perception, PerceptionClock clock, Consumer<String> warning) {
        try {
            if (!useEmbedded(Loader.isModLoaded("Waila"), Loader.isModLoaded("OmniOcularUnofficial"),
                Loader.isModLoaded("OmniOcular"))) return;
            TileEntityHandler.register(new OmniOcular(perception, clock, warning));
        } catch (LinkageError | RuntimeException error) {
            warning.accept("无法注册预计产出显示 " + error.getClass().getSimpleName());
        }
    }

    static boolean useEmbedded(boolean waila, boolean unofficial, boolean original) {
        return waila && !unofficial && !original;
    }

    boolean canRead() {
        return !disabled && Thread.currentThread() == clientThread;
    }

    void disable(Throwable error) {
        disabled = true;
        cached = null;
        lines = Collections.emptyList();
        warning.accept("预计产出显示已停用 " + error.getClass().getSimpleName());
    }

    List<String> preview(DimensionId dimension, BlockPos3 position, OmniOcularData.Names names) {
        if (!canRead() || !dimension.equals(perception.currentDimensionId())) return Collections.emptyList();
        Optional<TargetRef> current = perception.resolveTarget(dimension, position, null);
        if (!current.isPresent() || !"machine".equals(current.get().resourceKey().namespace())) return Collections.emptyList();
        TargetTelemetrySnapshot sample = perception.latestTelemetry(current.get()).orElse(null);
        if (sample == null || !valid(sample, current.get(), clock.monotonicNanos())) return Collections.emptyList();
        if (sample != cached) {
            lines = OmniOcularData.lines(sample.attributes(), names);
            cached = sample;
        }
        return lines;
    }

    static boolean valid(TargetTelemetrySnapshot sample, TargetRef current, long now) {
        SnapshotStamp stamp = sample.stamp();
        EvidenceValue<String> id = sample.attributes().get("metaTileId");
        return sample.targetRef().equals(current) && stamp.sessionId().equals(current.sessionId())
            && stamp.dimensionId().equals(current.dimensionId()) && stamp.telemetrySource() == TelemetrySource.WAILA_TELEMETRY
            && now >= stamp.capturedAtMonotonicNanos() && now - stamp.capturedAtMonotonicNanos() >= 0
            && stamp.freshnessMs(now) <= 2000 && positive(sample.chunkLoaded()) && positive(sample.targetPresent())
            && positive(sample.active()) && (id == null || id.isKnown());
    }

    private static boolean positive(EvidenceValue<Boolean> field) {
        return field.isKnown() && field.value().get();
    }
}
