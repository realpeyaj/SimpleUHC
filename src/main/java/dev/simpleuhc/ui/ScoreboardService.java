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
    private static final Component[] BLANK_COMPONENTS = new Component[MAX_LINES];

    static {
        for (int i = 0; i < MAX_LINES; i++) {
            ROW_KEYS[i] = "r" + (i < 10 ? "0" : "") + i;
            BLANK_COMPONENTS[i] = Component.text(" ".repeat(i + 1));
        }
    }

    private record SharedSnapshot(
        String queue,
        String max,
        String status,
        String mode,
        String phase,
        String time,
        String alive,
        String aliveTeams,
        String borderRadius,
        String borderDiameter,
        String scenarios
    ) {}

    private record AliveHp(String name, int hp) {}

    private record CompiledBadge(String teamKey, Component prefix, NamedTextColor color, String playerName) {}

    private static final class BoardState {
        final Scoreboard board;
        final Objective objective;
        final String[] lastLines = new String[MAX_LINES];
        final Map<String, Integer> lastShownHp = new HashMap<>();
        String lastTitle;
        int lastLineCount = 0;
        int lastBadgeVersion = -1;
        int lastHpVersion = -1;
        boolean lastInMatch = false;
        boolean lastShowHp = false;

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
    private int cachedBadgeVersion = -1;
    private String cachedBadgeFormat = null;
    private boolean cachedColorPlayerName = false;
    private List<CompiledBadge> cachedCompiledBadges = List.of();
    private int cachedHpVersion = -1;
    private List<AliveHp> cachedAliveHp = List.of();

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
                PluginConfig cfg = plugin.pluginConfig();
                render(player, cfg, buildSharedSnapshot(cfg));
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
            PluginConfig cfg = plugin.pluginConfig();
            if (!cfg.scoreboard().enabled()) {
                detachAll();
                return;
            }
            if (tracked.isEmpty()) {
                return;
            }
            SharedSnapshot shared = buildSharedSnapshot(cfg);
            for (UUID id : tracked) {
                Player player = Bukkit.getPlayer(id);
                if (player == null || !player.isOnline()) {
                    detach(id);
                    continue;
                }
                render(player, cfg, shared);
            }
        }, 1L, interval);
    }

    private void render(Player player, PluginConfig cfg, SharedSnapshot shared) {
        PluginConfig.Scoreboard sbCfg = cfg.scoreboard();
        UUID id = player.getUniqueId();
        boolean inMatch = matchEngine.isParticipantOrSpectator(id);
        boolean inQueue = matchEngine.queue().contains(id);

        if (!inMatch && !inQueue && !sbCfg.showInLobbyIdle()) {
            if (states.containsKey(id)) {
                BoardState removed = states.remove(id);
                if (removed != null) {
                    ScoreboardManager manager = Bukkit.getScoreboardManager();
                    if (manager != null) {
                        Scoreboard main = manager.getMainScoreboard();
                        player.getScheduler().run(plugin, task -> player.setScoreboard(main), null);
                    }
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
        PlayerStats stats = statsStore.getCached(id, player.getName());
        int kills = matchEngine.killsOf(id);

        int count = Math.min(MAX_LINES, templates.size());
        boolean countChanged = count != state.lastLineCount;
        for (int i = 0; i < count; i++) {
            String renderedRaw = resolveLine(templates.get(i), shared, stats, kills, id);
            if (countChanged || !Objects.equals(state.lastLines[i], renderedRaw)) {
                state.lastLines[i] = renderedRaw;
                Component component = renderedRaw.isEmpty()
                    ? BLANK_COMPONENTS[i]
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
                syncNametags(state.board, cfg.nametags(), inMatch, currentBadgeVersion);
                state.lastBadgeVersion = currentBadgeVersion;
            }
            syncBelowNameHealth(state, cfg.nametags().showHealthBelowName(), inMatch);
            state.lastInMatch = inMatch;
        }
    }

    private void syncBelowNameHealth(BoardState state, boolean enabled, boolean inMatch) {
        boolean shouldShow = enabled && inMatch;
        int currentHpVersion = matchEngine.healthVersion();
        if (!shouldShow) {
            if (state.lastShowHp) {
                Objective existing = state.board.getObjective(HEALTH_OBJECTIVE_NAME);
                if (existing != null) {
                    existing.unregister();
                }
                state.lastShownHp.clear();
                state.lastShowHp = false;
                state.lastHpVersion = -1;
            }
            return;
        }
        if (state.lastShowHp && state.lastHpVersion == currentHpVersion) {
            return;
        }
        Scoreboard board = state.board;
        Objective hpObj = board.getObjective(HEALTH_OBJECTIVE_NAME);
        if (hpObj == null) {
            hpObj = board.registerNewObjective(
                HEALTH_OBJECTIVE_NAME,
                Criteria.DUMMY,
                plugin.messages().parse("<red>♥</red>")
            );
            hpObj.setDisplaySlot(DisplaySlot.BELOW_NAME);
            state.lastShownHp.clear();
        }
        List<AliveHp> snapshot = resolveAliveHpSnapshot(currentHpVersion);
        for (AliveHp entry : snapshot) {
            Integer prev = state.lastShownHp.get(entry.name());
            if (prev == null || prev != entry.hp()) {
                state.lastShownHp.put(entry.name(), entry.hp());
                hpObj.getScore(entry.name()).setScore(entry.hp());
            }
        }
        state.lastShowHp = true;
        state.lastHpVersion = currentHpVersion;
    }

    private List<AliveHp> resolveAliveHpSnapshot(int currentHpVersion) {
        if (cachedHpVersion == currentHpVersion) {
            return cachedAliveHp;
        }
        Set<UUID> aliveIds = matchEngine.alive();
        List<AliveHp> list = new java.util.ArrayList<>(aliveIds.size());
        for (UUID aliveId : aliveIds) {
            Player target = Bukkit.getPlayer(aliveId);
            if (target != null && target.isOnline()) {
                list.add(new AliveHp(target.getName(), matchEngine.displayedHealthOf(aliveId)));
            }
        }
        cachedAliveHp = list;
        cachedHpVersion = currentHpVersion;
        return list;
    }

    private List<CompiledBadge> resolveCompiledBadges(PluginConfig.Nametags tagCfg, int currentBadgeVersion) {
        if (cachedBadgeVersion == currentBadgeVersion
            && Objects.equals(cachedBadgeFormat, tagCfg.format())
            && cachedColorPlayerName == tagCfg.colorPlayerName()) {
            return cachedCompiledBadges;
        }
        Map<UUID, TeamManager.MatchBadge> badges = teamManager.allBadges();
        List<CompiledBadge> compiled = new java.util.ArrayList<>(badges.size());
        for (var entry : badges.entrySet()) {
            Player target = Bukkit.getPlayer(entry.getKey());
            if (target == null || !target.isOnline()) {
                continue;
            }
            TeamManager.MatchBadge badge = entry.getValue();
            String teamKey = String.format("uhc_b%03d", badge.number());
            Component prefix = plugin.messages().parse(tagCfg.format(), Map.of(
                "color", badge.colorName(),
                "number", String.valueOf(badge.number())
            ));
            NamedTextColor color = tagCfg.colorPlayerName() ? badge.color() : NamedTextColor.WHITE;
            compiled.add(new CompiledBadge(teamKey, prefix, color, target.getName()));
        }
        cachedCompiledBadges = compiled;
        cachedBadgeVersion = currentBadgeVersion;
        cachedBadgeFormat = tagCfg.format();
        cachedColorPlayerName = tagCfg.colorPlayerName();
        return compiled;
    }

    private void syncNametags(Scoreboard board, PluginConfig.Nametags tagCfg, boolean inMatch, int currentBadgeVersion) {
        if (!inMatch) {
            for (Team team : List.copyOf(board.getTeams())) {
                if (team.getName().startsWith("uhc_b")) {
                    team.unregister();
                }
            }
            return;
        }

        List<CompiledBadge> compiled = resolveCompiledBadges(tagCfg, currentBadgeVersion);
        Set<String> activeTeamKeys = new HashSet<>(compiled.size());

        for (CompiledBadge badge : compiled) {
            activeTeamKeys.add(badge.teamKey());
            Team team = board.getTeam(badge.teamKey());
            if (team == null) {
                team = board.registerNewTeam(badge.teamKey());
            }
            team.prefix(badge.prefix());
            team.color(badge.color());
            if (!team.hasEntry(badge.playerName())) {
                team.addEntry(badge.playerName());
            }
        }

        for (Team team : List.copyOf(board.getTeams())) {
            if (team.getName().startsWith("uhc_b") && !activeTeamKeys.contains(team.getName())) {
                team.unregister();
            }
        }
    }

    private SharedSnapshot buildSharedSnapshot(PluginConfig cfg) {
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
        return new SharedSnapshot(
            String.valueOf(matchEngine.queue().size()),
            String.valueOf(cfg.queue().maxPlayers()),
            status,
            mode,
            phase.label(),
            PluginConfig.formatDuration(matchEngine.phaseRemainingSeconds()),
            String.valueOf(matchEngine.alive().size()),
            String.valueOf(matchEngine.aliveTeamCount()),
            String.valueOf((int) Math.round(matchEngine.currentBorderRadius())),
            String.valueOf((int) Math.round(matchEngine.currentBorderDiameter())),
            scenarioManager.formatActiveList()
        );
    }

    /**
     * Single-pass placeholder substitution avoiding per-player HashMap allocations and 16-pass String.replace scans.
     */
    private String resolveLine(String template, SharedSnapshot shared, PlayerStats stats, int kills, UUID playerId) {
        int open = template.indexOf('{');
        if (open < 0) {
            return template;
        }
        StringBuilder out = new StringBuilder(template.length() + 16);
        int cursor = 0;
        while (open >= 0) {
            int close = template.indexOf('}', open + 1);
            if (close < 0) {
                break;
            }
            out.append(template, cursor, open);
            String key = template.substring(open + 1, close);
            String replacement = switch (key) {
                case "queue" -> shared.queue();
                case "max" -> shared.max();
                case "status" -> shared.status();
                case "mode" -> shared.mode();
                case "phase" -> shared.phase();
                case "time" -> shared.time();
                case "alive" -> shared.alive();
                case "alive_teams" -> shared.aliveTeams();
                case "border_radius" -> shared.borderRadius();
                case "border_diameter" -> shared.borderDiameter();
                case "scenarios" -> shared.scenarios();
                case "kills" -> String.valueOf(kills);
                case "elo" -> String.valueOf(stats.elo());
                case "wins" -> String.valueOf(stats.wins());
                case "kdr" -> String.format("%.2f", stats.kdr());
                case "team" -> teamManager.teamOf(playerId).map(TeamManager.UhcTeam::name).orElse("None");
                default -> null;
            };
            if (replacement != null) {
                out.append(replacement);
            } else {
                out.append(template, open, close + 1);
            }
            cursor = close + 1;
            open = template.indexOf('{', cursor);
        }
        out.append(template, cursor, template.length());
        return out.toString();
    }
}
