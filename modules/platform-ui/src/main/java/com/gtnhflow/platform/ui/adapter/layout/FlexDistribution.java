package com.gtnhflow.platform.ui.adapter.layout;

/*
 * SPDX-License-Identifier: LGPL-2.1-only
 * Extracted from Tower of Sighs / ApricityUI, Flex.java, commit 69f7225747ae.
 * GTNH Flow, 2026-12-24: isolate the two array solvers and expose them without DOM dependencies.
 * See META-INF/gtnhflow/ui/NOTICE.txt for the source and license.
 */
public final class FlexDistribution {
    private FlexDistribution() {}

    public static void growToFill(double[] assigned, double[] maxMainSizes, double[] growFactors, double freeSpace) {
        if (assigned == null || maxMainSizes == null || growFactors == null || freeSpace <= 0) return;
        boolean[] frozen = new boolean[assigned.length];
        double remainingFree = freeSpace;

        while (remainingFree > 0.01d) {
            double totalGrow = 0;
            for (int i = 0; i < assigned.length; i++) {
                if (frozen[i] || growFactors[i] <= 0) continue;
                if (assigned[i] >= maxMainSizes[i]) {
                    frozen[i] = true;
                    continue;
                }
                totalGrow += growFactors[i];
            }

            if (totalGrow <= 0) {
                break;
            }

            double consumed = 0;
            for (int i = 0; i < assigned.length; i++) {
                if (frozen[i] || growFactors[i] <= 0) continue;
                double room = maxMainSizes[i] - assigned[i];
                if (room <= 0) {
                    frozen[i] = true;
                    continue;
                }

                double share = remainingFree * (growFactors[i] / totalGrow);
                if (share >= room) {
                    assigned[i] = maxMainSizes[i];
                    consumed += room;
                    frozen[i] = true;
                } else {
                    assigned[i] += share;
                    consumed += share;
                }
            }

            if (consumed <= 0.01d) {
                break;
            }
            remainingFree -= consumed;
        }
    }

    public static void shrinkToFit(double[] assigned, double[] minMainSizes, double[] shrinkFactors, double deficit) {
        if (assigned == null || minMainSizes == null || shrinkFactors == null || deficit <= 0) return;
        boolean[] frozen = new boolean[assigned.length];
        double remainingDeficit = deficit;

        while (remainingDeficit > 0.01d) {
            double totalWeight = 0;
            for (int i = 0; i < assigned.length; i++) {
                if (frozen[i]) continue;
                double availableShrink = Math.max(0, assigned[i] - minMainSizes[i]);
                if (availableShrink <= 0 || shrinkFactors[i] <= 0) {
                    frozen[i] = true;
                    continue;
                }
                totalWeight += shrinkFactors[i] * Math.max(0, assigned[i]);
            }

            if (totalWeight <= 0) {
                break;
            }

            double consumed = 0;
            for (int i = 0; i < assigned.length; i++) {
                if (frozen[i]) continue;
                double availableShrink = Math.max(0, assigned[i] - minMainSizes[i]);
                if (availableShrink <= 0 || shrinkFactors[i] <= 0) {
                    frozen[i] = true;
                    continue;
                }

                double weight = shrinkFactors[i] * Math.max(0, assigned[i]);
                double cut = remainingDeficit * (weight / totalWeight);
                if (cut >= availableShrink) {
                    assigned[i] = minMainSizes[i];
                    consumed += availableShrink;
                    frozen[i] = true;
                } else {
                    assigned[i] -= cut;
                    consumed += cut;
                }
            }

            if (consumed <= 0.01d) {
                break;
            }
            remainingDeficit -= consumed;
        }
    }
}
