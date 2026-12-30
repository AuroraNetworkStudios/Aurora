package gg.auroramc.aurora.internal.user;

import gg.auroramc.aurora.api.user.AuroraUser;
import gg.auroramc.aurora.api.user.ProfileProvider;
import gg.auroramc.aurora.api.user.UserDataHolder;
import gg.auroramc.aurora.api.util.NamespacedId;
import lombok.Getter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Holds one {@link AuroraUser} per profile of a player (see {@link ProfileProvider}). All of them are loaded together, so
 * switching only changes the current user. Players without profiles have a single user.
 * <p>
 * Also acts as the data holder that stores the active profile. Modifications require the player lock.
 */
public final class UserProfiles extends UserDataHolder {
    private static final String ID = "aurora/profiles";

    @Getter
    private volatile InternalUser current;
    private final Map<UUID, InternalUser> users = new ConcurrentHashMap<>();
    // Holds the data shared between profiles, null if the player has no profiles
    @Getter
    private volatile InternalUser shared;
    // The profile that received the data saved before profiles were used
    @Getter
    private volatile UUID legacy;
    // Holder types that are separate for each profile
    private Set<Class<? extends UserDataHolder>> holders;

    // Changes not saved yet: the profile that existing data was assigned to, and the removed profiles
    @Getter
    private volatile UUID claimedBy;
    private final Set<UUID> removed = ConcurrentHashMap.newKeySet();

    UserProfiles(InternalUser user) {
        this.current = user;
        setUuid(user.getUniqueId());
    }

    public static UserProfiles of(AuroraUser user) {
        return ((InternalUser) user).getProfiles();
    }

    /**
     * @param data     data stored without a profile
     * @param profiles data stored for each profile
     * @return the user of the last active profile
     */
    public static InternalUser load(UUID uuid, YamlConfiguration data, Map<UUID, YamlConfiguration> profiles,
                                    Set<Class<? extends UserDataHolder>> holders, Collection<String> sharedIds) {
        var user = new InternalUser(uuid, true);
        user.initData(data, holders);
        var section = data.getConfigurationSection(ID);
        if (section == null && profiles.isEmpty()) return user;

        var result = user.getProfiles();
        // If the player's own data is missing, fall back to any stored profile instead of overwriting it
        var active = section != null ? UUID.fromString(section.getString("active")) : profiles.keySet().iterator().next();
        result.legacy = section != null ? UUID.fromString(section.getString("legacy")) : active;
        result.splitShared(data, sharedIds);
        profiles.forEach((profile, profileData) -> result.users.put(profile, result.createUser(profile, profileData)));
        result.current = result.getOrCreateUser(active);
        return result.current;
    }

    /**
     * @param profile the profile to switch to
     * @param first   the profile to assign existing data to if the player has no profiles yet, defaults to {@code profile}
     * @return the user of the profile
     */
    InternalUser switchTo(UUID profile, @Nullable UUID first, Collection<String> sharedIds) {
        if (shared == null) claim(first != null ? first : profile, sharedIds);
        if (!profile.equals(current.getProfile())) {
            current = getOrCreateUser(profile);
            dirty.set(true);
        }
        return current;
    }

    private void claim(UUID profile, Collection<String> sharedIds) {
        splitShared(new YamlConfiguration(), sharedIds);
        shared.getDataHolders().forEach(holder -> current.getConfiguration().set(holder.getId().toString(), null));
        current.setProfile(profile);
        users.put(profile, current);
        legacy = profile;
        claimedBy = profile;
        setAllDirty();
    }

    // Moves shared holders from the current user to a separate shared user
    private void splitShared(YamlConfiguration data, Collection<String> sharedIds) {
        var user = new InternalUser(this, null);
        user.initData(data, Set.of());
        shared = user;
        current.moveHolders(user, holder -> holder.isProfileAware() || sharedIds.contains(holder.getId().toString()));
        holders = current.getDataHolders().stream().map(UserDataHolder::getClass).collect(Collectors.toSet());
    }

    private InternalUser getOrCreateUser(UUID profile) {
        return users.computeIfAbsent(profile, id -> createUser(id, new YamlConfiguration()));
    }

    private InternalUser createUser(UUID profile, YamlConfiguration data) {
        var user = new InternalUser(this, profile);
        user.initData(data, holders);
        return user;
    }

    /**
     * Removes all matching profiles except the active one. Their data is deleted from the storage on the next save.
     */
    void removeIf(Predicate<UUID> isDeleted) {
        for (var user : List.copyOf(users.values())) {
            if (user == current || !isDeleted.test(user.getProfile())) continue;
            // Prevents further edits through stale references
            user.setLoaded(false);
            users.remove(user.getProfile());
            removed.add(user.getProfile());
        }
    }

    /**
     * Moves the data of the current user to the placeholder that was created before the data was loaded, and makes that
     * the current user.
     */
    void replaceCurrent(AuroraUser placeholder) {
        var loaded = current;
        current = (InternalUser) placeholder;
        if (loaded.getProfile() != null) users.put(loaded.getProfile(), current);
        current.loadFrom(loaded);
    }

    /**
     * Gets all users that have to be saved. The shared user is last, because it stores the active profile and must not be
     * written before the profile data.
     */
    public List<AuroraUser> getUsers() {
        if (shared == null) return List.of(current);
        var all = new ArrayList<AuroraUser>(users.values());
        all.add(shared);
        return all;
    }

    public Set<UUID> getRemoved() {
        return Set.copyOf(removed);
    }

    public boolean hasChanges() {
        return !removed.isEmpty() || getUsers().stream().anyMatch(AuroraUser::isDirty);
    }

    public void setAllDirty() {
        getUsers().forEach(user -> user.getDataHolders().forEach(holder -> holder.setDirty(true)));
    }

    // Only clears what was part of the save, there may be newer changes
    public void saved(Set<UUID> removed, @Nullable UUID claimedBy) {
        this.removed.removeAll(removed);
        if (claimedBy != null) this.claimedBy = null;
    }

    @Override
    public NamespacedId getId() {
        return NamespacedId.fromDefault("profiles");
    }

    @Override
    public void serializeInto(ConfigurationSection data) {
        data.set("active", current.getProfile().toString());
        data.set("legacy", legacy.toString());
    }

    @Override
    public void initFrom(@Nullable ConfigurationSection data) {
        // Handled in load
    }
}
