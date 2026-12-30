package gg.auroramc.aurora.api.user;

import gg.auroramc.aurora.Aurora;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public abstract class UserDataHolder implements DataHolder {
    protected AtomicReference<UUID> uuid = new AtomicReference<>();
    // Set it AFTER changing the data, never before: a save clears it when it takes the data, so a mark made before a
    // change that lands after the save took the data would be lost along with the change.
    protected final AtomicBoolean dirty = new AtomicBoolean(false);
    // The user this data belongs to, which isn't always the one in the cache (like a player loaded to be edited offline)
    private volatile AuroraUser owner;

    void setOwner(AuroraUser owner) {
        this.owner = owner;
    }

    public void setUuid(UUID uuid) {
        this.uuid.set(uuid);
    }

    public UUID getUniqueId() {
        return uuid.get();
    }

    public AuroraUser getUser() {
        var owner = this.owner;
        return owner != null ? owner.getHolderUser() : Aurora.getUserManager().getUser(uuid.get());
    }

    /**
     * Whether this holder manages profile specific data on its own. If true, a single instance is shared between all
     * profiles of the player instead of having one per profile.
     *
     * @see ProfileProvider
     */
    public boolean isProfileAware() {
        return false;
    }

    @Nullable
    public Player getPlayer() {
        return Bukkit.getPlayer(uuid.get());
    }

    @NotNull
    public OfflinePlayer getOfflinePlayer() {
        return Bukkit.getOfflinePlayer(uuid.get());
    }

    @Override
    public boolean isDirty() {
        return dirty.get();
    }

    public void setDirty(boolean dirty) {
        this.dirty.set(dirty);
    }

    /**
     * Clears the dirty flag, for storages taking the data to save it.
     *
     * @return whether it was dirty
     */
    public boolean clearDirty() {
        return dirty.getAndSet(false);
    }
}
