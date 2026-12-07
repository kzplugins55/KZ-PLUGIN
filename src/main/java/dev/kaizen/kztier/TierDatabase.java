package dev.kaizen.kztier;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

public final class TierDatabase implements AutoCloseable {
    private final File dataFolder;
    private final Logger logger;
    private volatile TierService tiers;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "KZTiertest-SQLite");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean closed = new AtomicBoolean();
    private Connection connection;

    public TierDatabase(File dataFolder, Logger logger, TierService tiers) {
        this.dataFolder = dataFolder;
        this.logger = logger;
        this.tiers = tiers;
    }

    public CompletableFuture<Void> initialize() {
        return submit(ignoredConnection -> {
            File databaseFile = new File(dataFolder, "players.db");
            File parent = databaseFile.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new SQLException("Could not create plugin data directory");
            }

            this.connection = DriverManager.getConnection("jdbc:sqlite:" + databaseFile.getAbsolutePath());
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys = ON");
                statement.execute("PRAGMA journal_mode = WAL");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS players (
                            uuid TEXT PRIMARY KEY,
                            username TEXT NOT NULL,
                            updated_at INTEGER NOT NULL
                        )
                        """);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS stats (
                            player_uuid TEXT NOT NULL REFERENCES players(uuid),
                            gamemode TEXT NOT NULL,
                            points INTEGER NOT NULL DEFAULT 0,
                            highest_tier TEXT NOT NULL DEFAULT 'UNRANKED',
                            manual_tier TEXT,
                            PRIMARY KEY(player_uuid, gamemode)
                        )
                        """);
                migrateStatsAllowNegativePoints(statement);
                ensureManualTierColumn(statement);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS tests (
                            id TEXT PRIMARY KEY,
                            player_uuid TEXT NOT NULL REFERENCES players(uuid),
                            tester_uuid TEXT NOT NULL,
                            tester_name TEXT NOT NULL,
                            gamemode TEXT NOT NULL,
                            outcome TEXT NOT NULL,
                            points_delta INTEGER NOT NULL,
                            created_at INTEGER NOT NULL
                        )
                        """);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS tier_history (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            player_uuid TEXT NOT NULL REFERENCES players(uuid),
                            gamemode TEXT NOT NULL,
                            previous_tier TEXT NOT NULL,
                            new_tier TEXT NOT NULL,
                            points INTEGER NOT NULL,
                            changed_at INTEGER NOT NULL
                        )
                        """);
                statement.execute("CREATE INDEX IF NOT EXISTS tests_player_time ON tests(player_uuid, created_at DESC)");
                statement.execute("CREATE INDEX IF NOT EXISTS stats_mode_points ON stats(gamemode, points DESC)");
            }
            return null;
        });
    }

    public void updateTiers(TierService tiers) {
        this.tiers = tiers;
    }

    public CompletableFuture<TestCompletion> recordTest(
            UUID testId,
            UUID playerId,
            String username,
            UUID testerId,
            String testerName,
            Gamemode gamemode,
            TestOutcome outcome,
            int winPoints
    ) {
        return submit(connection -> {
            connection.setAutoCommit(false);
            try {
                if (testExists(testId)) {
                    connection.rollback();
                    return new TestCompletion(0, 0, Tier.UNRANKED, Tier.UNRANKED, Tier.UNRANKED, false, true);
                }

                upsertPlayer(playerId, username);
                int oldPoints = getPoints(playerId, gamemode);
                Tier previousTier = getCurrentTier(playerId, gamemode, oldPoints);
                Tier previousHighest = getHighestTier(playerId, gamemode);
                int delta = switch (outcome) {
                    case WIN -> winPoints;
                    case LOSS -> -10;
                    case STOPPED -> 0;
                };
                int newPoints = Math.addExact(oldPoints, delta);
                Tier newTier = outcome == TestOutcome.STOPPED
                        ? previousTier : Tier.fromPoints(newPoints, tiers);
                Tier highestTier = tiers.higher(previousHighest, newTier);

                try (PreparedStatement statement = connection.prepareStatement("""
                        INSERT INTO stats(player_uuid, gamemode, points, highest_tier)
                        VALUES(?, ?, ?, ?)
                        ON CONFLICT(player_uuid, gamemode) DO UPDATE SET
                            points = excluded.points,
                            highest_tier = excluded.highest_tier,
                            manual_tier = CASE WHEN ? = 1 THEN NULL ELSE stats.manual_tier END
                        """)) {
                    statement.setString(1, playerId.toString());
                    statement.setString(2, gamemode.name());
                    statement.setInt(3, newPoints);
                    statement.setString(4, highestTier.name());
                    statement.setInt(5, outcome == TestOutcome.STOPPED ? 0 : 1);
                    statement.executeUpdate();
                }

                try (PreparedStatement statement = connection.prepareStatement("""
                        INSERT INTO tests(id, player_uuid, tester_uuid, tester_name, gamemode, outcome, points_delta, created_at)
                        VALUES(?, ?, ?, ?, ?, ?, ?, ?)
                        """)) {
                    statement.setString(1, testId.toString());
                    statement.setString(2, playerId.toString());
                    statement.setString(3, testerId.toString());
                    statement.setString(4, testerName);
                    statement.setString(5, gamemode.name());
                    statement.setString(6, outcome.name());
                    statement.setInt(7, delta);
                    statement.setLong(8, Instant.now().toEpochMilli());
                    statement.executeUpdate();
                }

                if (previousTier != newTier) {
                    try (PreparedStatement statement = connection.prepareStatement("""
                            INSERT INTO tier_history(player_uuid, gamemode, previous_tier, new_tier, points, changed_at)
                            VALUES(?, ?, ?, ?, ?, ?)
                            """)) {
                        statement.setString(1, playerId.toString());
                        statement.setString(2, gamemode.name());
                        statement.setString(3, previousTier.name());
                        statement.setString(4, newTier.name());
                        statement.setInt(5, newPoints);
                        statement.setLong(6, Instant.now().toEpochMilli());
                        statement.executeUpdate();
                    }
                }
                connection.commit();
                return new TestCompletion(newPoints, delta, previousTier, newTier, highestTier,
                        previousTier != newTier, false);
            } catch (Exception exception) {
                connection.rollback();
                throw exception;
            } finally {
                connection.setAutoCommit(true);
            }
        });
    }

    public CompletableFuture<List<LeaderboardEntry>> leaderboard(Gamemode gamemode) {
        return submit(connection -> {
            List<LeaderboardEntry> entries = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT p.uuid, p.username, s.points, s.highest_tier, s.manual_tier
                    FROM stats s JOIN players p ON p.uuid = s.player_uuid
                    WHERE s.gamemode = ?
                    ORDER BY s.points DESC, p.username COLLATE NOCASE ASC
                    LIMIT 10
                    """)) {
                statement.setString(1, gamemode.name());
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) {
                        int points = result.getInt("points");
                        String manualTier = result.getString("manual_tier");
                        entries.add(new LeaderboardEntry(UUID.fromString(result.getString("uuid")),
                                result.getString("username"), manualTier == null
                                ? Tier.fromPoints(points, tiers) : Tier.valueOf(manualTier), points));
                    }
                }
            }
            return entries;
        });
    }

    public CompletableFuture<List<LeaderboardEntry>> overallLeaderboard() {
        return submit(connection -> {
            Map<UUID, OverallRow> rows = new java.util.HashMap<>();
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("""
                         SELECT p.uuid, p.username, s.points, s.manual_tier
                         FROM stats s JOIN players p ON p.uuid = s.player_uuid
                         """)) {
                while (result.next()) {
                    UUID playerId = UUID.fromString(result.getString("uuid"));
                    OverallRow row = rows.computeIfAbsent(playerId,
                            ignored -> new OverallRow(resultValue(result, "username")));
                    row.points += result.getInt("points");
                    String manualTier = result.getString("manual_tier");
                    Tier currentTier = manualTier == null
                            ? Tier.fromPoints(result.getInt("points"), tiers) : Tier.valueOf(manualTier);
                    row.highestTier = tiers.higher(row.highestTier, currentTier);
                }
            }
            return rows.entrySet().stream()
                    .sorted((first, second) -> {
                        int byPoints = Integer.compare(second.getValue().points, first.getValue().points);
                        return byPoints != 0 ? byPoints
                                : first.getValue().username.compareToIgnoreCase(second.getValue().username);
                    })
                    .limit(10)
                    .map(entry -> new LeaderboardEntry(entry.getKey(), entry.getValue().username,
                            entry.getValue().highestTier, entry.getValue().points))
                    .toList();
        });
    }

    public CompletableFuture<PlayerProfile> profile(UUID playerId) {
        return submit(connection -> readProfile(playerId));
    }

    public CompletableFuture<PlayerProfile> profile(String username) {
        return submit(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT uuid FROM players WHERE username = ? COLLATE NOCASE")) {
                statement.setString(1, username);
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? readProfile(UUID.fromString(result.getString(1))) : null;
                }
            }
        });
    }

    public CompletableFuture<List<TestCompletion>> setTier(UUID playerId, String username, Tier newTier,
                                                            Gamemode onlyGamemode) {
        return submit(connection -> {
            connection.setAutoCommit(false);
            try {
                upsertPlayer(playerId, username);
                List<TestCompletion> changes = new ArrayList<>();
                for (Gamemode gamemode : onlyGamemode == null
                        ? List.of(Gamemode.values()) : List.of(onlyGamemode)) {
                    int points = getPoints(playerId, gamemode);
                    Tier previousTier = getCurrentTier(playerId, gamemode, points);
                    Tier highestTier = tiers.higher(getHighestTier(playerId, gamemode), newTier);
                    try (PreparedStatement statement = connection.prepareStatement("""
                            INSERT INTO stats(player_uuid, gamemode, points, highest_tier, manual_tier)
                            VALUES(?, ?, ?, ?, ?)
                            ON CONFLICT(player_uuid, gamemode) DO UPDATE SET
                                highest_tier = excluded.highest_tier,
                                manual_tier = excluded.manual_tier
                            """)) {
                        statement.setString(1, playerId.toString());
                        statement.setString(2, gamemode.name());
                        statement.setInt(3, points);
                        statement.setString(4, highestTier.name());
                        statement.setString(5, newTier.name());
                        statement.executeUpdate();
                    }
                    boolean changed = previousTier != newTier;
                    if (changed) {
                        try (PreparedStatement statement = connection.prepareStatement("""
                                INSERT INTO tier_history(player_uuid, gamemode, previous_tier, new_tier, points, changed_at)
                                VALUES(?, ?, ?, ?, ?, ?)
                                """)) {
                            statement.setString(1, playerId.toString());
                            statement.setString(2, gamemode.name());
                            statement.setString(3, previousTier.name());
                            statement.setString(4, newTier.name());
                            statement.setInt(5, points);
                            statement.setLong(6, Instant.now().toEpochMilli());
                            statement.executeUpdate();
                        }
                    }
                    changes.add(new TestCompletion(points, 0, previousTier, newTier, highestTier, changed, false));
                }
                connection.commit();
                return List.copyOf(changes);
            } catch (Exception exception) {
                connection.rollback();
                throw exception;
            } finally {
                connection.setAutoCommit(true);
            }
        });
    }

    private PlayerProfile readProfile(UUID playerId) throws SQLException {
        String username;
        try (PreparedStatement statement = connection.prepareStatement("SELECT username FROM players WHERE uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return null;
                }
                username = result.getString(1);
            }
        }

        Map<Gamemode, PlayerStats> stats = new EnumMap<>(Gamemode.class);
        Map<Gamemode, int[]> counts = new EnumMap<>(Gamemode.class);
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT gamemode, COUNT(*) AS tests,
                       SUM(CASE WHEN outcome = 'WIN' THEN 1 ELSE 0 END) AS wins,
                       SUM(CASE WHEN outcome = 'LOSS' THEN 1 ELSE 0 END) AS losses
                FROM tests WHERE player_uuid = ? GROUP BY gamemode
                """)) {
            statement.setString(1, playerId.toString());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    counts.put(Gamemode.valueOf(result.getString("gamemode")), new int[] {
                            result.getInt("wins"), result.getInt("losses"), result.getInt("tests")
                    });
                }
            }
        }
        int total = 0;
        Tier highestCurrent = Tier.UNRANKED;
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT gamemode, points, highest_tier, manual_tier FROM stats WHERE player_uuid = ?")) {
            statement.setString(1, playerId.toString());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    Gamemode mode = Gamemode.valueOf(result.getString("gamemode"));
                    int points = result.getInt("points");
                    String manualTier = result.getString("manual_tier");
                    Tier current = manualTier == null ? Tier.fromPoints(points, tiers) : Tier.valueOf(manualTier);
                    Tier highest = Tier.valueOf(result.getString("highest_tier"));
                    int[] modeCounts = counts.getOrDefault(mode, new int[3]);
                    stats.put(mode, new PlayerStats(points, current, highest,
                            modeCounts[0], modeCounts[1], modeCounts[2]));
                    total = Math.addExact(total, points);
                    highestCurrent = tiers.higher(highestCurrent, current);
                }
            }
        }
        for (Gamemode mode : Gamemode.values()) {
            int[] modeCounts = counts.getOrDefault(mode, new int[3]);
            stats.putIfAbsent(mode, new PlayerStats(0, Tier.UNRANKED, Tier.UNRANKED,
                    modeCounts[0], modeCounts[1], modeCounts[2]));
        }

        int rank;
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT COUNT(*) + 1
                FROM (
                    SELECT player_uuid, SUM(points) AS total
                    FROM stats GROUP BY player_uuid
                )
                WHERE total > ?
                """)) {
            statement.setInt(1, total);
            try (ResultSet result = statement.executeQuery()) {
                rank = result.next() ? result.getInt(1) : 1;
            }
        }

        List<TestHistoryEntry> history = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT t.gamemode, t.outcome, t.points_delta, t.tester_name, t.created_at
                FROM tests t WHERE t.player_uuid = ?
                ORDER BY t.created_at DESC LIMIT 10
                """)) {
            statement.setString(1, playerId.toString());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    history.add(new TestHistoryEntry(
                            Gamemode.valueOf(result.getString("gamemode")).displayName(),
                            TestOutcome.valueOf(result.getString("outcome")),
                            result.getInt("points_delta"), result.getString("tester_name"),
                            Instant.ofEpochMilli(result.getLong("created_at"))));
                }
            }
        }
        List<TierHistoryEntry> tierHistory = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT gamemode, previous_tier, new_tier, points, changed_at
                FROM tier_history WHERE player_uuid = ?
                ORDER BY changed_at DESC, id DESC LIMIT 10
                """)) {
            statement.setString(1, playerId.toString());
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    tierHistory.add(new TierHistoryEntry(
                            Gamemode.valueOf(result.getString("gamemode")).displayName(),
                            Tier.valueOf(result.getString("previous_tier")),
                            Tier.valueOf(result.getString("new_tier")),
                            result.getInt("points"),
                            Instant.ofEpochMilli(result.getLong("changed_at"))));
                }
            }
        }
        return new PlayerProfile(playerId, username, total, highestCurrent, rank, Map.copyOf(stats),
                List.copyOf(history), List.copyOf(tierHistory));
    }

    private boolean testExists(UUID testId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT 1 FROM tests WHERE id = ?")) {
            statement.setString(1, testId.toString());
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    private void migrateStatsAllowNegativePoints(Statement statement) throws SQLException {
        try (ResultSet result = statement.executeQuery(
                "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'stats'")) {
            if (!result.next() || result.getString(1) == null
                    || !result.getString(1).toLowerCase(Locale.ROOT)
                    .replaceAll("\\s+", "").contains("check(points>=0)")) {
                return;
            }
        }
        boolean previousAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            statement.execute("""
                    CREATE TABLE stats_updated (
                        player_uuid TEXT NOT NULL REFERENCES players(uuid),
                        gamemode TEXT NOT NULL,
                        points INTEGER NOT NULL DEFAULT 0,
                        highest_tier TEXT NOT NULL DEFAULT 'UNRANKED',
                        PRIMARY KEY(player_uuid, gamemode)
                    )
                    """);
            statement.execute("""
                    INSERT INTO stats_updated(player_uuid, gamemode, points, highest_tier)
                    SELECT player_uuid, gamemode, points, highest_tier FROM stats
                    """);
            statement.execute("DROP TABLE stats");
            statement.execute("ALTER TABLE stats_updated RENAME TO stats");
            connection.commit();
        } catch (SQLException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(previousAutoCommit);
        }
    }

    private void upsertPlayer(UUID playerId, String username) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO players(uuid, username, updated_at) VALUES(?, ?, ?)
                ON CONFLICT(uuid) DO UPDATE SET username = excluded.username, updated_at = excluded.updated_at
                """)) {
            statement.setString(1, playerId.toString());
            statement.setString(2, username);
            statement.setLong(3, Instant.now().toEpochMilli());
            statement.executeUpdate();
        }
    }

    private int getPoints(UUID playerId, Gamemode gamemode) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT points FROM stats WHERE player_uuid = ? AND gamemode = ?")) {
            statement.setString(1, playerId.toString());
            statement.setString(2, gamemode.name());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getInt(1) : 0;
            }
        }
    }

    private Tier getHighestTier(UUID playerId, Gamemode gamemode) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT highest_tier FROM stats WHERE player_uuid = ? AND gamemode = ?")) {
            statement.setString(1, playerId.toString());
            statement.setString(2, gamemode.name());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? Tier.valueOf(result.getString(1)) : Tier.UNRANKED;
            }
        }
    }

    private Tier getCurrentTier(UUID playerId, Gamemode gamemode, int points) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT manual_tier FROM stats WHERE player_uuid = ? AND gamemode = ?")) {
            statement.setString(1, playerId.toString());
            statement.setString(2, gamemode.name());
            try (ResultSet result = statement.executeQuery()) {
                if (result.next()) {
                    String manualTier = result.getString(1);
                    if (manualTier != null) {
                        return Tier.valueOf(manualTier);
                    }
                }
            }
        }
        return Tier.fromPoints(points, tiers);
    }

    private void ensureManualTierColumn(Statement statement) throws SQLException {
        boolean found = false;
        try (ResultSet result = statement.executeQuery("PRAGMA table_info(stats)")) {
            while (result.next()) {
                if ("manual_tier".equalsIgnoreCase(result.getString("name"))) {
                    found = true;
                    break;
                }
            }
        }
        if (!found) {
            statement.execute("ALTER TABLE stats ADD COLUMN manual_tier TEXT");
        }
    }

    private <T> CompletableFuture<T> submit(SqlOperation<T> operation) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return operation.apply(connection);
            } catch (Exception exception) {
                throw new CompletionException(exception);
            }
        }, executor);
    }

    private static String resultValue(ResultSet result, String column) {
        try {
            return result.getString(column);
        } catch (SQLException exception) {
            throw new CompletionException(exception);
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException exception) {
                    logger.severe("Could not close the SQLite database: " + exception.getMessage());
                }
            }
        });
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                logger.severe("Timed out while waiting for SQLite operations to finish during shutdown.");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            logger.severe("Interrupted while waiting for SQLite operations to finish during shutdown.");
        }
    }

    @FunctionalInterface
    private interface SqlOperation<T> {
        T apply(Connection connection) throws Exception;
    }

    private static final class OverallRow {
        private final String username;
        private int points;
        private Tier highestTier = Tier.UNRANKED;

        private OverallRow(String username) {
            this.username = username;
        }
    }
}
