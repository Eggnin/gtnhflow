package com.gtnhflow.feature.crafting.core.singleblock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Backing inventory indices. A live window mapping is still required before use. */
public final class SolidSlots {

    public final List<Integer> inputs;
    public final int output;

    public SolidSlots(int start, int count, int output, int circuit, int special) {
        if (start < 0 || count < 1 || count > 36 || output < 0 || output == circuit || output == special) {
            throw new IllegalArgumentException("无法确认物品槽位布局");
        }
        List<Integer> indices = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int index = Math.addExact(start, i);
            if (index == circuit || index == special || index == output) throw new IllegalArgumentException("物品槽位重叠");
            indices.add(index);
        }
        this.inputs = Collections.unmodifiableList(indices);
        this.output = output;
    }
}
