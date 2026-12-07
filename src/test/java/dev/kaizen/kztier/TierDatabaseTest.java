package dev.kaizen.kztier;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TierDatabaseTest {
    @TempDir
    File dataFolder;

    private TierDatabase database;
    private UUID playerId;
    private UUID testerId;

    @BeforeEach
    void setUp() {
        database = new TierDatabase(dataFolder, Logger.getLogger("KZTiertest-test"),
                createTierService());
        playerId = UUID.randomUUID();
        testerId = UUID.randomUUID();
        database.initialize().join();
    }

    @AfterEach
    void tearDown() {
        database.close();
    }

    @Test
    void persistsSeparatedStatsAndDeductsExactlyTenPointsWithoutDuplicateRewards() throws Exception {
        UUID winningTestId = UUID.randomUUID();
        TestCompletion firstWin = record(winningTestId, Gamemode.SWORD, TestOutcome.WIN, 100);
        assertEquals(100, firstWin.points());
        assertEquals(Tier.LT5, firstWin.newTier());
        assertTrue(firstWin.tierChanged());

        TestCompletion duplicate = record(winningTestId, Gamemode.SWORD, TestOutcome.WIN, 100);
        assertTrue(duplicate.duplicate());

        TestCompletion firstLoss = record(UUID.randomUUID(), Gamemode.SWORD, TestOutcome.LOSS, 100);
        assertEquals(-10, firstLoss.pointsDelta());
        assertEquals(90, firstLoss.points());
        assertEquals(Tier.UNRANKED, firstLoss.newTier());
        assertEquals(Tier.LT5, firstLoss.previousTier());
        assertTrue(firstLoss.tierChanged());

        for (int i = 0; i < 10; i++) {
            record(UUID.randomUUID(), Gamemode.SWORD, TestOutcome.LOSS, 100);
        }
        TestCompletion stopped = record(UUID.randomUUID(), Gamemode.SWORD, TestOutcome.STOPPED, 100);
        assertEquals(0, stopped.pointsDelta());
        assertEquals(-10, stopped.points());

        record(UUID.randomUUID(), Gamemode.AXE, TestOutcome.WIN, 25);
        PlayerProfile profile = database.profile(playerId).join();
        assertEquals(15, profile.totalPoints());
        assertEquals(-10, profile.gamemodes().get(Gamemode.SWORD).points());
        assertEquals(25, profile.gamemodes().get(Gamemode.AXE).points());
        assertEquals(Tier.LT5, profile.gamemodes().get(Gamemode.SWORD).highestTier());
        assertEquals(1, profile.gamemodes().get(Gamemode.SWORD).wins());
        assertEquals(11, profile.gamemodes().get(Gamemode.SWORD).losses());
        assertEquals(13, profile.gamemodes().get(Gamemode.SWORD).tests());
        assertEquals(2, profile.tierHistory().size());
        assertEquals(Tier.UNRANKED, profile.tierHistory().getFirst().newTier());

        assertEquals(-10, database.leaderboard(Gamemode.SWORD).join().getFirst().points());
        assertEquals(25, database.leaderboard(Gamemode.AXE).join().getFirst().points());
        assertEquals(15, database.overallLeaderboard().join().getFirst().points());
        assertFalse(profile.history().isEmpty());

        try (var connection = DriverManager.getConnection(
                "jdbc:sqlite:" + new File(dataFolder, "players.db").getAbsolutePath());
             var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT COUNT(*) FROM tier_history")) {
            assertTrue(result.next());
            assertEquals(2, result.getInt(1));
        }
    }

    @Test
    void lossDeductsTenEvenWhenBalanceIsBelowTen() {
        UUID lowBalancePlayer = UUID.randomUUID();
        database.recordTest(UUID.randomUUID(), lowBalancePlayer, "LowBalance", testerId, "Tester",
                Gamemode.CRYSTAL, TestOutcome.WIN, 5).join();

        TestCompletion loss = database.recordTest(UUID.randomUUID(), lowBalancePlayer, "LowBalance", testerId,
                "Tester", Gamemode.CRYSTAL, TestOutcome.LOSS, 5).join();

        assertEquals(-10, loss.pointsDelta());
        assertEquals(-5, loss.points());
        assertEquals(Tier.UNRANKED, loss.newTier());
    }

    @Test
    void manualTierOverridePreservesPointsAndResetsAfterTheNextTest() {
        database.recordTest(UUID.randomUUID(), playerId, "TestPlayer", testerId, "Tester",
                Gamemode.SWORD, TestOutcome.WIN, 100).join();

        TestCompletion manual = database.setTier(playerId, "TestPlayer", Tier.HT3, Gamemode.SWORD)
                .join().getFirst();
        assertEquals(100, manual.points());
        assertEquals(Tier.LT5, manual.previousTier());
        assertEquals(Tier.HT3, manual.newTier());
        assertEquals(100, database.profile(playerId).join().gamemodes().get(Gamemode.SWORD).points());
        assertEquals(Tier.HT3, database.profile(playerId).join().gamemodes().get(Gamemode.SWORD).tier());

        TestCompletion stopped = database.recordTest(UUID.randomUUID(), playerId, "TestPlayer", testerId, "Tester",
                Gamemode.SWORD, TestOutcome.STOPPED, 25).join();
        assertEquals(0, stopped.pointsDelta());
        assertFalse(stopped.tierChanged());
        assertEquals(Tier.HT3, database.profile(playerId).join().gamemodes().get(Gamemode.SWORD).tier());

        TestCompletion nextTest = database.recordTest(UUID.randomUUID(), playerId, "TestPlayer", testerId, "Tester",
                Gamemode.SWORD, TestOutcome.WIN, 25).join();
        assertEquals(Tier.HT3, nextTest.previousTier());
        assertEquals(Tier.LT5, nextTest.newTier());
        assertEquals(125, nextTest.points());
    }

    @Test
    void migratesExistingNonNegativeStatsTableWithoutLosingData() throws Exception {
        File legacyFolder = new File(dataFolder, "legacy");
        assertTrue(legacyFolder.mkdirs());
        UUID legacyPlayer = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
                "jdbc:sqlite:" + new File(legacyFolder, "players.db").getAbsolutePath());
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE players (
                        uuid TEXT PRIMARY KEY,
                        username TEXT NOT NULL,
                        updated_at INTEGER NOT NULL
                    )
                    """);
            statement.execute("""
                    CREATE TABLE stats (
                        player_uuid TEXT NOT NULL REFERENCES players(uuid),
                        gamemode TEXT NOT NULL,
                        points INTEGER NOT NULL DEFAULT 0 CHECK(points >= 0),
                        highest_tier TEXT NOT NULL DEFAULT 'UNRANKED',
                        PRIMARY KEY(player_uuid, gamemode)
                    )
                    """);
            statement.execute("INSERT INTO players VALUES ('" + legacyPlayer + "', 'Legacy', 0)");
            statement.execute("INSERT INTO stats VALUES ('" + legacyPlayer + "', 'SWORD', 5, 'UNRANKED')");
        }

        TierDatabase legacyDatabase = new TierDatabase(legacyFolder, Logger.getLogger("KZTiertest-legacy-test"),
                createTierService());
        try {
            legacyDatabase.initialize().join();
            assertEquals(5, legacyDatabase.profile(legacyPlayer).join().gamemodes().get(Gamemode.SWORD).points());
            TestCompletion loss = legacyDatabase.recordTest(UUID.randomUUID(), legacyPlayer, "Legacy", testerId,
                    "Tester", Gamemode.SWORD, TestOutcome.LOSS, 25).join();
            assertEquals(-5, loss.points());
        } finally {
            legacyDatabase.close();
        }
    }

    private static TierService createTierService() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("tiers.LT5", 100);
        config.set("tiers.LT4", 300);
        config.set("tiers.LT3", 500);
        config.set("tiers.LT2", 700);
        config.set("tiers.LT1", 821);
        config.set("tiers.HT5", 1921);
        config.set("tiers.HT4", 2192);
        config.set("tiers.HT3", 2319);
        config.set("tiers.HT2", 2991);
        config.set("tiers.HT1", 3592);
        return new TierService(config.getConfigurationSection("tiers"));
    }

    private TestCompletion record(UUID testId, Gamemode mode, TestOutcome outcome, int winPoints) {
        return database.recordTest(testId, playerId, "TestPlayer", testerId, "Tester", mode, outcome, winPoints).join();
    }
}
