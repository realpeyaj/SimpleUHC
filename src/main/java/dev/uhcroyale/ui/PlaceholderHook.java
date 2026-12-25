package dev.uhcroyale.ui;

import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.config.PluginConfig;
import dev.uhcroyale.match.MatchEngine;
import dev.uhcroyale.match.TeamManager;
import dev.uhcroyale.scenario.ScenarioManager;
import dev.uhcroyale.storage.PlayerStats;
import dev.uhcroyale.storage.StatsStore;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

public final class PlaceholderHook extends PlaceholderExpansion {

    private final UHCRoyale plugin;
    private final MatchEngine matchEngine;
    private final TeamManager teamManager;
    private final ScenarioManager scenarioManager;
    private final StatsStore statsStore;

    public PlaceholderHook(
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

    public static Runnable registerBridge(
        UHCRoyale plugin,
        MatchEngine matchEngine,
        TeamManager teamManager,
        ScenarioManager scenarioManager,
        StatsStore statsStore
    ) {
        PlaceholderHook hook = new PlaceholderHook(plugin, matchEngine, teamManager, scenarioManager, statsStore);
        hook.register();
        return hook::unregister;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "uhc";
    }

    @Override
    public @NotNull String getAuthor() {
        return "realpeyaj";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
        String key = params.toLowerCase(Locale.ROOT);
        if (key.startsWith("top_")) {
            return resolveLeaderboardPlaceholder(key);
        }
        return switch (key) {
            case "phase" -> matchEngine.phase().label();
            case "status" -> {
                var phase = matchEngine.phase();
                if (phase.isActiveMatch()) {
                    yield "Live (" + phase.label() + ")";
                }
                if (phase == dev.uhcroyale.match.MatchPhase.PREPARING) {
                    yield "Preparing " + plugin.worldManager().standbyProgressPercent() + "%";
                }
                if (phase == dev.uhcroyale.match.MatchPhase.LOBBY && matchEngine.isCountdownPaused()) {
                    yield "Paused";
                }
                if (matchEngine.lobbyCountdown() >= 0) {
                    yield "Starting in " + matchEngine.lobbyCountdown() + "s";
                }
                yield "Waiting";
            }
            case "mode" -> {
                int size = plugin.pluginConfig().queue().teamSize();
                yield size <= 1 ? "Solo" : "To" + size;
            }
            case "players" -> String.valueOf(
                matchEngine.phase().isActiveMatch() ? matchEngine.alive().size() : matchEngine.queue().size()
            );
            case "time" -> PluginConfig.formatDuration(matchEngine.phaseRemainingSeconds());
            case "alive" -> String.valueOf(matchEngine.alive().size());
            case "alive_teams" -> String.valueOf(matchEngine.aliveTeamCount());
            case "queue" -> String.valueOf(matchEngine.queue().size());
            case "max" -> String.valueOf(plugin.pluginConfig().queue().maxPlayers());
            case "border", "border_radius" -> String.valueOf((int) Math.round(matchEngine.currentBorderRadius()));
            case "border_diameter" -> String.valueOf((int) Math.round(matchEngine.currentBorderDiameter()));
            case "scenarios" -> scenarioManager.formatActiveList();
            case "kills" -> player == null ? "0" : String.valueOf(matchEngine.killsOf(player.getUniqueId()));
            case "elo" -> String.valueOf(stats(player).elo());
            case "wins" -> String.valueOf(stats(player).wins());
            case "total_kills" -> String.valueOf(stats(player).kills());
            case "deaths" -> String.valueOf(stats(player).deaths());
            case "kdr" -> String.format(Locale.ROOT, "%.2f", stats(player).kdr());
            case "winrate" -> String.format(Locale.ROOT, "%.0f%%", stats(player).winRate());
            case "streak" -> String.valueOf(stats(player).winStreak());
            case "in_match" -> {
                if (player == null) {
                    yield "false";
                }
                var uuid = player.getUniqueId();
                yield String.valueOf(matchEngine.isAlive(uuid) || matchEngine.isSpectator(uuid));
            }
            case "team" -> player == null ? "None" : teamManager.teamOf(player.getUniqueId())
                .map(TeamManager.UhcTeam::name).orElse("None");
            case "team_number" -> player == null ? "" : teamManager.badgeOf(player.getUniqueId())
                .map(b -> String.valueOf(b.number())).orElse("");
            case "team_color" -> player == null ? "white" : teamManager.badgeOf(player.getUniqueId())
                .map(TeamManager.MatchBadge::colorName).orElse("white");
            case "team_tag" -> player == null ? "" : teamManager.badgeOf(player.getUniqueId())
                .map(b -> plugin.pluginConfig().nametags().format()
                    .replace("{color}", b.colorName())
                    .replace("{number}", String.valueOf(b.number())))
                .orElse("");
            default -> null;
        };
    }

    private @Nullable String resolveLeaderboardPlaceholder(String key) {
        // Format: top_<category>_<1-10>_<name|value>
        String[] parts = key.split("_");
        if (parts.length != 4) {
            return null;
        }
        var categoryOpt = StatsStore.LeaderboardCategory.byId(parts[1]);
        if (categoryOpt.isEmpty()) {
            return null;
        }
        int rank;
        try {
            rank = Integer.parseInt(parts[2]);
        } catch (NumberFormatException e) {
            return null;
        }
        if (rank < 1 || rank > 10) {
            return null;
        }
        var category = categoryOpt.get();
        var list = statsStore.getCachedTop(category);
        if ("name".equals(parts[3])) {
            return rank <= list.size() ? list.get(rank - 1).lastKnownName() : "---";
        }
        if ("value".equals(parts[3])) {
            return rank <= list.size() ? category.formatValue(list.get(rank - 1)) : "-";
        }
        return null;
    }

    private PlayerStats stats(OfflinePlayer player) {
        if (player == null) {
            return PlayerStats.initial(new java.util.UUID(0, 0), "Unknown", plugin.pluginConfig().elo().starting());
        }
        String name = player.getName() != null ? player.getName() : "Unknown";
        return statsStore.getCached(player.getUniqueId(), name);
    }
}
