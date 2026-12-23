package com.gtnhflow.api.internal.hook;

/**
 * Restricted mixin forwarding hook implemented by {@code platform-motor} for silent container
 * session verification and transaction confirmation receipts.
 */
public interface ContainerWindowHook {

    ContainerHookDecision onWindowOpen(ContainerWindowEvent event);

    void onWindowClosed(int windowId, long closedAtMonotonicNanos);

    void onTransactionConfirmed(int windowId, short actionNumber, boolean accepted, long receivedAtMonotonicNanos);
}
