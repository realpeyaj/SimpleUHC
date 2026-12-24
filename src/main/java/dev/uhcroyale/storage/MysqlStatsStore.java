package dev.uhcroyale.storage;

import com.zaxxer.hikari.HikariConfig;
import dev.uhcroyale.config.PluginConfig;

import java.util.logging.Logger;

/**
 * Optional MySQL / MariaDB stats backend for multi-server Velocity networks.
 */
public final class MysqlStatsStore extends JdbcStatsStore {

    private static final String UPSERT_SQL = """
        INSERT INTO player_stats (uuid, name, elo, wins, kills, deaths, games_played, win_streak)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        ON DUPLICATE KEY UPDATE
            name = VALUES(name),
            elo = VALUES(elo),
            wins = VALUES(wins),
            kills = VALUES(kills),
            deaths = VALUES(deaths),
            games_played = VALUES(games_played),
            win_streak = VALUES(win_streak)
        """;

    private final PluginConfig.Storage storageCfg;

    public MysqlStatsStore(PluginConfig.Storage storageCfg, int startingElo, Logger logger) {
        super(startingElo, logger, "UHCRoyale-MySQL");
        this.storageCfg = storageCfg;
    }

    @Override
    protected HikariConfig buildHikariConfig() {
        HikariConfig config = new HikariConfig();
        String sslParam = storageCfg.useSsl() ? "useSsl=true" : "useSsl=false";
        config.setDriverClassName("org.mariadb.jdbc.Driver");
        config.setJdbcUrl("jdbc:mariadb://" + storageCfg.host() + ":" + storageCfg.port()
            + "/" + storageCfg.database() + "?" + sslParam);
        config.setUsername(storageCfg.username());
        config.setPassword(storageCfg.password());
        config.setPoolName("UHCRoyale-MySQL");
        config.setMaximumPoolSize(4);
        config.setMinimumIdle(1);
        config.setConnectionTimeout(5_000L);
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
                uuid CHAR(36) PRIMARY KEY,
                name VARCHAR(32) NOT NULL,
                elo INT NOT NULL,
                wins INT NOT NULL,
                kills INT NOT NULL,
                deaths INT NOT NULL,
                games_played INT NOT NULL,
                win_streak INT NOT NULL,
                INDEX idx_player_stats_elo (elo DESC, wins DESC),
                INDEX idx_player_stats_wins (wins DESC, elo DESC),
                INDEX idx_player_stats_kills (kills DESC, elo DESC),
                INDEX idx_player_stats_deaths (deaths DESC, games_played DESC),
                INDEX idx_player_stats_streak (win_streak DESC, wins DESC)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """;
    }

    @Override
    protected java.util.List<String> createLeaderboardIndexSqls() {
        return java.util.List.of(
            "CREATE INDEX idx_player_stats_wins ON player_stats (wins DESC, elo DESC)",
            "CREATE INDEX idx_player_stats_kills ON player_stats (kills DESC, elo DESC)",
            "CREATE INDEX idx_player_stats_deaths ON player_stats (deaths DESC, games_played DESC)",
            "CREATE INDEX idx_player_stats_streak ON player_stats (win_streak DESC, wins DESC)"
        );
    }

    @Override
    protected String createMatchHistoryTableSql() {
        return """
            CREATE TABLE IF NOT EXISTS match_history (
                id BIGINT PRIMARY KEY AUTO_INCREMENT,
                played_at BIGINT NOT NULL,
                mode VARCHAR(16) NOT NULL,
                winner VARCHAR(64) NOT NULL,
                winner_kills INT NOT NULL,
                participants INT NOT NULL,
                duration_seconds BIGINT NOT NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """;
    }

    @Override
    protected String kdrLeaderboardSql() {
        return "SELECT * FROM player_stats WHERE kills > 0 ORDER BY (kills / GREATEST(deaths, 1)) DESC, kills DESC LIMIT 10";
    }
}
