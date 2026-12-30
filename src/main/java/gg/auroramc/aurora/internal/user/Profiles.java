package gg.auroramc.aurora.internal.user;

import gg.auroramc.aurora.Aurora;
import gg.auroramc.aurora.api.events.user.AuroraUserLoadedEvent;
import gg.auroramc.aurora.api.events.user.AuroraUserUnloadedEvent;
import gg.auroramc.aurora.api.user.AuroraUser;
import gg.auroramc.aurora.api.user.ProfileProvider;
import gg.auroramc.aurora.internal.expansions.leaderboard.LeaderboardExpansion;
import lombok.Getter;

import java.util.UUID;

/**
 * Handles profile selection and switching if a {@link ProfileProvider} is set. The cache only holds the user of the active
 * profile, the users of other profiles are accessible through {@link UserProfiles}.
 */
public final class Profiles {
    private final UserState state;
    private final UserEvents events;
    // Null if no profile plugin is present
    @Getter
    private volatile ProfileProvider provider;

    public Profiles(UserState state, UserEvents events) {
        this.state = state;
        this.events = events;
    }

    public void setProvider(ProfileProvider provider) {
        this.provider = provider;
    }

    public void switchProfile(UUID uuid, UUID profile) {
        var provider = this.provider;
        if (provider == null) throw new IllegalStateException("Set a ProfileProvider before switching profiles");
        synchronized (state.playerLock(uuid)) {
            var user = state.cache.getIfPresent(uuid);
            // Still loading (handled by selectProfileOnJoin) or already quitting
            if (user == null || !user.isLoaded() || !state.online.containsKey(uuid)) return;
            var lbm = Aurora.getExpansionManager().getExpansion(LeaderboardExpansion.class);
            var isFirst = user.getProfile() == null;
            var switched = switchTo(provider, user, profile);
            if (switched == user) {
                // Entries were loaded without a profile, reload them for the assigned one
                if (isFirst) lbm.loadUser(user).thenAcceptAsync(user.getLeaderboardEntries()::putAll);
                return;
            }
            state.cache.put(uuid, switched);
            lbm.switchProfile(user, switched);
            events.callEvents(uuid, new AuroraUserUnloadedEvent(user), new AuroraUserLoadedEvent(switched));
        }
    }

    /**
     * Removes the data of a deleted profile if delete-data-with-profile is enabled. If the player is offline or the
     * profile is still active, it is removed on the next join or switch instead.
     */
    public void removeProfile(UUID uuid, UUID profile) {
        if (!Aurora.getLibConfig().getProfiles().getDeleteDataWithProfile()) return;
        synchronized (state.playerLock(uuid)) {
            var user = state.cache.getIfPresent(uuid);
            if (user != null && user.isLoaded()) UserProfiles.of(user).removeIf(profile::equals);
        }
    }

    /**
     * Selects the active profile of a joining player. Must be called with the player lock held.
     *
     * @return the user of the active profile
     */
    AuroraUser selectProfileOnJoin(AuroraUser user) {
        var provider = this.provider;
        var profile = provider != null ? provider.getActiveProfile(user.getUniqueId()) : null;
        return profile != null ? switchTo(provider, user, profile) : user;
    }

    private AuroraUser switchTo(ProfileProvider provider, AuroraUser user, UUID profile) {
        var config = Aurora.getLibConfig().getProfiles();
        var legacy = user.getProfile() == null ? getLegacyProfile(provider, user.getUniqueId()) : null;
        var switched = UserProfiles.of(user).switchTo(profile, legacy, config.getSharedData());
        if (config.getDeleteDataWithProfile()) UserProfiles.of(user).removeIf(provider::isDeleted);
        return switched;
    }

    // Data assigned to a deleted profile would be removed with it
    static UUID getLegacyProfile(ProfileProvider provider, UUID uuid) {
        var legacy = provider.getLegacyProfile(uuid);
        return legacy != null && !provider.isDeleted(legacy) ? legacy : null;
    }
}
