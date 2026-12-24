package dev.uhcroyale.storage;

import com.zaxxer.hikari.HikariConfig;

import java.nio.file.Path;
import java.util.logging.Logger;

public final class SqliteStatsStore extends JdbcStatsStore {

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

    public SqliteStatsStore(Path databasePath, int startingElo, Logger logger) {
        super(startingElo, logger, "UHCRoyale-SQLite");
        this.databasePath = databasePath;
    }

    @Override
    protected HikariConfig buildHikariConfig() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl("jdbc:sqlite:" + databasePath.toAbsolutePath());
        config.setPoolName("UHCRoyale-SQLite");
        config.setMaximumPoolSize(1);
        config.setConnectionInitSql("PRAGMA journal_mode=WAL; PRAGMA synchronous=NORMAL; PRAGMA busy_timeout=5000;");
        return config;
    }

    @Override
    protected String upsertSql() {
        return UPSERT_SQL;
    }

    @Override
    protected String createPlayerStatsTableSql() {
        return """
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
            """;
    }

    @Override
    protected String createMatchHistoryTableSql() {
        return """
            CREATE TABLE IF NOT EXISTS match_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                played_at INTEGER NOT NULL,
                mode TEXT NOT NULL,
                winner TEXT NOT NULL,
                winner_kills INTEGER NOT NULL,
                participants INTEGER NOT NULL,
                duration_seconds INTEGER NOT NULL
            )
            """;
    }

    @Override
    protected String kdrLeaderboardSql() {
        return "SELECT * FROM player_stats WHERE kills > 0 ORDER BY (CAST(kills AS REAL) / CASE WHEN deaths = 0 THEN 1 ELSE deaths END) DESC, kills DESC LIMIT 10";
    }
}
