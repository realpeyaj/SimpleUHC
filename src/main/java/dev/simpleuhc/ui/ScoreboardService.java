package dev.simpleuhc.ui;

import dev.simpleuhc.SimpleUHC;
import dev.simpleuhc.config.PluginConfig;
import dev.simpleuhc.match.MatchEngine;
import dev.simpleuhc.match.MatchPhase;
import dev.simpleuhc.match.TeamManager;
import dev.simpleuhc.scenario.ScenarioManager;
import dev.simpleuhc.storage.PlayerStats;
import dev.simpleuhc.storage.StatsStore;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;
import org.bukkit.scoreboard.Team;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Per-player minimalist sidebar updated on Canvas/Folia's GlobalRegionScheduler
 * (Canvas enforces ensureGlobalTickThread on Scoreboard mutations).
 */
public final class ScoreboardService {

    private static final String OBJECTIVE_NAME = "simpleuhc_sb";
    private static final int MAX_LINES = 15;

    private final SimpleUHC plugin;
    private final MatchEngine matchEngine;
    private final TeamManager teamManager;
    private final ScenarioManager scenarioManager;
    private final StatsStore statsStore;
    private final Set<UUID> tracked = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Scoreboard> boards = new ConcurrentHashMap<>();
    private ScheduledTask globalTask;
    private volatile boolean unsupportedWarned = false;

