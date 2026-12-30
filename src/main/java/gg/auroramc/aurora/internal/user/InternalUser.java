package gg.auroramc.aurora.internal.user;

import gg.auroramc.aurora.api.user.AuroraUser;
import gg.auroramc.aurora.api.user.DataHolder;
import gg.auroramc.aurora.api.user.UserDataHolder;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * The {@link AuroraUser} implementation used internally. Holds everything that isn't part of the API, like the link to the
 * player's other profiles (see {@link UserProfiles}).
 */
public final class InternalUser extends AuroraUser {
    @Getter
    @Setter(AccessLevel.PACKAGE)
    @Nullable
    private volatile UUID profile;
    @Getter(AccessLevel.PACKAGE)
    private volatile UserProfiles profiles;

    public InternalUser(UUID uuid, boolean isLoaded) {
        super(uuid, isLoaded);
        this.profiles = new UserProfiles(this);
    }

    // The shared user has no profile, and stores the active one
    InternalUser(UserProfiles profiles, @Nullable UUID profile) {
        super(profiles.getUniqueId());
        this.profiles = profiles;
        this.profile = profile;
        if (profile == null) addHolder(profiles);
    }

    @Override
    public <T extends DataHolder> T getData(Class<T> holderClass) {
        var data = super.getData(holderClass);
        if (data != null) return data;
        // Fall back to data shared between profiles
        var shared = profiles.getShared();
        return shared != null && shared != this ? shared.getData(holderClass) : null;
    }

    @Override
    protected AuroraUser getHolderUser() {
        // Shared holders resolve to the user of the active profile
        return profile == null ? profiles.getCurrent() : this;
    }

    // Takes over the data of a loaded user
    void loadFrom(InternalUser user) {
        synchronized (getSerializeLock()) {
            profile = user.profile;
            profiles = user.profiles;
            initData(user.getConfiguration(), Set.of());
            getDataHolders().clear();
            user.getDataHolders().forEach(this::addHolder);
            setLoaded(true);
        }
    }

    void moveHolders(InternalUser to, Predicate<UserDataHolder> filter) {
        for (var holder : List.copyOf(getDataHolders())) {
            if (!filter.test(holder)) continue;
            to.addHolder(holder);
            getDataHolders().remove(holder);
        }
    }
}
