package com.gtnhflow.api.internal.motor;

import com.gtnhflow.api.publicapi.id.SessionId;
import com.gtnhflow.api.publicapi.id.TaskGeneration;
import com.gtnhflow.api.publicapi.id.TaskId;

/**
 * Main-thread runtime-to-motor notification after authorization is revoked and before lock release.
 * The motor drops pending opens, receipt bindings, window ownership and simulated inputs only for
 * the matching session, task and generation. Repeated or stale notifications are harmless.
 * No packet, compensating click or window close may be sent. The runtime retains unresolved effects.
 */
@FunctionalInterface
public interface MotorTaskRevocation {

    void revokeTask(SessionId sessionId, TaskId taskId, TaskGeneration generation, String reason);
}
