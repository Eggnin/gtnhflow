package com.gtnhflow.platform.runtime;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import com.gtnhflow.api.publicapi.id.ActionId;
import com.gtnhflow.api.publicapi.id.SessionId;

/**
 * Instance-scoped monotonic identifier allocator (zero static mutable state).
 *
 * <p>Never uses timestamps as unique identifiers (specs/platform-core.md §1).
 */
public final class RuntimeIdGenerator {

    private final AtomicLong sessionCounter = new AtomicLong(0L);
    private final AtomicLong actionCounter = new AtomicLong(0L);
    private final AtomicLong permitCounter = new AtomicLong(0L);
    private final AtomicLong leaseCounter = new AtomicLong(0L);
    private final AtomicLong lockCounter = new AtomicLong(0L);
    private final AtomicLong eventCounter = new AtomicLong(0L);
    // Main-thread G01 claims span all tasks and sessions. ActionId.equals also compares retry history.
    private final Set<String> claimedActionValues = new HashSet<String>();

    public SessionId nextSessionId() {
        return new SessionId("sess-" + sessionCounter.incrementAndGet());
    }

    public ActionId nextActionId(ActionId previousActionId) {
        return nextDerivedId("act-", previousActionId);
    }

    public ActionId nextProbeActionId(ActionId triggeringActionId) {
        return nextDerivedId("probe-", triggeringActionId);
    }

    boolean claimActionId(ActionId actionId) {
        return claimedActionValues.add(actionId.value());
    }

    private ActionId nextDerivedId(String prefix, ActionId previous) {
        String value;
        do {
            value = prefix + actionCounter.incrementAndGet();
        } while (claimedActionValues.contains(value) || (previous != null && value.equals(previous.value())));
        return new ActionId(value, previous);
    }

    public String nextPermitToken() {
        return "permit-" + permitCounter.incrementAndGet();
    }

    public String nextLeaseId() {
        return "lease-" + leaseCounter.incrementAndGet();
    }

    public long nextLockTokenId() {
        return lockCounter.incrementAndGet();
    }

    public long nextEventSequence() {
        return eventCounter.incrementAndGet();
    }

    public String nextEventId(long sequenceNumber) {
        return "rt-evt-" + sequenceNumber;
    }
}
