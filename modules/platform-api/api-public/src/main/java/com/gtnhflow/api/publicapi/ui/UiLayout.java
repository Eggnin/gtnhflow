package com.gtnhflow.api.publicapi.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** A responsive grid or ordered forest. The host owns pixel bounds, clipping and hit testing. */
public final class UiLayout {
    public enum Direction { DOWN, RIGHT }

    private static final UiLayout EMPTY = grid(1, Collections.emptyList());

    private final List<UiCell> cells;
    private final Set<String> dropIds;
    private final int columns;
    private final int[] parents;
    private final Direction direction;

    private UiLayout(List<UiCell> source, int columns, int[] parentIndices, Direction direction) {
        List<UiCell> copy = new ArrayList<>(source);
        Set<String> ids = new LinkedHashSet<>();
        for (UiCell cell : copy) {
            String id = Objects.requireNonNull(cell, "cell").dropId().orElse(null);
            if (id != null && !ids.add(id)) throw new IllegalArgumentException("Duplicate drop ID");
        }
        this.cells = Collections.unmodifiableList(copy);
        this.dropIds = Collections.unmodifiableSet(ids);
        this.columns = columns;
        this.direction = direction;
        this.parents = parentIndices.clone();
        if (direction != null) {
            if (parents.length != cells.size()) throw new IllegalArgumentException("Expected one parent per cell");
            for (int i = 0; i < parents.length; i++) {
                if (parents[i] < -1 || parents[i] >= i) throw new IllegalArgumentException("Invalid parent at " + i);
            }
        }
    }

    public static UiLayout empty() { return EMPTY; }

    /** A single column is a vertical list. The host can reduce the column count on narrow displays. */
    public static UiLayout grid(int columns, List<UiCell> cells) {
        if (columns <= 0) throw new IllegalArgumentException("Expected a positive column count");
        return new UiLayout(cells, columns, new int[0], null);
    }

    /** Parent -1 starts a root. All other parents must precede their children. */
    public static UiLayout tree(Direction direction, List<UiCell> cells, int... parents) {
        return new UiLayout(cells, 1, parents, Objects.requireNonNull(direction, "direction"));
    }

    public List<UiCell> cells() { return cells; }
    public Set<String> dropIds() { return dropIds; }
    public int columns() { return columns; }
    public boolean isTree() { return direction != null; }
    public Direction direction() {
        if (!isTree()) throw new IllegalStateException("Grid has no tree direction");
        return direction;
    }
    public int[] parents() { return parents.clone(); }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof UiLayout)) return false;
        UiLayout other = (UiLayout) obj;
        return direction == other.direction && columns == other.columns
            && cells.equals(other.cells) && Arrays.equals(parents, other.parents);
    }

    @Override
    public int hashCode() { return Objects.hash(cells, columns, direction, Arrays.hashCode(parents)); }
}
