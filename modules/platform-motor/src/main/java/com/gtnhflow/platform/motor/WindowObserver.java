package com.gtnhflow.platform.motor;

import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.Map;

import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.internal.hook.WindowItemCounts;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagSeverity;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsSink;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.platform.motor.container.WindowLayout;

/** Wire observations only. Neither an S2D nor a mapped foreground layout creates a controlled session. */
final class WindowObserver {

    private static final int MAX_COUNTS = 90;
    private static final int MAX_PENDING = 64;

    private final MotorClock clock;
    private final DiagnosticsSink sink;
    private final Map<Short, Long> clicks = new LinkedHashMap<>();
    // Wire ids are bytes. A repeated (window, transaction) pair cannot disambiguate a late S32.
    private final BitSet[] seenNumbers = new BitSet[256];
    private SessionId session;
    private DimensionId dimension;
    private long sequence;
    private long round;
    private int activeId;
    private long lastBoundary;
    private int failures;

    private final WindowLayout.Source visible;
    private ContainerWindowEvent candidate;
    private WindowLayout layout;
    private int singleSlot = -1;
    private boolean updateSeen;
    private long updateAt;

    WindowObserver(MotorClock clock, DiagnosticsSink sink, WindowLayout.Source visible) {
        this.clock = clock;
        this.sink = sink;
        this.visible = visible;
    }

    void reset(SessionId session, DimensionId dimension) {
        this.session = session;
        this.dimension = dimension;
        candidate = null;
        layout = null;
        singleSlot = -1;
        activeId = 0;
        round = 0;
        lastBoundary = Long.MIN_VALUE;
        clicks.clear();
        Arrays.fill(seenNumbers, null);
        failures = 0;
    }

    // Some protocols assign a positive server ID before displaying the GUI, without an S2D.
    // Only bind a diagnostic round after the matching full sync has actually been applied.
    void display(ContainerWindowEvent event) {
        if (session == null || visible == null || event == null || event.receivedAtMonotonicNanos() < lastBoundary) return;
        if (layout != null) close(activeId, event.receivedAtMonotonicNanos());
        candidate = null;
        if (event.windowId() <= 0 || event.windowId() > 255) return;
        try {
            if (visible.recognizes(event.containerTypeName())) {
                candidate = event;
                activeId = 0;
                clicks.clear();
                lastBoundary = event.receivedAtMonotonicNanos();
            }
        } catch (RuntimeException | LinkageError unavailable) {
            mappingFailure(event.windowId(), event.receivedAtMonotonicNanos());
        }
    }

    void contentsApplied(int id, int count, long time) {
        if (candidate == null || id != candidate.windowId() || time < lastBoundary) return;
        candidate = null;
        try {
            layout = visible.inspect(id, count).filter(value -> value.count() == count).orElse(null);
        } catch (RuntimeException | LinkageError unavailable) {
            layout = null;
        }
        if (layout == null) {
            mappingFailure(id, time);
            return;
        }
        activeId = id;
        lastBoundary = time;
        round++;
        clicks.clear();
        singleSlot = -1;
        Map<String, String> details = fields("S30_APPLIED", id, true);
        details.put("position", layout.position().toString());
        details.put("slotCount", Integer.toString(count));
        details.put("inputSlots", layout.inputs().toString());
        details.put("outputSlots", layout.outputs().toString());
        details.put("playerSlots", layout.backpack().toString());
        record(time, "WINDOW_LAYOUT_OBSERVED", "已核对前台窗口与完整槽位布局，仅供观察", details);
    }

    private void mappingFailure(int id, long time) {
        record(time, "WINDOW_LAYOUT_UNAVAILABLE", "无法核对前台窗口布局，跳过本轮关联",
            fields("LAYOUT", id, false));
    }

