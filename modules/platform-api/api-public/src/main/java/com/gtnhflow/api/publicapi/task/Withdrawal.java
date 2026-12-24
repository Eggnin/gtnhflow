package com.gtnhflow.api.publicapi.task;

import java.util.Collections;
import java.util.Map;

import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.SessionId;

/** One serial transfer. Delivered counts only settled increases in the backpack. */
public interface Withdrawal extends FlowTask {

    boolean expects(ActionRequest request);

    boolean inSession(SessionId session);

    long delivered();

    /** Confirmed per-slot gains when the remote end chooses the destination. */
    default Map<Integer, Long> receivedSlots() { return Collections.emptyMap(); }

    default String unit() {
        return "个";
    }
}
