package gg.auroramc.aurora.internal.expansions.leaderboard.storage;

import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Whose entry it is on a board: a player, or one of their profiles.
 */
public record BoardOwner(UUID player, @Nullable UUID profile, @Nullable String profileName) {
    /**
     * How a profile is stored. Not null without one, databases allow several rows with a null in a unique key.
     */
    public static String toColumn(@Nullable UUID profile) {
        return profile == null ? "" : profile.toString();
    }

    public static @Nullable UUID fromColumn(String profile) {
        return profile.isEmpty() ? null : UUID.fromString(profile);
    }
}
