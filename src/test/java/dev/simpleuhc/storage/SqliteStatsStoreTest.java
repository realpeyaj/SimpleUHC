package dev.simpleuhc.storage;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class SqliteStatsStoreTest {

    @Test
    void persistsAndRanksPlayersByElo(@TempDir Path tempDir) throws Exception {
        Path db = tempDir.resolve("test.db");
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();

        try (SqliteStatsStore store = new SqliteStatsStore(db, 1000, Logger.getLogger("test"))) {
            store.init();
            PlayerStats s1 = store.load(p1, "Alice").join();
            PlayerStats s2 = store.load(p2, "Bob").join();

            store.update(s1.withWin(1120));
            store.update(s2.withDeath(950));
            store.flush(p1).join();
            store.flush(p2).join();

            var top = store.topByElo(5).join();
            assertEquals(2, top.size());
            assertEquals("Alice", top.get(0).lastKnownName());
            assertEquals(1120, top.get(0).elo());
            assertEquals("Bob", top.get(1).lastKnownName());
        }

        // Verify persistence across reopen
        try (SqliteStatsStore reopened = new SqliteStatsStore(db, 1000, Logger.getLogger("test"))) {
            reopened.init();
            PlayerStats reloaded = reopened.load(p1, "Alice").join();
            assertEquals(1120, reloaded.elo());
            assertEquals(1, reloaded.wins());

            reopened.reset(p1, "Alice").join();
            PlayerStats reset = reopened.load(p1, "Alice").join();
            assertEquals(1000, reset.elo());
            assertEquals(0, reset.wins());
        }
    }

    @Test
    void evictThenImmediateRejoinAndShutdownBatchPersist(@TempDir Path tempDir) {
        Path db = tempDir.resolve("race.db");
        UUID p1 = UUID.randomUUID();
        UUID offlineProbe = UUID.randomUUID();

        try (SqliteStatsStore store = new SqliteStatsStore(db, 1000, Logger.getLogger("test"))) {
            store.init();
            PlayerStats initial = store.load(p1, "Runner").join();
            store.update(initial.withKill(1040));

            // Rapid quit (evict) followed immediately by rejoin (load) must not lose cached stats
            store.evict(p1);
            PlayerStats rejoined = store.load(p1, "Runner").join();
            assertEquals(1040, rejoined.elo());
            assertEquals(1, rejoined.kills());

            // Read-only getCached on unknown offline UUID must not pollute DB on shutdown
            PlayerStats phantom = store.getCached(offlineProbe, "Ghost");
            assertEquals(1000, phantom.elo());

            // Dirty update without explicit flush must persist via batched shutdown transaction
            store.update(rejoined.withWin(1065));
        }

        try (SqliteStatsStore reopened = new SqliteStatsStore(db, 1000, Logger.getLogger("test"))) {
            reopened.init();
            PlayerStats persisted = reopened.load(p1, "Runner").join();
            assertEquals(1065, persisted.elo());
            assertEquals(1, persisted.wins());
            assertEquals(1, persisted.kills());

            // Only p1 should exist in the leaderboard, not offlineProbe
            var top = reopened.topByElo(10).join();
            assertEquals(1, top.size());
            assertEquals(p1, top.getFirst().uuid());
        }
    }

    @Test
    void refreshesCachedLeaderboardsAcrossAllCategories(@TempDir Path tempDir) {
        Path db = tempDir.resolve("boards.db");
        UUID slayer = UUID.randomUUID();
        UUID winner = UUID.randomUUID();

        try (SqliteStatsStore store = new SqliteStatsStore(db, 1000, Logger.getLogger("test"))) {
            store.init();
            PlayerStats s1 = store.load(slayer, "Slayer").join();
            PlayerStats s2 = store.load(winner, "Champ").join();

            // Slayer: 5 kills, 1 death (KDR 5.0), 1080 ELO
            s1 = s1.withKill(1020).withKill(1040).withKill(1060).withKill(1080).withKill(1100).withDeath(1080);
            // Champ: 2 wins (streak 2), 1 kill, 0 deaths (KDR 1.0), 1150 ELO
            s2 = s2.withKill(1050).withWin(1100).withWin(1150);

            store.update(s1);
            store.update(s2);
            store.flush(slayer).join();
            store.flush(winner).join();
            store.refreshLeaderboards().join();

            assertEquals("Champ", store.getCachedTop(StatsStore.LeaderboardCategory.ELO).getFirst().lastKnownName());
            assertEquals("Champ", store.getCachedTop(StatsStore.LeaderboardCategory.WINS).getFirst().lastKnownName());
            assertEquals("Champ", store.getCachedTop(StatsStore.LeaderboardCategory.STREAK).getFirst().lastKnownName());
            assertEquals("Slayer", store.getCachedTop(StatsStore.LeaderboardCategory.KILLS).getFirst().lastKnownName());
            assertEquals("Slayer", store.getCachedTop(StatsStore.LeaderboardCategory.DEATHS).getFirst().lastKnownName());
            assertEquals("Slayer", store.getCachedTop(StatsStore.LeaderboardCategory.KDR).getFirst().lastKnownName());
            assertEquals("5.00", StatsStore.LeaderboardCategory.KDR.formatValue(
                store.getCachedTop(StatsStore.LeaderboardCategory.KDR).getFirst()));
            assertEquals(100.0, s2.winRate(), 0.01);
            assertEquals("Slayer", store.topByCategory(StatsStore.LeaderboardCategory.KILLS, 25).join().getFirst().lastKnownName());
            assertEquals("Champ", store.findByName("cHaMp").join().orElseThrow().lastKnownName());
        }
    }

    @Test
    void persistsMatchHistoryInReverseOrder(@TempDir Path tempDir) {
        Path db = tempDir.resolve("history.db");
        try (SqliteStatsStore store = new SqliteStatsStore(db, 1000, Logger.getLogger("test"))) {
            store.init();
            store.recordMatch(new StatsStore.MatchRecord(0, 1000L, "Solo", "Alice", 3, 12, 920L)).join();
            store.recordMatch(new StatsStore.MatchRecord(0, 2000L, "To2", "Alpha", 6, 16, 1140L)).join();
        }

        try (SqliteStatsStore reopened = new SqliteStatsStore(db, 1000, Logger.getLogger("test"))) {
            reopened.init();
            var recent = reopened.recentMatches(5).join();
            assertEquals(2, recent.size());
            assertEquals("Alpha", recent.get(0).winner());
            assertEquals("To2", recent.get(0).mode());
            assertEquals(6, recent.get(0).winnerKills());
            assertEquals("Alice", recent.get(1).winner());
            assertEquals(920L, recent.get(1).durationSeconds());
        }
    }
}
