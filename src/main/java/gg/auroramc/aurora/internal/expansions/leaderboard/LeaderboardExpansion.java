package gg.auroramc.aurora.internal.expansions.leaderboard;

import com.google.common.collect.Maps;
import gg.auroramc.aurora.Aurora;
import gg.auroramc.aurora.api.AuroraAPI;
import gg.auroramc.aurora.api.leaderboard.LbEntry;
import gg.auroramc.aurora.api.leaderboard.Leaderboards;
import gg.auroramc.aurora.api.user.AuroraUser;
import gg.auroramc.aurora.internal.expansions.AuroraExpansion;
import gg.auroramc.aurora.internal.expansions.leaderboard.storage.BoardOwner;
import gg.auroramc.aurora.internal.expansions.leaderboard.storage.BoardValue;
import gg.auroramc.aurora.internal.expansions.leaderboard.storage.LeaderboardStorage;
import gg.auroramc.aurora.internal.placeholder.PlaceholderHandlerRegistry;
import gg.auroramc.aurora.internal.user.UserProfilesHolder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import javax.annotation.Nullable;

public class LeaderboardExpansion implements AuroraExpansion, Leaderboards, Listener {
    private final Map<UUID, Object> updateLocks = Maps.newConcurrentMap();
    private final Map<String, List<LbEntry>> boards = Maps.newConcurrentMap();
    private final Map<String, LbDescriptor> descriptors = Maps.newConcurrentMap();
    private final Map<String, Long> boardSizes = Maps.newConcurrentMap();
    private volatile LeaderboardStorage storage;
    private volatile boolean hooked = false;

    public record LbDescriptor(String name, Function<AuroraUser, Double> valueMapper,
                               Function<LbEntry, String> formatMapper, int cacheSize, double minValue) {
    }

    public void setStorage(LeaderboardStorage storage) {
        // Swapped first, so a leaderboard task starting meanwhile doesn't get the closed one
        var previous = this.storage;
        this.storage = storage;
        previous.dispose();
    }

    @Override
    public void hook() {
        storage = LeaderboardStorage.forUserStorage(Aurora.getUserManager().getStorage());

        PlaceholderHandlerRegistry.addHandler(new LbPlaceholderHandler(this));

        for (var board : descriptors.keySet()) {
            registerPreventPermission(board);
        }
        hooked = true;

        for (var board : descriptors.keySet()) {
            boards.putIfAbsent(board, List.of());
            boards.put(board, storage.getTopEntries(board, descriptors.get(board).cacheSize));
            boardSizes.put(board, storage.getTotalEntryCount(board));
        }
    }

    public void updateLeaderBoards() {
        for (var board : descriptors.keySet()) {
            boards.put(board, storage.getTopEntries(board, descriptors.get(board).cacheSize));
            boardSizes.put(board, storage.getTotalEntryCount(board));
        }

        Bukkit.getOnlinePlayers().forEach(player -> {
            if (Bukkit.isStopping() || Aurora.isDisabling()) return;
            var user = Aurora.getUserManager().getUser(player.getUniqueId());
            user.getLeaderboardEntries().putAll(storage.getPlayerEntries(player.getUniqueId(), user.getProfile()));
        });

        Aurora.logger().debug("Leaderboards updated.");
    }

    @Override
    public boolean canHook() {
        return true;
    }

    private Object getUpdateLock(UUID uuid) {
        return updateLocks.computeIfAbsent(uuid, k -> new Object());
    }

    /**
     * Registers a new leaderboard board.
     * Call this method in your plugin onLoad method.
     *
     * @param board       the name of the board
     * @param valueMapper a function that maps a user to a value
     * @param cacheSize   the size of the cache
     */
    public void registerBoard(String board, Function<AuroraUser, Double> valueMapper, int cacheSize) {
        registerBoard(board, valueMapper, (e) -> AuroraAPI.formatNumber(e.getValue()), cacheSize, 0D);
    }

    /**
     * Registers a new leaderboard board.
     * Call this method in your plugin onLoad method.
     *
     * @param board        the name of the board
     * @param valueMapper  a function that maps a user to a value
     * @param formatMapper a function that maps a leaderboard entry value to a string
     * @param cacheSize    the size of the cache
     */
    public void registerBoard(String board, Function<AuroraUser, Double> valueMapper, Function<LbEntry, String> formatMapper, int cacheSize) {
        registerBoard(board, valueMapper, formatMapper, cacheSize, 0D);
    }

