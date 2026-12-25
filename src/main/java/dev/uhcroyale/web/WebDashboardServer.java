package dev.uhcroyale.web;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.config.PluginConfig;
import dev.uhcroyale.match.MatchEngine;
import dev.uhcroyale.match.MatchPhase;
import dev.uhcroyale.storage.PlayerStats;
import dev.uhcroyale.storage.StatsStore;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Embedded, zero-dependency, read-only HTTP stats dashboard using Java's built-in HttpServer.
 * Runs strictly off Minecraft region threads on a bounded 2-thread daemon pool with 15s response caching,
 * ideal for Jexactyl / Pterodactyl hosts with an extra port allocation.
 */
public final class WebDashboardServer {

    private static final long CACHE_TTL_MS = 15_000L;

    private record CachedResponse(long expiresAtMillis, byte[] body) {}

    private final UHCRoyale plugin;
    private final MatchEngine matchEngine;
    private final StatsStore statsStore;
    private final byte[] indexHtml;
    private final Map<String, CachedResponse> responseCache = new ConcurrentHashMap<>();

    private HttpServer server;
    private ExecutorService executor;
    private String activeBind;
    private int activePort = -1;

    public WebDashboardServer(UHCRoyale plugin, MatchEngine matchEngine, StatsStore statsStore) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.statsStore = statsStore;
        this.indexHtml = loadBundledIndex(plugin);
    }

    public synchronized void applyConfig(PluginConfig.WebDashboard cfg) {
        if (cfg == null || !cfg.enabled()) {
            stop();
            return;
        }
        if (server != null && activePort == cfg.port() && cfg.bindAddress().equals(activeBind)) {
            return;
        }
        stop();
        start(cfg);
    }

    private void start(PluginConfig.WebDashboard cfg) {
        try {
            InetSocketAddress address = new InetSocketAddress(cfg.bindAddress(), cfg.port());
            HttpServer http = HttpServer.create(address, 32);
            http.createContext("/", this::handleIndex);
            http.createContext("/api/live", this::handleLive);
            http.createContext("/api/leaderboard", this::handleLeaderboard);
            http.createContext("/api/history", this::handleHistory);
            http.createContext("/api/player", this::handlePlayer);

            ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "UHCRoyale-Web");
                t.setDaemon(true);
                return t;
            });
            http.setExecutor(pool);
            http.start();

            this.server = http;
            this.executor = pool;
            this.activeBind = cfg.bindAddress();
            this.activePort = cfg.port();
            plugin.getLogger().info("Web stats dashboard listening on http://" + cfg.bindAddress() + ":" + cfg.port());
        } catch (IOException | IllegalArgumentException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to start web dashboard on " + cfg.bindAddress() + ":" + cfg.port() + " — " + e.getMessage());
        }
    }

    public synchronized void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        activeBind = null;
        activePort = -1;
        responseCache.clear();
    }

    private void handleIndex(HttpExchange exchange) throws IOException {
        if (!allowGet(exchange)) {
            return;
        }
        String path = exchange.getRequestURI().getPath();
        if (!"/".equals(path) && !"/index.html".equals(path)) {
            sendJson(exchange, 404, "{\"error\":\"not_found\"}");
            return;
        }
        sendBytes(exchange, 200, "text/html; charset=utf-8", indexHtml, 300);
    }

    private void handleLive(HttpExchange exchange) throws IOException {
        if (!allowGet(exchange)) {
            return;
        }
        PluginConfig cfg = plugin.pluginConfig();
        MatchPhase phase = matchEngine.phase();
        int teamSize = cfg.queue().teamSize();
        String mode = teamSize <= 1 ? "Solo" : "To" + teamSize;
        boolean inMatch = phase.isActiveMatch() || phase == MatchPhase.ENDED;
        String json = "{"
            + "\"title\":" + jsonStr(cfg.webDashboard().title()) + ","
            + "\"phase\":" + jsonStr(phase.label()) + ","
            + "\"mode\":" + jsonStr(mode) + ","
            + "\"in_match\":" + inMatch + ","
            + "\"alive\":" + matchEngine.alive().size() + ","
            + "\"alive_teams\":" + matchEngine.aliveTeamCount() + ","
            + "\"queue\":" + matchEngine.queue().size() + ","
            + "\"max_players\":" + cfg.queue().maxPlayers() + ","
            + "\"border_radius\":" + Math.round(matchEngine.currentBorderRadius())
            + "}";
        sendJson(exchange, 200, json);
    }

    private void handleLeaderboard(HttpExchange exchange) throws IOException {
        if (!allowGet(exchange)) {
            return;
        }
        Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
        StatsStore.LeaderboardCategory category = StatsStore.LeaderboardCategory.byId(params.get("category"))
            .orElse(StatsStore.LeaderboardCategory.ELO);
        int limit = parseInt(params.get("limit"), 25, 1, 50);

        String cacheKey = "lb:" + category.id() + ":" + limit;
        byte[] cached = getCached(cacheKey);
        if (cached != null) {
            sendBytes(exchange, 200, "application/json; charset=utf-8", cached, 10);
            return;
        }

        try {
            List<PlayerStats> rows;
            if (limit <= 10) {
                List<PlayerStats> snap = statsStore.getCachedTop(category);
                rows = snap.size() > limit ? snap.subList(0, limit) : snap;
            } else {
                rows = statsStore.topByCategory(category, limit).get(3, TimeUnit.SECONDS);
            }
            StringBuilder sb = new StringBuilder(512);
            sb.append("{\"category\":").append(jsonStr(category.id())).append(",\"entries\":[");
            for (int i = 0; i < rows.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                appendPlayerJson(sb, rows.get(i));
            }
            sb.append("]}");
            byte[] payload = sb.toString().getBytes(StandardCharsets.UTF_8);
            putCached(cacheKey, payload);
            sendBytes(exchange, 200, "application/json; charset=utf-8", payload, 10);
        } catch (Exception e) {
            sendJson(exchange, 503, "{\"error\":\"unavailable\"}");
        }
    }

    private void handleHistory(HttpExchange exchange) throws IOException {
        if (!allowGet(exchange)) {
            return;
        }
        Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
        int limit = parseInt(params.get("limit"), 15, 1, 25);

        String cacheKey = "hist:" + limit;
        byte[] cached = getCached(cacheKey);
        if (cached != null) {
            sendBytes(exchange, 200, "application/json; charset=utf-8", cached, 10);
            return;
        }

        try {
            List<StatsStore.MatchRecord> matches = statsStore.recentMatches(limit).get(3, TimeUnit.SECONDS);
            StringBuilder sb = new StringBuilder(512);
            sb.append("{\"matches\":[");
            for (int i = 0; i < matches.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                StatsStore.MatchRecord m = matches.get(i);
                sb.append('{')
                    .append("\"id\":").append(m.id()).append(',')
                    .append("\"played_at\":").append(m.playedAtMillis()).append(',')
                    .append("\"mode\":").append(jsonStr(m.mode())).append(',')
                    .append("\"winner\":").append(jsonStr(m.winner())).append(',')
                    .append("\"winner_kills\":").append(m.winnerKills()).append(',')
                    .append("\"participants\":").append(m.participants()).append(',')
                    .append("\"duration_seconds\":").append(m.durationSeconds())
                    .append('}');
            }
            sb.append("]}");
            byte[] payload = sb.toString().getBytes(StandardCharsets.UTF_8);
            putCached(cacheKey, payload);
            sendBytes(exchange, 200, "application/json; charset=utf-8", payload, 10);
        } catch (Exception e) {
            sendJson(exchange, 503, "{\"error\":\"unavailable\"}");
        }
    }

    private void handlePlayer(HttpExchange exchange) throws IOException {
        if (!allowGet(exchange)) {
            return;
        }
        Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
        String name = params.get("name");
        if (name == null || name.isBlank() || name.length() > 32) {
            sendJson(exchange, 400, "{\"error\":\"missing_name\"}");
            return;
        }
        try {
            Optional<PlayerStats> found = statsStore.findByName(name).get(3, TimeUnit.SECONDS);
            if (found.isEmpty()) {
                sendJson(exchange, 404, "{\"error\":\"not_found\"}");
                return;
            }
            StringBuilder sb = new StringBuilder(192);
            appendPlayerJson(sb, found.get());
            sendJson(exchange, 200, sb.toString());
        } catch (Exception e) {
            sendJson(exchange, 503, "{\"error\":\"unavailable\"}");
        }
    }

    private boolean allowGet(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)) {
            return true;
        }
        sendJson(exchange, 405, "{\"error\":\"method_not_allowed\"}");
        return false;
    }

    private byte[] getCached(String key) {
        CachedResponse hit = responseCache.get(key);
        if (hit != null && System.currentTimeMillis() < hit.expiresAtMillis()) {
            return hit.body();
        }
        return null;
    }

    private void putCached(String key, byte[] body) {
        if (responseCache.size() > 64) {
            responseCache.clear();
        }
        responseCache.put(key, new CachedResponse(System.currentTimeMillis() + CACHE_TTL_MS, body));
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        sendBytes(exchange, status, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8), 5);
    }

    private static void sendBytes(HttpExchange exchange, int status, String contentType, byte[] body, int maxAgeSec) throws IOException {
        Headers h = exchange.getResponseHeaders();
        h.set("Content-Type", contentType);
        h.set("X-Content-Type-Options", "nosniff");
        h.set("X-Frame-Options", "DENY");
        h.set("Cache-Control", "public, max-age=" + maxAgeSec);
        if ("HEAD".equalsIgnoreCase(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
            return;
        }
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    static void appendPlayerJson(StringBuilder sb, PlayerStats p) {
        sb.append('{')
            .append("\"uuid\":").append(jsonStr(p.uuid().toString())).append(',')
            .append("\"name\":").append(jsonStr(p.lastKnownName())).append(',')
            .append("\"elo\":").append(p.elo()).append(',')
            .append("\"wins\":").append(p.wins()).append(',')
            .append("\"kills\":").append(p.kills()).append(',')
            .append("\"deaths\":").append(p.deaths()).append(',')
            .append("\"games_played\":").append(p.gamesPlayed()).append(',')
            .append("\"win_streak\":").append(p.winStreak()).append(',')
            .append("\"kdr\":").append(String.format(Locale.ROOT, "%.2f", p.kdr())).append(',')
            .append("\"winrate\":").append(String.format(Locale.ROOT, "%.1f", p.winRate()))
            .append('}');
    }

    static String jsonStr(String value) {
        if (value == null) {
            return "\"\"";
        }
        StringBuilder sb = new StringBuilder(value.length() + 2);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> out = new HashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return out;
        }
        for (String pair : rawQuery.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                try {
                    String k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
                    String v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
                    out.put(k, v);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return out;
    }

    private static int parseInt(String raw, int fallback, int min, int max) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(raw.trim())));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static byte[] loadBundledIndex(UHCRoyale plugin) {
        try (InputStream in = plugin.getResource("web/index.html")) {
            if (in != null) {
                return in.readAllBytes();
            }
        } catch (IOException ignored) {
        }
        return "<html><body><h1>UHC ROYALE Stats</h1></body></html>".getBytes(StandardCharsets.UTF_8);
    }
}
