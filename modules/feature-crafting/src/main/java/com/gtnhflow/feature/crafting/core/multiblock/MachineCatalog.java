package com.gtnhflow.feature.crafting.core.multiblock;

import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.perception.TargetTelemetrySnapshot;
import com.gtnhflow.feature.crafting.core.multiblock.MachineBinding.Role;
import com.gtnhflow.feature.crafting.core.planner.Recipe;
import com.gtnhflow.feature.crafting.core.singleblock.SolidSlots;

/** Resolve an observed model, never a player-entered capability or a nearby controller. */
@FunctionalInterface
public interface MachineCatalog {

    Optional<Model> identify(int modelId, TargetTelemetrySnapshot observation);

    final class Model {
        public final Role role;
        public final Optional<Recipe.Requirement> capability;
        public final int horizontalRadius;
        public final int verticalRadius;
        public final Optional<SolidSlots> solidSlots;

        public Model(Role role, Recipe.Requirement capability, int horizontalRadius, int verticalRadius) {
            this(role, capability, horizontalRadius, verticalRadius, null);
        }

        public Model(Role role, Recipe.Requirement capability, int horizontalRadius, int verticalRadius, SolidSlots slots) {
            this.solidSlots = Optional.ofNullable(slots);
            this.role = Objects.requireNonNull(role);
            this.capability = Optional.ofNullable(capability);
            if (horizontalRadius < 0 || verticalRadius < 0 || (role.port() && capability != null)) {
                throw new IllegalArgumentException("设备能力或结构范围无效");
            }
            this.horizontalRadius = horizontalRadius;
            this.verticalRadius = verticalRadius;
        }
    }
}
