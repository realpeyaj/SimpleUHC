package dev.simpleuhc.integration;

import dev.simpleuhc.config.PluginConfig;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/**
 * Lightweight, non-blocking Discord webhook announcer using JDK's built-in async HttpClient
 * (zero external dependencies, zero main/region thread I/O).
 */
public final class DiscordWebhook {

    public record WinnerMember(String name, int kills, boolean alive) {}

    public record TopKiller(String name, int kills) {}

    private record EmbedField(String name, String value, boolean inline) {}

    private static final int BRAND_COLOR_RED = 0xDC2626;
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
        List<EmbedField> fields = List.of(
            new EmbedField("Mode", mode, true),
            new EmbedField("Players", String.valueOf(players), true),
            new EmbedField("Border", "±" + borderRadius, true),
            new EmbedField("Scenarios", scenarios == null || scenarios.isBlank() ? "Vanilla" : scenarios, false)
        );
        sendEmbed(cfg.webhookUrl(), "UHC ROYALE — Match Started", null, fields, "mc-uhc.peyaj.lol", BRAND_COLOR_RED);
    }

    public void announceMatchEnd(
        PluginConfig.Discord cfg,
        String mode,
        String winnerLabel,
        int totalWinnerKills,
        int players,
        long durationSeconds,
        List<WinnerMember> winningMembers,
        List<TopKiller> topKillers
    ) {
        if (!cfg.announceEnd() || !isConfigured(cfg)) {
            return;
        }
        boolean teamWin = winningMembers != null && winningMembers.size() > 1;
        List<EmbedField> fields = new ArrayList<>();

        String description;
        if ("Draw".equalsIgnoreCase(winnerLabel)) {
            description = "Match ended in a **Draw** with no survivors.";
        } else if (teamWin) {
            description = "**Winning Team:** " + winnerLabel;
            StringBuilder roster = new StringBuilder();
            for (int i = 0; i < winningMembers.size(); i++) {
                WinnerMember m = winningMembers.get(i);
                if (i > 0) {
                    roster.append('\n');
                }
                roster.append("• **").append(m.name()).append("** — ")
                    .append(m.kills()).append(m.kills() == 1 ? " kill" : " kills")
                    .append(m.alive() ? " *(Alive)*" : " *(Eliminated)*");
            }
            fields.add(new EmbedField("Winners", roster.toString(), false));
        } else if (winningMembers != null && winningMembers.size() == 1) {
            WinnerMember solo = winningMembers.getFirst();
            description = "**Winner:** **" + solo.name() + "**";
        } else {
            description = "**Winner:** **" + winnerLabel + "**";
        }

        fields.add(new EmbedField("Mode", mode, true));
        fields.add(new EmbedField(teamWin ? "Team Kills" : "Winner Kills", String.valueOf(totalWinnerKills), true));
        fields.add(new EmbedField("Players", String.valueOf(players), true));
        fields.add(new EmbedField("Duration", PluginConfig.formatDuration(durationSeconds), true));

        if (topKillers != null && !topKillers.isEmpty()) {
            StringBuilder top = new StringBuilder();
            for (int i = 0; i < topKillers.size(); i++) {
                TopKiller tk = topKillers.get(i);
                if (i > 0) {
                    top.append('\n');
                }
                top.append(i + 1).append(". **").append(tk.name()).append("** — ")
                    .append(tk.kills()).append(tk.kills() == 1 ? " kill" : " kills");
            }
            fields.add(new EmbedField("Top Killers", top.toString(), false));
        }

        sendEmbed(cfg.webhookUrl(), "UHC ROYALE — Match Results", description, fields, "stats.peyaj.lol", VICTORY_COLOR_GOLD);
    }

    private void sendEmbed(
        String url,
        String title,
        String description,
        List<EmbedField> fields,
        String footer,
        int color
    ) {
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

        StringBuilder payload = new StringBuilder(512);
        payload.append("{\"embeds\":[{\"title\":\"").append(escapeJson(title)).append('"');
        if (description != null && !description.isBlank()) {
            payload.append(",\"description\":\"").append(escapeJson(description)).append('"');
        }
        payload.append(",\"color\":").append(color);
        if (fields != null && !fields.isEmpty()) {
            payload.append(",\"fields\":[");
            for (int i = 0; i < fields.size(); i++) {
                EmbedField f = fields.get(i);
                if (i > 0) {
                    payload.append(',');
                }
                payload.append("{\"name\":\"").append(escapeJson(f.name()))
                    .append("\",\"value\":\"").append(escapeJson(f.value()))
                    .append("\",\"inline\":").append(f.inline()).append('}');
            }
            payload.append(']');
        }
        if (footer != null && !footer.isBlank()) {
            payload.append(",\"footer\":{\"text\":\"").append(escapeJson(footer)).append("\"}");
        }
        payload.append("}]}");

        HttpRequest request = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(8))
            .header("Content-Type", "application/json")
            .header("User-Agent", "SimpleUHC/1.0")
            .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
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
}
