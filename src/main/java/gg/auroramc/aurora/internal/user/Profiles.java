package gg.auroramc.aurora.internal.user;

import gg.auroramc.aurora.Aurora;
import gg.auroramc.aurora.api.events.user.AuroraUserLoadedEvent;
import gg.auroramc.aurora.api.events.user.AuroraUserUnloadedEvent;
import gg.auroramc.aurora.api.message.Text;
import gg.auroramc.aurora.api.user.AuroraUser;
import gg.auroramc.aurora.api.user.ProfileProvider;
import gg.auroramc.aurora.api.user.UserDataHolder;
import gg.auroramc.aurora.internal.expansions.leaderboard.LeaderboardExpansion;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import lombok.Getter;

import java.util.HashSet;
import java.util.UUID;

/**
 * Separate data for every profile, when a plugin set a {@link ProfileProvider}. A player still has one user, which
 * always has the data of the profile they played last: it's replaced with a new one (see {@link UserProfilesHolder})
 * when they play another one, like after a purge.
 */
public final class Profiles {
    private final UserState state;
    private final UserEvents events;
    // Null if there are no profiles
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
            // Still loading, see switchToActive
            if (user == null || !user.isLoaded()) return;
            var lbm = Aurora.getExpansionManager().getExpansion(LeaderboardExpansion.class);
            var isFirst = user.getProfile() == null;
            var switched = switchTo(provider, user, profile);
            if (switched == user) {
                // Their entries were loaded before they had a profile, they are this one's now
                if (isFirst) lbm.loadUser(user).thenAcceptAsync(user.getLeaderboardEntries()::putAll);
                return;
            }
            state.cache.put(uuid, switched);
            lbm.switchProfile(user, switched);
            events.callEvents(uuid, new AuroraUserUnloadedEvent(user), new AuroraUserLoadedEvent(switched));
        }
    }

    /**
     * Call with the player's lock held.
     *
     * @return the user with the data of the profile they play, a new one if it had another one's
     */
    AuroraUser switchToActive(AuroraUser user) {
        var provider = this.provider;
        var profile = provider != null ? provider.getActiveProfile(user.getUniqueId()) : null;
        return profile != null ? switchTo(provider, user, profile) : user;
    }

    private AuroraUser switchTo(ProfileProvider provider, AuroraUser user, UUID profile) {
        var uuid = user.getUniqueId();
        var holder = user.getData(UserProfilesHolder.class);
        var active = holder.getActive();
        if (active == null) {
            active = provider.getLegacyProfile(uuid);
            if (active == null) active = profile;
            holder.setLegacy(active);
        }
        if (active.equals(profile)) return user;

        // Nothing still holding this one can change or save it from now on
        user.setLoaded(false);
        try {
            var config = Aurora.getLibConfig().getProfiles();
            var shared = new HashSet<>(config.getSharedData());
            user.getDataHolders().stream().filter(UserDataHolder::isProfileAware).forEach(data -> shared.add(data.getId().toString()));

            var data = UserProfilesHolder.switchProfile(getAllData(user), active, profile, shared::contains,
                    id -> !config.getDeleteDataWithProfile() || !provider.isDeleted(id));
            var switched = new AuroraUser(uuid, true);
            switched.initData(data, state.dataHolders);
            switched.getDataHolders().forEach(it -> it.setDirty(true));
            return switched;
        } catch (Exception e) {
            user.setLoaded(true);
            Aurora.logger().severe("Failed to switch the data of " + uuid + " to their profile " + profile + ", kicking them so nothing gets mixed up. Error: " + e);
            var player = state.online.get(uuid);
            if (player != null) {
                player.getScheduler().run(Aurora.getInstance(),
                        (task) -> player.kick(Text.component(Aurora.getMsg(player).getKickedByFailedLoad())), null);
            }
            return user;
        }
    }

    private static YamlConfiguration getAllData(AuroraUser user) throws InvalidConfigurationException {
        synchronized (user.getSerializeLock()) {
            var data = new YamlConfiguration();
            // Also has the data of plugins that aren't installed right now. New users of a MySQL storage have none.
            if (user.getConfiguration() != null) data.loadFromString(user.getConfiguration().saveToString());
            for (var holder : user.getDataHolders()) {
                var id = holder.getId().toString();
                var section = data.getConfigurationSection(id);
                holder.serializeInto(section != null ? section : data.createSection(id));
            }
            return data;
        }
    }
}
