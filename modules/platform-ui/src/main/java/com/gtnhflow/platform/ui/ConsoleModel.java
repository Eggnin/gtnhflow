package com.gtnhflow.platform.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsHealthSnapshot;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.perception.ContainerInventorySnapshot;
import com.gtnhflow.api.publicapi.perception.SparseTopologySnapshot;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.ui.UiThemeTokens;

/** One published frame. Missing world evidence is null. No service or callback reaches the renderer. */
public final class ConsoleModel {

    public enum Page {
        OVERVIEW, STORAGE, TASKS, DEVICES, RESTRICTIONS, DIAGNOSTICS, SETTINGS, PLUGINS;

        /** The former nearby-target entry now opens the device list. */
        @Deprecated public static final Page MAP = DEVICES;
    }

    public static final int RADIUS = 6;
    public final Page page;
    public final SessionId session;
    public final DimensionId dimension;
    public final BlockPos3 player;
    public final SparseTopologySnapshot topology;
    public final DiagnosticsHealthSnapshot health;
    public final boolean stopped;
    public final List<TaskSnapshot> tasks;
    public final List<UnresolvedRestriction> restrictions;
    public final List<ConsoleSlots.Entry> entries;
    public final int index;
    public final int detailPage;
    final List<ContainerInventorySnapshot> inventories;
    final List<BlockPos3> devices;
    public final int dx;
    public final int dy;
    public final int dz;
    public final long tick;
    public final String confirm;
    final long confirmVersion;
    final long slotsVersion;
    final long screenVersion;
    public final String message;
    public final UiThemeTokens theme;
    public final boolean hudEnabled;
    final PanelPreferences layout;

    ConsoleModel(State state) {
        page = state.page;
        session = state.session;
        dimension = state.dimension;
        player = state.player;
        topology = state.topology;
        health = state.health;
        stopped = state.stopped;
        tasks = copy(state.tasks);
        restrictions = copy(state.restrictions);
        entries = copy(state.entries);
        index = state.index;
        detailPage = state.detailPage;
        inventories = copy(state.inventories);
        devices = copy(state.devices);
        dx = state.dx;
        dy = state.dy;
        dz = state.dz;
        tick = state.tick;
        confirm = state.confirm;
        confirmVersion = state.confirmVersion;
        slotsVersion = state.slotsVersion;
        screenVersion = state.screenVersion;
        message = state.message;
        theme = state.theme;
        hudEnabled = state.hudEnabled;
        layout = state.layout;
    }

    boolean acceptsItems() {
        return page == Page.PLUGINS && index < entries.size() && session != null && !stopped && confirm.isEmpty()
            && !entries.get(index).panel.layout().dropIds().isEmpty();
    }

    boolean sameDropView(ConsoleModel other) {
        return acceptsItems() && samePluginView(other) && other.acceptsItems();
    }

    boolean samePluginView(ConsoleModel other) {
        return other != null && page == Page.PLUGINS && other.page == page && index < entries.size()
            && session != null && session.equals(other.session) && !stopped && !other.stopped
            && confirm.isEmpty() && other.confirm.isEmpty()
            && java.util.Objects.equals(dimension, other.dimension) && screenVersion == other.screenVersion
            && slotsVersion == other.slotsVersion && confirmVersion == other.confirmVersion
            && layout == other.layout && theme.equals(other.theme) && index == other.index
            && detailPage == other.detailPage && entries.size() == other.entries.size()
            && entries.get(index).sameFrame(other.entries.get(index));
    }

    private static <T> List<T> copy(List<T> values) {
        return values.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(values));
    }

    /** Main-thread working copy owned by FlowConsole. */
    static final class State {
        Page page = Page.OVERVIEW;
        SessionId session;
        DimensionId dimension;
        BlockPos3 player;
        SparseTopologySnapshot topology;
        DiagnosticsHealthSnapshot health;
        boolean stopped;
        List<TaskSnapshot> tasks = Collections.emptyList();
        List<UnresolvedRestriction> restrictions = Collections.emptyList();
        List<ConsoleSlots.Entry> entries = Collections.emptyList();
        int index;
        int detailPage;
        List<ContainerInventorySnapshot> inventories = Collections.emptyList();
        List<BlockPos3> devices = Collections.emptyList();
        int dx;
        int dy;
        int dz;
        long tick;
        String confirm = "";
        long confirmVersion;
        long slotsVersion;
        long screenVersion;
        String message = "";
        UiThemeTokens theme = ConsoleThemes.byId("alloy");
        PanelPreferences layout = PanelPreferences.DEFAULT;
        boolean hudEnabled;

        int size() {
            switch (page) {
                case STORAGE: return inventories.size();
                case DEVICES: return devices.size();
                case TASKS: return tasks.size();
                case RESTRICTIONS: return restrictions.size();
                case PLUGINS: return entries.size();
                default: return 0;
            }
        }
    }
}
