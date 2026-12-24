package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import com.gtnhflow.api.publicapi.model.ItemKey;

/** A frame becomes interactive only after the entire draw succeeds. */
final class PanelInput {
    static final class Drop {
        final String target;
        final ItemKey item;

        private Drop(String target, ItemKey item) {
            this.target = target;
            this.item = item;
        }
    }

    private final List<PanelWidgets.Target> targets = new ArrayList<>();
    private ConsoleModel drawn;

    List<PanelWidgets.Target> begin() {
        drawn = null;
        targets.clear();
        return targets;
    }

    void publish(ConsoleModel model) { drawn = model; }

    private PanelWidgets.Target top(int x, int y) {
        if (drawn != null) {
            for (int i = targets.size() - 1; i >= 0; i--) {
                PanelWidgets.Target target = targets.get(i);
                if (target.bounds.contains(x, y)) return target;
            }
        }
        return null;
    }

    boolean acceptsDrops() {
        if (drawn == null || !drawn.acceptsItems()) return false;
        for (PanelWidgets.Target target : targets) if (target.dropId != null) return true;
        return false;
    }

    String click(int x, int y) {
        PanelWidgets.Target target = top(x, y);
        return target == null ? null : target.action;
    }

    Optional<Drop> drop(ConsoleModel current, int x, int y, Supplier<Optional<ItemKey>> source) {
        if (drawn == null || current != drawn || drawn.stopped || !drawn.confirm.isEmpty() || drawn.session == null) {
            return Optional.empty();
        }
        PanelWidgets.Target target = top(x, y);
        if (target == null || target.dropId == null) return Optional.empty();
        Optional<ItemKey> item = source.get();
        if (current != drawn || !item.isPresent()) return Optional.empty();
        drawn = null;
        return Optional.of(new Drop(target.dropId, item.get()));
    }
}
