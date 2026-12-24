package dev.uhcroyale.storage;

import java.util.UUID;

public record PlayerStats(
    UUID uuid,
    String lastKnownName,
    int elo,
    int wins,
    int kills,
    int deaths,
    int gamesPlayed,
    int winStreak
) {
    public static PlayerStats initial(UUID uuid, String name, int startingElo) {
        return new PlayerStats(uuid, name, startingElo, 0, 0, 0, 0, 0);
    }

    public double kdr() {
        return deaths == 0 ? kills : (double) kills / deaths;
    }

    public double winRate() {
        return gamesPlayed == 0 ? 0.0 : (wins * 100.0) / gamesPlayed;
    }

    public PlayerStats withName(String name) {
        return new PlayerStats(uuid, name, elo, wins, kills, deaths, gamesPlayed, winStreak);
    }

    public PlayerStats withKill(int newElo) {
        return new PlayerStats(uuid, lastKnownName, newElo, wins, kills + 1, deaths, gamesPlayed, winStreak);
    }

    public PlayerStats withDeath(int newElo) {
        return new PlayerStats(uuid, lastKnownName, newElo, wins, kills, deaths + 1, gamesPlayed + 1, 0);
    }

    public PlayerStats withWin(int newElo) {
        return new PlayerStats(uuid, lastKnownName, newElo, wins + 1, kills, deaths, gamesPlayed + 1, winStreak + 1);
    }
}
