package gg.auroramc.aurora.internal.expansions.leaderboard.storage.sqlite;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import gg.auroramc.aurora.Aurora;
import gg.auroramc.aurora.api.leaderboard.LbEntry;
import gg.auroramc.aurora.internal.expansions.leaderboard.storage.BoardOwner;
import gg.auroramc.aurora.internal.expansions.leaderboard.storage.BoardValue;
import gg.auroramc.aurora.internal.expansions.leaderboard.storage.LeaderboardStorage;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.Nullable;

import java.sql.*;
import java.util.*;

public class SqliteLeaderboardStorage implements LeaderboardStorage {
    private HikariDataSource dataSource;

    private final static String table = """
                    CREATE TABLE IF NOT EXISTS aurora_leaderboard
                    (
                        id           INTEGER PRIMARY KEY AUTOINCREMENT,
                        player_uuid  VARCHAR(36) NOT NULL,
                        name         VARCHAR(50) NOT NULL,
                        board        VARCHAR(50) NOT NULL,
                        value        DOUBLE DEFAULT 0.0,
                        profile      VARCHAR(36) NOT NULL DEFAULT '',
                        profile_name VARCHAR(255),
                        UNIQUE (player_uuid, profile, board)
                    );
            """;

    private final static String[] indexes = new String[]{
            "CREATE INDEX idx_board_value ON aurora_leaderboard (board, value);",
            "CREATE INDEX idx_player_board ON aurora_leaderboard (player_uuid, board);"
    };


    public SqliteLeaderboardStorage() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:sqlite:" + Aurora.getInstance().getDataFolder() + "/leaderboards.db");
        config.setConnectionTestQuery("SELECT 1");
        config.setMaximumPoolSize(10);
        config.setPoolName("aurora-leaderboard-pool");
        config.setDriverClassName("org.sqlite.JDBC");

        this.dataSource = new HikariDataSource(config);

