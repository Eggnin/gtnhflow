package com.gtnhflow.api.publicapi.perception;

import java.util.Objects;
import java.util.Optional;

import com.gtnhflow.api.publicapi.model.BlockFace;

/** Physical interface found on the current instance. This describes a route, not an execution permit. */
public final class StoragePort {

    public enum Kind {
        CHEST,
        LOCAL_CHEST,
        DRAWER,
        AIMED_DRAWER,
        FLUID_DRAWER,
        BARREL,
        OUTPUT,
        COVER,
        TERMINAL,
        HANDHELD,
        TANK,
        TANK_WINDOW
    }

    private final Kind kind;
    private final BlockFace face;

    public StoragePort(Kind kind, BlockFace face) {
        this.kind = Objects.requireNonNull(kind);
        this.face = face;
        if ((kind == Kind.DRAWER || kind == Kind.COVER || kind == Kind.AIMED_DRAWER || kind == Kind.FLUID_DRAWER)
            && face == null) {
            throw new IllegalArgumentException("A sided inventory needs its actual face");
        }
    }

    public Kind kind() {
        return kind;
    }

    public Optional<BlockFace> face() {
        return Optional.ofNullable(face);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof StoragePort && kind == ((StoragePort) other).kind && face == ((StoragePort) other).face;
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, face);
    }
}
