package com.gtnhflow.platform.ui;

import com.gtnhflow.platform.ui.adapter.layout.FlexDistribution;

/** Resolves one axis in scaled pixels. The caller chooses the compact layout if minima cannot fit. */
final class PanelFlex {
    static final class Track {
        final int basis, min, max, grow, shrink;

        Track(int basis, int min, int max, int grow, int shrink) {
            if (min < 0 || max < min || basis < 0 || grow < 0 || shrink < 0) {
                throw new IllegalArgumentException("Invalid track constraints");
            }
            this.basis = Math.max(min, Math.min(max, basis));
            this.min = min;
            this.max = max;
            this.grow = grow;
            this.shrink = shrink;
        }

        static Track fixed(int pixels) { return new Track(pixels, pixels, pixels, 0, 0); }
        static Track fill(int min) { return new Track(min, min, Integer.MAX_VALUE, 1, 1); }
    }

    private PanelFlex() {}

    static PanelRect[] columns(PanelRect area, int gap, Track... tracks) {
        return arrange(area, gap, true, tracks);
    }

    static PanelRect[] rows(PanelRect area, int gap, Track... tracks) {
        return arrange(area, gap, false, tracks);
    }

    private static PanelRect[] arrange(PanelRect area, int gap, boolean horizontal, Track[] tracks) {
        if (gap < 0 || tracks.length == 0) throw new IllegalArgumentException("Invalid track group");
        int length = horizontal ? area.w : area.h;
        long available = length - (long) gap * (tracks.length - 1);
        long required = 0, preferred = 0;
        double[] sizes = new double[tracks.length];
        for (int i = 0; i < tracks.length; i++) {
            Track t = tracks[i];
            required += t.shrink == 0 ? t.basis : t.min;
            preferred += t.basis;
            sizes[i] = t.basis;
        }
        if (available < required) throw new IllegalArgumentException("Track minima exceed available extent");
        if (available != preferred) {
            boolean growing = available > preferred;
            double[] limits = new double[tracks.length], weights = new double[tracks.length];
            for (int i = 0; i < tracks.length; i++) {
                limits[i] = growing ? tracks[i].max : tracks[i].min;
                weights[i] = growing ? tracks[i].grow : tracks[i].shrink;
            }
            if (growing) FlexDistribution.growToFill(sizes, limits, weights, available - preferred);
            else FlexDistribution.shrinkToFit(sizes, limits, weights, preferred - available);
        }
        // Round shared edges instead of individual widths so adjacent panels cannot drift apart.
        PanelRect[] result = new PanelRect[tracks.length];
        double edge = 0;
        for (int i = 0; i < tracks.length; i++) {
            int start = (int) Math.round(edge);
            edge += sizes[i];
            int extent = (int) Math.round(edge) - start;
            result[i] = horizontal ? area.after(start).left(extent) : area.below(start).top(extent);
            edge += gap;
        }
        return result;
    }
}
