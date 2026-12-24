package com.gtnhflow.platform.motor.nav;

import java.util.Objects;

/**
 * Immutable Minecraft yaw/pitch rotation with shortest-arc smooth stepping to prevent
 * +/-180-degree wrap-around flicker.
 */
public final class Rotation {

    private final float yaw;
    private final float pitch;

    public Rotation(float yaw, float pitch) {
        this.yaw = normalizeYaw(yaw);
        this.pitch = clampPitch(pitch);
    }

    public float yaw() {
        return yaw;
    }

    public float pitch() {
        return pitch;
    }

    public static float normalizeYaw(float yaw) {
        float y = yaw % 360.0F;
        if (y >= 180.0F) {
            y -= 360.0F;
        }
        if (y < -180.0F) {
            y += 360.0F;
        }
        return y;
    }

    public static float clampPitch(float pitch) {
        if (pitch > 90.0F) {
            return 90.0F;
        }
        if (pitch < -90.0F) {
            return -90.0F;
        }
        return pitch;
    }

    public static Rotation lookAt(
        double fromX,
        double fromY,
        double fromZ,
        double toX,
        double toY,
        double toZ) {
        double dx = toX - fromX;
        double dy = toY - fromY;
        double dz = toZ - fromZ;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.max(horiz, 1.0e-6D)));
        return new Rotation(yaw, pitch);
    }

    public static float unwrapYawRelativeTo(float referenceYaw, float targetYaw) {
        float delta = normalizeYaw(targetYaw - referenceYaw);
        return referenceYaw + delta;
    }

    /**
     * Smoothly steps from {@code current} toward {@code target} along the shortest angular arc,
     * capped at {@code maxStepDegrees} per tick.
     */
    public static Rotation stepTowards(Rotation current, Rotation target, float maxStepDegrees) {
        Objects.requireNonNull(current, "current");
        Objects.requireNonNull(target, "target");
        float maxStep = Math.max(0.5F, maxStepDegrees);
        float yawDiff = normalizeYaw(target.yaw - current.yaw);
        float pitchDiff = target.pitch - current.pitch;
        float clampedYaw = clampDelta(yawDiff, maxStep);
        float clampedPitch = clampDelta(pitchDiff, maxStep);
        return new Rotation(current.yaw + clampedYaw, current.pitch + clampedPitch);
    }

    private static float clampDelta(float delta, float maxStep) {
        if (delta > maxStep) {
            return maxStep;
        }
        if (delta < -maxStep) {
            return -maxStep;
        }
        return delta;
    }

    public boolean isCloseTo(Rotation other, float maxDegrees) {
        Objects.requireNonNull(other, "other");
        float dYaw = Math.abs(normalizeYaw(this.yaw - other.yaw));
        float dPitch = Math.abs(this.pitch - other.pitch);
        return dYaw <= maxDegrees && dPitch <= maxDegrees;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Rotation)) {
            return false;
        }
        Rotation other = (Rotation) o;
        return Float.compare(yaw, other.yaw) == 0 && Float.compare(pitch, other.pitch) == 0;
    }

    @Override
    public int hashCode() {
        return Objects.hash(yaw, pitch);
    }

    @Override
    public String toString() {
        return "Rotation{yaw=" + yaw + ", pitch=" + pitch + "}";
    }
}
