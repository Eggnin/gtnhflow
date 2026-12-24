package com.gtnhflow.api.publicapi.task;

import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.SessionId;

/** One serial transfer. Delivered counts only settled increases in the backpack. */
public interface Withdrawal extends FlowTask {

    boolean expects(ActionRequest request);

    boolean inSession(SessionId session);

    long delivered();

    default String unit() {
        return "个";
    }
}