    private boolean stillVisible(long time) {
        if (layout == null) return true;
        if (time < lastBoundary) return false;
        try {
            if (visible.stillCurrent(layout)) return true;
        } catch (RuntimeException | LinkageError unavailable) {
            // The same fail-closed path below records the loss and discards pending observations.
            layout = null;
        }
        mappingFailure(activeId, time);
        close(activeId, time);
        return false;
    }

    void blockUse(BlockPos3 position, int face, long time) {
        if (session == null || position == null || face < 0 || face > 5) {
            return;
        }
        Map<String, String> details = fields("C08", 0, false);
        details.put("x", String.valueOf(position.x()));
        details.put("y", String.valueOf(position.y()));
        details.put("z", String.valueOf(position.z()));
        details.put("face", String.valueOf(face));
        record(time, "BLOCK_USE_OBSERVED", "客户端请求使用方块，未核实窗口目标", details);
    }

    void open(int id, int type, int slots, long time) {
        if (session == null || id <= 0) {
            return;
        }
        boolean current = time >= lastBoundary;
        if (current) {
            candidate = null;
            layout = null;
            singleSlot = -1;
            clicks.clear();
            activeId = id;
            lastBoundary = time;
            round++;
        }
        Map<String, String> details = fields("S2D", id, current);
        details.put("windowType", String.valueOf(type));
        details.put("containerSlots", String.valueOf(slots));
        record(time, "WINDOW_OPEN_OBSERVED", "收到服务端开窗包，未核实窗口目标", details);
    }

    void items(int id, WindowItemCounts counts, long time) {
        if (id <= 0 || id != activeId || counts == null || !stillVisible(time)) {
            return;
        }
        if (layout != null) {
            // A full resync breaks ordering for an outstanding single-slot observation.
            singleSlot = -1;
            if (counts.size() != layout.count()) {
                mappingFailure(id, time);
                close(id, time);
            }
            return;
        }
        int empty = 0;
        int unknown = 0;
        int zero = 0;
        StringBuilder sample = new StringBuilder();
        for (int i = 0; i < counts.size(); i++) {
            int count = counts.countAt(i);
            if (count == WindowItemCounts.EMPTY) {
                empty++;
            } else if (count == WindowItemCounts.UNKNOWN) {
                unknown++;
            } else if (count == 0) {
                zero++;
            }
            if (i < MAX_COUNTS) {
                if (i > 0) {
                    sample.append(',');
                }
                sample.append(count);
            }
        }
        Map<String, String> details = fields("S30", id, time >= lastBoundary);
        details.put("slotCount", String.valueOf(counts.size()));
        details.put("emptySlots", String.valueOf(empty));
        details.put("unknownSlots", String.valueOf(unknown));
        details.put("zeroSlots", String.valueOf(zero));
        details.put("occupiedSlots", String.valueOf(counts.size() - empty - unknown - zero));
        details.put("counts", sample.toString());
        details.put("truncated", String.valueOf(counts.size() > MAX_COUNTS));
        record(time, "WINDOW_ITEMS_OBSERVED", "收到服务端窗口槽位数量同步", details);
    }

    void slot(int id, int index, int count, long time) {
        boolean cursor = id == -1;
        if (activeId == 0 || (!cursor && id != activeId)) {
            return;
        }
        if (!stillVisible(time)) return;
        Map<String, String> details = fields("S2F", id, time >= lastBoundary);
        if (layout != null && !cursor) {
            details.put("slotRole", layout.role(index));
            if (singleSlot >= 0 && index == singleSlot && clicks.size() == 1
                && time >= clicks.values().iterator().next()) {
                updateSeen = true;
                updateAt = time;
            }
        }
        details.put("slotIndex", String.valueOf(index));
        details.put("cursor", String.valueOf(cursor));
        details.put("count", String.valueOf(count));
        record(time, "SLOT_UPDATE_OBSERVED", cursor ? "收到服务端光标同步" : "收到服务端单槽同步", details);
    }

