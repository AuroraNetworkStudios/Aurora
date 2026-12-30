package gg.auroramc.aurora.internal.user.storage.sql;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import gg.auroramc.aurora.Aurora;
import gg.auroramc.aurora.api.user.AuroraUser;
import gg.auroramc.aurora.api.user.UserDataHolder;
import gg.auroramc.aurora.api.user.storage.SaveReason;
import gg.auroramc.aurora.api.user.storage.UserStorage;
import gg.auroramc.aurora.internal.user.InternalUser;
import gg.auroramc.aurora.internal.user.UserProfiles;
import lombok.SneakyThrows;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;

import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public class MySqlStorage implements UserStorage {
    private final HikariDataSource dataSource;
    private final DatabaseCredentials credentials;
    private final String tableName = "aurora_user_data";
    private final String syncTableName = "aurora_sync";
    // Created here with the other tables, used by MySqlLeaderboardStorage
    static final String LEADERBOARD_TABLE = "aurora_leaderboard";
    private final int networkLatency;
    private final int syncRetryCount;

    @SneakyThrows
    public MySqlStorage() {
        int poolSize = Aurora.getInstance().getConfig().getInt("mysql.pool-size", 10);
        networkLatency = Aurora.getInstance().getConfig().getInt("mysql.network-latency", 500);
        syncRetryCount = Aurora.getInstance().getConfig().getInt("mysql.sync-retry-count", 3);
        credentials = readCredentials();
        HikariConfig config = new HikariConfig();
        config.setPoolName("aurora-pool");
        config.setConnectionTimeout(5000);
        // config.setJdbcUrl("jdbc:mysql://" + credentials.host() + ":" + credentials.port() + "/" + credentials.database() + "?useSSL=" + credentials.ssl() + "&rewriteBatchedStatements=true");
        config.setJdbcUrl("jdbc:mysql://" + credentials.host() + ":" + credentials.port() + "/" + credentials.database() + "?useSSL=" + credentials.ssl());
        config.setUsername(credentials.username());
        config.setPassword(credentials.password());
        config.setMaximumPoolSize(poolSize);
        dataSource = new HikariDataSource(config);
        createTable();
    }

    /**
     * The next players in the database after the given one, in order. Unlike paging with an offset, nobody is skipped
     * if players are added or removed meanwhile.
     *
     * @param after the last player of the previous batch, or an empty string for the first batch
     */
    public List<String> getUserIdsAfter(String after, int limit) {
        List<String> ids = new ArrayList<>();
        String query = "SELECT player_uuid FROM " + tableName + " WHERE player_uuid > ? GROUP BY player_uuid ORDER BY player_uuid LIMIT ?";

        try (Connection conn = connection();
             PreparedStatement ps = conn.prepareStatement(query)) {
            ps.setString(1, after);
            ps.setInt(2, limit);

            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getString("player_uuid"));
                }
            }
        } catch (SQLException e) {
            // Not an empty list, a migration would think there is nobody to migrate
            throw new IllegalStateException("Failed to list the players in the database", e);
        }

        return ids;
    }

    public Set<String> getUserIds(int limit, int offset) {
        Set<String> ids = new HashSet<>();
        // DISTINCT with ORDER BY id is refused by MySQL 5.7+ in its default mode
        String query = "SELECT player_uuid FROM " + tableName + " GROUP BY player_uuid ORDER BY player_uuid LIMIT ? OFFSET ?";

        try (Connection conn = connection();
             PreparedStatement ps = conn.prepareStatement(query)) {
            ps.setInt(1, limit);
            ps.setInt(2, offset);

            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                ids.add(rs.getString("player_uuid"));
            }
        } catch (SQLException e) {
            // Not an empty list, a migration would think there is nobody to migrate
            throw new IllegalStateException("Failed to list the players in the database", e);
        }

        return ids;
    }

    @Override
    public void loadUser(UUID uuid, Set<Class<? extends UserDataHolder>> dataHolders, Consumer<AuroraUser> handler) {
        loadUser(uuid, dataHolders, syncRetryCount, handler);
    }

    @Override
    public AuroraUser loadUser(UUID uuid, Set<Class<? extends UserDataHolder>> dataHolders) {
        try (Connection connection = connection()) {
            return loadUserForReal(connection, uuid, dataHolders);
        } catch (Exception e) {
            return notLoaded(uuid, dataHolders);
        }
    }

    public void loadUser(UUID uuid, Set<Class<? extends UserDataHolder>> dataHolders, int count, Consumer<AuroraUser> handler) {
        Bukkit.getAsyncScheduler().runDelayed(Aurora.getInstance(), (task) -> {
            var handled = new AtomicBoolean(false);
            try {
                try (Connection connection = connection()) {
                    if (!Aurora.getUserManager().isOnline(uuid)) {
                        Aurora.logger().debug("Player: " + uuid + " is left, aborting load.");
                        return;
                    }
                    if (count <= 0) {
                        Aurora.logger().debug("We are still in sync lock after " + syncRetryCount + " retry for player: " + uuid + ". We won't wait anymore. Loading form database...");
                        var user = loadUserForReal(connection, uuid, dataHolders);
                        if (user == null) return;
                        handled.set(true);
                        handler.accept(user);
                        // Only for a session that started, a player who left meanwhile would keep it forever
                        if (Aurora.getUserManager().isOnline(uuid)) createSyncFlag(uuid, connection);
                        Aurora.logger().debug("Player: " + uuid + " loaded from database.");
                        return;
                    }

                    if (!isLocked(uuid, connection)) {
                        var user = loadUserForReal(connection, uuid, dataHolders);
                        if (user == null) return;
                        handled.set(true);
                        handler.accept(user);
                        // Only for a session that started, a player who left meanwhile would keep it forever
                        if (Aurora.getUserManager().isOnline(uuid)) createSyncFlag(uuid, connection);
                        Aurora.logger().debug("Player: " + uuid + " loaded from database.");
                    } else {
                        Aurora.logger().debug("Sync lock detected for player: " + uuid + ", retrying...");
                        loadUser(uuid, dataHolders, count - 1, handler);
                    }
                }
            } catch (Exception e) {
                // The handler has to hear about it, otherwise they would stay unloaded for the whole session
                Aurora.logger().severe("Failed to load user data for player: " + uuid + " error: " + e.getMessage());
                if (!handled.get()) handler.accept(notLoaded(uuid, dataHolders));
            }
        }, networkLatency, TimeUnit.MILLISECONDS);
    }

    public AuroraUser loadUserForReal(Connection connection, UUID uuid, Set<Class<? extends UserDataHolder>> dataHolders) {
        String loadQuery = "SELECT * FROM " + tableName + " WHERE player_uuid=?;";

        final var start = System.nanoTime();
        try (PreparedStatement statement = connection.prepareStatement(loadQuery)) {
            statement.setString(1, uuid.toString());

            try (ResultSet resultSet = statement.executeQuery()) {
                var config = new YamlConfiguration();
                var profiles = new HashMap<UUID, YamlConfiguration>();

                while (resultSet.next()) {
                    String profile = resultSet.getString("profile");
                    String holder = resultSet.getString("holder");
                    String rawYaml = resultSet.getString("data");
                    var section = new YamlConfiguration();
                    section.loadFromString(rawYaml);
                    var data = profile.isEmpty() ? config : profiles.computeIfAbsent(UUID.fromString(profile), id -> new YamlConfiguration());
                    data.set(holder, section);
                }

                var user = UserProfiles.load(uuid, config, profiles, dataHolders, Aurora.getLibConfig().getProfiles().getSharedData());
                final var end = System.nanoTime();
                Aurora.getUserManager().getLoadLatencyMeasure().addLatency(end - start);
                return user;
            }
        } catch (Exception e) {
            Aurora.logger().severe("Failed to load user data for player: " + uuid + " error: " + e.getMessage());
            return notLoaded(uuid, dataHolders);
        }
    }

    @Override
    public boolean saveUser(AuroraUser user, SaveReason reason) {
        return prepareSave(user, reason).write();
    }

    @Override
    public PendingSave prepareSave(AuroraUser user, SaveReason reason) {
        var taken = new ArrayList<UserDataHolder>();
        PlayerRows rows;
        try {
            rows = takeRows(user, taken);
        } catch (Exception e) {
            taken.forEach(holder -> holder.setDirty(true));
            Aurora.logger().severe("Failed to save user data for player: " + user.getUniqueId() + " error: " + e);
            return () -> false;
        }
        return () -> {
            if (write(rows, reason)) {
                rows.profiles().saved(rows.removed(), rows.claimedBy());
                return true;
            }
            taken.forEach(holder -> holder.setDirty(true));
            return false;
        };
    }

    private record Row(String profile, String holder, String data) {
    }

    // Pending changes of a player across all profiles
    private record PlayerRows(UserProfiles profiles, List<Row> rows, Set<UUID> removed, UUID claimedBy) {
    }

    // Collects the dirty holders into taken, which must be marked dirty again if the save fails
    private PlayerRows takeRows(AuroraUser user, List<UserDataHolder> taken) {
        var profiles = UserProfiles.of(user);
        var removed = profiles.getRemoved();
        var claimedBy = profiles.getClaimedBy();
        var rows = new ArrayList<Row>();
        for (var profileUser : profiles.getUsers()) {
            var profile = profileUser.getProfile() == null ? "" : profileUser.getProfile().toString();
            synchronized (profileUser.getSerializeLock()) {
                for (var holder : profileUser.getDataHolders()) {
                    // Before serializing it, so a change made meanwhile marks it again and is saved next time
                    if (!holder.clearDirty()) continue;
                    taken.add(holder);
                    var data = new YamlConfiguration();
                    holder.serializeInto(data);
                    rows.add(new Row(profile, holder.getId().toString(), data.saveToString()));
                }
            }
        }
        return new PlayerRows(profiles, rows, removed, claimedBy);
    }

    private void writeRows(PlayerRows player, Connection connection) throws SQLException {
        var uuid = player.profiles().getUniqueId();
        if (player.claimedBy() != null) claimRows(uuid, player.claimedBy(), connection);
        if (!player.removed().isEmpty()) removeProfiles(uuid, player.removed(), connection);
        if (player.rows().isEmpty()) return;

        String saveQuery = "INSERT INTO " + tableName + " (player_uuid, profile, holder, data) VALUES (?, ?, ?, ?) " +
                "ON DUPLICATE KEY UPDATE data=?;";

        try (PreparedStatement statement = connection.prepareStatement(saveQuery)) {
            for (var row : player.rows()) {
                statement.setString(1, uuid.toString());
                statement.setString(2, row.profile());
                statement.setString(3, row.holder());
                statement.setString(4, row.data());
                statement.setString(5, row.data());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    // Assigns all rows saved without a profile to the given profile, including data of plugins that aren't installed.
    // Shared data is written again in the same transaction.
    private void claimRows(UUID uuid, UUID profile, Connection connection) throws SQLException {
        String claimQuery = "UPDATE IGNORE " + tableName + " SET profile=? WHERE player_uuid=? AND profile='';";

        try (PreparedStatement statement = connection.prepareStatement(claimQuery)) {
            statement.setString(1, profile.toString());
            statement.setString(2, uuid.toString());
            statement.executeUpdate();
        }
    }

    private void removeProfiles(UUID uuid, Set<UUID> profiles, Connection connection) throws SQLException {
        String deleteQuery = "DELETE FROM " + tableName + " WHERE player_uuid=? AND profile=?;";

        try (PreparedStatement statement = connection.prepareStatement(deleteQuery)) {
            for (var profile : profiles) {
                statement.setString(1, uuid.toString());
                statement.setString(2, profile.toString());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }

    private static final int WRITE_ATTEMPTS = 3;

    private boolean write(PlayerRows rows, SaveReason reason) {
        for (int attempt = 1; ; attempt++) {
            try {
                writeOnce(rows, reason);
                return true;
            } catch (Exception e) {
                // Saves of different players at the same time can deadlock in MySQL, it asks to just try again
                if (isDeadlock(e) && attempt < WRITE_ATTEMPTS) {
                    sleepQuietly(20L * attempt);
                    continue;
                }
                Aurora.logger().severe("Failed to save user data for player: " + rows.profiles().getUniqueId() + " error: " + e);
                return false;
            }
        }
    }

    private void writeOnce(PlayerRows rows, SaveReason reason) throws SQLException {
        final var start = System.nanoTime();
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                writeRows(rows, connection);

                final var end = System.nanoTime();
                Aurora.getUserManager().getSaveLatencyMeasure().addLatency(end - start);

                if (reason == SaveReason.QUIT) {
                    removeSyncFlag(rows.profiles().getUniqueId(), connection);
                }

                connection.commit();
            } catch (SQLException e) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackError) {
                    e.addSuppressed(rollbackError);
                }
                throw e;
            }
        }
    }

    private static boolean isDeadlock(Throwable e) {
        for (var cause = e; cause != null; cause = cause.getCause()) {
            // 40001 is a deadlock or a lock wait timeout that was rolled back, 1213 is MySQL's deadlock error
            if (cause instanceof SQLException sql && ("40001".equals(sql.getSQLState()) || sql.getErrorCode() == 1213)) {
                return true;
            }
        }
        return false;
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public int bulkSaveUsers(List<AuroraUser> users, SaveReason reason) {
        // Marked again if the save fails
        var taken = new ArrayList<UserDataHolder>();
        var saved = new ArrayList<PlayerRows>();
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);

            for (var user : users) {
                var rows = takeRows(user, taken);
                writeRows(rows, connection);
                saved.add(rows);
            }

            if (reason == SaveReason.QUIT) {
                String deleteQuery = "DELETE FROM " + syncTableName + " WHERE player_uuid=?;";

                try (PreparedStatement statement = connection.prepareStatement(deleteQuery)) {
                    for (var user : users) {
                        statement.setString(1, user.getUniqueId().toString());
                        statement.addBatch();
                    }
                    statement.executeBatch();
                }
            }

            connection.commit();
            saved.forEach(rows -> rows.profiles().saved(rows.removed(), rows.claimedBy()));
            return users.size();
        } catch (Exception e) {
            taken.forEach(holder -> holder.setDirty(true));
            Aurora.logger().severe("Failed to save user data for players.");
            e.printStackTrace();
            return 0;
        }
    }

    @Override
    public void purgeUser(UUID uuid) {
        String deleteStmt = "DELETE FROM " + tableName + " WHERE player_uuid=?;";

        try {
            try (Connection connection = connection()) {
                try (PreparedStatement statement = connection.prepareStatement(deleteStmt)) {
                    statement.setString(1, uuid.toString());
                    statement.executeUpdate();
                }
            }
        } catch (Exception e) {
            Aurora.logger().severe("Failed to purge user data for player: " + uuid);
        }
    }

    private void createSyncFlag(UUID uuid, Connection connection) {
        String insertQuery = "INSERT INTO " + syncTableName + " (player_uuid) VALUES (?) ON DUPLICATE KEY UPDATE created=NOW();";

        try {
            final var start = System.nanoTime();
            try (PreparedStatement statement = connection.prepareStatement(insertQuery)) {
                statement.setString(1, uuid.toString());
                statement.executeUpdate();
            }
            final var end = System.nanoTime();
            Aurora.getUserManager().getSyncFlagLatencyMeasure().addLatency(end - start);
        } catch (SQLException e) {
            Aurora.logger().warning("Failed to add sync flag for player: " + uuid);
        }
    }

    // Part of the quit save's transaction: if it fails, MySQL may have rolled back the whole save, so it has to fail too
    private void removeSyncFlag(UUID uuid, Connection connection) throws SQLException {
        String deleteQuery = "DELETE FROM " + syncTableName + " WHERE player_uuid=?;";

        try (PreparedStatement statement = connection.prepareStatement(deleteQuery)) {
            statement.setString(1, uuid.toString());
            statement.executeUpdate();
        }
    }

    // Flags older than 2 days are ignored anyway, they are left behind by servers that crashed
    private void removeOldSyncFlags(Connection connection) {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM " + syncTableName + " WHERE created < NOW() - INTERVAL 2 DAY;");
        } catch (SQLException e) {
            Aurora.logger().warning("Failed to remove old sync flags: " + e.getMessage());
        }
    }

    private boolean isLocked(UUID uuid, Connection connection) {
        String query = "SELECT * FROM " + syncTableName + " WHERE player_uuid=? AND created > NOW() - INTERVAL 2 DAY;";

        try {
            try (PreparedStatement statement = connection.prepareStatement(query)) {
                statement.setString(1, uuid.toString());
                try (ResultSet resultSet = statement.executeQuery()) {
                    return resultSet.next();
                }
            }
        } catch (SQLException e) {
            Aurora.logger().warning("Error checking sync lock status for player: " + uuid);
            return false;
        }
    }

    private DatabaseCredentials readCredentials() {
        var config = Aurora.getInstance().getConfig();
        return new DatabaseCredentials(
                config.getString("mysql.host", "127.0.0.1"),
                config.getInt("mysql.port", 3306),
                config.getString("mysql.database", "AuroraCore"),
                config.getString("mysql.username"),
                config.getString("mysql.password"),
                config.getBoolean("mysql.ssl", false)
        );
    }

    // Also for MySqlLeaderboardStorage, which shares the pool
    Connection connection() throws SQLException {
        return dataSource.getConnection();
    }

    private void createTable() throws SQLException {
        try (Connection connection = connection()) {
            try (Statement statement = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                for (var schema : getTableSchema()) {
                    statement.execute(schema);
                }
            }
            addProfiles(connection, tableName, "ADD COLUMN profile VARCHAR(36) NOT NULL DEFAULT '' AFTER player_uuid, "
                    + "DROP INDEX unique_player_holder, ADD UNIQUE KEY unique_player_profile_holder (player_uuid, profile, holder)");
            addProfiles(connection, LEADERBOARD_TABLE, "ADD COLUMN profile VARCHAR(36) NOT NULL DEFAULT '', "
                    + "ADD COLUMN profile_name VARCHAR(255), DROP INDEX unique_player_board, "
                    + "ADD UNIQUE KEY unique_player_profile_board (player_uuid, profile, board)");
            try {
                convertToUtf8mb4(connection);
            } catch (SQLException e) {
                // Aurora works without it, only data with 4 byte characters (like emojis) can't be saved
                Aurora.logger().warning("Failed to convert the tables to utf8mb4, player data with emojis or other 4 byte characters can't be saved until they are. "
                        + "You can do it yourself: ALTER TABLE <table> CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci; for "
                        + tableName + ", " + syncTableName + " and " + LEADERBOARD_TABLE + ". Error: " + e.getMessage());
            }
            removeOldSyncFlags(connection);
        }
    }

    // Migrates tables without profile columns
    private void addProfiles(Connection connection, String table, String changes) throws SQLException {
        if (hasProfiles(connection, table)) return;
        Aurora.logger().info("Adding profiles to the table " + table + ", this happens once and can take a while on big tables...");
        try (Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE `" + table + "` " + changes);
        } catch (SQLException e) {
            // Another server may have migrated the table concurrently
            if (!hasProfiles(connection, table)) throw e;
        }
    }

    private boolean hasProfiles(Connection connection, String table) throws SQLException {
        String query = "SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = 'profile'";
        try (PreparedStatement ps = connection.prepareStatement(query)) {
            ps.setString(1, table);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    // Tables created before 3.0 use utf8 (3 bytes), saving data with emojis or other 4 byte characters fails there
    private void convertToUtf8mb4(Connection connection) throws SQLException {
        String query = "SELECT TABLE_NAME FROM information_schema.TABLES " +
                "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN (?, ?, ?) AND TABLE_COLLATION NOT LIKE 'utf8mb4\\_%'";
        var tables = new ArrayList<String>();
        try (PreparedStatement ps = connection.prepareStatement(query)) {
            ps.setString(1, tableName);
            ps.setString(2, syncTableName);
            ps.setString(3, LEADERBOARD_TABLE);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) tables.add(rs.getString(1));
            }
        }
        if (tables.isEmpty()) return;
        try (Statement statement = connection.createStatement()) {
            // If another server is using a table, give up quickly instead of waiting (the default is a year), every
            // query on that table would queue up behind this one meanwhile
            statement.execute("SET SESSION lock_wait_timeout = 10");
            try {
                for (var table : tables) {
                    Aurora.logger().info("Converting the table " + table + " to utf8mb4, this happens once and can take a while on big tables...");
                    statement.execute("ALTER TABLE `" + table + "` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
                    Aurora.logger().info("Converted the table " + table + " to utf8mb4");
                }
            } finally {
                // The connection goes back to the pool
                statement.execute("SET SESSION lock_wait_timeout = DEFAULT");
            }
        }
    }

    private AuroraUser notLoaded(UUID uuid, Set<Class<? extends UserDataHolder>> dataHolders) {
        var user = new InternalUser(uuid, false);
        user.initData(null, dataHolders);
        return user;
    }

    @SneakyThrows
    private String[] getTableSchema() {
        return new String(
                Aurora.getInstance().getResource("database/schema.sql").readAllBytes(),
                StandardCharsets.UTF_8)
                .replaceAll("%user_table%", tableName)
                .replaceAll("%sync_table%", syncTableName)
                .replaceAll("%leaderboard_table%", LEADERBOARD_TABLE)
                .split(";");
    }

    @Override
    public void dispose() {
        if (dataSource.isClosed()) return;
        dataSource.close();
    }
}
