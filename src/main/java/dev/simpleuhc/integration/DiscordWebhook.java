package dev.simpleuhc.integration;

import dev.simpleuhc.config.PluginConfig;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.logging.Logger;

/**
 * Lightweight, non-blocking Discord webhook announcer using JDK's built-in async HttpClient
 * (zero external dependencies, zero main/region thread I/O).
 */
public final class DiscordWebhook {

    private static final int BRAND_COLOR_DARK_RED = 0x8B0000;
    private static final int VICTORY_COLOR_GOLD = 0xD4AF37;

    private final Logger logger;
    private final HttpClient client;

    public DiscordWebhook(Logger logger) {
        this.logger = logger;
        this.client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    }

    public void announceMatchStart(PluginConfig.Discord cfg, String mode, int players, int borderRadius, String scenarios) {
        if (!cfg.announceStart() || !isConfigured(cfg)) {
            return;
        }
        String desc = "**Mode:** " + mode
            + "\\n**Players:** " + players
            + "\\n**Border:** ±" + borderRadius
            + "\\n**Scenarios:** " + scenarios;
        sendEmbed(cfg.webhookUrl(), "UHC ROYALE Match Started", desc, BRAND_COLOR_DARK_RED);
    }

    public void announceMatchEnd(PluginConfig.Discord cfg, String mode, String winner, int winnerKills, int players, long durationSeconds) {
        if (!cfg.announceEnd() || !isConfigured(cfg)) {
            return;
        }
        String desc = "**Winner:** " + winner
            + (winnerKills > 0 ? " (" + winnerKills + " kills)" : "")
            + "\\n**Mode:** " + mode
            + "\\n**Players:** " + players
            + "\\n**Duration:** " + PluginConfig.formatDuration(durationSeconds);
        sendEmbed(cfg.webhookUrl(), "UHC ROYALE Match Finished", desc, VICTORY_COLOR_GOLD);
    }

    private void sendEmbed(String url, String title, String description, int color) {
        URI uri;
        try {
            uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
                return;
            }
        } catch (IllegalArgumentException e) {
            return;
        }

        String payload = "{\"embeds\":[{\"title\":\"" + escapeJson(title)
            + "\",\"description\":\"" + escapeJsonPreservingNewlines(description)
            + "\",\"color\":" + color + "}]}";

        HttpRequest request = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(8))
            .header("Content-Type", "application/json")
            .header("User-Agent", "SimpleUHC/1.0")
            .POST(HttpRequest.BodyPublishers.ofString(payload))
            .build();

        client.sendAsync(request, HttpResponse.BodyHandlers.discarding())
            .whenComplete((resp, err) -> {
                if (err != null) {
                    logger.warning("Discord webhook failed: " + err.getMessage());
                } else if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                    logger.warning("Discord webhook returned HTTP " + resp.statusCode());
                }
            });
    }

    private static boolean isConfigured(PluginConfig.Discord cfg) {
        return cfg != null && cfg.webhookUrl() != null && !cfg.webhookUrl().isBlank();
    }

    public static String escapeJson(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(' ');
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    private static String escapeJsonPreservingNewlines(String raw) {
        // Split on already-encoded \n separators so user/winner names are safely escaped
        String[] lines = raw.split("\\\\n", -1);
        StringBuilder sb = new StringBuilder(raw.length() + 16);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                sb.append("\\n");
            }
            sb.append(escapeJson(lines[i]));
        }
        return sb.toString();
    }
}
