package com.gtnhflow.api.internal.motor;

/**
 * Main-thread callback channel delivering asynchronous atomic action receipts (e.g. cross-tick
 * {@code S32PacketConfirmTransaction} / resync / timeout) and continuous lease state transitions
 * from {@code platform-motor} to {@code platform-runtime}.
 */
public interface MotorReportListener {

    void onAtomicExecutionReport(MotorExecutionReport report);

    void onControlLeaseReport(ControlLeaseReport report);
}
