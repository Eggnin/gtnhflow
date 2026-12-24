package com.gtnhflow.platform.ui;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.action.UnresolvedRestriction;
import com.gtnhflow.api.publicapi.gate.GateCheck;
import com.gtnhflow.api.publicapi.gate.GateDecision;
import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.ResourceKey;
import com.gtnhflow.api.publicapi.id.TargetRef;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.api.publicapi.model.ItemKey;
import com.gtnhflow.api.publicapi.task.FlowTask;
import com.gtnhflow.api.publicapi.task.TaskKernel;
import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.api.publicapi.task.TaskState;
import com.gtnhflow.api.publicapi.ui.UiItemDrop;
import com.gtnhflow.platform.ui.adapter.ViewerSource;

class DeskHarness implements TaskKernel, PanelCanvas, ViewerSource {
    final TestUiServices service = new TestUiServices();
    final UiHost host = service.host();
    final List<TaskSnapshot> tasks = new ArrayList<>();
    final List<TargetRef> devices = new ArrayList<>();
    final List<UnresolvedRestriction> restrictions = new ArrayList<>();
    int pauses, resumes, cancels, clears;
    final PlayerCommands commands = new PlayerCommands(this, () -> pauses++, () -> pauses++, () -> devices,
        target -> false, target -> true, devices::remove, new File("logs"));
    final Map<String, int[]> text = new LinkedHashMap<>();
    int w = 640, h = 360;
    Desk desk;
    PanelSurface surface;

    void open() {
        desk = new Desk(host, commands);
        desk.open(false, null, null);
        surface = new PanelSurface(host, this, desk);
        draw();
    }

    void draw() {
        text.clear();
        surface.draw(this, w, h, -1, -1);
    }

    void click(String title) {
        int[] point = text.get(title);
        if (point == null) throw new AssertionError("Missing " + title + ": " + text.keySet());
        surface.press(point[0], point[1], 0, false);
        surface.release(point[0], point[1], 0);
    }

    TaskSnapshot task(TaskState state, long generation) {
        return new TaskSnapshot(new TaskId("a"), new TaskGeneration(generation), "alpha", state,
            "检查设备状态", null, null, generation);
    }

    TargetRef target(int version) {
        DimensionId dim = new DimensionId(0);
        return new TargetRef(host.model().session, dim, new BlockPos3(12, 64, 10), null, version,
            new ResourceKey("block", dim, "source"));
    }

    UnresolvedRestriction restriction(int number) {
        TargetRef ref = target(1);
        return new UnresolvedRestriction(ref.resourceKey(), new TaskId("a"), new ActionId("action-" + number),
            "UNKNOWN", "槽位余量 48", "回复超时，余量未知", ref.dimensionId(), ref.position(), number);
    }

    public List<TaskSnapshot> activeTasks() { return Collections.unmodifiableList(new ArrayList<>(tasks)); }
    public List<UnresolvedRestriction> unresolvedRestrictions() {
        return Collections.unmodifiableList(new ArrayList<>(restrictions));
    }
    public Optional<TaskSnapshot> taskSnapshot(TaskId id) { return Optional.empty(); }
    public void pauseTask(TaskId id, String reason) { pauses++; }
    public void resumeTask(TaskId id) { resumes++; }
    public void cancelTask(TaskId id, String reason) { cancels++; }
    public void triggerEmergencyStop(String reason) { service.stopped = true; }
    public boolean isEmergencyStopped() { return service.stopped; }
    public boolean resetEmergencyStop(String note) { service.stopped = false; return true; }
    public boolean reconcileAndClearRestriction(ResourceKey resource, String note) {
        clears++;
        return restrictions.removeIf(row -> row.resourceKey().equals(resource));
    }
    public TaskSnapshot submitTask(FlowTask task) { throw new AssertionError("No physical actions from the shell"); }
    public GateDecision previewGates(ActionRequest request, List<GateCheck> checks) { throw new AssertionError(); }
    public int size(UiItemDrop.Source side) { return 0; }
    public Optional<ItemKey> read(UiItemDrop.Source side, int index) { return Optional.empty(); }
    public Optional<ItemKey> draw(UiItemDrop.Source side, int index, int x, int y, ItemKey old) {
        throw new AssertionError();
    }
    public void fill(int x, int y, int width, int height, int argb) {}
    public int width(String value) {
        int pixels = 0;
        for (int i = 0; i < value.length(); i++) pixels += value.charAt(i) > 255 ? 9 : 6;
        return pixels;
    }
    public int lineHeight() { return 9; }
    public void text(String value, int x, int y, int argb) {
        if (x < 0 || x + width(value) > w || y < 0 || y + lineHeight() > h) {
            throw new AssertionError("Text outside viewport " + value);
        }
        text.put(value, new int[] { x + width(value) / 2, y + 4 });
    }
}
