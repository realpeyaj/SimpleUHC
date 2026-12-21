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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SimpleUHC-SQLite");
        t.setDaemon(true);
        return t;
    });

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
        config.setMaximumPoolSize(2);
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
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to initialize SQLite schema", e);
        }
    }

    @Override
    public PlayerStats getCached(UUID uuid, String fallbackName) {
        return cache.computeIfAbsent(uuid, id -> PlayerStats.initial(id, fallbackName, startingElo));
    }

    @Override
    public CompletableFuture<PlayerStats> load(UUID uuid, String name) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement("SELECT * FROM player_stats WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    PlayerStats loaded = rs.next()
                        ? readRow(rs).withName(name)
                        : PlayerStats.initial(uuid, name, startingElo);
                    cache.put(uuid, loaded);
                    writeRow(conn, loaded);
                    return loaded;
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to load stats for " + uuid, e);
                return getCached(uuid, name);
            }
        }, ioExecutor);
    }

    @Override
    public void update(PlayerStats stats) {
        cache.put(stats.uuid(), stats);
    }

    @Override
    public CompletableFuture<Void> reset(UUID uuid, String name) {
        PlayerStats fresh = PlayerStats.initial(uuid, name, startingElo);
        cache.put(uuid, fresh);
        return flush(uuid);
    }

    @Override
    public CompletableFuture<Void> flush(UUID uuid) {
        PlayerStats snapshot = cache.get(uuid);
        if (snapshot == null) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.runAsync(() -> {
            try (Connection conn = dataSource.getConnection()) {
                writeRow(conn, snapshot);
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to save stats for " + uuid, e);
            }
        }, ioExecutor);
    }

    @Override
    public CompletableFuture<List<PlayerStats>> topByElo(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 50));
        return CompletableFuture.supplyAsync(() -> {
            List<PlayerStats> results = new ArrayList<>();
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
    public void evict(UUID uuid) {
        flush(uuid).whenComplete((ignored, err) -> cache.remove(uuid));
    }

    @Override
    public void close() {
        if (dataSource != null && !dataSource.isClosed()) {
            try (Connection conn = dataSource.getConnection()) {
                for (PlayerStats stats : cache.values()) {
                    writeRow(conn, stats);
                }
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Failed to flush stats during shutdown", e);
            }
        }
        ioExecutor.shutdown();
        try {
            ioExecutor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (dataSource != null) {
            dataSource.close();
        }
        cache.clear();
    }

    private void writeRow(Connection conn, PlayerStats s) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
            ps.setString(1, s.uuid().toString());
            ps.setString(2, s.lastKnownName());
            ps.setInt(3, s.elo());
            ps.setInt(4, s.wins());
            ps.setInt(5, s.kills());
            ps.setInt(6, s.deaths());
            ps.setInt(7, s.gamesPlayed());
            ps.setInt(8, s.winStreak());
            ps.executeUpdate();
        }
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
