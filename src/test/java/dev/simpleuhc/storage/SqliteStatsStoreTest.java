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
}
