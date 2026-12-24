package com.gtnhflow.platform.motor;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.internal.hook.WindowItemCounts;
import com.gtnhflow.api.publicapi.diagnostics.DiagCategory;
import com.gtnhflow.api.publicapi.diagnostics.DiagnosticsEvent;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;

final class WindowObserverTest {

    private final MotorTestHarness.FakeMotorClock clock = new MotorTestHarness.FakeMotorClock();
    private final MotorTestHarness.FakeMotorPlayerController player =
        new MotorTestHarness.FakeMotorPlayerController(new MotorTestHarness.GridWorldTopology());
    private final MotorTestHarness.RecordingDiagnosticsSink sink = new MotorTestHarness.RecordingDiagnosticsSink();
    private final MotorTestHarness.RecordingMotorReportListener listener = new MotorTestHarness.RecordingMotorReportListener();
    private final PlatformMotorService motor = new PlatformMotorService(clock, player, sink, null, Collections.emptyList());
    private final SessionId session = new SessionId("first");

    WindowObserverTest() {
        motor.setReportListener(listener);
        motor.onSessionStarted(session, new DimensionId(-1), clock.epochMillis());
    }

    private Map<String, String> last() {
        List<DiagnosticsEvent> events = observations();
        return events.get(events.size() - 1).details();
    }

    private List<DiagnosticsEvent> observations() {
        return sink.events.stream().filter(e -> e.details().containsKey("packet")).collect(Collectors.toList());
    }

    @Test
    void tracesOnlyFactsWithoutOwningWindowOrReportingAnAction() {
        clock.advanceTicks(4);
        motor.onBlockUseObserved(new BlockPos3(-2, 65, 5), 4, 10);
        assertEquals("-2", last().get("x"));
        assertFalse(last().containsKey("windowId"));
        motor.onWindowIdObserved(7, 0, 27, 11);
        assertFalse(last().containsKey("x"));
        assertEquals("27", last().get("containerSlots"));
        motor.onWindowItemsObserved(7, new WindowItemCounts(new int[] { -1, -2, 0, 16 }), 12);
        assertEquals("-1,-2,0,16", last().get("counts"));
        assertEquals("1", last().get("occupiedSlots"));
        assertEquals("1", last().get("zeroSlots"));
        assertEquals("1", last().get("unknownSlots"));
        assertEquals("1", last().get("emptySlots"));
        motor.onWindowClickObserved(7, 3, 0, 1, (short) -8, 13);
        assertEquals("3", last().get("slotIndex"));
        motor.onTransactionConfirmed(7, (short) -8, true, 14);
        assertEquals("true", last().get("matched"));
        assertEquals("true", last().get("accepted"));
        motor.onSlotUpdateObserved(-1, -1, 16, 15);
        assertEquals("true", last().get("cursor"));
        assertEquals("16", last().get("count"));
        motor.onSlotUpdateObserved(7, 3, -1, 16);
        assertEquals("false", last().get("cursor"));
        motor.onWindowClosed(7, 17);
        assertEquals(Arrays.asList("C08", "S2D", "S30", "C0E", "S32", "S2F", "S2F", "CLOSE"),
            observations().stream().map(e -> e.details().get("packet")).collect(Collectors.toList()));
        long time = 10;
        for (DiagnosticsEvent event : observations()) {
            assertEquals(session, event.sessionId().get());
            assertEquals(new DimensionId(-1), event.dimensionId().get());
            assertEquals(DiagCategory.CONTAINER_OP, event.category());
            assertEquals(clock.clientTick(), event.clientTick());
            assertEquals(clock.epochMillis(), event.epochMillis());
            assertEquals(time++, event.monotonicNanos());
            assertFalse(event.actionId().isPresent());
        }
        assertFalse(motor.activeContainerSession().isPresent());
        assertTrue(listener.atomicReports.isEmpty());
        assertEquals(0, player.windowClickCount + player.openRightClickCount + player.closeWindowCount);
    }

