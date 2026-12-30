package gg.auroramc.aurora.internal.expansions.leaderboard.storage;

import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Owner of a leaderboard entry: a player or one of their profiles.
 */
public record BoardOwner(UUID player, @Nullable UUID profile, @Nullable String profileName) {
    /**
     * Converts a profile id to its column value. Uses an empty string for no profile, because unique keys don't apply to nulls.
     */
    public static String toColumn(@Nullable UUID profile) {
        return profile == null ? "" : profile.toString();
    }

    public static @Nullable UUID fromColumn(String profile) {
        return profile.isEmpty() ? null : UUID.fromString(profile);
    }
}
