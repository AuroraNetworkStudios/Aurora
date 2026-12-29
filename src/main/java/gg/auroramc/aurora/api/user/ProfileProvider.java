package gg.auroramc.aurora.api.user;

import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Implement this in a plugin that gives players several profiles, so every profile has its own user data (see
 * {@link UserDataHolder}). Set it with {@link gg.auroramc.aurora.api.AuroraAPI#setProfileProvider} when your plugin is
 * enabled, before players join, and call {@link UserManager#switchProfile} whenever a player starts playing a profile.
 * <p>
 * The methods can be called on any thread, so answer from memory.
 */
public interface ProfileProvider {
    /**
     * The profile an online player is playing, used when their data is loaded.
     *
     * @return the profile's id, or null if none is loaded yet. Their data stays that of the profile they played last
     * then, until {@link UserManager#switchProfile} is called.
     */
    @Nullable
    UUID getActiveProfile(UUID player);

    /**
     * The profile that gets the data a player already had before their data was separated by profile.
     *
     * @return the profile's id, or null for the first one they play
     */
    @Nullable
    default UUID getLegacyProfile(UUID player) {
        return null;
    }

    /**
     * The name of a profile, for placeholders and leaderboards.
     *
     * @return its name, or null if it has none or the profile is unknown
     */
    @Nullable
    default String getName(UUID profile) {
        return null;
    }

    /**
     * Whether a profile was deleted for good. Its data is removed the next time the player switches profile, if
     * delete-data-with-profile is on in Aurora's config. Also call {@link UserManager#removeProfile} when one is deleted.
     */
    default boolean isDeleted(UUID profile) {
        return false;
    }
}
