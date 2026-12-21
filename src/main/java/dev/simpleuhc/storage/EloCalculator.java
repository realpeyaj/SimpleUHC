package dev.simpleuhc.storage;

public final class EloCalculator {

    private EloCalculator() {}

    public record Result(int newKillerElo, int newVictimElo, int delta) {}

    public static Result onKill(int killerElo, int victimElo, int kFactor, int minElo) {
        double expectedKiller = 1.0 / (1.0 + Math.pow(10.0, (victimElo - killerElo) / 400.0));
        int delta = Math.max(1, (int) Math.round(kFactor * (1.0 - expectedKiller)));
        int updatedKiller = killerElo + delta;
        int updatedVictim = Math.max(minElo, victimElo - delta);
        return new Result(updatedKiller, updatedVictim, delta);
    }

    public static int onWin(int currentElo, int winBonus) {
        return currentElo + Math.max(0, winBonus);
    }
}