    void click(int id, int index, int button, int mode, short number, long time) {
        if (session == null || id <= 0) {
            return;
        }
        boolean current = id == activeId && time >= lastBoundary && stillVisible(time);
        Map<String, String> details = fields("C0E", id, current);
        if (current && layout != null) {
            details.put("slotRole", layout.role(index));
            singleSlot = clicks.isEmpty() && index >= 0 && index < layout.count() ? index : -1;
            updateSeen = false;
        }
        if (id < seenNumbers.length) {
            if (seenNumbers[id] == null) {
                seenNumbers[id] = new BitSet();
            }
            int key = Short.toUnsignedInt(number);
            if (seenNumbers[id].get(key)) {
                details.put("ambiguous", "true");
                if (id == activeId) {
                    clicks.remove(number);
                }
            } else if (current) {
                clicks.put(number, time);
            }
            seenNumbers[id].set(key);
            if (clicks.size() > MAX_PENDING) {
                short oldest = clicks.keySet().iterator().next();
                clicks.remove(oldest);
                details.put("expiredActionNumber", String.valueOf(oldest));
            }
        }
        details.put("slotIndex", String.valueOf(index));
        details.put("button", String.valueOf(button));
        details.put("mode", String.valueOf(mode));
        details.put("actionNumber", String.valueOf(number));
        record(time, "WINDOW_CLICK_OBSERVED", "客户端请求点击窗口槽位", details);
    }

    void transaction(int id, short number, boolean accepted, long time) {
        if (session == null || id <= 0) {
            return;
        }
        boolean current = id == activeId && time >= lastBoundary && stillVisible(time);
        Long sent = current ? clicks.get(number) : null;
        boolean matched = sent != null && time >= sent;
        if (matched) {
            clicks.remove(number);
        }
        Map<String, String> details = fields("S32", id, current);
        if (layout != null && matched && singleSlot >= 0 && clicks.isEmpty()) {
            details.put("slotRole", layout.role(singleSlot));
            details.put("slotIndex", Integer.toString(singleSlot));
            details.put("slotUpdateBeforeReply", Boolean.toString(updateSeen && updateAt <= time));
            singleSlot = -1;
        }
        details.put("actionNumber", String.valueOf(number));
        details.put("accepted", String.valueOf(accepted));
        details.put("matched", String.valueOf(matched));
        record(time, "TRANSACTION_OBSERVED", "收到服务端交易回执，仅比对本轮点击编号", details);
    }

    void close(int id, long time) {
        if (session == null || id <= 0) {
            return;
        }
        boolean current = id == activeId && time >= lastBoundary;
        if (candidate != null && id == candidate.windowId() && time >= lastBoundary) candidate = null;
        if (current) {
            layout = null;
            singleSlot = -1;
            activeId = 0;
            lastBoundary = time;
            clicks.clear();
        }
        record(time, "WINDOW_CLOSE_OBSERVED", "观察到关窗", fields("CLOSE", id, current));
    }

    private Map<String, String> fields(String packet, int id, boolean current) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("packet", packet);
        details.put("observationRound", String.valueOf(current ? round : 0));
        if (id != 0) {
            details.put("windowId", String.valueOf(id));
        }
        return details;
    }

    private void record(long time, String reason, String message, Map<String, String> details) {
        if (sink == null) {
            return;
        }
        try {
            if (failures > 0) {
                details.put("priorObservationFailures", String.valueOf(failures));
            }
            sink.record(DiagnosticsEvent.builder("motor-observation-" + ++sequence, "platform-motor",
                DiagCategory.CONTAINER_OP, DiagSeverity.INFO)
                .sequenceNumber(sequence)
                .sessionId(session)
                .dimensionId(dimension)
                .epochMillis(clock.epochMillis())
                .clientTick(clock.clientTick())
                .monotonicNanos(time)
                .reasonCode(reason)
                .message(message)
                .details(details)
                .build());
            failures = 0;
        } catch (RuntimeException | LinkageError failure) {
            // Preserve packet processing and indicate the gap on the next successful observation.
            failures++;
        }
    }
}
