package com.gtnhflow.api.publicapi.id;

import java.util.Objects;

/**
 * Stable persistence scope key isolating configuration per world/server profile and player.
 *
 * <p>Strictly for persistent configuration scoping; MUST NEVER be used as an execution credential
 * (specs/platform-core.md §1).
 */
public final class WorldKey {

    public enum Mode {
        SINGLEPLAYER,
        MULTIPLAYER
    }

    private final Mode mode;
    private final String profileId;
    private final String playerId;

    public WorldKey(Mode mode, String profileId, String playerId) {
        this.mode = Objects.requireNonNull(mode, "mode");
        this.profileId = requireNonBlank(profileId, "profileId");
        this.playerId = requireNonBlank(playerId, "playerId");
    }

    public Mode mode() {
        return mode;
    }

    public String profileId() {
        return profileId;
    }

    public String playerId() {
        return playerId;
    }

    private static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, name);
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return trimmed;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof WorldKey)) {
            return false;
        }
        WorldKey other = (WorldKey) o;
        return mode == other.mode && profileId.equals(other.profileId) && playerId.equals(other.playerId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(mode, profileId, playerId);
    }

    @Override
    public String toString() {
        return "WorldKey{mode=" + mode + ", profileId='" + profileId + "', playerId='" + playerId + "'}";
    }
}
