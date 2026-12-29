package gg.auroramc.aurora.internal.user;

import gg.auroramc.aurora.api.user.ProfileProvider;
import gg.auroramc.aurora.api.user.UserDataHolder;
import gg.auroramc.aurora.api.util.NamespacedId;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.Predicate;

/**
 * The data of the player's profiles they aren't playing (see {@link ProfileProvider}). The other holders have the
 * data of the one they play. Everything is saved together, so a crash can't mix up profiles.
 */
public final class UserProfilesHolder extends UserDataHolder {
    static final String KEY = "aurora/profiles";

    // Whose data the other holders have, null if the player never played a profile here
    private volatile UUID active;
    // The one that got what they had before they had profiles, null if they never played one
    private volatile UUID legacy;
    // By profile id, then by holder id
    private volatile ConfigurationSection profiles;

    public @Nullable UUID getActive() {
        return active;
    }

    public @Nullable UUID getLegacy() {
        return legacy;
    }

    // Their first profile, the data they already have becomes that profile's
    void setLegacy(UUID legacy) {
        this.legacy = legacy;
        this.active = legacy;
        dirty.set(true);
    }

    @Override
    public NamespacedId getId() {
        return NamespacedId.fromDefault("profiles");
    }

    @Override
    public void serializeInto(ConfigurationSection data) {
        data.set("active", active != null ? active.toString() : null);
        data.set("legacy", legacy != null ? legacy.toString() : null);
        data.set("profiles", profiles);
    }

    @Override
    public void initFrom(@Nullable ConfigurationSection data) {
        if (data == null) return;
        active = data.isString("active") ? UUID.fromString(data.getString("active")) : null;
        legacy = data.isString("legacy") ? UUID.fromString(data.getString("legacy")) : null;
        profiles = data.getConfigurationSection("profiles");
    }

    /**
     * Puts the data of a player's current profile away, and the data of another one in its place.
     *
     * @param all      all data of the player, by holder id
     * @param isShared holder ids whose data is the same for every profile
     * @param isKept   whether the data of a profile that isn't played is kept
     * @return a copy
     */
    static YamlConfiguration switchProfile(YamlConfiguration all, UUID from, UUID to, Predicate<String> isShared, Predicate<UUID> isKept) throws InvalidConfigurationException {
        var result = new YamlConfiguration();
        var left = new YamlConfiguration();
        for (var key : all.getKeys(false)) {
            if (!key.equals(KEY)) (isShared.test(key) ? result : left).set(key, all.get(key));
        }
        result.set(KEY + ".active", to.toString());
        result.set(KEY + ".legacy", all.get(KEY + ".legacy"));
        if (isKept.test(from)) result.set(KEY + ".profiles." + from, left);

        var stored = all.getConfigurationSection(KEY + ".profiles");
        if (stored != null) {
            for (var id : stored.getKeys(false)) {
                if (!id.equals(to.toString())) {
                    if (isKept.test(UUID.fromString(id))) result.set(KEY + ".profiles." + id, stored.get(id));
                    continue;
                }
                var data = stored.getConfigurationSection(id);
                for (var key : data.getKeys(false)) {
                    if (!isShared.test(key)) result.set(key, data.get(key));
                }
            }
        }
        // Nothing of the old one is changed by the holders of the new one
        var copy = new YamlConfiguration();
        copy.loadFromString(result.saveToString());
        return copy;
    }
}
