package com.gtnhflow.api.publicapi.model;

/** Local selection and the first empty slot. No item movement or authority is implied. */
public final class HotbarState {
    private final int selected;
    private final int empty;

    public HotbarState(int selected, int empty) {
        if (selected < 0 || selected > 8 || empty < -1 || empty > 8) throw new IllegalArgumentException("快捷栏格号无效");
        this.selected = selected;
        this.empty = empty;
    }

    public int selected() { return selected; }

    /** Current slot if already empty, another empty slot, or -1 if full. */
    public int empty() { return empty; }
}
