package dev.uhcroyale.config;

import dev.uhcroyale.scenario.Scenario;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public record PluginConfig(
    Worlds worlds,
    Queue queue,
    Match match,
    Border border,
    Deathmatch deathmatch,
    SupplyCrates supplyCrates,
    Rules rules,
    Scenarios scenarios,
    Lobby lobby,
    Staff staff,
    Elo elo,
    Nametags nametags,
    Tablist tablist,
    ActionBar actionBar,
    Scoreboard scoreboard,
    Sounds sounds,
    Discord discord,
    Storage storage,
    WebDashboard webDashboard
) {
    public String storageFile() {
        return storage.file();
    }

    public record WebDashboard(
        boolean enabled,
        String bindAddress,
        int port,
        String title,
        boolean gistSyncEnabled,
        String gistId,
        String githubToken,
        long gistIntervalSeconds
    ) {}

    public record Storage(
        String type,
        String file,
        String host,
        int port,
        String database,
        String username,
        String password,
        boolean useSsl
    ) {}
    public record Worlds(
        String lobbyWorld,
        String matchWorldPrefix,
        boolean prewarmStandby,
        int pregenRadiusBlocks,
        int pregenChunksPerBatch,
        long pregenBatchIntervalTicks,
        boolean alwaysDay,
        long fixedTime,
        boolean alwaysClearWeather,
        int animalSpawnLimit,
        int maxSeedAttempts,
        int minDistinctBiomes,
        int maxWaterSamples,
        int minVillages,
        int minBonusStructures,
        List<Long> seedPool,
        List<String> rejectedCenterBiomes,
        boolean netherEnabled,
        boolean evacuateNetherBeforeMeetup
    ) {}

    public record Queue(
        boolean autoStart,
        int minPlayers,
        int maxPlayers,
        int countdownSeconds,
        int fastStartPlayers,
        int fastStartSeconds,
        int teamSize,
        boolean friendlyFire
    ) {}

    public record StarterItem(Material material, int amount) {}

    public record Match(
        int graceSeconds,
        int finalHealSeconds,
        int pvpSeconds,
        int endDelaySeconds,
        int reconnectGraceSeconds,
        int combatTagSeconds,
        List<StarterItem> starterItems,
        Set<String> allowedCommands,
        int scatterMinDistance,
        int scatterMarginFromBorder,
        int scatterBatchSize,
        long scatterBatchIntervalTicks
    ) {}

    public record BorderStage(double targetDiameter, long durationSeconds, long pauseSeconds) {}

    public record Border(
        double initialDiameter,
        double damageBuffer,
        double damageAmount,
        int warningDistance,
        int warningTime,
        List<BorderStage> stages
    ) {}

    public record Deathmatch(
        boolean enabled,
        String mode,
        String world,
        long delayAfterBorderSeconds,
        int triggerAtPlayers,
        int freezeSeconds,
        int maxBuildHeightAboveCenter,
        boolean glowAtFinalBorder,
        double spawnRadius,
        double minSpawnDistance,
        double initialDiameter,
        double finalDiameter,
        long shrinkDurationSeconds
    ) {}

    public record SupplyCrates(
        boolean enabled,
        int overworldCount,
        int overworldDelaySeconds,
        int minDistance,
        boolean deathmatchEnabled,
        int deathmatchDelaySeconds,
        int minItems,
        int maxItems,
        boolean includeDefaultLoot
    ) {}

    public record GoldenHead(
        boolean enabled,
        boolean dropDirectly,
        String name,
        String texture,
        int regenerationSeconds,
        int regenerationAmplifier,
        int absorptionSeconds,
        int absorptionAmplifier,
        int speedSeconds,
        int speedAmplifier
    ) {}

    public record Rules(
        boolean naturalRegeneration,
        double maxHealth,
        boolean hungerDrain,
        double appleDropRate,
        double flintDropRate,
        boolean nerfStrengthTwo,
        boolean bowHitHealthFeedback,
        boolean allowSpectators,
        boolean spectatorTeammatesOnly,
        boolean spectatorReconnect,
        GoldenHead goldenHead
    ) {}

    public record Scenarios(
        Set<Scenario> defaultEnabled
    ) {}

    public record Lobby(
        boolean protectWorld,
        boolean teleportOnJoin,
        boolean resetPlayerOnJoin,
        boolean isolateMatchChat,
        boolean isolateSpectatorChat,
        boolean titlesEnabled,
        boolean deathLightning
    ) {}

    public record Staff(
        boolean oreAlertsEnabled,
        int oreAlertCooldownSeconds,
        Set<Material> oreAlertMaterials
    ) {}

    public record Elo(
        int starting,
        int kFactor,
        int winBonus,
        int minElo
    ) {}

    public record Nametags(
        boolean enabled,
        String format,
        boolean colorPlayerName,
        boolean showHealthBelowName
    ) {}

    public record Tablist(
        boolean enabled,
        boolean arenaOnly,
        long updateIntervalTicks,
        String header,
        String footer,
        String playerFormat
    ) {}

    public record ActionBar(
        boolean enabled,
        long updateIntervalTicks,
        int dangerEdgeDistance,
        String matchFormat,
        String teammateSuffix,
        String queuedFormat,
        String preparingFormat,
        String spectatorFormat
    ) {}

    public record SoundNote(String soundKey, float volume, float pitch, long delayTicks) {
        public static List<SoundNote> parseSequence(String raw) {
            if (raw == null || raw.isBlank()) {
                return List.of();
            }
            List<SoundNote> notes = new ArrayList<>();
            for (String token : raw.split(",")) {
                SoundNote note = parseSingle(token.trim());
                if (note != null) {
                    notes.add(note);
                }
            }
            return List.copyOf(notes);
        }

        private static SoundNote parseSingle(String raw) {
            if (raw.isBlank()) {
                return null;
            }
            long delay = 0L;
            String specPart = raw;
            int atIdx = raw.lastIndexOf('@');
            if (atIdx >= 0) {
                delay = Math.max(0L, parseLong(raw.substring(atIdx + 1), 0L));
                specPart = raw.substring(0, atIdx).trim();
            }
            String[] parts = specPart.split(":");
            String key;
            float vol = 0.7f;
            float pitch = 1.0f;
            if (parts.length >= 4) {
                key = parts[0] + ":" + parts[1];
                vol = parseFloat(parts[2], vol);
                pitch = parseFloat(parts[3], pitch);
            } else {
                key = parts[0];
                if (parts.length >= 2) vol = parseFloat(parts[1], vol);
                if (parts.length >= 3) pitch = parseFloat(parts[2], pitch);
            }
            return new SoundNote(key, Math.max(0.0f, vol), Math.max(0.1f, Math.min(2.0f, pitch)), delay);
        }

        private static float parseFloat(String value, float fallback) {
            try {
                return Float.parseFloat(value.trim());
            } catch (NumberFormatException e) {
                return fallback;
            }
        }

        private static long parseLong(String value, long fallback) {
            try {
                return Long.parseLong(value.trim());
            } catch (NumberFormatException e) {
                return fallback;
            }
        }
    }

    public record Discord(
        String webhookUrl,
        boolean announceStart,
        boolean announceEnd,
        String footer
    ) {}

    public record Sounds(
        boolean enabled,
        Map<String, List<SoundNote>> cues
    ) {}

    public record Scoreboard(
        boolean enabled,
        boolean showInLobbyIdle,
        long updateIntervalTicks,
        boolean hideNumbers,
        String title,
        List<String> lobbyLines,
        List<String> matchLines
    ) {}

    public static PluginConfig load(FileConfiguration cfg) {
        List<String> rejectedBiomes = cfg.getStringList("worlds.rejected-center-biomes").stream()
            .map(s -> s.trim().toLowerCase(Locale.ROOT))
            .filter(s -> !s.isEmpty())
            .toList();
        if (rejectedBiomes.isEmpty()) {
            rejectedBiomes = List.of("ocean", "river");
        }
        List<Long> seedPool = new ArrayList<>();
        for (Object rawSeed : cfg.getList("worlds.seed-pool", List.of())) {
            if (rawSeed instanceof Number n) {
                seedPool.add(n.longValue());
            } else if (rawSeed != null) {
                String text = rawSeed.toString().trim();
                if (!text.isEmpty()) {
                    try {
                        seedPool.add(Long.parseLong(text));
                    } catch (NumberFormatException ignored) {
                        seedPool.add((long) text.hashCode());
                    }
                }
            }
        }
        var worlds = new Worlds(
            cfg.getString("worlds.lobby-world", "world"),
            cfg.getString("worlds.match-world-prefix", "uhc_match_"),
            cfg.getBoolean("worlds.prewarm-standby", true),
            Math.max(128, cfg.getInt("worlds.pregen-radius-blocks", 350)),
            Math.max(1, cfg.getInt("worlds.pregen-chunks-per-batch", 4)),
            Math.max(1L, cfg.getLong("worlds.pregen-batch-interval-ticks", 2L)),
            cfg.getBoolean("worlds.always-day", true),
            Math.max(0L, Math.min(24000L, cfg.getLong("worlds.fixed-time", 6000L))),
            cfg.getBoolean("worlds.always-clear-weather", true),
            Math.max(4, cfg.getInt("worlds.animal-spawn-limit", 30)),
            Math.max(1, cfg.getInt("worlds.max-seed-attempts", 12)),
            Math.max(1, Math.min(9, cfg.getInt("worlds.min-distinct-biomes", 3))),
            Math.max(0, Math.min(8, cfg.getInt("worlds.max-water-samples", 2))),
            Math.max(0, cfg.getInt("worlds.min-villages", 2)),
            Math.max(0, cfg.getInt("worlds.min-bonus-structures", 2)),
            List.copyOf(seedPool),
            rejectedBiomes,
            cfg.getBoolean("worlds.nether.enabled", false),
            cfg.getBoolean("worlds.nether.evacuate-before-meetup", true)
        );

        var queue = new Queue(
            cfg.getBoolean("queue.auto-start", true),
            Math.max(2, cfg.getInt("queue.min-players", 2)),
            Math.max(2, cfg.getInt("queue.max-players", 60)),
            Math.max(5, cfg.getInt("queue.countdown-seconds", 45)),
            Math.max(2, cfg.getInt("queue.fast-start-players", 16)),
            Math.max(5, cfg.getInt("queue.fast-start-seconds", 15)),
            Math.max(1, cfg.getInt("queue.team-size", 1)),
            cfg.getBoolean("queue.friendly-fire", false)
        );

        List<StarterItem> starterItems = new ArrayList<>();
        for (String raw : cfg.getStringList("match.starter-items")) {
            String[] parts = raw.split(":");
            Material mat = Material.matchMaterial(parts[0].trim().toUpperCase(Locale.ROOT));
            if (mat != null && !mat.isAir()) {
                int amt = parts.length >= 2 ? Math.max(1, Math.min(64, (int) toLong(parts[1].trim(), 1L))) : 1;
                starterItems.add(new StarterItem(mat, amt));
            }
        }

        Set<String> allowedCommands = new java.util.HashSet<>();
        for (String cmd : cfg.getStringList("match.allowed-commands")) {
            String clean = cmd.trim().toLowerCase(Locale.ROOT);
            if (clean.startsWith("/")) {
                clean = clean.substring(1);
            }
            if (!clean.isEmpty()) {
                allowedCommands.add(clean);
            }
        }
        if (allowedCommands.isEmpty()) {
            allowedCommands.addAll(List.of("uhc", "uhcroyale", "team", "party", "tc", "sc"));
        }

        var match = new Match(
            Math.max(0, cfg.getInt("match.grace-seconds", 600)),
            Math.max(0, cfg.getInt("match.final-heal-seconds", 300)),
            Math.max(0, cfg.getInt("match.pvp-seconds", 0)),
            Math.max(3, cfg.getInt("match.end-delay-seconds", 12)),
            Math.max(0, cfg.getInt("match.reconnect-grace-seconds", 180)),
            Math.max(0, cfg.getInt("match.combat-tag-seconds", 15)),
            List.copyOf(starterItems),
            Set.copyOf(allowedCommands),
            Math.max(16, cfg.getInt("match.scatter.min-distance", 100)),
            Math.max(10, cfg.getInt("match.scatter.margin-from-border", 40)),
            Math.max(1, cfg.getInt("match.scatter.batch-size", 6)),
            Math.max(1L, cfg.getLong("match.scatter.batch-interval-ticks", 4L))
        );

        List<BorderStage> stages = new ArrayList<>();
        for (Map<?, ?> raw : cfg.getMapList("border.stages")) {
            double target = toDouble(raw.get("target-diameter"), 100.0);
            long duration = Math.max(1L, toLong(raw.get("duration-seconds"), 180L));
            long pause = Math.max(0L, toLong(raw.get("pause-seconds"), 0L));
            stages.add(new BorderStage(Math.max(20.0, target), duration, pause));
        }
        if (stages.isEmpty()) {
            stages.add(new BorderStage(80.0, 300L, 0L));
        }

        var border = new Border(
            Math.max(100.0, cfg.getDouble("border.initial-diameter", 1500.0)),
            Math.max(0.0, cfg.getDouble("border.damage-buffer", 2.0)),
            Math.max(0.0, cfg.getDouble("border.damage-amount", 0.5)),
            Math.max(0, cfg.getInt("border.warning-distance", 15)),
            Math.max(0, cfg.getInt("border.warning-time", 10)),
            List.copyOf(stages)
        );

        var deathmatch = new Deathmatch(
            cfg.getBoolean("deathmatch.enabled", true),
            cfg.getString("deathmatch.mode", "WORLD"),
            cfg.getString("deathmatch.world", ""),
            Math.max(5L, cfg.getLong("deathmatch.delay-after-border-seconds", 90L)),
            Math.max(0, cfg.getInt("deathmatch.trigger-at-players", 0)),
            Math.max(0, cfg.getInt("deathmatch.freeze-seconds", 5)),
            Math.max(0, cfg.getInt("deathmatch.max-build-height-above-center", 20)),
            cfg.getBoolean("deathmatch.glow-at-final-border", true),
            Math.max(6.0, cfg.getDouble("deathmatch.spawn-radius", 55.0)),
            Math.max(4.0, cfg.getDouble("deathmatch.min-spawn-distance", 20.0)),
            Math.max(30.0, cfg.getDouble("deathmatch.initial-diameter", 160.0)),
            Math.max(8.0, cfg.getDouble("deathmatch.final-diameter", 24.0)),
            Math.max(0L, cfg.getLong("deathmatch.shrink-duration-seconds", 120L))
        );

        var supplyCrates = new SupplyCrates(
            cfg.getBoolean("supply-crates.enabled", true),
            Math.max(0, cfg.getInt("supply-crates.overworld-count", 3)),
            Math.max(0, cfg.getInt("supply-crates.overworld-delay-seconds", 30)),
            Math.max(24, cfg.getInt("supply-crates.min-distance", 120)),
            cfg.getBoolean("supply-crates.deathmatch-enabled", true),
            Math.max(0, cfg.getInt("supply-crates.deathmatch-delay-seconds", 25)),
            Math.max(1, cfg.getInt("supply-crates.min-items", 2)),
            Math.max(1, cfg.getInt("supply-crates.max-items", 3)),
            cfg.getBoolean("supply-crates.include-default-loot", true)
        );

        var goldenHead = new GoldenHead(
            cfg.getBoolean("rules.golden-head.enabled", true),
            cfg.getBoolean("rules.golden-head.drop-directly", true),
            cfg.getString("rules.golden-head.name", "<gold>Golden Head</gold>"),
            cfg.getString("rules.golden-head.texture", "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvNGFkMDQ3NmU4NjcxNjk2YWYzYTg5NDlhZmEyYTgxNGI5YmRkZTY1ZWNjZDFhOGI1OTNhZWVmZjVhMDMxOGQifX19"),
            Math.max(0, cfg.getInt("rules.golden-head.regeneration-seconds", 9)),
            Math.max(0, cfg.getInt("rules.golden-head.regeneration-amplifier", 1)),
            Math.max(0, cfg.getInt("rules.golden-head.absorption-seconds", 120)),
            Math.max(0, cfg.getInt("rules.golden-head.absorption-amplifier", 0)),
            Math.max(0, cfg.getInt("rules.golden-head.speed-seconds", 8)),
            Math.max(0, cfg.getInt("rules.golden-head.speed-amplifier", 0))
        );

        var rules = new Rules(
            cfg.getBoolean("rules.natural-regeneration", true),
            clamp(cfg.getDouble("rules.max-health", 20.0), 2.0, 200.0),
            cfg.getBoolean("rules.hunger-drain", true),
            clamp(cfg.getDouble("rules.apple-drop-rate", 0.025), 0.0, 1.0),
            clamp(cfg.getDouble("rules.flint-drop-rate", 0.25), 0.0, 1.0),
            cfg.getBoolean("rules.nerf-strength-two", true),
            cfg.getBoolean("rules.bow-hit-health-feedback", true),
            cfg.getBoolean("rules.allow-spectators", true),
            cfg.getBoolean("rules.spectator-teammates-only", false),
            cfg.getBoolean("rules.spectator-reconnect", true),
            goldenHead
        );

        Set<Scenario> defaults = EnumSet.noneOf(Scenario.class);
        for (String id : cfg.getStringList("scenarios.default-enabled")) {
            Scenario.byId(id).ifPresent(defaults::add);
        }
        var scenarios = new Scenarios(Set.copyOf(defaults));

        var lobby = new Lobby(
            cfg.getBoolean("lobby.protect-world", true),
            cfg.getBoolean("lobby.teleport-on-join", true),
            cfg.getBoolean("lobby.reset-player-on-join", true),
            cfg.getBoolean("chat.isolate-match-chat", true),
            cfg.getBoolean("chat.isolate-spectator-chat", true),
            cfg.getBoolean("titles.enabled", true),
            cfg.getBoolean("titles.death-lightning", true)
        );

        Set<Material> ores = EnumSet.noneOf(Material.class);
        for (String name : cfg.getStringList("staff.ore-alerts.materials")) {
            Material mat = Material.matchMaterial(name.toUpperCase(Locale.ROOT));
            if (mat != null) {
                ores.add(mat);
            }
        }
        var staff = new Staff(
            cfg.getBoolean("staff.ore-alerts.enabled", true),
            Math.max(0, cfg.getInt("staff.ore-alerts.cooldown-seconds", 5)),
            Set.copyOf(ores)
        );

        var elo = new Elo(
            cfg.getInt("elo.starting", 1000),
            Math.max(1, cfg.getInt("elo.k-factor", 32)),
            Math.max(0, cfg.getInt("elo.win-bonus", 25)),
            cfg.getInt("elo.min-elo", 100)
        );

        var nametags = new Nametags(
            cfg.getBoolean("nametags.enabled", true),
            cfg.getString("nametags.format", "<{color}>⚑ [{number}]</{color}> "),
            cfg.getBoolean("nametags.color-player-name", true),
            cfg.getBoolean("nametags.show-health-below-name", true)
        );

        var tablist = new Tablist(
            cfg.getBoolean("tablist.enabled", true),
            cfg.getBoolean("tablist.arena-only", true),
            Math.max(5L, cfg.getLong("tablist.update-interval-ticks", 20L)),
            cfg.getString("tablist.header", "\n<red><bold>UHC ROYALE</bold></red> <dark_gray>│</dark_gray> <white>{phase}</white>\n<gray>{scenarios}</gray>\n"),
            cfg.getString("tablist.footer", "\n<green>◆ {alive} Alive</green> <dark_gray>│</dark_gray> <red>⛨ ±{border_radius}</red> <dark_gray>│</dark_gray> <yellow>⏱ {time}</yellow>\n"),
            cfg.getString("tablist.player-format", "{tag}<{name_color}>{name}</{name_color}>")
        );

        var actionBar = new ActionBar(
            cfg.getBoolean("actionbar.enabled", true),
            Math.max(5L, cfg.getLong("actionbar.update-interval-ticks", 10L)),
            Math.max(5, cfg.getInt("actionbar.danger-edge-distance", 30)),
            cfg.getString("actionbar.match-format", "<dark_red>{arrow} 0,0</dark_red> <white>{center_dist}m</white>  <dark_gray>│</dark_gray>  <gray>Edge</gray> <{edge_color}>{border_edge}m</{edge_color}>"),
            cfg.getString("actionbar.teammate-suffix", "  <dark_gray>│</dark_gray>  <aqua>{mate_arrow} {mate_name} {mate_dist}m</aqua>"),
            cfg.getString("actionbar.queued-format", "<dark_red>◆</dark_red> <gray>In Queue</gray> <dark_gray>│</dark_gray> <white>Waiting for players</white>"),
            cfg.getString("actionbar.preparing-format", "<dark_red>◆</dark_red> <gray>Preparing world</gray> <dark_gray>│</dark_gray> <yellow>{percent}%</yellow>"),
            cfg.getString("actionbar.spectator-format", "<gray>Spectating</gray> <dark_gray>│</dark_gray> <green>{alive} alive</green> <dark_gray>│</dark_gray> <red>±{border_radius}</red>")
        );

        var scoreboard = new Scoreboard(
            cfg.getBoolean("scoreboard.enabled", true),
            cfg.getBoolean("scoreboard.show-in-lobby-idle", false),
            Math.max(5L, cfg.getLong("scoreboard.update-interval-ticks", 20L)),
            cfg.getBoolean("scoreboard.hide-numbers", true),
            cfg.getString("scoreboard.title", "<red><bold>UHC ROYALE</bold></red>"),
            List.copyOf(cfg.getStringList("scoreboard.lobby-lines")),
            List.copyOf(cfg.getStringList("scoreboard.match-lines"))
        );

        Map<String, List<SoundNote>> soundMap = new java.util.HashMap<>();
        ConfigurationSection soundsSec = cfg.getConfigurationSection("sounds");
        if (soundsSec != null) {
            for (String key : soundsSec.getKeys(false)) {
                if ("enabled".equals(key)) {
                    continue;
                }
                List<SoundNote> notes = SoundNote.parseSequence(soundsSec.getString(key));
                if (!notes.isEmpty()) {
                    soundMap.put(key, notes);
                }
            }
        }
        var sounds = new Sounds(cfg.getBoolean("sounds.enabled", true), Map.copyOf(soundMap));

        var discord = new Discord(
            cfg.getString("discord.webhook-url", ""),
            cfg.getBoolean("discord.announce-start", true),
            cfg.getBoolean("discord.announce-end", true),
            cfg.getString("discord.footer", "UHC ROYALE")
        );

        var storage = new Storage(
            cfg.getString("storage.type", "sqlite").trim().toLowerCase(Locale.ROOT),
            cfg.getString("storage.file", "uhcroyale.db"),
            cfg.getString("storage.mysql.host", "127.0.0.1"),
            cfg.getInt("storage.mysql.port", 3306),
            cfg.getString("storage.mysql.database", "uhcroyale"),
            cfg.getString("storage.mysql.username", "root"),
            cfg.getString("storage.mysql.password", ""),
            cfg.getBoolean("storage.mysql.use-ssl", false)
        );
        var webDashboard = new WebDashboard(
            cfg.getBoolean("web-dashboard.enabled", false),
            cfg.getString("web-dashboard.bind-address", "0.0.0.0"),
            Math.max(1024, Math.min(65535, cfg.getInt("web-dashboard.port", 8080))),
            cfg.getString("web-dashboard.title", "UHC ROYALE"),
            cfg.getBoolean("web-dashboard.gist-sync.enabled", false),
            cfg.getString("web-dashboard.gist-sync.gist-id", "").trim(),
            cfg.getString("web-dashboard.gist-sync.github-token", "").trim(),
            Math.max(15L, cfg.getLong("web-dashboard.gist-sync.interval-seconds", 60L))
        );
        return new PluginConfig(worlds, queue, match, border, deathmatch, supplyCrates, rules, scenarios, lobby, staff, elo, nametags, tablist, actionBar, scoreboard, sounds, discord, storage, webDashboard);
    }

    public static String formatDuration(long totalSeconds) {
        long safe = Math.max(0L, totalSeconds);
        long minutes = safe / 60L;
        long seconds = safe % 60L;
        return String.format("%02d:%02d", minutes, seconds);
    }

    private static double toDouble(Object value, double fallback) {
        return value instanceof Number n ? n.doubleValue() : fallback;
    }

    private static long toLong(Object value, long fallback) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value instanceof String s) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
