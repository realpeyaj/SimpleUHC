package dev.uhcroyale.match;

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

        teams.assignMatchBadges(groups);
        var badgeA = teams.badgeOf(a).orElseThrow();
        var badgeB = teams.badgeOf(b).orElseThrow();
        var badgeC = teams.badgeOf(c).orElseThrow();
        assertEquals(1, badgeA.number());
        assertEquals(badgeA.number(), badgeB.number());
        assertEquals(2, badgeC.number());
    }

    @Test
    void soundSequenceParsesLayeredNotes() {
        var notes = dev.uhcroyale.config.PluginConfig.SoundNote.parseSequence(
            "block.note_block.chime:0.7:1.0, block.note_block.chime:0.75:1.5@4"
        );
        assertEquals(2, notes.size());
        assertEquals(0L, notes.get(0).delayTicks());
        assertEquals(4L, notes.get(1).delayTicks());
        assertEquals(1.5f, notes.get(1).pitch());
    }

    @Test
    void compassArrowPointsTowardOrigin() {
        // Player at (0, -100) facing South (+Z, yaw 0): origin (0,0) is directly ahead -> ↑
        assertEquals("↑", dev.uhcroyale.ui.MatchHudService.directionArrow(0.0, -100.0, 0.0f));
        // Player at (0, 100) facing South (+Z, yaw 0): origin (0,0) is directly behind -> ↓
        assertEquals("↓", dev.uhcroyale.ui.MatchHudService.directionArrow(0.0, 100.0, 0.0f));
        // At origin -> •
        assertEquals("•", dev.uhcroyale.ui.MatchHudService.directionArrow(0.2, -0.2, 45.0f));
    }

    @Test
    void combatLoggerExpiresDisconnectedPlayers() {
        CombatLogger logger = new CombatLogger();
        UUID a = UUID.randomUUID();
        long t0 = 1_000_000L;
        assertEquals(10L, logger.markDisconnected(a, "Alex", 10, t0));
        assertTrue(logger.isDisconnected(a));
        assertTrue(logger.drainExpired(t0).isEmpty());

        var expired = logger.drainExpired(t0 + 15_000L);
        assertEquals(1, expired.size());
        assertEquals(a, expired.getFirst().uuid());
        assertFalse(logger.isDisconnected(a));
    }

    @Test
    void combatLoggerEnforcesCumulativeOfflineBudget() {
        CombatLogger logger = new CombatLogger();
        UUID a = UUID.randomUUID();
        long t0 = 2_000_000L;
        assertEquals(30L, logger.markDisconnected(a, "Steve", 30, t0));
        assertTrue(logger.markReconnected(a, t0 + 20_000L));

        // Second disconnect only gets the remaining 10s, not a fresh 30s
        assertEquals(10L, logger.markDisconnected(a, "Steve", 30, t0 + 25_000L));
        assertTrue(logger.markReconnected(a, t0 + 35_000L));

        // Third disconnect has 0s budget remaining -> instant elimination
        assertEquals(0L, logger.markDisconnected(a, "Steve", 30, t0 + 40_000L));
        assertFalse(logger.isDisconnected(a));
    }

    @Test
    void teamMutationsStayConsistentUnderConcurrency() throws Exception {
        TeamManager teams = new TeamManager();
        UUID leader = UUID.randomUUID();
        UUID rival = UUID.randomUUID();
        UUID joiner1 = UUID.randomUUID();
        UUID joiner2 = UUID.randomUUID();

        var latch = new java.util.concurrent.CountDownLatch(1);
        var exec = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var f1 = exec.submit(() -> {
                latch.await();
                return teams.createTeam(leader, "Alpha").isPresent();
            });
            var f2 = exec.submit(() -> {
                latch.await();
                return teams.createTeam(rival, "alpha").isPresent();
            });
            latch.countDown();
            assertEquals(1, (f1.get() ? 1 : 0) + (f2.get() ? 1 : 0));

            var team = teams.teamOf(leader).or(() -> teams.teamOf(rival)).orElseThrow();
            assertTrue(teams.invite(joiner1, team));
            assertTrue(teams.invite(joiner2, team));

            var acceptLatch = new java.util.concurrent.CountDownLatch(1);
            var a1 = exec.submit(() -> {
                acceptLatch.await();
                return teams.acceptInvite(joiner1, "Alpha", 2).isPresent();
            });
            var a2 = exec.submit(() -> {
                acceptLatch.await();
                return teams.acceptInvite(joiner2, "Alpha", 2).isPresent();
            });
            acceptLatch.countDown();
            assertEquals(1, (a1.get() ? 1 : 0) + (a2.get() ? 1 : 0));
            assertEquals(2, team.size());
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    void discordJsonEscapesQuotesAndControlChars() {
        assertEquals("a\\\"b\\\\c\\nd", dev.uhcroyale.integration.DiscordWebhook.escapeJson("a\"b\\c\nd"));
    }

    @Test
    void worldConfigParsesEnvironmentAndSeedFilters() {
        var yaml = new org.bukkit.configuration.file.YamlConfiguration();
        yaml.set("worlds.always-day", true);
        yaml.set("worlds.fixed-time", 6000);
        yaml.set("worlds.always-clear-weather", true);
        yaml.set("worlds.animal-spawn-limit", 32);
        yaml.set("worlds.min-distinct-biomes", 4);
        yaml.set("worlds.max-water-samples", 1);
        yaml.set("worlds.min-villages", 3);
        yaml.set("worlds.min-bonus-structures", 2);
        yaml.set("worlds.seed-pool", List.of(123456789L, "manila-uhc"));

        var worlds = dev.uhcroyale.config.PluginConfig.load(yaml).worlds();
        assertTrue(worlds.alwaysDay());
        assertEquals(6000L, worlds.fixedTime());
        assertTrue(worlds.alwaysClearWeather());
        assertEquals(32, worlds.animalSpawnLimit());
        assertEquals(4, worlds.minDistinctBiomes());
        assertEquals(1, worlds.maxWaterSamples());
        assertEquals(3, worlds.minVillages());
        assertEquals(2, worlds.minBonusStructures());
        assertEquals(List.of(123456789L, (long) "manila-uhc".hashCode()), worlds.seedPool());
    }

    @Test
    void bannerSlotsSupportOpenPrivatePartiesAndPreserveBadgeNumber() {
        TeamManager teams = new TeamManager();
        UUID leader = UUID.randomUUID();
        UUID friend = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();

        var created = teams.joinOrClaimSlot(leader, 5, 2);
        assertEquals(TeamManager.SlotJoinStatus.CREATED, created.status());
        assertTrue(created.team().isOpen());

        // Lock banner slot #5 -> stranger cannot click-join, invited friend can
        assertEquals(Boolean.FALSE, teams.togglePrivacy(leader).orElseThrow());
        assertEquals(TeamManager.SlotJoinStatus.LOCKED, teams.joinOrClaimSlot(stranger, 5, 2).status());
        assertTrue(teams.invite(friend, created.team()));
        assertTrue(teams.acceptInvite(friend, created.team().name(), 2).isPresent());
        assertTrue(teams.areTeammates(leader, friend));

        // Match badge preserves chosen banner slot #5
        var groups = teams.buildMatchGroups(List.of(leader, friend, stranger), 2);
        teams.assignMatchBadges(groups);
        assertEquals(5, teams.badgeOf(leader).orElseThrow().number());
        assertEquals(5, teams.badgeOf(friend).orElseThrow().number());
        assertEquals(1, teams.badgeOf(stranger).orElseThrow().number());

        // Clearing auto-filled teams preserves voluntary parties between matches
        teams.clearAutoFilledTeams();
        assertTrue(teams.areTeammates(leader, friend));
        assertEquals(5, teams.teamOf(leader).orElseThrow().preferredSlot());
        assertTrue(teams.teamOf(stranger).isEmpty());

        // Active-match quit keeps team membership; lobby quit vacates the banner slot
        assertFalse(teams.handleQuit(friend, false));
        assertTrue(teams.areTeammates(leader, friend));
        assertTrue(teams.handleQuit(friend, true));
        assertFalse(teams.areTeammates(leader, friend));
        assertTrue(teams.handleQuit(leader, true));
        assertTrue(teams.teamBySlot(5).isEmpty());
    }
}