    /**
     * Registers a new leaderboard board.
     * Call this method in your plugin onLoad method.
     *
     * @param board        the name of the board
     * @param valueMapper  a function that maps a user to a value
     * @param formatMapper a function that maps a leaderboard entry value to a string
     * @param cacheSize    the size of the cache
     * @param minValue     the minimum value to be displayed on the leaderboard
     */
    public void registerBoard(String board, Function<AuroraUser, Double> valueMapper, Function<LbEntry, String> formatMapper, int cacheSize, double minValue) {
        descriptors.put(board, new LbDescriptor(board, valueMapper, formatMapper, cacheSize, minValue));
        // Boards registered after the expansion hooked (e.g. in a plugin's onEnable) need their permission registered here
        if (hooked) {
            registerPreventPermission(board);
        }
    }

    /**
     * Registers the aurora.leaderboard.prevent.&lt;board&gt; permission (and the wildcard) with default false,
     * otherwise Bukkit would treat it as an op permission and exclude every op from the leaderboard.
     */
    private void registerPreventPermission(String board) {
        var pm = Bukkit.getPluginManager();

        var wildcard = pm.getPermission("aurora.leaderboard.prevent.*");
        if (wildcard == null) {
            wildcard = new Permission("aurora.leaderboard.prevent.*", PermissionDefault.FALSE);
            pm.addPermission(wildcard);
        }

        var name = "aurora.leaderboard.prevent." + board;
        if (pm.getPermission(name) == null) {
            var perm = new Permission(name, PermissionDefault.FALSE);
            pm.addPermission(perm);
            perm.addParent(wildcard, true);
        }
    }

    /**
     * Get the leaderboard list.
     *
     * @param board the name of the board
     * @return the leaderboard list
     */
    public List<LbEntry> getBoard(String board) {
        return boards.getOrDefault(board, List.of());
    }

    /**
     * Get the actual size of a leaderboard.
     *
     * @param board the name of the board
     * @return the size of the leaderboard
     */
    public long getBoardSize(String board) {
        return boardSizes.getOrDefault(board, 0L);
    }

    /**
     * Load the user leaderboard entries for every board, those of the profile they play.
     *
     * @param user user to load them for
     * @return a map of leaderboard entries
     */
    public CompletableFuture<Map<String, LbEntry>> loadUser(AuroraUser user) {
        return CompletableFuture.supplyAsync(() -> {
            synchronized (getUpdateLock(user.getUniqueId())) {
                return loadEntries(user);
            }
        });
    }

    private Map<String, LbEntry> loadEntries(AuroraUser user) {
        var legacy = user.getData(UserProfilesHolder.class).getLegacy();
        if (legacy != null) storage.claimEntries(user.getUniqueId(), legacy);
        return storage.getPlayerEntries(user.getUniqueId(), user.getProfile());
    }

    /**
     * Stores the values of the profile a player leaves, and loads the entries of the one they play now.
     */
    public void switchProfile(AuroraUser from, AuroraUser to) {
        var owner = getOwner(from);
        // Now, not later on another thread: what the player has may already be from the new profile then
        var values = new HashSet<BoardValue>();
        for (var board : descriptors.keySet()) {
            populateBoardValues(from, from.getPlayer(), values, board);
        }
        CompletableFuture.runAsync(() -> {
            synchronized (getUpdateLock(from.getUniqueId())) {
                if (owner != null && !values.isEmpty()) storage.updateEntry(owner, values);
                to.getLeaderboardEntries().putAll(loadEntries(to));
            }
        });
    }

    public CompletableFuture<Void> removeProfile(UUID uuid, UUID profile) {
        return CompletableFuture.runAsync(() -> {
            synchronized (getUpdateLock(uuid)) {
                storage.removeEntries(uuid, profile);
            }
        });
    }

    // Null if their profile was deleted, it isn't on the boards anymore
    private @Nullable BoardOwner getOwner(AuroraUser user) {
        var profile = user.getProfile();
        var provider = Aurora.getUserManager().getProfileProvider();
        if (profile == null || provider == null) return new BoardOwner(user.getUniqueId(), profile, null);
        return provider.isDeleted(profile) ? null : new BoardOwner(user.getUniqueId(), profile, provider.getName(profile));
    }