        try (Connection conn = connection(); Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("PRAGMA busy_timeout = 5000;");
            stmt.executeUpdate("PRAGMA journal_mode = WAL;");
            stmt.executeUpdate("PRAGMA synchronous = NORMAL;");
            stmt.executeUpdate("PRAGMA journal_size_limit = 6144000;");
            stmt.executeUpdate(table);
            addProfiles(conn);
            for (String index : indexes) {
                createIndexIfNotExists(conn, index);
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    // Migrates tables without profile columns. SQLite can't alter unique constraints, so the table is recreated.
    private void addProfiles(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            try (ResultSet rs = stmt.executeQuery("SELECT 1 FROM pragma_table_info('aurora_leaderboard') WHERE name = 'profile'")) {
                if (rs.next()) return;
            }
            conn.setAutoCommit(false);
            try {
                stmt.executeUpdate("ALTER TABLE aurora_leaderboard RENAME TO aurora_leaderboard_old");
                stmt.executeUpdate(table);
                stmt.executeUpdate("INSERT INTO aurora_leaderboard (player_uuid, name, board, value) SELECT player_uuid, name, board, value FROM aurora_leaderboard_old");
                stmt.executeUpdate("DROP TABLE aurora_leaderboard_old");
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    private void createIndexIfNotExists(Connection conn, String index) throws SQLException {
        String indexName = index.split(" ")[2];
        String checkIndexQuery = "PRAGMA index_list('aurora_leaderboard')";

        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(checkIndexQuery)) {
            boolean exists = false;
            while (rs.next()) {
                if (indexName.equals(rs.getString("name"))) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                try (Statement createStmt = conn.createStatement()) {
                    createStmt.executeUpdate(index);
                }
            }
        }
    }

    private Connection connection() {
        try {
            return dataSource.getConnection();
        } catch (SQLException e) {
            e.printStackTrace();
            throw new RuntimeException("Failed to connect to the database", e);
        }
    }

    @Override
    public List<LbEntry> getTopEntries(String board, int limit) {
        List<LbEntry> entries = new ArrayList<>();
        String query = "SELECT player_uuid, name, board, value, profile, profile_name, " +
                "RANK() OVER (ORDER BY value DESC) as position " +
                "FROM aurora_leaderboard WHERE board = ? " +
                "ORDER BY value DESC LIMIT ?";

        try (Connection conn = connection();
             PreparedStatement ps = conn.prepareStatement(query)) {
            ps.setString(1, board);
            ps.setInt(2, limit);

            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                UUID uuid = UUID.fromString(rs.getString("player_uuid"));
                String name = rs.getString("name");
                String boardName = rs.getString("board");
                double value = rs.getDouble("value");
                long position = rs.getLong("position");

                entries.add(new LbEntry(uuid, name, boardName, value, position,
                        BoardOwner.fromColumn(rs.getString("profile")), rs.getString("profile_name")));
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }

        return entries;
    }

    @Override
    public Map<String, LbEntry> getPlayerEntries(UUID uuid, @Nullable UUID profile) {
        Map<String, LbEntry> entries = new HashMap<>();

        String query = """
                    WITH RankedEntries AS (
                        SELECT
                            player_uuid,
                            name,
                            board,
                            value,
                            profile,
                            profile_name,
                            RANK() OVER (PARTITION BY board ORDER BY value DESC) as position
                        FROM aurora_leaderboard
                    )
                    SELECT player_uuid, name, board, value, profile, profile_name, position
                    FROM RankedEntries
                    WHERE player_uuid = ? AND profile = ?
                """;

        try (Connection conn = connection();
             PreparedStatement ps = conn.prepareStatement(query)) {

            ps.setString(1, uuid.toString());
            ps.setString(2, BoardOwner.toColumn(profile));

            ResultSet rs = ps.executeQuery();
            while (rs.next()) {
                String boardName = rs.getString("board");
                String name = rs.getString("name");
                double value = rs.getDouble("value");
                long position = rs.getLong("position");

                entries.put(boardName, new LbEntry(uuid, name, boardName, value, position,
                        BoardOwner.fromColumn(rs.getString("profile")), rs.getString("profile_name")));
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }

        return entries;
    }

    @Override
    public long getTotalEntryCount(String board) {
        String query = "SELECT COUNT(*) as total FROM aurora_leaderboard WHERE board = ?";
        try (Connection conn = connection();
             PreparedStatement ps = conn.prepareStatement(query)) {
            ps.setString(1, board);

            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                return rs.getLong("total");
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }

        return 0;
    }

    @Override
    public void clearBoard(String board) {
        String query = "DELETE FROM aurora_leaderboard WHERE board = ?";

        try (Connection conn = connection();
             PreparedStatement ps = conn.prepareStatement(query)) {
            ps.setString(1, board);
            ps.executeUpdate();
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    @Override
    public void updateEntry(BoardOwner owner, Set<BoardValue> values) {
        String query = "INSERT INTO aurora_leaderboard (player_uuid, name, board, value, profile, profile_name) " +
                "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT(player_uuid, profile, board) " +
                "DO UPDATE SET value = ?, name = ?, profile_name = COALESCE(?, profile_name)";

        try (Connection conn = connection();
             PreparedStatement ps = conn.prepareStatement(query)) {

            var name = Bukkit.getOfflinePlayer(owner.player()).getName();

            for (BoardValue boardValue : values) {
                bind(ps, owner, name, boardValue);
                ps.addBatch();
            }

            ps.executeBatch();

        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    @Override
    public void bulkUpdateEntries(Map<BoardOwner, Set<BoardValue>> values) {
        String query = "INSERT INTO aurora_leaderboard (player_uuid, name, board, value, profile, profile_name) " +
                "VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT(player_uuid, profile, board) " +
                "DO UPDATE SET value = ?, name = ?, profile_name = COALESCE(?, profile_name)";

        final int BATCH_SIZE = 50;
        int batchCount = 0;

        try (Connection conn = connection();
             PreparedStatement ps = conn.prepareStatement(query)) {

            for (Map.Entry<BoardOwner, Set<BoardValue>> entry : values.entrySet()) {
                var name = Bukkit.getOfflinePlayer(entry.getKey().player()).getName();

                for (BoardValue boardValue : entry.getValue()) {
                    bind(ps, entry.getKey(), name, boardValue);
                    ps.addBatch();

                    batchCount++;

                    // Execute and clear the batch if the batch size limit is reached
                    if (batchCount >= BATCH_SIZE) {
                        ps.executeBatch();
                        ps.clearBatch();
                        batchCount = 0;
                    }
                }
            }

            if (batchCount > 0) {
                ps.executeBatch();
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    private static void bind(PreparedStatement ps, BoardOwner owner, String name, BoardValue boardValue) throws SQLException {
        ps.setString(1, owner.player().toString());
        ps.setString(2, name);
        ps.setString(3, boardValue.board());
        ps.setDouble(4, boardValue.value());
        ps.setString(5, BoardOwner.toColumn(owner.profile()));
        ps.setString(6, owner.profileName());
        ps.setDouble(7, boardValue.value());
        ps.setString(8, name);
        ps.setString(9, owner.profileName());
    }

    @Override
    public void claimEntries(UUID uuid, UUID profile) {
        String claim = "UPDATE OR IGNORE aurora_leaderboard SET profile = ? WHERE player_uuid = ? AND profile = ''";

        try (Connection conn = connection()) {
            try (PreparedStatement ps = conn.prepareStatement(claim)) {
                ps.setString(1, profile.toString());
                ps.setString(2, uuid.toString());
                ps.executeUpdate();
            }
            // Remove leftovers of boards where the profile already has an entry
            delete(conn, uuid, null);
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    @Override
    public void removeEntries(UUID uuid, UUID profile) {
        try (Connection conn = connection()) {
            delete(conn, uuid, profile);
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    private static void delete(Connection conn, UUID uuid, @Nullable UUID profile) throws SQLException {
        String query = "DELETE FROM aurora_leaderboard WHERE player_uuid = ? AND profile = ?";
        try (PreparedStatement ps = conn.prepareStatement(query)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, BoardOwner.toColumn(profile));
            ps.executeUpdate();
        }
    }

    @Override
    public void dispose() {
        dataSource.close();
    }
}
