package dev.simpleuhc.web;

import dev.simpleuhc.SimpleUHC;
import dev.simpleuhc.config.PluginConfig;
import dev.simpleuhc.match.MatchEngine;
import dev.simpleuhc.match.MatchPhase;
import dev.simpleuhc.storage.PlayerStats;
import dev.simpleuhc.storage.StatsStore;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Outbound async publisher that syncs a compact stats.json snapshot to a GitHub Gist
 * so static hosts (Vercel) can serve live UHC statistics without inbound firewall rules.
 */
public final class GistStatsSync {

    private final SimpleUHC plugin;
    private final MatchEngine matchEngine;
    private final StatsStore statsStore;
    private final HttpClient httpClient;
    private final AtomicBoolean syncing = new AtomicBoolean(false);

    private ScheduledTask syncTask;
    private volatile String lastContentJson;
    private String activeGistId;
    private long activeIntervalSeconds = -1L;

    public GistStatsSync(SimpleUHC plugin, MatchEngine matchEngine, StatsStore statsStore) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.statsStore = statsStore;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .build();
    }

    public synchronized void applyConfig(PluginConfig.WebDashboard cfg) {
        if (cfg == null || !cfg.gistSyncEnabled() || cfg.gistId().isBlank() || cfg.githubToken().isBlank()) {
            stop();
            return;
        }
        long interval = cfg.gistIntervalSeconds();
        if (syncTask != null && cfg.gistId().equals(activeGistId) && interval == activeIntervalSeconds) {
            return;
        }
        stop();
        this.activeGistId = cfg.gistId();
        this.activeIntervalSeconds = interval;
        this.lastContentJson = null;
        this.syncTask = Bukkit.getAsyncScheduler().runAtFixedRate(
            plugin,
            task -> pushSnapshot(false),
            5L,
            interval,
            TimeUnit.SECONDS
        );
        plugin.getLogger().info("Outbound GitHub Gist stats sync enabled (every " + interval + "s).");
    }

    public synchronized void stop() {
        if (syncTask != null) {
            syncTask.cancel();
            syncTask = null;
        }
        activeGistId = null;
        activeIntervalSeconds = -1L;
        lastContentJson = null;
    }

    public void pushNow() {
        if (plugin.isEnabled() && syncTask != null) {
            Bukkit.getAsyncScheduler().runNow(plugin, task -> pushSnapshot(true));
        }
    }

    private void pushSnapshot(boolean force) {
        PluginConfig cfg = plugin.pluginConfig();
        PluginConfig.WebDashboard web = cfg.webDashboard();
        if (!web.gistSyncEnabled() || web.gistId().isBlank() || web.githubToken().isBlank()) {
            return;
        }
        if (!syncing.compareAndSet(false, true)) {
            return;
        }
        try {
            String contentJson = buildSnapshotJson(cfg);
            if (!force && contentJson.equals(lastContentJson)) {
                return;
            }
            String requestBody = "{\"files\":{\"stats.json\":{\"content\":" + WebDashboardServer.jsonStr(contentJson) + "}}}";
            HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://api.github.com/gists/" + web.gistId().trim()))
                .timeout(Duration.ofSeconds(12))
                .header("Accept", "application/vnd.github+json")
                .header("Authorization", "Bearer " + web.githubToken().trim())
                .header("Content-Type", "application/json")
                .header("User-Agent", "UHCRoyale")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(requestBody))
                .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                lastContentJson = contentJson;
            } else {
                plugin.getLogger().warning("GitHub Gist stats sync returned HTTP " + response.statusCode());
            }
        } catch (Exception e) {
            plugin.getLogger().warning("GitHub Gist stats sync failed: " + e.getMessage());
        } finally {
            syncing.set(false);
        }
    }

    private String buildSnapshotJson(PluginConfig cfg) throws Exception {
        MatchPhase phase = matchEngine.phase();
        int teamSize = cfg.queue().teamSize();
        String mode = teamSize <= 1 ? "Solo" : "To" + teamSize;
        boolean inMatch = phase.isActiveMatch() || phase == MatchPhase.ENDED;

        StringBuilder sb = new StringBuilder(4096);
        sb.append('{');
        sb.append("\"live\":{")
            .append("\"title\":").append(WebDashboardServer.jsonStr(cfg.webDashboard().title())).append(',')
            .append("\"phase\":").append(WebDashboardServer.jsonStr(phase.label())).append(',')
            .append("\"mode\":").append(WebDashboardServer.jsonStr(mode)).append(',')
            .append("\"in_match\":").append(inMatch).append(',')
            .append("\"alive\":").append(matchEngine.alive().size()).append(',')
            .append("\"alive_teams\":").append(matchEngine.aliveTeamCount()).append(',')
            .append("\"queue\":").append(matchEngine.queue().size()).append(',')
            .append("\"max_players\":").append(cfg.queue().maxPlayers()).append(',')
            .append("\"border_radius\":").append(Math.round(matchEngine.currentBorderRadius()))
            .append("},");

        sb.append("\"leaderboards\":{");
        StatsStore.LeaderboardCategory[] cats = StatsStore.LeaderboardCategory.values();
        for (int c = 0; c < cats.length; c++) {
            if (c > 0) {
                sb.append(',');
            }
            StatsStore.LeaderboardCategory cat = cats[c];
            List<PlayerStats> rows = statsStore.topByCategory(cat, 25).get(5, TimeUnit.SECONDS);
            sb.append(WebDashboardServer.jsonStr(cat.id())).append(":[");
            for (int i = 0; i < rows.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                WebDashboardServer.appendPlayerJson(sb, rows.get(i));
            }
            sb.append(']');
        }
        sb.append("},");

        List<StatsStore.MatchRecord> history = statsStore.recentMatches(15).get(5, TimeUnit.SECONDS);
        sb.append("\"history\":[");
        for (int i = 0; i < history.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            StatsStore.MatchRecord m = history.get(i);
            sb.append('{')
                .append("\"id\":").append(m.id()).append(',')
                .append("\"played_at\":").append(m.playedAtMillis()).append(',')
                .append("\"mode\":").append(WebDashboardServer.jsonStr(m.mode())).append(',')
                .append("\"winner\":").append(WebDashboardServer.jsonStr(m.winner())).append(',')
                .append("\"winner_kills\":").append(m.winnerKills()).append(',')
                .append("\"participants\":").append(m.participants()).append(',')
                .append("\"duration_seconds\":").append(m.durationSeconds())
                .append('}');
        }
        sb.append("],");

        List<PlayerStats> allPlayers = statsStore.allPlayers(500).get(5, TimeUnit.SECONDS);
        sb.append("\"players\":[");
        for (int i = 0; i < allPlayers.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            WebDashboardServer.appendPlayerJson(sb, allPlayers.get(i));
        }
        sb.append("]}");
        return sb.toString();
    }
}
