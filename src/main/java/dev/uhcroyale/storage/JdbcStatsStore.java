package dev.uhcroyale.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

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

/**
 * Shared async JDBC stats & match-history store with version-guarded caching,
 * cached Top-10 leaderboards, and batched shutdown persistence.
 */
abstract class JdbcStatsStore implements StatsStore {

    protected final int startingElo;
    protected final Logger logger;
    private final ConcurrentHashMap<UUID, PlayerStats> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> versions = new ConcurrentHashMap<>();
    private final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
    private final AtomicLong versionClock = new AtomicLong(0L);
    private volatile Map<LeaderboardCategory, List<PlayerStats>> leaderboardCache = Map.of();
    private final ExecutorService ioExecutor;

    private volatile boolean closed = false;
    private HikariDataSource dataSource;

    protected JdbcStatsStore(int startingElo, Logger logger, String threadName) {
        this.startingElo = startingElo;
        this.logger = logger;
        this.ioExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, threadName);
            t.setDaemon(true);
            return t;
        });
    }

    protected abstract HikariConfig buildHikariConfig();

    protected abstract String upsertSql();

    protected abstract String createPlayerStatsTableSql();

    protected abstract String createMatchHistoryTableSql();

    protected abstract String kdrLeaderboardSql();

    protected List<String> createLeaderboardIndexSqls() {
        return List.of(
            "CREATE INDEX IF NOT EXISTS idx_player_stats_elo ON player_stats (elo DESC, wins DESC)",
            "CREATE INDEX IF NOT EXISTS idx_player_stats_wins ON player_stats (wins DESC, elo DESC)",
            "CREATE INDEX IF NOT EXISTS idx_player_stats_kills ON player_stats (kills DESC, elo DESC)",
            "CREATE INDEX IF NOT EXISTS idx_player_stats_deaths ON player_stats (deaths DESC, games_played DESC)",
            "CREATE INDEX IF NOT EXISTS idx_player_stats_streak ON player_stats (win_streak DESC, wins DESC)"
        );
    }

    @Override
    public void init() {
        this.dataSource = new HikariDataSource(buildHikariConfig());
        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute(createPlayerStatsTableSql());
            for (String idxSql : createLeaderboardIndexSqls()) {
                try {
                    stmt.execute(idxSql);
                } catch (SQLException ignored) {
                    // Index already exists on MySQL versions without IF NOT EXISTS
                }
            }
            stmt.execute(createMatchHistoryTableSql());
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to initialize database schema", e);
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
    public CompletableFuture<Void> resetAllStats() {
        if (closed) {
            return CompletableFuture.completedFuture(null);
        }
        cache.clear();
        dirty.clear();
        versions.clear();
        leaderboardCache = Map.of();
        return CompletableFuture.runAsync(() -> {
            try (Connection conn = dataSource.getConnection();
                 Statement st = conn.createStatement()) {
                st.executeUpdate("DELETE FROM player_stats");
                st.executeUpdate("DELETE FROM match_history");
                try {
                    st.executeUpdate("DELETE FROM sqlite_sequence WHERE name='match_history'");
                } catch (SQLException ignored) {
                    try {
                        st.executeUpdate("ALTER TABLE match_history AUTO_INCREMENT = 1");
                    } catch (SQLException ignoredAgain) {
                    }
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to reset all stats", e);
            }
        }, ioExecutor).thenCompose(v -> refreshLeaderboards());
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
        return topByCategory(LeaderboardCategory.ELO, limit);
    }

    @Override
    public CompletableFuture<List<PlayerStats>> topByCategory(LeaderboardCategory category, int limit) {
        if (closed) {
            return CompletableFuture.completedFuture(List.of());
        }
        int safeLimit = Math.max(1, Math.min(limit, 50));
        String sql = switch (category) {
            case ELO -> "SELECT * FROM player_stats ORDER BY elo DESC, wins DESC LIMIT ?";
            case WINS -> "SELECT * FROM player_stats ORDER BY wins DESC, elo DESC LIMIT ?";
            case KILLS -> "SELECT * FROM player_stats ORDER BY kills DESC, elo DESC LIMIT ?";
            case DEATHS -> "SELECT * FROM player_stats ORDER BY deaths DESC, games_played DESC LIMIT ?";
            case STREAK -> "SELECT * FROM player_stats ORDER BY win_streak DESC, wins DESC LIMIT ?";
            case KDR -> kdrLeaderboardSql().replace("LIMIT 10", "LIMIT ?");
        };
        return CompletableFuture.supplyAsync(() -> {
            List<PlayerStats> results = new ArrayList<>(safeLimit);
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, safeLimit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        results.add(readRow(rs));
                    }
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to fetch leaderboard for " + category, e);
            }
            return results;
        }, ioExecutor);
    }

    @Override
    public CompletableFuture<List<PlayerStats>> allPlayers(int limit) {
        if (closed) {
            return CompletableFuture.completedFuture(List.of());
        }
        int safeLimit = Math.max(1, Math.min(limit, 1000));
        return CompletableFuture.supplyAsync(() -> {
            List<PlayerStats> results = new ArrayList<>(Math.min(safeLimit, 128));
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
                logger.log(Level.WARNING, "Failed to export player stats snapshot", e);
            }
            return results;
        }, ioExecutor);
    }

    @Override
    public CompletableFuture<java.util.Optional<PlayerStats>> findByName(String name) {
        if (closed || name == null || name.isBlank()) {
            return CompletableFuture.completedFuture(java.util.Optional.empty());
        }
        String trimmed = name.trim();
        if (trimmed.length() > 32) {
            return CompletableFuture.completedFuture(java.util.Optional.empty());
        }
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement(
                     "SELECT * FROM player_stats WHERE LOWER(name) = LOWER(?) LIMIT 1")) {
                ps.setString(1, trimmed);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return java.util.Optional.of(readRow(rs));
                    }
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to look up player stats for " + trimmed, e);
            }
            return java.util.Optional.empty();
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
                next.put(LeaderboardCategory.KDR, queryTop(conn, kdrLeaderboardSql()));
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
                    try (PreparedStatement ps = conn.prepareStatement(upsertSql())) {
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

    private void writeRow(Connection conn, PlayerStats s) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(upsertSql())) {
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
