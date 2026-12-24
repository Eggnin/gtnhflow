package com.gtnhflow.feature.storage.core;

import com.gtnhflow.api.publicapi.action.ActionRequest;
import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.task.FlowTask;

public interface StorageTask extends FlowTask {

    boolean expects(ActionRequest request);

    boolean inSession(SessionId session);

    long delivered();

    default String unit() {
        return "个";
    }
}
