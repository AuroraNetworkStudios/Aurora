package gg.auroramc.aurora.internal.user.storage;

import gg.auroramc.aurora.api.user.storage.UserStorage;
import gg.auroramc.aurora.api.user.storage.SaveReason;
import gg.auroramc.aurora.Aurora;
import gg.auroramc.aurora.api.user.AuroraUser;
import gg.auroramc.aurora.api.user.UserDataHolder;
import gg.auroramc.aurora.internal.user.InternalUser;
import gg.auroramc.aurora.internal.user.UserProfiles;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.function.Consumer;

public class YamlStorage implements UserStorage {
    public DirectoryStream<Path> getFileStream() throws IOException {
        var file = new File(Aurora.getInstance().getDataFolder() + "/userdata");
        // Nobody saved yet
        file.mkdirs();
        return Files.newDirectoryStream(file.toPath(), "*.yml");
    }


    @Override
    public void loadUser(UUID uuid, Set<Class<? extends UserDataHolder>> dataHolders, Consumer<AuroraUser> handler) {
        final var start = System.nanoTime();
        var user = loadUser(uuid, dataHolders);
        final var end = System.nanoTime();
        Aurora.getUserManager().getLoadLatencyMeasure().addLatency(end - start);
        handler.accept(user);
    }

    @Override
    public AuroraUser loadUser(UUID uuid, Set<Class<? extends UserDataHolder>> dataHolders) {
        try {
            var data = read(uuid, getFile(uuid, null));
            var profiles = new HashMap<UUID, YamlConfiguration>();
            for (var profile : getStoredProfiles(uuid)) {
                profiles.put(profile, read(uuid, getFile(uuid, profile)));
            }
            return UserProfiles.load(uuid, data, profiles, dataHolders, Aurora.getLibConfig().getProfiles().getSharedData());
        } catch (IOException e) {
            Aurora.logger().severe("Failed to read the data file of player " + uuid + " error: " + e.getMessage());
            return notLoaded(uuid, dataHolders);
        }
    }

    private YamlConfiguration read(UUID uuid, File file) throws IOException {
        var data = new YamlConfiguration();
        if (!file.exists()) return data;
        try {
            data.load(file);
            return data;
        } catch (InvalidConfigurationException e) {
            // A broken file would otherwise load as empty, and the next save would make that permanent
            var broken = new File(file.getParentFile(), file.getName() + ".broken-" + System.currentTimeMillis());
            Aurora.logger().severe("The data file of player " + uuid + " is broken, it's moved to " + broken.getName()
                    + " and they start with empty data. Fix that file and put it back while the server is stopped to restore it. Error: " + e.getMessage());
            if (!file.renameTo(broken)) throw new IOException("Couldn't move the broken file, not loading them so it isn't overwritten");
            return new YamlConfiguration();
        }
    }

    private AuroraUser notLoaded(UUID uuid, Set<Class<? extends UserDataHolder>> dataHolders) {
        var user = new InternalUser(uuid, false);
        user.initData(null, dataHolders);
        return user;
    }

    // <player>.yml for shared data, <player>/<profile>.yml for each profile
    private File getFile(UUID uuid, @Nullable UUID profile) {
        return profile == null
                ? new File(Aurora.getInstance().getDataFolder() + "/userdata", uuid + ".yml")
                : new File(getProfileFolder(uuid), profile + ".yml");
    }

    private File getProfileFolder(UUID uuid) {
        return new File(Aurora.getInstance().getDataFolder() + "/userdata", uuid.toString());
    }

    private List<UUID> getStoredProfiles(UUID uuid) throws IOException {
        var folder = getProfileFolder(uuid);
        if (!folder.exists()) return List.of();
        var files = folder.list((dir, name) -> name.endsWith(".yml"));
        if (files == null) throw new IOException("Couldn't list the files in " + folder);
        return Arrays.stream(files).map(name -> UUID.fromString(name.replace(".yml", ""))).toList();
    }

    @Override
    public boolean saveUser(AuroraUser user, SaveReason reason) {
        return prepareSave(user, reason).write();
    }

    @Override
    public PendingSave prepareSave(AuroraUser user, SaveReason reason) {
        var uuid = user.getUniqueId();
        var profiles = UserProfiles.of(user);
        var removed = profiles.getRemoved();
        var claimedBy = profiles.getClaimedBy();
        // Files are always written as a whole, so every holder in them counts as saved. Concurrent changes mark them dirty again.
        var taken = new ArrayList<UserDataHolder>();
        // Ordered, the player's own file is written last
        var files = new LinkedHashMap<File, String>();
        try {
            for (var profile : profiles.getUsers()) {
                // Skip unchanged profiles
                if (profile.getProfile() != null && !profile.isDirty()) continue;
                synchronized (profile.getSerializeLock()) {
                    for (var holder : profile.getDataHolders()) {
                        if (holder.clearDirty()) taken.add(holder);
                    }
                    files.put(getFile(uuid, profile.getProfile()), profile.serializeToString());
                }
            }
        } catch (Exception e) {
            taken.forEach(holder -> holder.setDirty(true));
            Aurora.logger().severe("Failed to save user data for player: " + uuid + " error: " + e);
            return () -> false;
        }
        return () -> {
            if (write(uuid, files, removed)) {
                profiles.saved(removed, claimedBy);
                return true;
            }
            taken.forEach(holder -> holder.setDirty(true));
            return false;
        };
    }

    private synchronized boolean write(UUID uuid, Map<File, String> files, Set<UUID> removed) {
        try {
            final var start = System.nanoTime();
            for (var profile : removed) {
                Files.deleteIfExists(getFile(uuid, profile).toPath());
            }
            for (var entry : files.entrySet()) {
                write(entry.getKey(), entry.getValue());
            }
            final var end = System.nanoTime();
            Aurora.getUserManager().getSaveLatencyMeasure().addLatency(end - start);
            return true;
        } catch (Exception e) {
            Aurora.logger().severe("Failed to save user data for player: " + uuid + " error: " + e);
            return false;
        }
    }

    private static void write(File file, String data) throws IOException {
        file.getParentFile().mkdirs();
        // Written next to it and then moved over it, so a crash while writing can't leave a half written file
        var temp = new File(file.getParentFile(), file.getName() + ".tmp");
        Files.writeString(temp.toPath(), data, StandardCharsets.UTF_8);
        try {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    @Override
    public int bulkSaveUsers(List<AuroraUser> users, SaveReason reason) {
        int saved = 0;
        for (var user : users) {
            var success = saveUser(user, reason);
            if (success) saved++;
        }
        return saved;
    }

    @Override
    public void purgeUser(UUID uuid) {
        try {
            for (var profile : getStoredProfiles(uuid)) {
                getFile(uuid, profile).delete();
            }
        } catch (IOException e) {
            Aurora.logger().severe("Failed to purge the profiles of player " + uuid + " error: " + e.getMessage());
        }
        // Only succeeds if the folder is empty, so files moved aside as broken are kept
        getProfileFolder(uuid).delete();
        var file = getFile(uuid, null);
        if (file.exists()) {
            file.delete();
        }
    }

    @Override
    public void dispose() {
        // nothing to dispose
    }
}
