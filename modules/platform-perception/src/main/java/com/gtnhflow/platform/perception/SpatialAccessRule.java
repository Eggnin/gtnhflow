package com.gtnhflow.platform.perception;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.gtnhflow.api.publicapi.action.AccessCapability;
import com.gtnhflow.api.publicapi.id.DimensionId;
import com.gtnhflow.api.publicapi.model.BlockPos3;

/**
 * Immutable granular spatial authorization rule scoped by dimension, 3D region or exact block,
 * optional endpoint, effect (ALLOW/DENY), and allowed/denied capabilities (P03).
 */
public final class SpatialAccessRule {

    public enum RuleEffect {
        ALLOW,
        DENY
    }

    private final String ruleId;
    private final DimensionId dimensionId;
    private final RuleEffect effect;
    private final BlockPos3 minBound;
    private final BlockPos3 maxBound;
    private final String endpointId;
    private final Set<AccessCapability> capabilities;

    public SpatialAccessRule(
        String ruleId,
        DimensionId dimensionId,
        RuleEffect effect,
        BlockPos3 firstCorner,
        BlockPos3 secondCorner,
        String endpointId,
        Set<AccessCapability> capabilities) {
        this.ruleId = requireNonBlank(ruleId, "ruleId");
        this.dimensionId = Objects.requireNonNull(dimensionId, "dimensionId");
        this.effect = Objects.requireNonNull(effect, "effect");
        Objects.requireNonNull(firstCorner, "firstCorner");
        Objects.requireNonNull(secondCorner, "secondCorner");
        this.minBound = new BlockPos3(
            Math.min(firstCorner.x(), secondCorner.x()),
            Math.min(firstCorner.y(), secondCorner.y()),
            Math.min(firstCorner.z(), secondCorner.z()));
        this.maxBound = new BlockPos3(
            Math.max(firstCorner.x(), secondCorner.x()),
            Math.max(firstCorner.y(), secondCorner.y()),
            Math.max(firstCorner.z(), secondCorner.z()));
        this.endpointId = normalizeOptional(endpointId);
        this.capabilities = copyCapabilities(capabilities);
    }

    public static SpatialAccessRule allowRegion(
        String ruleId,
        DimensionId dimensionId,
        BlockPos3 firstCorner,
        BlockPos3 secondCorner,
        Set<AccessCapability> capabilities) {
        return new SpatialAccessRule(
            ruleId,
            dimensionId,
            RuleEffect.ALLOW,
            firstCorner,
            secondCorner,
            null,
            capabilities);
    }

    public static SpatialAccessRule denyRegion(
        String ruleId,
        DimensionId dimensionId,
        BlockPos3 firstCorner,
        BlockPos3 secondCorner,
        Set<AccessCapability> capabilities) {
        return new SpatialAccessRule(
            ruleId,
            dimensionId,
            RuleEffect.DENY,
            firstCorner,
            secondCorner,
            null,
            capabilities);
    }

    public static SpatialAccessRule allowBlock(
        String ruleId,
        DimensionId dimensionId,
        BlockPos3 position,
        String endpointId,
        Set<AccessCapability> capabilities) {
        return new SpatialAccessRule(ruleId, dimensionId, RuleEffect.ALLOW, position, position, endpointId, capabilities);
    }

    public static SpatialAccessRule denyBlock(
        String ruleId,
        DimensionId dimensionId,
        BlockPos3 position,
        String endpointId,
        Set<AccessCapability> capabilities) {
        return new SpatialAccessRule(ruleId, dimensionId, RuleEffect.DENY, position, position, endpointId, capabilities);
    }

    public String ruleId() {
        return ruleId;
    }

    public DimensionId dimensionId() {
        return dimensionId;
    }

    public RuleEffect effect() {
        return effect;
    }

    public BlockPos3 minBound() {
        return minBound;
    }

    public BlockPos3 maxBound() {
        return maxBound;
    }

    public Optional<String> endpointId() {
        return Optional.ofNullable(endpointId);
    }

    public Set<AccessCapability> capabilities() {
        return capabilities;
    }

    public boolean matches(DimensionId targetDimension, BlockPos3 targetPos, String targetEndpoint) {
        if (!dimensionId.equals(targetDimension)) {
            return false;
        }
        if (targetPos.x() < minBound.x() || targetPos.x() > maxBound.x()
            || targetPos.y() < minBound.y() || targetPos.y() > maxBound.y()
            || targetPos.z() < minBound.z() || targetPos.z() > maxBound.z()) {
            return false;
        }
        if (endpointId != null) {
            return endpointId.equals(normalizeOptional(targetEndpoint));
        }
        return true;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    private static String normalizeOptional(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Set<AccessCapability> copyCapabilities(Set<AccessCapability> input) {
        if (input == null || input.isEmpty()) {
            return Collections.emptySet();
        }
        EnumSet<AccessCapability> copy = EnumSet.noneOf(AccessCapability.class);
        for (AccessCapability cap : input) {
            copy.add(Objects.requireNonNull(cap, "capabilities element"));
        }
        return Collections.unmodifiableSet(copy);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof SpatialAccessRule)) {
            return false;
        }
        SpatialAccessRule other = (SpatialAccessRule) o;
        return ruleId.equals(other.ruleId)
            && dimensionId.equals(other.dimensionId)
            && effect == other.effect
            && minBound.equals(other.minBound)
            && maxBound.equals(other.maxBound)
            && Objects.equals(endpointId, other.endpointId)
            && capabilities.equals(other.capabilities);
    }

    @Override
    public int hashCode() {
        return Objects.hash(ruleId, dimensionId, effect, minBound, maxBound, endpointId, capabilities);
    }
}