    @Test
    void onlyMatchesAnUnconsumedRequestInThisRound() {
        motor.onWindowIdObserved(3, 0, 27, 1);
        motor.onWindowClickObserved(3, 2, 0, 0, (short) 1, 2);
        motor.onWindowIdObserved(3, 0, 27, 3);
        motor.onTransactionConfirmed(3, (short) 1, true, 4);
        assertEquals("2", last().get("observationRound"));
        assertEquals("false", last().get("matched"));
        motor.onWindowClickObserved(3, 2, 0, 0, (short) 1, 4);
        motor.onTransactionConfirmed(3, (short) 1, true, 5);
        assertEquals("false", last().get("matched"));
        motor.onWindowClickObserved(3, 2, 0, 0, (short) 3, 6);
        motor.onTransactionConfirmed(3, (short) 3, true, 5);
        assertEquals("false", last().get("matched"));
        motor.onTransactionConfirmed(8, (short) 3, true, 7);
        assertEquals("false", last().get("matched"));
        motor.onWindowClosed(8, 8);
        motor.onTransactionConfirmed(3, (short) 3, false, 9);
        assertEquals("true", last().get("matched"));
        assertEquals("false", last().get("accepted"));
        motor.onTransactionConfirmed(3, (short) 3, false, 10);
        assertEquals("false", last().get("matched"));
        motor.onWindowClickObserved(3, 2, 0, 0, (short) 2, 11);
        motor.onSessionInvalidated(session, "end", 12);
        int before = observations().size();
        motor.onTransactionConfirmed(3, (short) 2, true, 13);
        assertEquals(before, observations().size());
        motor.onSessionStarted(new SessionId("second"), new DimensionId(0), 14);
        motor.onWindowIdObserved(3, 0, 27, 15);
        motor.onTransactionConfirmed(3, (short) 2, true, 16);
        assertEquals("1", last().get("observationRound"));
        assertEquals("false", last().get("matched"));
    }

    @Test
    void multipleRequestsCanMatchOutOfOrderButRepeatedNumbersRemainAmbiguous() {
        motor.onWindowIdObserved(3, 0, 27, 1);
        for (short i = 0; i < 65; i++) {
            motor.onWindowClickObserved(3, 2, 0, 0, i, 2);
        }
        assertEquals("0", last().get("expiredActionNumber"));
        motor.onTransactionConfirmed(3, (short) 0, true, 3);
        assertEquals("false", last().get("matched"));
        motor.onWindowClickObserved(3, 2, 0, 0, (short) 1, 4);
        assertEquals("true", last().get("ambiguous"));
        motor.onTransactionConfirmed(3, (short) 1, true, 5);
        assertEquals("false", last().get("matched"));
        motor.onTransactionConfirmed(3, (short) 64, true, 6);
        assertEquals("true", last().get("matched"));
        motor.onTransactionConfirmed(3, (short) 2, true, 7);
        assertEquals("true", last().get("matched"));
    }

    @Test
    void boundsSamplesAndFiltersBackgroundUpdates() {
        WindowItemCounts counts = new WindowItemCounts(new int[128]);
        motor.onWindowIdObserved(3, 0, 92, 1);
        motor.onWindowItemsObserved(0, counts, 2);
        motor.onSlotUpdateObserved(4, 2, 5, 3);
        motor.onWindowItemsObserved(3, counts, 4);
        assertEquals("128", last().get("slotCount"));
        assertEquals("true", last().get("truncated"));
        assertEquals(90, last().get("counts").split(",").length);
        motor.onWindowClosed(3, 5);
        motor.onSlotUpdateObserved(-1, -1, 7, 6);
        motor.onWindowItemsObserved(3, counts, 7);
        assertEquals(3, sink.events.size());
    }

    @Test
    void diagnosticFailureDoesNotBlockReleaseAndTheNextRecordMarksTheGap() {
        sink.failRecords = true;
        motor.onWindowIdObserved(3, 0, 27, 1);
        motor.onTransactionConfirmed(3, (short) 1, false, 2);
        motor.onWindowClosed(3, 3);
        motor.releaseAllSimulatedInputs("STOP");
        assertEquals("STOP", player.lastReleaseReason);
        sink.failRecords = false;
        motor.onWindowIdObserved(5, 0, 27, 4);
        assertEquals("3", last().get("priorObservationFailures"));
    }
}
