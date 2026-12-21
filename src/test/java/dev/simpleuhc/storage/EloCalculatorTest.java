package dev.simpleuhc.storage;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class EloCalculatorTest {

    @Test
    void equalRatingsExchangeHalfKFactor() {
        var result = EloCalculator.onKill(1000, 1000, 32, 100);
        assertEquals(16, result.delta());
        assertEquals(1016, result.newKillerElo());
        assertEquals(984, result.newVictimElo());
    }

    @Test
    void underdogGainsMoreThanFavorite() {
        var upset = EloCalculator.onKill(900, 1300, 32, 100);
        var expected = EloCalculator.onKill(1300, 900, 32, 100);
        assertTrue(upset.delta() > expected.delta());
    }

    @Test
    void victimEloNeverDropsBelowFloor() {
        var result = EloCalculator.onKill(105, 105, 32, 100);
        assertEquals(100, result.newVictimElo());
    }

    @Test
    void winBonusAppliesCorrectly() {
        assertEquals(1025, EloCalculator.onWin(1000, 25));
    }
}
