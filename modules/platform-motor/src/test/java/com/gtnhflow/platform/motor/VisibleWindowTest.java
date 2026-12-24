package com.gtnhflow.platform.motor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.ContainerWindowEvent;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;
import com.gtnhflow.platform.motor.container.WindowLayout;

class VisibleWindowTest {
    private final MotorTestHarness.RecordingDiagnosticsSink sink = new MotorTestHarness.RecordingDiagnosticsSink();
    private final BlockPos3 pos = new BlockPos3(9, 60, 3);
    private final Map<Integer, Integer> pack = new LinkedHashMap<>();
    private final WindowLayout layout;
    private boolean current = true;
    private final WindowObserver observer;

    VisibleWindowTest() {
        for (int i = 0; i < 36; i++) pack.put(i, i + 2);
        layout = new WindowLayout(pos, 38, Collections.singletonMap(5, 1), Collections.singletonMap(6, 0), pack);
        observer = new WindowObserver(new MotorTestHarness.FakeMotorClock(), sink, new WindowLayout.Source() {
            public boolean recognizes(String name) { return "panel".equals(name); }
            public Optional<WindowLayout> inspect(int id, int count) { return Optional.of(layout); }
            public boolean stillCurrent(WindowLayout expected) { return current && expected == layout; }
        });
        observer.reset(new SessionId("a"), new DimensionId(0));
    }

    private Map<String, String> last() { return sink.events.get(sink.events.size() - 1).details(); }

    private void show(long now) {
        observer.display(new ContainerWindowEvent(4, "panel", null, now));
        observer.contentsApplied(4, 38, now + 1);
    }

    @Test
    void mappedWithoutVanillaOpenUsesRealIndicesAndCorrelatesOnlySameSlot() {
        show(1);
        assertEquals("S30_APPLIED", last().get("packet"));
        observer.click(4, 1, 0, 0, (short) 1, 3);
        assertEquals("INPUT", last().get("slotRole"));
        observer.slot(4, 1, 5, 4);
        observer.transaction(4, (short) 1, true, 5);
        assertEquals("true", last().get("slotUpdateBeforeReply"));
        observer.click(4, 0, 0, 0, (short) 2, 6);
        observer.slot(4, 3, 1, 7);
        assertEquals("PLAYER", last().get("slotRole"));
        observer.transaction(4, (short) 2, true, 8);
        assertEquals("OUTPUT", last().get("slotRole"));
        assertEquals("false", last().get("slotUpdateBeforeReply"));
        observer.transaction(4, (short) 2, true, 9);
        assertEquals("false", last().get("matched"));
    }

    @Test
    void ambiguousClickAndReusedWindowNeverConfirmOrder() {
        show(1);
        observer.click(4, 1, 0, 0, (short) 2, 3);
        observer.click(4, 0, 0, 0, (short) 3, 4);
        observer.slot(4, 0, 3, 5);
        observer.transaction(4, (short) 3, true, 6);
        assertFalse(last().containsKey("slotUpdateBeforeReply"));
        show(7);
        observer.transaction(4, (short) 2, true, 9);
        assertEquals("false", last().get("matched"));
        observer.click(4, 0, 0, 0, (short) 3, 10);
        assertEquals("true", last().get("ambiguous"));
    }

    @Test
    void losingIdentityAndMismatchedFullUpdateAreReported() {
        observer.display(new ContainerWindowEvent(4, "panel", null, 1));
        observer.contentsApplied(4, 37, 2);
        assertEquals("WINDOW_LAYOUT_UNAVAILABLE", sink.events.get(0).reasonCode());
        show(3);
        observer.click(4, 0, 0, 0, (short) 1, 5);
        current = false;
        observer.transaction(4, (short) 1, true, 6);
        assertEquals("false", last().get("matched"));
        assertEquals("0", last().get("observationRound"));
    }

    @Test
    void layoutRejectsAliasedOrIncompleteSlots() {
        assertThrows(UnsupportedOperationException.class, () -> layout.inputs().clear());
        pack.put(0, 1);
        assertThrows(IllegalArgumentException.class,
            () -> new WindowLayout(pos, 38, layout.inputs(), layout.outputs(), pack));
        pack.remove(0);
        assertThrows(IllegalArgumentException.class,
            () -> new WindowLayout(pos, 38, layout.inputs(), layout.outputs(), pack));
        assertEquals(36, layout.backpack().size());
        assertTrue(layout.backing().containsKey(5));
    }
}
