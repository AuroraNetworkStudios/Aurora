package gg.auroramc.aurora.api.user;

import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Provides player profiles from an external profile plugin. Each profile has its own user data and leaderboard entries.
 * <p>
 * Implementations must be registered with {@link gg.auroramc.aurora.api.AuroraAPI#setProfileProvider} before players
 * join, and must call {@link UserManager#switchProfile} on every profile change.
 * <p>
 * Methods may be called from any thread and must not block.
 */
public interface ProfileProvider {
    /**
     * Gets the active profile of an online player. Called when the player's data is loaded.
     *
     * @param player the player's uuid
     * @return the profile id, or null if not known yet. In that case the last active profile is used until
     * {@link UserManager#switchProfile} is called.
     */
    @Nullable
    UUID getActiveProfile(UUID player);

    /**
     * Gets the profile that existing user data is assigned to when a player uses profiles for the first time.
     *
     * @param player the player's uuid
     * @return the profile id, or null to use the first active profile. Deleted profiles are ignored.
     */
    @Nullable
    default UUID getLegacyProfile(UUID player) {
        return null;
    }

    /**
     * Gets the display name of a profile, used by placeholders and leaderboards.
     *
     * @param profile the profile id
     * @return the profile name, or null if the profile is unknown or has no name
     */
    @Nullable
    default String getName(UUID profile) {
        return null;
    }

    /**
     * Checks whether a profile has been deleted. If {@code delete-data-with-profile} is enabled (default), data of
     * deleted profiles is permanently removed on join and on profile switch.
     *
     * @param profile the profile id
     * @return true only if the profile is known to be deleted, false if it is unknown or not loaded yet
     * @see UserManager#removeProfile
     */
    default boolean isDeleted(UUID profile) {
        return false;
    }
}
