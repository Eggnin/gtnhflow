package com.gtnhflow.api.internal.hook;

/**
 * Restricted mixin forwarding hook implemented by {@code platform-perception} to observe telemetry
 * packets and decide whether an active non-crosshair probe should suppress HUD overwrite.
 */
public interface TelemetryPacketHook {

    TelemetryHookDecision onTelemetryPacketReceived(TelemetryPacketPayload payload);
}
