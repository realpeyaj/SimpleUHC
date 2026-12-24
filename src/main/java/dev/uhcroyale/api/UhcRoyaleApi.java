package dev.uhcroyale.api;

import dev.uhcroyale.match.MatchPhase;
import dev.uhcroyale.storage.PlayerStats;
import dev.uhcroyale.storage.StatsStore;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Public read-only API registered on Bukkit's {@link org.bukkit.plugin.ServicesManager}.
 * Third-party plugins can obtain an instance via:
 * {@code Bukkit.getServicesManager().load(UhcRoyaleApi.class)}.
 */
public interface UhcRoyaleApi {

    MatchPhase phase();

    Set<UUID> alivePlayers();

    Set<UUID> queuedPlayers();

    int aliveTeamCount();

    boolean isParticipantOrSpectator(UUID uuid);

    int matchKillsOf(UUID uuid);

    double currentBorderRadius();

    PlayerStats cachedStats(UUID uuid, String fallbackName);

    CompletableFuture<List<PlayerStats>> topByElo(int limit);

    List<PlayerStats> cachedLeaderboard(StatsStore.LeaderboardCategory category);

    CompletableFuture<List<StatsStore.MatchRecord>> recentMatches(int limit);
}
