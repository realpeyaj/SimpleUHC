package dev.uhcroyale.ui;

import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.config.PluginConfig;
import dev.uhcroyale.match.MatchEngine;
import dev.uhcroyale.match.MatchPhase;
import dev.uhcroyale.match.TeamManager;
import dev.uhcroyale.scenario.ScenarioManager;
import dev.uhcroyale.storage.PlayerStats;
import dev.uhcroyale.storage.StatsStore;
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

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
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

    private static final String OBJECTIVE_NAME = "uhcroyale_sb";
    private static final String HEALTH_OBJECTIVE_NAME = "uhcroyale_hp";
    private static final int MAX_LINES = 15;
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("MM/dd/yy");
    private static final DateTimeFormatter CLOCK_FMT = DateTimeFormatter.ofPattern("HH:mm");
    private static final String[] ROW_KEYS = new String[MAX_LINES];
    private static final Component[] BLANK_COMPONENTS = new Component[MAX_LINES];

    static {
        for (int i = 0; i < MAX_LINES; i++) {
            ROW_KEYS[i] = "r" + (i < 10 ? "0" : "") + i;
            BLANK_COMPONENTS[i] = Component.text(" ".repeat(i + 1));
        }
    }

    private record TeamAliveEntry(TeamManager.MatchBadge badge, int aliveCount) {}

    private record SharedSnapshot(
        String date,
        String clock,
        String queue,
        String max,
        String statusLabel,
        String status,
        String mode,
        String phase,
        String phaseLabel,
        String time,
        String alive,
        String aliveTeams,
        String borderRadius,
        String borderDiameter,
        String scenarios,
        boolean teamMode,
        List<String> topEloRows,
        List<TeamAliveEntry> aliveTeamEntries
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

    private final UHCRoyale plugin;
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
        UHCRoyale plugin,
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
        if (plugin.isEnabled() && !states.isEmpty()) {
            ScoreboardManager manager = Bukkit.getScoreboardManager();
            if (manager != null) {
                Scoreboard main = manager.getMainScoreboard();
                for (UUID id : states.keySet()) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null && p.isOnline()) {
                        p.getScheduler().run(plugin, t -> p.setScoreboard(main), null);
                    }
                }
            }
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
        int teamKills = shared.teamMode() ? matchEngine.teamKillsOf(id) : kills;

        List<String> renderedLines = new ArrayList<>(MAX_LINES);
        for (String template : templates) {
            if (renderedLines.size() >= MAX_LINES) {
                break;
            }
            String trimmed = template.trim();
            if ("{top_elo_rows}".equals(trimmed)) {
                for (String row : shared.topEloRows()) {
                    if (renderedLines.size() < MAX_LINES) {
                        renderedLines.add(row);
                    }
                }
            } else if ("{team_rows}".equals(trimmed)) {
                for (String row : buildTeamRows(shared, id)) {
                    if (renderedLines.size() < MAX_LINES) {
                        renderedLines.add(row);
                    }
                }
            } else {
                renderedLines.add(resolveLine(template, shared, stats, kills, teamKills, id));
            }
        }

        int count = Math.min(MAX_LINES, renderedLines.size());
        boolean countChanged = count != state.lastLineCount;
        for (int i = 0; i < count; i++) {
            String renderedRaw = renderedLines.get(i);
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
        LocalDateTime now = LocalDateTime.now();
        MatchPhase phase = matchEngine.phase();
        String statusLabel;
        String status;
        if (phase == MatchPhase.PREPARING) {
            statusLabel = "Preparing:";
            status = plugin.worldManager().standbyProgressPercent() + "%";
        } else if (phase == MatchPhase.LOBBY && matchEngine.isCountdownPaused()) {
            statusLabel = "Status:";
            status = "Paused";
        } else if (phase == MatchPhase.LOBBY && matchEngine.lobbyCountdown() >= 0) {
            statusLabel = "Starting in:";
            status = formatCountdown(matchEngine.lobbyCountdown());
        } else {
            statusLabel = "Status:";
            status = "Waiting";
        }
        String phaseLabel = switch (phase) {
            case GRACE -> "PvP in:";
            case PVP -> "Border Shrink in:";
            case MEETUP -> matchEngine.isWaitingForDeathmatch() ? "Deathmatch in:" : "Border Shrink:";
            case DEATHMATCH -> "Deathmatch:";
            case SCATTERING -> "Scattering:";
            case ENDED -> "Match Ended:";
            default -> phase.label() + ":";
        };
        int teamSize = cfg.queue().teamSize();
        boolean teamMode = teamSize > 1;
        String mode = teamMode ? "To" + teamSize : "Solo";

        List<PlayerStats> topElo = statsStore.getCachedTop(StatsStore.LeaderboardCategory.ELO);
        List<String> topEloRows = new ArrayList<>(3);
        int limit = Math.min(3, topElo.size());
        for (int i = 0; i < limit; i++) {
            PlayerStats s = topElo.get(i);
            String safeName = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().escapeTags(s.lastKnownName());
            topEloRows.add(" <dark_gray>•</dark_gray> <gray>" + safeName + ":</gray> <white>" + s.elo() + "</white>");
        }
        if (topEloRows.isEmpty()) {
            topEloRows.add(" <dark_gray>•</dark_gray> <gray>No records yet</gray>");
        }

        List<TeamAliveEntry> aliveTeams = List.of();
        if (teamMode && phase.isActiveMatch()) {
            Map<Integer, TeamManager.MatchBadge> badgeByNum = new HashMap<>();
            Map<Integer, Integer> aliveByNum = new HashMap<>();
            for (UUID aliveId : matchEngine.alive()) {
                teamManager.badgeOf(aliveId).ifPresent(badge -> {
                    badgeByNum.putIfAbsent(badge.number(), badge);
                    aliveByNum.merge(badge.number(), 1, Integer::sum);
                });
            }
            List<TeamAliveEntry> entries = new ArrayList<>(aliveByNum.size());
            for (var e : aliveByNum.entrySet()) {
                entries.add(new TeamAliveEntry(badgeByNum.get(e.getKey()), e.getValue()));
            }
            entries.sort(Comparator.comparingInt(a -> a.badge().number()));
            aliveTeams = entries;
        }

        return new SharedSnapshot(
            DATE_FMT.format(now),
            CLOCK_FMT.format(now),
            String.valueOf(matchEngine.queue().size()),
            String.valueOf(cfg.queue().maxPlayers()),
            statusLabel,
            status,
            mode,
            phase.label(),
            phaseLabel,
            PluginConfig.formatDuration(matchEngine.phaseRemainingSeconds()),
            String.valueOf(matchEngine.alive().size()),
            String.valueOf(matchEngine.aliveTeamCount()),
            String.valueOf((int) Math.round(matchEngine.currentBorderRadius())),
            String.valueOf((int) Math.round(matchEngine.currentBorderDiameter())),
            scenarioManager.formatActiveList(),
            teamMode,
            topEloRows,
            aliveTeams
        );
    }

    private List<String> buildTeamRows(SharedSnapshot shared, UUID viewerId) {
        if (!shared.teamMode()) {
            return List.of("<white>Players Alive:</white> <green>" + shared.alive() + "</green>");
        }
        List<TeamAliveEntry> entries = shared.aliveTeamEntries();
        if (entries.isEmpty()) {
            return List.of("<white>Teams Alive:</white> <green>0</green>");
        }

        TeamManager.MatchBadge ownBadge = teamManager.badgeOf(viewerId).orElse(null);
        List<String> rows = new ArrayList<>(4);
        List<TeamAliveEntry> others = new ArrayList<>(entries.size());

        if (ownBadge != null) {
            int ownAlive = 0;
            for (TeamAliveEntry entry : entries) {
                if (entry.badge().number() == ownBadge.number()) {
                    ownAlive = entry.aliveCount();
                } else {
                    others.add(entry);
                }
            }
            rows.add("<" + ownBadge.colorName() + ">⚑</" + ownBadge.colorName() + "> <white>"
                + ownAlive + "</white> <dark_gray>(Your Team)</dark_gray>");
        } else {
            others.addAll(entries);
        }

        int maxOtherRows = ownBadge != null ? 3 : 4;
        int perRow = 3;
        int maxShown = maxOtherRows * perRow;
        boolean truncated = others.size() > maxShown;
        int showCount = truncated ? maxShown - 1 : others.size();

        for (int i = 0; i < showCount; i += perRow) {
            StringBuilder line = new StringBuilder(64);
            int end = Math.min(showCount, i + perRow);
            for (int j = i; j < end; j++) {
                if (j > i) {
                    line.append(" <dark_gray>|</dark_gray> ");
                }
                TeamAliveEntry t = others.get(j);
                line.append('<').append(t.badge().colorName()).append(">⚑</").append(t.badge().colorName())
                    .append("> <white>").append(t.aliveCount()).append("</white>");
            }
            if (truncated && end == showCount) {
                int more = others.size() - showCount;
                line.append(" <dark_gray>|</dark_gray> <gray>+").append(more).append("</gray>");
            }
            rows.add(line.toString());
        }
        return rows;
    }

    private static String formatCountdown(int seconds) {
        if (seconds < 60) {
            return seconds + "s";
        }
        int mins = seconds / 60;
        int rem = seconds % 60;
        if (rem == 0) {
            return mins + (mins == 1 ? " minute" : " minutes");
        }
        return mins + "m " + rem + "s";
    }

    /**
     * Single-pass placeholder substitution avoiding per-player HashMap allocations and 16-pass String.replace scans.
     */
    private String resolveLine(
        String template,
        SharedSnapshot shared,
        PlayerStats stats,
        int kills,
        int teamKills,
        UUID playerId
    ) {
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
                case "date" -> shared.date();
                case "clock" -> shared.clock();
                case "queue" -> shared.queue();
                case "max" -> shared.max();
                case "status_label" -> shared.statusLabel();
                case "status" -> shared.status();
                case "mode" -> shared.mode();
                case "phase" -> shared.phase();
                case "phase_label" -> shared.phaseLabel();
                case "time" -> shared.time();
                case "alive" -> shared.alive();
                case "alive_teams" -> shared.aliveTeams();
                case "border_radius" -> shared.borderRadius();
                case "border_diameter" -> shared.borderDiameter();
                case "scenarios" -> shared.scenarios();
                case "kills" -> String.valueOf(kills);
                case "team_kills" -> String.valueOf(teamKills);
                case "stats_row" -> shared.teamMode()
                    ? "<gray>⚔</gray> <white>" + kills + "</white> <dark_gray>|</dark_gray> <gold>⚑</gold> <white>" + teamKills + "</white> <dark_gray>|</dark_gray> <green>◆</green> <white>" + shared.alive() + "</white>"
                    : "<gray>⚔</gray> <white>" + kills + "</white> <dark_gray>|</dark_gray> <aqua>★</aqua> <white>" + stats.elo() + "</white> <dark_gray>|</dark_gray> <green>◆</green> <white>" + shared.alive() + "</white>";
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
