package com.gtnhflow.feature.crafting.core.executor;

import com.gtnhflow.api.publicapi.task.TaskSnapshot;
import com.gtnhflow.feature.crafting.core.planner.Material;

/** Actual final deliveries remain separate from intermediate batches and the selected route's forecast. */
public final class MachineOrderProgress {

    public final TaskSnapshot task;
    public final Material product;
    public final int totalBatches;
    public final int completedBatches;
    public final long requested;
    public final long expected;
    public final long received;

    MachineOrderProgress(TaskSnapshot task, MachineOrderPlan order, int completed, long received) {
        this.task = task;
        this.product = order.plan.root.material;
        this.totalBatches = order.batchCount();
        this.completedBatches = completed;
        this.requested = order.plan.root.quantity;
        this.expected = order.expected;
        this.received = received;
    }
}
