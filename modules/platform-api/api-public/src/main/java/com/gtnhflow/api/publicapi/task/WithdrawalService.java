package com.gtnhflow.api.publicapi.task;

import java.util.Collections;
import java.util.List;

import com.gtnhflow.api.publicapi.id.TaskId;
import com.gtnhflow.api.publicapi.model.SlotSnapshot;
import com.gtnhflow.api.publicapi.perception.FluidWithdrawalRequest;
import com.gtnhflow.api.publicapi.perception.StorageWithdrawalRequest;

/** Registration-bound factory. No method sends an action or grants access. */
public interface WithdrawalService {
    long DISPLAY_AGE_MS = 120_000;

    /** With no destinations, use the ordinary storage protocol's verified placement strategy. */
    default Withdrawal take(TaskId id, StorageWithdrawalRequest selection) {
        return take(id, selection, Collections.emptyList());
    }

    /** With destinations, require exactly these starting stacks and quantities, in order. */
    Withdrawal take(TaskId id, StorageWithdrawalRequest selection, List<BackpackDelivery> destinations);

    /** Native single-item delivery. Only these exact existing stacks may receive a merge. */
    Withdrawal direct(TaskId id, StorageWithdrawalRequest selection, List<SlotSnapshot> allowedMerges);

    Withdrawal fill(TaskId id, FluidWithdrawalRequest selection);
}
