package dev.simpleuhc.storage;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public interface StatsStore extends AutoCloseable {

    record MatchRecord(
        long id,
        long playedAtMillis,
        String mode,
        String winner,
        int winnerKills,
        int participants,
        long durationSeconds
    ) {}

    enum LeaderboardCategory {
        ELO("elo", "ELO"),
        WINS("wins", "Wins"),
        KILLS("kills", "Kills"),
        DEATHS("deaths", "Deaths"),
        KDR("kdr", "KDR"),
        STREAK("streak", "Win Streak");

        private final String id;
        private final String displayName;

        LeaderboardCategory(String id, String displayName) {
            this.id = id;
            this.displayName = displayName;
        }

        public String id() {
            return id;
        }

        public String displayName() {
            return displayName;
        }

        public String formatValue(PlayerStats s) {
            return switch (this) {
                case ELO -> String.valueOf(s.elo());
                case WINS -> String.valueOf(s.wins());
                case KILLS -> String.valueOf(s.kills());
                case DEATHS -> String.valueOf(s.deaths());
                case KDR -> String.format(Locale.ROOT, "%.2f", s.kdr());
                case STREAK -> String.valueOf(s.winStreak());
            };
        }

        public static Optional<LeaderboardCategory> byId(String raw) {
            if (raw == null) {
                return Optional.empty();
            }
            String clean = raw.trim().toLowerCase(Locale.ROOT);
            for (LeaderboardCategory c : values()) {
                if (c.id.equals(clean)) {
                    return Optional.of(c);
                }
            }
            return Optional.empty();
        }
    }

    void init();

    PlayerStats getCached(UUID uuid, String fallbackName);

    CompletableFuture<PlayerStats> load(UUID uuid, String name);

    void update(PlayerStats stats);

    CompletableFuture<Void> reset(UUID uuid, String name);

    CompletableFuture<Void> resetAllStats();

    CompletableFuture<Void> flush(UUID uuid);

    CompletableFuture<List<PlayerStats>> topByElo(int limit);

    CompletableFuture<List<PlayerStats>> topByCategory(LeaderboardCategory category, int limit);

    CompletableFuture<List<PlayerStats>> allPlayers(int limit);

    CompletableFuture<Optional<PlayerStats>> findByName(String name);

    CompletableFuture<Void> refreshLeaderboards();

    List<PlayerStats> getCachedTop(LeaderboardCategory category);

    CompletableFuture<Void> recordMatch(MatchRecord record);

    CompletableFuture<List<MatchRecord>> recentMatches(int limit);

    void evict(UUID uuid);

    @Override
    void close();
}
