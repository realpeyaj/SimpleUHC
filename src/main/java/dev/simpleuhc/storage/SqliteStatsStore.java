package dev.simpleuhc.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class SqliteStatsStore implements StatsStore {

    private static final String UPSERT_SQL = """
        INSERT INTO player_stats (uuid, name, elo, wins, kills, deaths, games_played, win_streak)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT(uuid) DO UPDATE SET
            name = excluded.name,
            elo = excluded.elo,
            wins = excluded.wins,
            kills = excluded.kills,
            deaths = excluded.deaths,
            games_played = excluded.games_played,
            win_streak = excluded.win_streak
        """;

    private final Path databasePath;
    private final int startingElo;
    private final Logger logger;
    private final ConcurrentHashMap<UUID, PlayerStats> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> versions = new ConcurrentHashMap<>();
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    private final AtomicLong versionClock = new AtomicLong(0L);
    private volatile Map<LeaderboardCategory, List<PlayerStats>> leaderboardCache = Map.of();
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SimpleUHC-SQLite");
        t.setDaemon(true);
        return t;
    });

    private volatile boolean closed = false;
    private HikariDataSource dataSource;

    public SqliteStatsStore(Path databasePath, int startingElo, Logger logger) {
        this.databasePath = databasePath;
        this.startingElo = startingElo;
        this.logger = logger;
    }

    @Override
    public void init() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:sqlite:" + databasePath.toAbsolutePath());
        config.setPoolName("SimpleUHC-SQLite");
        // Single-threaded IO executor + SQLite single-writer model: 1 pooled connection avoids idle native memory
        config.setMaximumPoolSize(1);
        config.setConnectionInitSql("PRAGMA journal_mode=WAL; PRAGMA synchronous=NORMAL; PRAGMA busy_timeout=5000;");
        this.dataSource = new HikariDataSource(config);

        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS player_stats (
                    uuid TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    elo INTEGER NOT NULL,
                    wins INTEGER NOT NULL,
                    kills INTEGER NOT NULL,
                    deaths INTEGER NOT NULL,
                    games_played INTEGER NOT NULL,
                    win_streak INTEGER NOT NULL
                )
                """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_player_stats_elo ON player_stats (elo DESC)");
            stmt.execute("""
                CREATE TABLE IF NOT EXISTS match_history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    played_at INTEGER NOT NULL,
                    mode TEXT NOT NULL,
                    winner TEXT NOT NULL,
                    winner_kills INTEGER NOT NULL,
                    participants INTEGER NOT NULL,
                    duration_seconds INTEGER NOT NULL
                )
                """);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to initialize SQLite schema", e);
        }
        refreshLeaderboards();
    }

    @Override
    public PlayerStats getCached(UUID uuid, String fallbackName) {
        PlayerStats existing = cache.get(uuid);
        return existing != null ? existing : PlayerStats.initial(uuid, fallbackName, startingElo);
    }

    @Override
    public CompletableFuture<PlayerStats> load(UUID uuid, String name) {
        if (closed) {
            return CompletableFuture.completedFuture(getCached(uuid, name));
        }
        long expectedVersion = versions.getOrDefault(uuid, 0L);
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement("SELECT * FROM player_stats WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                PlayerStats loaded;
                boolean needsWrite;
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        PlayerStats existing = readRow(rs);
                        needsWrite = !name.equals(existing.lastKnownName());
                        loaded = needsWrite ? existing.withName(name) : existing;
                    } else {
                        loaded = PlayerStats.initial(uuid, name, startingElo);
                        needsWrite = true;
                    }
                }
                // Only install loaded row if no concurrent update/reset mutated this UUID in the meantime
                PlayerStats[] resultHolder = new PlayerStats[1];
                cache.compute(uuid, (id, current) -> {
                    long currentVersion = versions.getOrDefault(id, 0L);
                    if (current != null && currentVersion != expectedVersion) {
                        resultHolder[0] = current;
                        return current;
                    }
                    versions.put(id, versionClock.incrementAndGet());
                    resultHolder[0] = loaded;
                    return loaded;
                });
                if (needsWrite && resultHolder[0] == loaded) {
                    writeRow(conn, loaded);
                }
                return resultHolder[0];
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to load stats for " + uuid, e);
                return getCached(uuid, name);
            }
        }, ioExecutor);
    }

    @Override
    public void update(PlayerStats stats) {
        UUID id = stats.uuid();
        cache.compute(id, (k, prev) -> {
            versions.put(k, versionClock.incrementAndGet());
            return stats;
        });
        dirty.add(id);
    }

    @Override
    public CompletableFuture<Void> reset(UUID uuid, String name) {
        PlayerStats fresh = PlayerStats.initial(uuid, name, startingElo);
        update(fresh);
        return flush(uuid).thenCompose(v -> refreshLeaderboards());
    }

    @Override
    public CompletableFuture<Void> flush(UUID uuid) {
        if (closed) {
            return CompletableFuture.completedFuture(null);
        }
        PlayerStats snapshot = cache.get(uuid);
        if (snapshot == null) {
            dirty.remove(uuid);
            return CompletableFuture.completedFuture(null);
        }
        long snapshotVersion = versions.getOrDefault(uuid, 0L);
        return CompletableFuture.runAsync(() -> {
            PlayerStats latest = cache.get(uuid);
            PlayerStats toWrite = latest != null ? latest : snapshot;
            long latestVersion = versions.getOrDefault(uuid, snapshotVersion);
            try (Connection conn = dataSource.getConnection()) {
                writeRow(conn, toWrite);
                if (versions.getOrDefault(uuid, 0L) == latestVersion) {
                    dirty.remove(uuid);
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to save stats for " + uuid, e);
            }
        }, ioExecutor);
    }

    @Override
    public CompletableFuture<List<PlayerStats>> topByElo(int limit) {
        if (closed) {
            return CompletableFuture.completedFuture(List.of());
        }
        int safeLimit = Math.max(1, Math.min(limit, 50));
        return CompletableFuture.supplyAsync(() -> {
            List<PlayerStats> results = new ArrayList<>(safeLimit);
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM player_stats ORDER BY elo DESC, wins DESC LIMIT ?")) {
                ps.setInt(1, safeLimit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        results.add(readRow(rs));
                    }
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to fetch leaderboard", e);
            }
            return results;
        }, ioExecutor);
    }

    @Override
    public CompletableFuture<Void> refreshLeaderboards() {
        if (closed) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.runAsync(() -> {
            EnumMap<LeaderboardCategory, List<PlayerStats>> next = new EnumMap<>(LeaderboardCategory.class);
            try (Connection conn = dataSource.getConnection()) {
                next.put(LeaderboardCategory.ELO, queryTop(conn,
                    "SELECT * FROM player_stats ORDER BY elo DESC, wins DESC LIMIT 10"));
                next.put(LeaderboardCategory.WINS, queryTop(conn,
                    "SELECT * FROM player_stats ORDER BY wins DESC, elo DESC LIMIT 10"));
                next.put(LeaderboardCategory.KILLS, queryTop(conn,
                    "SELECT * FROM player_stats ORDER BY kills DESC, elo DESC LIMIT 10"));
                next.put(LeaderboardCategory.DEATHS, queryTop(conn,
                    "SELECT * FROM player_stats ORDER BY deaths DESC, games_played DESC LIMIT 10"));
                next.put(LeaderboardCategory.KDR, queryTop(conn,
                    "SELECT * FROM player_stats WHERE kills > 0 ORDER BY (CAST(kills AS REAL) / CASE WHEN deaths = 0 THEN 1 ELSE deaths END) DESC, kills DESC LIMIT 10"));
                next.put(LeaderboardCategory.STREAK, queryTop(conn,
                    "SELECT * FROM player_stats ORDER BY win_streak DESC, wins DESC LIMIT 10"));
                leaderboardCache = Map.copyOf(next);
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to refresh cached leaderboards", e);
            }
        }, ioExecutor);
    }

    @Override
    public List<PlayerStats> getCachedTop(LeaderboardCategory category) {
        return leaderboardCache.getOrDefault(category, List.of());
    }

    @Override
    public CompletableFuture<Void> recordMatch(MatchRecord record) {
        if (closed) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.runAsync(() -> {
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement(
                     "INSERT INTO match_history (played_at, mode, winner, winner_kills, participants, duration_seconds) VALUES (?, ?, ?, ?, ?, ?)")) {
                ps.setLong(1, record.playedAtMillis());
                ps.setString(2, record.mode());
                ps.setString(3, record.winner());
                ps.setInt(4, record.winnerKills());
                ps.setInt(5, record.participants());
                ps.setLong(6, record.durationSeconds());
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to record match history", e);
            }
        }, ioExecutor);
    }

    @Override
    public CompletableFuture<List<MatchRecord>> recentMatches(int limit) {
        if (closed) {
            return CompletableFuture.completedFuture(List.of());
        }
        int safeLimit = Math.max(1, Math.min(limit, 25));
        return CompletableFuture.supplyAsync(() -> {
            List<MatchRecord> results = new ArrayList<>(safeLimit);
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement(
                     "SELECT id, played_at, mode, winner, winner_kills, participants, duration_seconds FROM match_history ORDER BY id DESC LIMIT ?")) {
                ps.setInt(1, safeLimit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        results.add(new MatchRecord(
                            rs.getLong("id"),
                            rs.getLong("played_at"),
                            rs.getString("mode"),
                            rs.getString("winner"),
                            rs.getInt("winner_kills"),
                            rs.getInt("participants"),
                            rs.getLong("duration_seconds")
                        ));
                    }
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to load recent match history", e);
            }
            return results;
        }, ioExecutor);
    }

    private List<PlayerStats> queryTop(Connection conn, String sql) throws SQLException {
        List<PlayerStats> results = new ArrayList<>(10);
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                results.add(readRow(rs));
            }
        }
        return List.copyOf(results);
    }

    @Override
    public void evict(UUID uuid) {
        if (closed) {
            cache.remove(uuid);
            versions.remove(uuid);
            dirty.remove(uuid);
            return;
        }
        long expectedVersion = versions.getOrDefault(uuid, 0L);
        PlayerStats snapshot = cache.get(uuid);
        boolean wasDirty = dirty.contains(uuid);
        ioExecutor.execute(() -> {
            if (wasDirty && snapshot != null) {
                try (Connection conn = dataSource.getConnection()) {
                    writeRow(conn, snapshot);
                } catch (SQLException e) {
                    logger.log(Level.WARNING, "Failed to flush stats during evict for " + uuid, e);
                }
            }
            // Only remove if no newer load() or update() occurred while this eviction waited in queue
            cache.computeIfPresent(uuid, (id, current) -> {
                if (versions.getOrDefault(id, 0L) == expectedVersion) {
                    versions.remove(id);
                    dirty.remove(id);
                    return null;
                }
                return current;
            });
        });
    }

    @Override
    public void close() {
        closed = true;
        ioExecutor.shutdown();
        try {
            ioExecutor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (dataSource != null && !dataSource.isClosed()) {
            if (!dirty.isEmpty()) {
                try (Connection conn = dataSource.getConnection()) {
                    conn.setAutoCommit(false);
                    try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
                        for (UUID id : dirty) {
                            PlayerStats s = cache.get(id);
                            if (s != null) {
                                bindRow(ps, s);
                                ps.addBatch();
                            }
                        }
                        ps.executeBatch();
                        conn.commit();
                    } catch (SQLException e) {
                        conn.rollback();
                        throw e;
                    } finally {
                        conn.setAutoCommit(true);
                    }
                } catch (SQLException e) {
                    logger.log(Level.WARNING, "Failed to flush stats during shutdown", e);
                }
            }
            dataSource.close();
        }
        cache.clear();
        versions.clear();
        dirty.clear();
    }

    private void writeRow(Connection conn, PlayerStats s) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
            bindRow(ps, s);
            ps.executeUpdate();
        }
    }

    private static void bindRow(PreparedStatement ps, PlayerStats s) throws SQLException {
        ps.setString(1, s.uuid().toString());
        ps.setString(2, s.lastKnownName());
        ps.setInt(3, s.elo());
        ps.setInt(4, s.wins());
        ps.setInt(5, s.kills());
        ps.setInt(6, s.deaths());
        ps.setInt(7, s.gamesPlayed());
        ps.setInt(8, s.winStreak());
    }

    private PlayerStats readRow(ResultSet rs) throws SQLException {
        return new PlayerStats(
            UUID.fromString(rs.getString("uuid")),
            rs.getString("name"),
            rs.getInt("elo"),
            rs.getInt("wins"),
            rs.getInt("kills"),
            rs.getInt("deaths"),
            rs.getInt("games_played"),
            rs.getInt("win_streak")
        );
    }
}
