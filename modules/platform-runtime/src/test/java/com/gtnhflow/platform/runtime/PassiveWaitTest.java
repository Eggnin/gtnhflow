package com.gtnhflow.platform.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.OptionalLong;

import org.junit.jupiter.api.Test;

import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.task.TaskState;

final class PassiveWaitTest {
    private final RuntimeTestHarness host = new RuntimeTestHarness();
    private final TaskId id = new TaskId("passive");
    private boolean ready;
    private int calls;

    private void start() {
        host.runtime.taskKernel().submitTask(new RuntimeTestHarness.ScriptedTask(id, RuntimeTestHarness.DEFAULT_PLUGIN_ID,
            null, null, view -> {
                calls++;
                return Optional.empty();
            }) {
            @Override
            public OptionalLong passiveWaitDeadlineNanos() {
                return ready ? OptionalLong.empty() : OptionalLong.of(host.clock.monotonicNanos() + 100_000_000L);
            }
        });
        host.runtime.onClientTick();
        assertEquals(TaskState.WAITING, host.runtime.taskKernel().taskSnapshot(id).get().state());
    }

    @Test
    void noPermitsOrLocksAndNoCompletionBeforeEvidence() {
        start();
        host.clock.advanceMs(20);
        host.runtime.onClientTick();
        assertEquals(2, calls);
        assertTrue(host.motor.executedPermits.isEmpty());
        assertEquals(0, host.runtime.resourceLockManager().activeLockCount());
        ready = true;
        host.runtime.onClientTick();
        assertEquals(TaskState.SUCCEEDED, host.runtime.taskKernel().taskSnapshot(id).get().state());
    }

    @Test
    void repeatedPollingCannotExtendDeadlineEvenWhenDispatchIsInhibited() {
        start();
        host.clock.advanceMs(99);
        host.runtime.onClientTick();
        host.clock.advanceMs(1);
        host.runtime.onClientTick(false);
        assertEquals("PASSIVE_WAIT_TIMEOUT", host.runtime.taskKernel().taskSnapshot(id).get().terminalReasonCode().get());
        assertEquals(2, calls);
    }

    @Test
    void pausedObservationRequiresExplicitResumeAndKeepsItsOriginalDeadline() {
        start();
        host.runtime.taskKernel().pauseTask(id, "pause");
        host.clock.advanceMs(101);
        host.runtime.onClientTick();
        assertEquals(TaskState.PAUSED, host.runtime.taskKernel().taskSnapshot(id).get().state());
        host.runtime.taskKernel().resumeTask(id);
        host.runtime.onClientTick();
        assertEquals(TaskState.FAILED, host.runtime.taskKernel().taskSnapshot(id).get().state());
        assertEquals(1, calls);
    }
}
