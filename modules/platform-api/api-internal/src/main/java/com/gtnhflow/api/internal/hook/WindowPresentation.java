package com.gtnhflow.api.internal.hook;

/**
 * Synchronous, client-thread-only display handoff between the two host adapters. The type
 * parameter belongs to the assembly. Neither the hook nor a plugin may cache a screen.
 * Holding a candidate never grants permission to inspect slots, click or close the window.
 */
public interface WindowPresentation<S> {
    /** True only if the exact incoming screen has been attached for server synchronization. */
    boolean hold(S candidate);

    /** Only the active background inventory may receive updates in the absence of a visible GUI. */
    S inventoryReceiver();
}
