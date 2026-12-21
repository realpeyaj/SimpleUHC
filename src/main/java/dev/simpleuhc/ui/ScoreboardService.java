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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Per-player minimalist sidebar updated on Canvas/Folia's GlobalRegionScheduler
 * with diff-caching so unchanged lines and nametags emit zero packets or MiniMessage parses.
 */
public final class ScoreboardService {

    private static final String OBJECTIVE_NAME = "simpleuhc_sb";
    private static final String HEALTH_OBJECTIVE_NAME = "simpleuhc_hp";
    private static final int MAX_LINES = 15;
    private static final String[] ROW_KEYS = new String[MAX_LINES];

    static {
        for (int i = 0; i < MAX_LINES; i++) {
            ROW_KEYS[i] = "r" + (i < 10 ? "0" : "") + i;
        }
    }

    private static final class BoardState {
        final Scoreboard board;
        final Objective objective;
        final String[] lastLines = new String[MAX_LINES];
        final Map<String, Integer> lastShownHp = new HashMap<>();
        String lastTitle;
        int lastLineCount = 0;
        int lastBadgeVersion = -1;
        boolean lastInMatch = false;

        BoardState(Scoreboard board, Objective objective, String title) {
            this.board = board;
            this.objective = objective;
            this.lastTitle = title;
        }
    }

    private final SimpleUHC plugin;
    private final MatchEngine matchEngine;
    private final TeamManager teamManager;
    private final ScenarioManager scenarioManager;
    private final StatsStore statsStore;
    private final Set<UUID> tracked = ConcurrentHashMap.newKeySet();
    private final Map<UUID, BoardState> states = new ConcurrentHashMap<>();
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
        states.remove(uuid);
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
        states.clear();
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
        UUID id = player.getUniqueId();
        boolean inMatch = matchEngine.isParticipantOrSpectator(id);
        boolean inQueue = matchEngine.queue().contains(id);

        if (!inMatch && !inQueue && !sbCfg.showInLobbyIdle()) {
            BoardState removed = states.remove(id);
            if (removed != null) {
                ScoreboardManager manager = Bukkit.getScoreboardManager();
                if (manager != null) {
                    Scoreboard main = manager.getMainScoreboard();
                    player.getScheduler().run(plugin, task -> player.setScoreboard(main), null);
                }
            }
            return;
        }

        BoardState state = states.get(id);
        if (state == null) {
            try {
                ScoreboardManager manager = Bukkit.getScoreboardManager();
                if (manager == null) {
                    return;
                }
                Scoreboard board = manager.getNewScoreboard();
                Objective obj = board.registerNewObjective(
                    OBJECTIVE_NAME,
                    Criteria.DUMMY,
                    plugin.messages().parse(sbCfg.title())
                );
                obj.setDisplaySlot(DisplaySlot.SIDEBAR);
                if (sbCfg.hideNumbers()) {
                    obj.numberFormat(NumberFormat.blank());
                }
                state = new BoardState(board, obj, sbCfg.title());
                states.put(player.getUniqueId(), state);
                player.getScheduler().run(plugin, task -> {
                    try {
                        player.setScoreboard(board);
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

        if (!Objects.equals(state.lastTitle, sbCfg.title())) {
            state.objective.displayName(plugin.messages().parse(sbCfg.title()));
            state.lastTitle = sbCfg.title();
        }

        List<String> templates = inMatch ? sbCfg.matchLines() : sbCfg.lobbyLines();
        Map<String, String> placeholders = buildPlaceholders(player, cfg);

        int count = Math.min(MAX_LINES, templates.size());
        boolean countChanged = count != state.lastLineCount;
        for (int i = 0; i < count; i++) {
            String renderedRaw = applyPlaceholders(templates.get(i), placeholders);
            if (countChanged || !Objects.equals(state.lastLines[i], renderedRaw)) {
                state.lastLines[i] = renderedRaw;
                Component component = renderedRaw.isEmpty()
                    ? Component.text(" ".repeat(i + 1))
                    : plugin.messages().parse(renderedRaw);
                Score score = state.objective.getScore(ROW_KEYS[i]);
                score.customName(component);
                score.setScore(count - i);
            }
        }
        for (int i = count; i < state.lastLineCount; i++) {
            state.board.resetScores(ROW_KEYS[i]);
            state.lastLines[i] = null;
        }
        state.lastLineCount = count;

        if (cfg.nametags().enabled()) {
            int currentBadgeVersion = teamManager.badgeVersion();
            if (state.lastBadgeVersion != currentBadgeVersion || state.lastInMatch != inMatch) {
                syncNametags(state.board, cfg.nametags(), inMatch);
                state.lastBadgeVersion = currentBadgeVersion;
                state.lastInMatch = inMatch;
            }
            syncBelowNameHealth(state, cfg.nametags().showHealthBelowName(), inMatch);
        }
    }

    private void syncBelowNameHealth(BoardState state, boolean enabled, boolean inMatch) {
        Scoreboard board = state.board;
        Objective existing = board.getObjective(HEALTH_OBJECTIVE_NAME);
        if (!enabled || !inMatch) {
            if (existing != null) {
                existing.unregister();
                state.lastShownHp.clear();
            }
            return;
        }
        Objective hpObj = existing;
        if (hpObj == null) {
            hpObj = board.registerNewObjective(
                HEALTH_OBJECTIVE_NAME,
                Criteria.DUMMY,
                plugin.messages().parse("<red>♥</red>")
            );
            hpObj.setDisplaySlot(DisplaySlot.BELOW_NAME);
            state.lastShownHp.clear();
        }
        for (UUID aliveId : matchEngine.alive()) {
            Player target = Bukkit.getPlayer(aliveId);
            if (target == null || !target.isOnline()) {
                continue;
            }
            String name = target.getName();
            int hp = matchEngine.displayedHealthOf(aliveId);
            Integer prev = state.lastShownHp.get(name);
            if (prev == null || prev != hp) {
                state.lastShownHp.put(name, hp);
                hpObj.getScore(name).setScore(hp);
            }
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
        Set<String> activeTeamKeys = new HashSet<>();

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
            status = "Preparing " + plugin.worldManager().standbyProgressPercent() + "%";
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

    private static String applyPlaceholders(String template, Map<String, String> placeholders) {
        if (template.isEmpty() || template.indexOf('{') < 0) {
            return template;
        }
        String result = template;
        for (var entry : placeholders.entrySet()) {
            result = result.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return result;
    }
}
