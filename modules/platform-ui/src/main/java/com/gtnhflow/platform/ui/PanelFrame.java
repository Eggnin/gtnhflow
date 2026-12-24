package com.gtnhflow.platform.ui;

import java.util.Objects;

import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;

/** Immutable presentation snapshot. Only the explicitly mounted entry may receive input. */
final class PanelFrame {
    final SessionId session;
    final DimensionId dimension;
    final ConsoleSlots.Entry entry;
    final int detailPage;
    final boolean stopped, modal;
    final long generation;
    final UiThemeTokens theme;
    final PanelPreferences layout;
    final boolean day, hud;

    PanelFrame(State state) {
        session = state.session;
        dimension = state.dimension;
        entry = state.entry;
        detailPage = state.detailPage;
        stopped = state.stopped;
        modal = state.modal;
        generation = state.generation;
        theme = state.theme;
        layout = state.layout;
        day = state.day;
        hud = state.hud;
    }

    boolean acceptsItems() {
        return entry != null && session != null && !stopped && !modal && !entry.panel.layout().dropIds().isEmpty();
    }

    boolean sameDropView(PanelFrame other) {
        return acceptsItems() && samePluginView(other) && other.acceptsItems();
    }

    boolean samePluginView(PanelFrame other) {
        return other != null && entry != null && other.entry != null && session != null && session.equals(other.session)
            && Objects.equals(dimension, other.dimension) && !stopped && !other.stopped && !modal && !other.modal
            && generation == other.generation && layout == other.layout && theme.equals(other.theme)
            && detailPage == other.detailPage && entry.sameFrame(other.entry);
    }

    static final class State {
        SessionId session;
        DimensionId dimension;
        ConsoleSlots.Entry entry;
        int detailPage;
        boolean stopped, modal;
        long generation;
        boolean day;
        boolean hud = true;
        UiThemeTokens theme = ConsoleThemes.terminal(day);
        PanelPreferences layout = PanelPreferences.DEFAULT;
    }
}
