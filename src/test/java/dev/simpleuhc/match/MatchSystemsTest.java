package dev.simpleuhc.match;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class MatchSystemsTest {

    @Test
    void teamInviteAndGroupingWork() {
        TeamManager teams = new TeamManager();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        UUID d = UUID.randomUUID();

        var team = teams.createTeam(a, "Alpha").orElseThrow();
        assertTrue(teams.invite(b, team));
        assertTrue(teams.acceptInvite(b, "alpha", 2).isPresent());
        assertTrue(teams.areTeammates(a, b));
        assertFalse(teams.areTeammates(a, c));

        List<List<UUID>> groups = teams.buildMatchGroups(List.of(a, b, c, d), 2);
        assertEquals(2, groups.size());
        assertTrue(teams.areTeammates(c, d));
    }

    @Test
    void combatLoggerExpiresDisconnectedPlayers() {
        CombatLogger logger = new CombatLogger();
        UUID a = UUID.randomUUID();
        logger.markDisconnected(a, "Alex", 10);
        assertTrue(logger.isDisconnected(a));
        assertTrue(logger.drainExpired(System.currentTimeMillis()).isEmpty());

        var expired = logger.drainExpired(System.currentTimeMillis() + 15_000L);
        assertEquals(1, expired.size());
        assertEquals(a, expired.getFirst().uuid());
        assertFalse(logger.isDisconnected(a));
    }
}