    public @Nullable LbDescriptor getBoardDescriptor(String board) {
        return descriptors.get(board);
    }

    public CompletableFuture<Void> clearBoard(String board) {
        return CompletableFuture.runAsync(() -> {
            storage.clearBoard(board);
        });
    }

    public CompletableFuture<Void> bulkUpdateUsers(Map<UUID, Collection<String>> data) {
        return CompletableFuture.runAsync(() -> {
            var toUpdate = new HashMap<BoardOwner, Set<BoardValue>>(data.size());
            for (var entry : data.entrySet()) {
                var user = Aurora.getUserManager().getUser(entry.getKey());
                if (user == null || !user.isLoaded()) {
                    continue;
                }
                var owner = getOwner(user);
                if (owner == null) continue;
                var player = user.getPlayer();

                var values = new HashSet<BoardValue>(entry.getValue().size());

                for (var board : entry.getValue()) {
                    populateBoardValues(user, player, values, board);
                }

                if (!values.isEmpty()) {
                    toUpdate.put(owner, values);
                }
            }
            if (!toUpdate.isEmpty()) {
                storage.bulkUpdateEntries(toUpdate);
            }
        });
    }

    private void populateBoardValues(AuroraUser user, Player player, HashSet<BoardValue> values, String board) {
        if (player != null && player.hasPermission("aurora.leaderboard.prevent." + board)) {
            return;
        }
        double value = descriptors.get(board).valueMapper.apply(user);
        if (value >= descriptors.get(board).minValue) {
            values.add(new BoardValue(board, value));
        }
    }

    /**
     * Updates the player on the leaderboard in the storage.
     *
     * @param updateBoards name of the boards to update
     * @param user         user to update
     */
    public CompletableFuture<Void> updateUser(AuroraUser user, Collection<String> updateBoards) {
        return CompletableFuture.runAsync(() -> {
            synchronized (getUpdateLock(user.getUniqueId())) {
                var owner = getOwner(user);
                if (owner == null) return;
                var player = user.getPlayer();
                var toUpdate = new HashSet<BoardValue>(updateBoards.isEmpty() ? descriptors.keySet().size() : updateBoards.size());

                for (var board : updateBoards.isEmpty() ? descriptors.keySet() : updateBoards) {
                    populateBoardValues(user, player, toUpdate, board);
                }

                if (!toUpdate.isEmpty()) {
                    storage.updateEntry(owner, toUpdate);
                }
            }
        });
    }

    /**
     * Updates the player cached values in the leaderboard.
     *
     * @param updateBoards name of the boards to update
     * @param user         user to update
     */
    public CompletableFuture<Void> updateUser(AuroraUser user, String... updateBoards) {
        var player = user.getPlayer();
        var owner = getOwner(user);
        if (owner == null) return CompletableFuture.completedFuture(null);

        for (var board : updateBoards.length == 0 ? descriptors.keySet() : Arrays.asList(updateBoards)) {
            if (player != null && player.hasPermission("aurora.leaderboard.prevent." + board)) {
                continue;
            }
            double value = descriptors.get(board).valueMapper.apply(user);
            if (value >= descriptors.get(board).minValue) {
                var entries = user.getLeaderboardEntries();
                if (entries.containsKey(board)) {
                    entries.get(board).setValue(value);
                } else {
                    entries.put(board, new LbEntry(user.getUniqueId(), player.getName(), board, value, 0, owner.profile(), owner.profileName()));
                }
            }
        }
        // Didn't change the method signature because it's used in a lot of places
        return CompletableFuture.completedFuture(null);
    }

    public String formatValue(LbEntry entry) {
        var mapper = descriptors.get(entry.getBoard()).formatMapper;
        if (mapper != null) {
            return mapper.apply(entry);
        } else {
            return AuroraAPI.formatNumber(entry.getValue());
        }
    }

    public Set<String> getBoards() {
        return descriptors.keySet();
    }

    public String getEmptyPlaceholder() {
        return Aurora.getLibConfig().getLeaderboards().getEmptyPlaceholder();
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        updateLocks.remove(event.getPlayer().getUniqueId());
    }

    public void dispose() {
        storage.dispose();
    }
}