    public ScoreboardService(
        SimpleUHC plugin,
        MatchEngine matchEngine,
        TeamManager teamManager,
        ScenarioManager scenarioManager,
        StatsStore statsStore
    ) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.teamManager = teamManager;
        this.scenarioManager = scenarioManager;
        this.statsStore = statsStore;
    }

    public void attach(Player player) {
        if (!plugin.pluginConfig().scoreboard().enabled()) {
            return;
        }
        tracked.add(player.getUniqueId());
        ensureTaskRunning();
        Bukkit.getGlobalRegionScheduler().run(plugin, task -> {
            if (player.isOnline() && tracked.contains(player.getUniqueId())) {
                render(player);
            }
        });
    }

    public void detach(UUID uuid) {
        tracked.remove(uuid);
        boards.remove(uuid);
    }

    public void reattachAll() {
        detachAll();
        if (!plugin.pluginConfig().scoreboard().enabled()) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            tracked.add(player.getUniqueId());
        }
        ensureTaskRunning();
    }

    public void detachAll() {
        if (globalTask != null) {
            globalTask.cancel();
            globalTask = null;
        }
        tracked.clear();
        boards.clear();
    }

    private void ensureTaskRunning() {
        if (globalTask != null) {
            return;
        }
        long interval = plugin.pluginConfig().scoreboard().updateIntervalTicks();
        globalTask = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> {
            if (!plugin.pluginConfig().scoreboard().enabled()) {
                detachAll();
                return;
            }
            for (UUID id : tracked) {
                Player player = Bukkit.getPlayer(id);
                if (player == null || !player.isOnline()) {
                    detach(id);
                    continue;
                }
                render(player);
            }
        }, 1L, interval);
    }

    private void render(Player player) {
        PluginConfig cfg = plugin.pluginConfig();
        PluginConfig.Scoreboard sbCfg = cfg.scoreboard();

        Scoreboard board = boards.get(player.getUniqueId());
        if (board == null) {
            try {
                ScoreboardManager manager = Bukkit.getScoreboardManager();
                if (manager == null) {
                    return;
                }
                board = manager.getNewScoreboard();
                Objective obj = board.registerNewObjective(
                    OBJECTIVE_NAME,
                    Criteria.DUMMY,
                    plugin.messages().parse(sbCfg.title())
                );
                obj.setDisplaySlot(DisplaySlot.SIDEBAR);
                if (sbCfg.hideNumbers()) {
                    obj.numberFormat(NumberFormat.blank());
                }
                boards.put(player.getUniqueId(), board);
                Scoreboard assigned = board;
                player.getScheduler().run(plugin, task -> {
                    try {
                        player.setScoreboard(assigned);
                    } catch (UnsupportedOperationException | IllegalStateException e) {
                        if (!unsupportedWarned) {
                            unsupportedWarned = true;
                            plugin.getLogger().log(Level.WARNING, "Failed to assign player scoreboard; disable scoreboard.enabled or use TAB + PlaceholderAPI.", e);
                        }
                        detachAll();
                    }
                }, null);
            } catch (UnsupportedOperationException | IllegalStateException e) {
                if (!unsupportedWarned) {
                    unsupportedWarned = true;
                    plugin.getLogger().log(Level.WARNING, "Disabling built-in scoreboard due to server thread/API restriction; use TAB + PlaceholderAPI instead.", e);
                }
                detachAll();
                return;
            }
        }

        Objective objective = board.getObjective(OBJECTIVE_NAME);
        if (objective == null) {
            return;
        }
        objective.displayName(plugin.messages().parse(sbCfg.title()));
        if (sbCfg.hideNumbers()) {
            objective.numberFormat(NumberFormat.blank());
        }

        boolean inMatch = matchEngine.phase().isActiveMatch() || matchEngine.phase() == MatchPhase.ENDED;
        List<String> templates = inMatch ? sbCfg.matchLines() : sbCfg.lobbyLines();
        Map<String, String> placeholders = buildPlaceholders(player, cfg);

        int count = Math.min(MAX_LINES, templates.size());
        for (int i = 0; i < MAX_LINES; i++) {
            String key = "r" + (i < 10 ? "0" : "") + i;
            if (i < count) {
                String line = templates.get(i);
                Component rendered = line.isEmpty()
                    ? Component.text(" ".repeat(i + 1))
                    : plugin.messages().parse(line, placeholders);
                Score score = objective.getScore(key);
                score.customName(rendered);
                score.setScore(count - i);
            } else {
                board.resetScores(key);
            }
        }

        if (cfg.nametags().enabled()) {
            syncNametags(board, cfg.nametags(), inMatch);
        }
    }

    private void syncNametags(Scoreboard board, PluginConfig.Nametags tagCfg, boolean inMatch) {
        if (!inMatch) {
            for (Team team : List.copyOf(board.getTeams())) {
                if (team.getName().startsWith("uhc_b")) {
                    team.unregister();
                }
            }
            return;
        }

        Map<UUID, TeamManager.MatchBadge> badges = teamManager.allBadges();
        Set<String> activeTeamKeys = new java.util.HashSet<>();

        for (var entry : badges.entrySet()) {
            Player target = Bukkit.getPlayer(entry.getKey());
            if (target == null || !target.isOnline()) {
                continue;
            }
            TeamManager.MatchBadge badge = entry.getValue();
            String teamKey = String.format("uhc_b%03d", badge.number());
            activeTeamKeys.add(teamKey);

            Team team = board.getTeam(teamKey);
            if (team == null) {
                team = board.registerNewTeam(teamKey);
            }
            Component prefix = plugin.messages().parse(tagCfg.format(), Map.of(
                "color", badge.colorName(),
                "number", String.valueOf(badge.number())
            ));
            team.prefix(prefix);
            team.color(tagCfg.colorPlayerName() ? badge.color() : NamedTextColor.WHITE);
            if (!team.hasEntry(target.getName())) {
                team.addEntry(target.getName());
            }
        }

        for (Team team : List.copyOf(board.getTeams())) {
            if (team.getName().startsWith("uhc_b") && !activeTeamKeys.contains(team.getName())) {
                team.unregister();
            }
        }
    }

    private Map<String, String> buildPlaceholders(Player player, PluginConfig cfg) {
        UUID id = player.getUniqueId();
        PlayerStats stats = statsStore.getCached(id, player.getName());
        MatchPhase phase = matchEngine.phase();

        String status;
        if (phase == MatchPhase.PREPARING) {
            status = "Preparing";
        } else if (phase == MatchPhase.LOBBY && matchEngine.lobbyCountdown() >= 0) {
            status = matchEngine.lobbyCountdown() + "s";
        } else {
            status = "Waiting";
        }

        int teamSize = cfg.queue().teamSize();
        String mode = teamSize <= 1 ? "Solo" : "To" + teamSize;
        String teamName = teamManager.teamOf(id).map(TeamManager.UhcTeam::name).orElse("None");

        Map<String, String> map = new HashMap<>(16);
        map.put("queue", String.valueOf(matchEngine.queue().size()));
        map.put("max", String.valueOf(cfg.queue().maxPlayers()));
        map.put("status", status);
        map.put("mode", mode);
        map.put("phase", phase.label());
        map.put("time", PluginConfig.formatDuration(matchEngine.phaseRemainingSeconds()));
        map.put("alive", String.valueOf(matchEngine.alive().size()));
        map.put("kills", String.valueOf(matchEngine.killsOf(id)));
        map.put("border_radius", String.valueOf((int) Math.round(matchEngine.currentBorderRadius())));
        map.put("border_diameter", String.valueOf((int) Math.round(matchEngine.currentBorderDiameter())));
        map.put("elo", String.valueOf(stats.elo()));
        map.put("wins", String.valueOf(stats.wins()));
        map.put("kdr", String.format("%.2f", stats.kdr()));
        map.put("team", teamName);
        map.put("scenarios", scenarioManager.formatActiveList());
        return map;
    }
}
