package dev.uhcroyale.command;

import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.config.Messages;
import dev.uhcroyale.config.PluginConfig;
import dev.uhcroyale.match.MatchEngine;
import dev.uhcroyale.match.MatchPhase;
import dev.uhcroyale.scenario.Scenario;
import dev.uhcroyale.scenario.ScenarioManager;
import dev.uhcroyale.storage.PlayerStats;
import dev.uhcroyale.storage.StatsStore;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public final class UhcCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of(
        "join", "leave", "toggle", "spectate", "tp", "info", "host", "start", "pause", "stop", "skip", "mode", "size", "crate", "scenarios", "stats", "resetstats", "top", "history", "setlobby", "setdeathmatch", "npc", "holo", "reload", "debug"
    );
    private static final List<String> MODE_PRESETS = List.of("solo", "duo", "trio", "squad", "to2", "to3", "to4");
    private static final List<String> SIZE_PRESETS = List.of("350x350", "500x500", "750x750", "1000x1000", "dm");
    private static final List<String> DM_SIZE_PRESETS = List.of("60x60", "80x80", "100x100", "120x120");

    private final UHCRoyale plugin;
    private final MatchEngine matchEngine;
    private final ScenarioManager scenarioManager;
    private final StatsStore statsStore;

    public UhcCommand(
        UHCRoyale plugin,
        MatchEngine matchEngine,
        ScenarioManager scenarioManager,
        StatsStore statsStore
    ) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.scenarioManager = scenarioManager;
        this.statsStore = statsStore;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        Messages msg = plugin.messages();
        if (args.length == 0) {
            String visible = SUBCOMMANDS.stream()
                .filter(s -> canUseSubcommand(sender, s))
                .collect(java.util.stream.Collectors.joining("|"));
            sender.sendMessage(msg.parse("<dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> <gray>/uhc <" + visible + "></gray>"));
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "join" -> {
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "general.players-only");
                    return true;
                }
                matchEngine.joinQueue(player);
            }
            case "leave" -> {
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "general.players-only");
                    return true;
                }
                matchEngine.leaveQueue(player);
            }
            case "toggle" -> {
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "general.players-only");
                    return true;
                }
                if (matchEngine.queue().contains(player.getUniqueId())) {
                    matchEngine.leaveQueue(player);
                } else {
                    matchEngine.joinQueue(player);
                }
            }
            case "spectate" -> {
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "general.players-only");
                    return true;
                }
                if (matchEngine.isSpectator(player.getUniqueId())) {
                    plugin.spectatorMenu().open(player);
                } else {
                    matchEngine.joinAsSpectator(player);
                }
            }
            case "tp" -> {
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "general.players-only");
                    return true;
                }
                if (!matchEngine.isSpectator(player.getUniqueId()) && !player.hasPermission("uhcroyale.staff")) {
                    msg.send(player, "general.no-permission");
                    return true;
                }
                plugin.spectatorMenu().open(player);
            }
            case "info" -> handleInfo(sender, msg);
            case "host" -> {
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "general.players-only");
                    return true;
                }
                if (!player.hasPermission("uhcroyale.host")) {
                    msg.send(player, "general.no-permission");
                    return true;
                }
                plugin.hostMenu().open(player);
            }
            case "start" -> handleStart(sender, args, msg);
            case "pause" -> {
                if (!sender.hasPermission("uhcroyale.host")) {
                    msg.send(sender, "general.no-permission");
                    return true;
                }
                if (matchEngine.phase() != MatchPhase.LOBBY) {
                    msg.send(sender, "queue.match-running");
                    return true;
                }
                boolean paused = matchEngine.toggleCountdownPause();
                sender.sendMessage(msg.parse(
                    "<dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> "
                        + (paused ? "<yellow>Queue countdown paused.</yellow>" : "<green>Queue countdown resumed.</green>")
                ));
            }
            case "stop" -> {
                if (!sender.hasPermission("uhcroyale.host")) {
                    msg.send(sender, "general.no-permission");
                    return true;
                }
                if (!matchEngine.forceStop()) {
                    sender.sendMessage(msg.parse("<gray>No active match to stop.</gray>"));
                }
            }
            case "skip" -> {
                if (!sender.hasPermission("uhcroyale.host")) {
                    msg.send(sender, "general.no-permission");
                    return true;
                }
                MatchPhase next = matchEngine.skipPhase();
                if (next == null) {
                    sender.sendMessage(msg.parse("<gray>No skippable phase active.</gray>"));
                } else {
                    msg.send(sender, "match.phase-skipped", Map.of("phase", next.label()));
                }
            }
            case "mode" -> handleMode(sender, args, msg);
            case "size" -> handleSize(sender, args, msg);
            case "crate" -> handleCrate(sender, args, msg);
            case "scenarios" -> handleScenarios(sender, args, msg);
            case "stats" -> handleStats(sender, args, msg);
            case "resetstats" -> handleResetStats(sender, args, msg);
            case "top" -> handleTop(sender, msg);
            case "history" -> handleHistory(sender, msg);
            case "setlobby" -> {
                if (!sender.hasPermission("uhcroyale.admin")) {
                    msg.send(sender, "general.no-permission");
                    return true;
                }
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "general.players-only");
                    return true;
                }
                plugin.worldManager().setLobbySpawn(player.getLocation());
                plugin.reloadPlugin();
                msg.send(player, "general.lobby-set");
            }
            case "setdeathmatch" -> {
                if (!sender.hasPermission("uhcroyale.admin")) {
                    msg.send(sender, "general.no-permission");
                    return true;
                }
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "general.players-only");
                    return true;
                }
                plugin.deathmatchArena().setArenaCenter(player.getLocation());
                plugin.reloadPlugin();
                msg.send(player, "general.deathmatch-set");
            }
            case "npc" -> handleNpc(sender, args, msg);
            case "holo" -> handleHolo(sender, args, msg);
            case "reload" -> {
                if (!sender.hasPermission("uhcroyale.admin")) {
                    msg.send(sender, "general.no-permission");
                    return true;
                }
                plugin.reloadPlugin();
                msg.send(sender, "general.reloaded");
            }
            case "debug" -> handleDebug(sender, args, msg);
            default -> sender.sendMessage(msg.parse("<red>Unknown subcommand.</red> <gray>Try /uhc join</gray>"));
        }
        return true;
    }

    private void handleInfo(CommandSender sender, Messages msg) {
        PluginConfig cfg = plugin.pluginConfig();
        int teamSize = cfg.queue().teamSize();
        String mode = teamSize <= 1 ? "Solo" : "To" + teamSize;
        int worldR = (int) Math.round(cfg.border().initialDiameter() / 2.0);
        int maxHp = (int) Math.round(cfg.rules().maxHealth());
        String regen = cfg.rules().naturalRegeneration() ? "<green>ON</green>" : "<red>OFF</red>";
        String hunger = cfg.rules().hungerDrain() ? "<green>ON</green>" : "<red>OFF</red>";
        String dm = cfg.deathmatch().enabled()
            ? "<green>ON</green> <dark_gray>(±" + Math.round(cfg.deathmatch().initialDiameter() / 2.0) + ")</dark_gray>"
            : "<red>OFF</red>";
        String crates = cfg.supplyCrates().enabled() ? "<green>ON</green>" : "<red>OFF</red>";
        sender.sendMessage(msg.parse("<dark_red><bold>UHC ROYALE</bold></dark_red> <dark_gray>│</dark_gray> <gray>Match Info</gray>"));
        sender.sendMessage(msg.parse(
            " <gray>Mode:</gray> <aqua>" + mode + "</aqua>"
                + " <dark_gray>│</dark_gray> <gray>Border:</gray> <white>±" + worldR + "</white>"
                + " <dark_gray>│</dark_gray> <gray>Max HP:</gray> <red>" + maxHp + "</red>"
        ));
        sender.sendMessage(msg.parse(
            " <gray>Natural Regen:</gray> " + regen
                + " <dark_gray>│</dark_gray> <gray>Hunger Drain:</gray> " + hunger
        ));
        sender.sendMessage(msg.parse(
            " <gray>Deathmatch:</gray> " + dm
                + " <dark_gray>│</dark_gray> <gray>Crates:</gray> " + crates
        ));
        sender.sendMessage(msg.parse(
            " <gray>Scenarios:</gray> <gold>" + scenarioManager.formatActiveList() + "</gold>"
        ));
    }

    private void handleResetStats(CommandSender sender, String[] args, Messages msg) {
        if (!sender.hasPermission("uhcroyale.admin")) {
            msg.send(sender, "general.no-permission");
            return;
        }
        if (matchEngine.phase() != MatchPhase.LOBBY) {
            msg.send(sender, "queue.match-running");
            return;
        }
        if (args.length < 2 || !args[1].equalsIgnoreCase("confirm")) {
            sender.sendMessage(msg.parse(
                "<dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> <yellow>This wipes ALL player stats and match history. Run</yellow> <white>/uhc resetstats confirm</white> <yellow>to proceed.</yellow>"
            ));
            return;
        }
        statsStore.resetAllStats().thenRun(() -> {
            if (plugin.gistStatsSync() != null) {
                plugin.gistStatsSync().pushNow();
            }
            Bukkit.getGlobalRegionScheduler().run(plugin, t ->
                sender.sendMessage(msg.parse(
                    "<dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> <green>All player stats and match history have been reset.</green>"
                ))
            );
        });
    }

    private void handleStart(CommandSender sender, String[] args, Messages msg) {
        if (!sender.hasPermission("uhcroyale.host")) {
            msg.send(sender, "general.no-permission");
            return;
        }
        boolean force = args.length > 1 && args[1].equalsIgnoreCase("force");
        if (!matchEngine.forceStart(force)) {
            if (matchEngine.phase() != MatchPhase.LOBBY) {
                msg.send(sender, "queue.match-running");
            } else {
                msg.send(sender, "match.not-enough-players", Map.of(
                    "min", String.valueOf(plugin.pluginConfig().queue().minPlayers())
                ));
            }
        }
    }

    private void handleMode(CommandSender sender, String[] args, Messages msg) {
        if (!sender.hasPermission("uhcroyale.host")) {
            msg.send(sender, "general.no-permission");
            return;
        }
        if (matchEngine.phase() != MatchPhase.LOBBY) {
            msg.send(sender, "queue.match-running");
            return;
        }
        if (args.length < 2) {
            int cur = plugin.pluginConfig().queue().teamSize();
            String label = cur <= 1 ? "Solo" : "To" + cur;
            sender.sendMessage(msg.parse(
                "<dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> <gray>Current mode:</gray> <aqua>" + label
                    + "</aqua> <dark_gray>—</dark_gray> <gray>Usage: /uhc mode <solo|duo|trio|squad|to2|to3|to4></gray>"
            ));
            return;
        }
        int teamSize = parseTeamSize(args[1]);
        if (teamSize < 1 || teamSize > 8) {
            sender.sendMessage(msg.parse("<red>Invalid mode.</red> <gray>Use solo, duo (to2), trio (to3), squad (to4), or 1-8.</gray>"));
            return;
        }
        plugin.getConfig().set("queue.team-size", teamSize);
        plugin.saveConfig();
        if (teamSize == 1) {
            plugin.teamManager().clearAll();
        }
        plugin.reloadPlugin(false);
        matchEngine.refreshAllQueuedLobbyItems();
        String label = teamSize <= 1 ? "Solo" : "To" + teamSize;
        sender.sendMessage(msg.parse(
            "<dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> <green>Mode set to</green> <aqua>" + label + "</aqua><green>.</green>"
        ));
    }

    private static int parseTeamSize(String raw) {
        String clean = raw.trim().toLowerCase(Locale.ROOT);
        return switch (clean) {
            case "solo", "ffa", "to1" -> 1;
            case "duo", "duos", "to2" -> 2;
            case "trio", "trios", "to3" -> 3;
            case "squad", "squads", "to4" -> 4;
            default -> {
                if (clean.startsWith("to")) {
                    clean = clean.substring(2);
                }
                try {
                    yield Integer.parseInt(clean);
                } catch (NumberFormatException e) {
                    yield -1;
                }
            }
        };
    }

    private void handleSize(CommandSender sender, String[] args, Messages msg) {
        if (!sender.hasPermission("uhcroyale.host")) {
            msg.send(sender, "general.no-permission");
            return;
        }
        PluginConfig cfg = plugin.pluginConfig();
        if (args.length < 2) {
            int radius = (int) Math.round(cfg.border().initialDiameter() / 2.0);
            int dmRadius = (int) Math.round(cfg.deathmatch().initialDiameter() / 2.0);
            sender.sendMessage(msg.parse(
                "<dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> <gray>World:</gray> <white>±" + radius
                    + "</white> <dark_gray>(pre-gen ±" + cfg.worlds().pregenRadiusBlocks() + ")</dark_gray>"
                    + " <dark_gray>|</dark_gray> <gray>Deathmatch:</gray> <white>±" + dmRadius
                    + "</white> <dark_gray>(spawn ±" + Math.round(cfg.deathmatch().spawnRadius()) + ")</dark_gray>"
            ));
            sender.sendMessage(msg.parse("<gray>Usage: /uhc size <350x350|500x500|750x750> [pregen]  or  /uhc size dm <80x80|100x100|radius></gray>"));
            return;
        }
        if (args[1].equalsIgnoreCase("dm") || args[1].equalsIgnoreCase("deathmatch")) {
            if (args.length < 3) {
                sender.sendMessage(msg.parse("<gray>Usage: /uhc size dm <60x60|80x80|100x100|radius> [spawnRadius]</gray>"));
                return;
            }
            int dmRadius = parseRadiusArg(args[2]);
            if (dmRadius < 20 || dmRadius > 500) {
                sender.sendMessage(msg.parse("<red>Invalid Deathmatch radius.</red> <gray>Use 20 to 500 (e.g. /uhc size dm 80x80).</gray>"));
                return;
            }
            double spawnRadius = args.length >= 4
                ? Math.max(8.0, Math.min(dmRadius - 6.0, parseRadiusArg(args[3])))
                : Math.max(10.0, Math.round(dmRadius * 0.7));
            double minDist = Math.max(8.0, Math.round(spawnRadius * 0.35));

            var raw = plugin.getConfig();
            raw.set("deathmatch.initial-diameter", dmRadius * 2.0);
            raw.set("deathmatch.spawn-radius", spawnRadius);
            raw.set("deathmatch.min-spawn-distance", minDist);
            plugin.saveConfig();
            plugin.reloadPlugin(false);

            sender.sendMessage(msg.parse(
                "<dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> <green>Deathmatch size set to</green> <white>±" + dmRadius
                    + "</white> <dark_gray>(</dark_gray><gray>" + (dmRadius * 2) + "×" + (dmRadius * 2)
                    + ", scatter radius ±" + Math.round(spawnRadius) + "</gray><dark_gray>).</dark_gray>"
            ));
            return;
        }
        int radius = parseRadiusArg(args[1]);
        if (radius < 128 || radius > 2500) {
            sender.sendMessage(msg.parse("<red>Invalid size.</red> <gray>Use a radius between 128 and 2500 (e.g. 350x350, 500x500, 750x750).</gray>"));
            return;
        }
        int pregen = args.length >= 3 ? parseRadiusArg(args[2]) : Math.min(radius, 500);
        if (pregen < 128 || pregen > radius) {
            pregen = Math.min(radius, Math.max(128, pregen));
        }

        var raw = plugin.getConfig();
        raw.set("border.initial-diameter", radius * 2.0);
        raw.set("worlds.pregen-radius-blocks", pregen);
        plugin.saveConfig();
        plugin.reloadPlugin(false);
        plugin.worldManager().updateStandbyBorder(plugin.pluginConfig());

        sender.sendMessage(msg.parse(
            "<dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> <green>World size set to</green> <white>±" + radius
                + "</white> <dark_gray>(</dark_gray><gray>" + (radius * 2) + "×" + (radius * 2)
                + ", pre-gen ±" + pregen + "</gray><dark_gray>).</dark_gray>"
        ));
    }

    private static int parseRadiusArg(String raw) {
        String clean = raw.trim().toLowerCase(Locale.ROOT);
        int xIdx = clean.indexOf('x');
        if (xIdx > 0) {
            clean = clean.substring(0, xIdx);
        }
        try {
            return Integer.parseInt(clean);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void handleCrate(CommandSender sender, String[] args, Messages msg) {
        if (!sender.hasPermission("uhcroyale.admin")) {
            msg.send(sender, "general.no-permission");
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(msg.parse("<gray>Usage: /uhc crate <addhand [weight]|list|remove <id>|spawn></gray>"));
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        var crates = plugin.supplyCrates();
        switch (action) {
            case "addhand" -> {
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "general.players-only");
                    return;
                }
                var held = player.getInventory().getItemInMainHand();
                if (held.getType().isAir()) {
                    player.sendMessage(msg.parse("<red>Hold an item (vanilla or ItemEdit custom item) in your main hand first.</red>"));
                    return;
                }
                int weight = 10;
                if (args.length >= 3) {
                    try {
                        weight = Math.max(1, Integer.parseInt(args[2]));
                    } catch (NumberFormatException ignored) {
                    }
                }
                String id = crates.addCustomItem(held, weight);
                player.sendMessage(msg.parse(
                    "<dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> <green>Added</green> <white>"
                        + held.getAmount() + "x " + held.getType().name()
                        + "</white> <gray>to supply crates as</gray> <gold>" + id + "</gold> <dark_gray>(weight " + weight + ").</dark_gray>"
                ));
            }
            case "list" -> {
                var entries = crates.listCustomEntries();
                sender.sendMessage(msg.parse(
                    "<dark_red><bold>Supply Crates</bold></dark_red> <dark_gray>│</dark_gray> <gray>Custom items:</gray> <white>"
                        + entries.size() + "</white> <dark_gray>|</dark_gray> <gray>Defaults:</gray> <white>"
                        + (plugin.pluginConfig().supplyCrates().includeDefaultLoot() ? "ON" : "OFF") + "</white>"
                ));
                for (var entry : entries) {
                    sender.sendMessage(msg.parse(
                        " <gold>" + entry.id() + "</gold> <dark_gray>-</dark_gray> <white>"
                            + entry.item().getAmount() + "x " + entry.item().getType().name()
                            + "</white> <dark_gray>(weight " + entry.weight() + ")</dark_gray>"
                    ));
                }
            }
            case "remove" -> {
                if (args.length < 3) {
                    sender.sendMessage(msg.parse("<gray>Usage: /uhc crate remove <id></gray>"));
                    return;
                }
                if (crates.removeCustomItem(args[2])) {
                    sender.sendMessage(msg.parse("<yellow>Removed supply crate item</yellow> <white>" + args[2] + "</white><yellow>.</yellow>"));
                } else {
                    sender.sendMessage(msg.parse("<red>No custom crate item found with id:</red> <white>" + args[2] + "</white>"));
                }
            }
            case "spawn" -> {
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "general.players-only");
                    return;
                }
                var loc = player.getLocation();
                boolean inArena = plugin.deathmatchArena().isArenaWorld(loc.getWorld(), plugin.pluginConfig());
                crates.spawnCrateAt(loc.getWorld(), loc.getBlockX(), loc.getBlockZ(), inArena, loc.getBlockY())
                    .thenAccept(placed -> {
                        if (placed != null) {
                            player.sendMessage(msg.parse("<green>Spawned test supply crate at</green> <white>"
                                + placed.getBlockX() + ", " + placed.getBlockY() + ", " + placed.getBlockZ() + "</white>"));
                        }
                    });
            }
            default -> sender.sendMessage(msg.parse("<gray>Usage: /uhc crate <addhand [weight]|list|remove <id>|spawn></gray>"));
        }
    }

    private void handleScenarios(CommandSender sender, String[] args, Messages msg) {
        if (args.length >= 3 && args[1].equalsIgnoreCase("toggle")) {
            if (!sender.hasPermission("uhcroyale.host")) {
                msg.send(sender, "general.no-permission");
                return;
            }
            Optional<Scenario> opt = Scenario.byId(args[2]);
            if (opt.isEmpty()) {
                msg.send(sender, "scenarios.unknown", Map.of("name", args[2]));
                return;
            }
            Scenario s = opt.get();
            boolean enabled = scenarioManager.toggle(s);
            if (s == Scenario.ORE_BOOST && matchEngine.phase() == MatchPhase.LOBBY) {
                plugin.worldManager().invalidateAndRewarmStandby(plugin.pluginConfig());
            }
            msg.send(sender, "scenarios.toggled", Map.of(
                "scenario", s.displayName(),
                "state", enabled ? "<green>enabled</green>" : "<red>disabled</red>"
            ));
            return;
        }
        sender.sendMessage(msg.parse(msg.raw("scenarios.list-header"), Map.of(
            "active", scenarioManager.formatActiveList()
        )));
        for (Scenario s : Scenario.values()) {
            String marker = scenarioManager.isActive(s) ? "<green>●</green>" : "<dark_gray>○</dark_gray>";
            sender.sendMessage(msg.parse(" " + marker + " <white>" + s.displayName() + "</white> <dark_gray>-</dark_gray> <gray>" + s.description() + "</gray>"));
        }
    }

    private void handleStats(CommandSender sender, String[] args, Messages msg) {
        if (args.length >= 3 && args[1].equalsIgnoreCase("reset")) {
            if (!sender.hasPermission("uhcroyale.admin")) {
                msg.send(sender, "general.no-permission");
                return;
            }
            Player target = Bukkit.getPlayerExact(args[2]);
            if (target != null) {
                statsStore.reset(target.getUniqueId(), target.getName()).thenRun(() -> {
                    if (plugin.gistStatsSync() != null) {
                        plugin.gistStatsSync().pushNow();
                    }
                });
                msg.send(sender, "stats.reset-done", Map.of("player", target.getName()));
                return;
            }
            statsStore.findByName(args[2]).thenAccept(opt -> {
                if (opt.isEmpty()) {
                    Bukkit.getGlobalRegionScheduler().run(plugin, t ->
                        sender.sendMessage(msg.parse("<red>No recorded stats found for</red> <white>" + args[2] + "</white><red>.</red>")));
                    return;
                }
                PlayerStats found = opt.get();
                statsStore.reset(found.uuid(), found.lastKnownName()).thenRun(() -> {
                    if (plugin.gistStatsSync() != null) {
                        plugin.gistStatsSync().pushNow();
                    }
                    Bukkit.getGlobalRegionScheduler().run(plugin, t ->
                        msg.send(sender, "stats.reset-done", Map.of("player", found.lastKnownName())));
                });
            });
            return;
        }
        if (args.length >= 2) {
            Player online = Bukkit.getPlayerExact(args[1]);
            if (online != null) {
                sendStatsLines(sender, statsStore.getCached(online.getUniqueId(), online.getName()), msg);
                return;
            }
            statsStore.findByName(args[1]).thenAccept(opt ->
                Bukkit.getGlobalRegionScheduler().run(plugin, t -> {
                    if (opt.isEmpty()) {
                        sender.sendMessage(msg.parse("<red>No recorded stats found for</red> <white>" + args[1] + "</white><red>.</red>"));
                    } else {
                        sendStatsLines(sender, opt.get(), msg);
                    }
                })
            );
            return;
        }
        if (!(sender instanceof Player p)) {
            sender.sendMessage(msg.parse("<gray>Usage: /uhc stats <player></gray>"));
            return;
        }
        sendStatsLines(sender, statsStore.getCached(p.getUniqueId(), p.getName()), msg);
    }

    private void sendStatsLines(CommandSender sender, PlayerStats stats, Messages msg) {
        sender.sendMessage(msg.parse(msg.raw("stats.header"), Map.of("player", stats.lastKnownName())));
        sender.sendMessage(msg.parse(msg.raw("stats.line"), Map.of(
            "elo", String.valueOf(stats.elo()),
            "wins", String.valueOf(stats.wins()),
            "kills", String.valueOf(stats.kills()),
            "deaths", String.valueOf(stats.deaths()),
            "kdr", String.format(Locale.ROOT, "%.2f", stats.kdr()),
            "winrate", String.format(Locale.ROOT, "%.0f%%", stats.winRate())
        )));
    }

    private void handleHistory(CommandSender sender, Messages msg) {
        statsStore.recentMatches(8).thenAccept(list -> {
            sender.sendMessage(msg.parse("<dark_red><bold>Recent Matches</bold></dark_red>"));
            if (list.isEmpty()) {
                sender.sendMessage(msg.parse("<gray>No completed matches recorded yet.</gray>"));
                return;
            }
            for (var m : list) {
                sender.sendMessage(msg.parse(
                    " <dark_gray>#" + m.id() + "</dark_gray> <aqua>" + m.mode() + "</aqua> <dark_gray>│</dark_gray> "
                        + "<gold>" + m.winner() + "</gold> <dark_gray>(" + m.winnerKills() + " kills)</dark_gray> <dark_gray>│</dark_gray> "
                        + "<white>" + m.participants() + "p</white> <dark_gray>│</dark_gray> "
                        + "<yellow>" + PluginConfig.formatDuration(m.durationSeconds()) + "</yellow>"
                ));
            }
        });
    }

    private void handleTop(CommandSender sender, Messages msg) {
        statsStore.topByElo(10).thenAccept(list -> {
            sender.sendMessage(msg.parse(msg.raw("stats.top-header")));
            if (list.isEmpty()) {
                sender.sendMessage(msg.parse("<gray>No recorded matches yet.</gray>"));
                return;
            }
            for (int i = 0; i < list.size(); i++) {
                PlayerStats s = list.get(i);
                sender.sendMessage(msg.parse(msg.raw("stats.top-entry"), Map.of(
                    "rank", String.valueOf(i + 1),
                    "player", s.lastKnownName(),
                    "elo", String.valueOf(s.elo()),
                    "wins", String.valueOf(s.wins())
                )));
            }
        });
    }

    private void handleNpc(CommandSender sender, String[] args, Messages msg) {
        if (!sender.hasPermission("uhcroyale.admin")) {
            msg.send(sender, "general.no-permission");
            return;
        }
        if (!(sender instanceof Player player)) {
            msg.send(sender, "general.players-only");
            return;
        }
        var pm = Bukkit.getPluginManager();
        if (!pm.isPluginEnabled("FancyNpcs")) {
            player.sendMessage(msg.parse("<red>FancyNpcs is not installed.</red>"));
            return;
        }
        if (args.length < 2) {
            player.sendMessage(msg.parse("<gray>Usage: /uhc npc <create|remove> [name]</gray>"));
            return;
        }

        String action = args[1].toLowerCase(Locale.ROOT);
        String id = args.length >= 3 ? args[2].replaceAll("[^a-zA-Z0-9_-]", "") : "uhc_join";
        if (id.isEmpty()) {
            id = "uhc_join";
        }
        String holoId = id + "_holo";

        if (action.equals("remove")) {
            player.performCommand("npc remove " + id);
            if (pm.isPluginEnabled("FancyHolograms")) {
                player.performCommand("holo remove " + holoId);
            }
            player.sendMessage(msg.parse("<yellow>Removed UHC NPC</yellow> <white>" + id + "</white><yellow>.</yellow>"));
            return;
        }

        if (action.equals("create")) {
            // Clean any previous NPC/hologram with the same id to avoid duplicate lines
            player.performCommand("npc remove " + id);
            if (pm.isPluginEnabled("FancyHolograms")) {
                player.performCommand("holo remove " + holoId);
            }
            player.performCommand("npc create " + id);
            player.performCommand("npc center " + id);
            player.performCommand("npc skin " + id + " @mirror");
            player.performCommand("npc displayName " + id + " <empty>");
            player.performCommand("npc turnToPlayer " + id + " true");
            player.performCommand("npc action " + id + " any_click add player_command uhc toggle");

            if (pm.isPluginEnabled("FancyHolograms")) {
                player.performCommand("holo create text " + holoId);
                player.performCommand("holo edit " + holoId + " linkWithNpc " + id);
                player.performCommand("holo edit " + holoId + " setline 1 <dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> <aqua>%uhc_mode%</aqua>");
                player.performCommand("holo edit " + holoId + " addline <green>◆ %uhc_players%/%uhc_max%</green> <dark_gray>│</dark_gray> <yellow>%uhc_status%</yellow>");
                player.performCommand("holo edit " + holoId + " addline <gray>Click to Queue</gray>");
                player.performCommand("holo edit " + holoId + " updateTextInterval 20");
                player.performCommand("holo edit " + holoId + " background transparent");
                player.performCommand("holo edit " + holoId + " textshadow true");
                if (!pm.isPluginEnabled("PlaceholderAPI")) {
                    player.sendMessage(msg.parse("<yellow>Note: PlaceholderAPI is not installed — hologram placeholders will appear raw until installed.</yellow>"));
                }
            }
            player.sendMessage(msg.parse("<green>Created UHC NPC</green> <gold>" + id + "</gold> <gray>(set skin: /npc skin " + id + " <skin>).</gray>"));
            return;
        }
        player.sendMessage(msg.parse("<gray>Usage: /uhc npc <create|remove> [name]</gray>"));
    }

    private void handleHolo(CommandSender sender, String[] args, Messages msg) {
        if (!sender.hasPermission("uhcroyale.admin")) {
            msg.send(sender, "general.no-permission");
            return;
        }
        if (!(sender instanceof Player player)) {
            msg.send(sender, "general.players-only");
            return;
        }
        if (!Bukkit.getPluginManager().isPluginEnabled("FancyHolograms")) {
            player.sendMessage(msg.parse("<red>FancyHolograms is not installed.</red>"));
            return;
        }
        if (args.length < 2) {
            player.sendMessage(msg.parse("<gray>Usage: /uhc holo <create <elo|wins|kills|deaths|kdr|streak> [name] | remove <name>></gray>"));
            return;
        }

        String action = args[1].toLowerCase(Locale.ROOT);
        if (action.equals("remove")) {
            if (args.length < 3) {
                player.sendMessage(msg.parse("<gray>Usage: /uhc holo remove <name></gray>"));
                return;
            }
            String id = args[2].replaceAll("[^a-zA-Z0-9_-]", "");
            player.performCommand("holo remove " + id);
            player.sendMessage(msg.parse("<yellow>Removed UHC leaderboard hologram</yellow> <white>" + id + "</white><yellow>.</yellow>"));
            return;
        }

        if (action.equals("create")) {
            if (args.length < 3) {
                player.sendMessage(msg.parse("<gray>Usage: /uhc holo create <elo|wins|kills|deaths|kdr|streak> [name]</gray>"));
                return;
            }
            var catOpt = StatsStore.LeaderboardCategory.byId(args[2]);
            if (catOpt.isEmpty()) {
                player.sendMessage(msg.parse("<red>Unknown category.</red> <gray>Use: elo, wins, kills, deaths, kdr, streak</gray>"));
                return;
            }
            var category = catOpt.get();
            String id = args.length >= 4 ? args[3].replaceAll("[^a-zA-Z0-9_-]", "") : "uhc_top_" + category.id();
            if (id.isEmpty()) {
                id = "uhc_top_" + category.id();
            }

            statsStore.refreshLeaderboards();
            var loc = player.getLocation();
            String pos = String.format(Locale.ROOT, "%.2f %.2f %.2f", loc.getX(), loc.getY() + 2.8, loc.getZ());

            player.performCommand("holo remove " + id);
            player.performCommand("holo create text " + id);
            player.performCommand("holo edit " + id + " teleport " + pos);
            player.performCommand("holo edit " + id + " setline 1 <dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> <white>Top " + category.displayName() + "</white>");
            player.performCommand("holo edit " + id + " addline  ");
            for (int rank = 1; rank <= 10; rank++) {
                String rankColor = switch (rank) {
                    case 1 -> "gold";
                    case 2 -> "white";
                    case 3 -> "yellow";
                    default -> "gray";
                };
                String valColor = switch (category) {
                    case ELO -> "green";
                    case WINS -> "gold";
                    case KILLS -> "red";
                    case DEATHS -> "dark_red";
                    case KDR -> "aqua";
                    case STREAK -> "light_purple";
                };
                player.performCommand("holo edit " + id + " addline <" + rankColor + ">#" + rank + "</" + rankColor + "> "
                    + "<white>%uhc_top_" + category.id() + "_" + rank + "_name%</white> "
                    + "<dark_gray>—</dark_gray> "
                    + "<" + valColor + ">%uhc_top_" + category.id() + "_" + rank + "_value%</" + valColor + ">");
            }
            player.performCommand("holo edit " + id + " updateTextInterval 100");
            player.performCommand("holo edit " + id + " background transparent");
            if (!Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                player.sendMessage(msg.parse("<yellow>Note: PlaceholderAPI is not installed — leaderboard placeholders will appear raw until installed.</yellow>"));
            }
            player.performCommand("holo edit " + id + " textshadow true");

            player.sendMessage(msg.parse("<green>Created Top " + category.displayName() + " hologram</green> <gold>" + id + "</gold><green>.</green>"));
            return;
        }
        player.sendMessage(msg.parse("<gray>Usage: /uhc holo <create <elo|wins|kills|deaths|kdr|streak> [name] | remove <name>></gray>"));
    }

    private void handleDebug(CommandSender sender, String[] args, Messages msg) {
        if (!sender.hasPermission("uhcroyale.staff")) {
            msg.send(sender, "general.no-permission");
            return;
        }
        if (args.length >= 2 && args[1].equalsIgnoreCase("prewarm")) {
            if (matchEngine.phase() != MatchPhase.LOBBY) {
                sender.sendMessage(msg.parse("<red>Cannot pre-warm while a match is active.</red>"));
                return;
            }
            plugin.worldManager().forcePrewarmStandby(plugin.pluginConfig());
            sender.sendMessage(msg.parse("<green>Standby world pre-warm triggered.</green>"));
            return;
        }
        var worlds = matchEngine.matchWorlds();
        String matchWorldName = worlds == null ? "none" : worlds.overworld().getName();
        String dmMode = plugin.deathmatchArena().isCustomArenaConfigured(plugin.pluginConfig())
            ? "Custom (" + plugin.pluginConfig().deathmatch().world() + ")"
            : "Surface (0,0)";
        sender.sendMessage(msg.parse("<dark_red><bold>UHC ROYALE Debug</bold></dark_red>"));
        sender.sendMessage(msg.parse("<gray>Phase:</gray> <white>" + matchEngine.phase() + "</white> <dark_gray>|</dark_gray> <gray>Timer:</gray> <yellow>" + PluginConfig.formatDuration(matchEngine.phaseRemainingSeconds()) + "</yellow>"));
        sender.sendMessage(msg.parse("<gray>Queue:</gray> <gold>" + matchEngine.queue().size() + "</gold> <dark_gray>|</dark_gray> <gray>Alive:</gray> <green>" + matchEngine.alive().size() + "</green> <dark_gray>|</dark_gray> <gray>Countdown:</gray> <white>" + matchEngine.lobbyCountdown() + "</white>"));
        sender.sendMessage(msg.parse("<gray>World:</gray> <aqua>" + matchWorldName + "</aqua> <dark_gray>|</dark_gray> <gray>Standby:</gray> <green>" + plugin.worldManager().standbyStatus() + "</green> <dark_gray>|</dark_gray> <gray>Border:</gray> <red>±" + Math.round(matchEngine.currentBorderRadius()) + "</red>"));
        sender.sendMessage(msg.parse("<gray>Deathmatch:</gray> <white>" + dmMode + "</white> <dark_gray>|</dark_gray> <gray>Scenarios:</gray> <white>" + scenarioManager.formatActiveList() + "</white>"));
    }

    private boolean canUseSubcommand(CommandSender sender, String sub) {
        return switch (sub) {
            case "join", "leave", "toggle", "spectate", "info", "scenarios", "stats", "top", "history" -> true;
            case "tp" -> sender.hasPermission("uhcroyale.staff")
                || (sender instanceof Player p && matchEngine.isSpectator(p.getUniqueId()));
            case "debug" -> sender.hasPermission("uhcroyale.staff");
            case "host", "start", "pause", "stop", "skip", "mode", "size" -> sender.hasPermission("uhcroyale.host");
            case "crate", "resetstats", "setlobby", "setdeathmatch", "npc", "holo", "reload" -> sender.hasPermission("uhcroyale.admin");
            default -> false;
        };
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream()
                .filter(s -> canUseSubcommand(sender, s) && s.startsWith(prefix))
                .toList();
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (!canUseSubcommand(sender, sub)) {
            return List.of();
        }
        if (args.length == 2 && sub.equals("scenarios")) {
            return sender.hasPermission("uhcroyale.host") && "toggle".startsWith(args[1].toLowerCase(Locale.ROOT))
                ? List.of("toggle")
                : List.of();
        }
        if (args.length == 3 && sub.equals("scenarios") && args[1].equalsIgnoreCase("toggle")
            && sender.hasPermission("uhcroyale.host")) {
            String prefix = args[2].toLowerCase(Locale.ROOT);
            return Arrays.stream(Scenario.values()).map(Scenario::id).filter(id -> id.startsWith(prefix)).toList();
        }
        if (args.length == 2 && sub.equals("start")) {
            return "force".startsWith(args[1].toLowerCase(Locale.ROOT)) ? List.of("force") : List.of();
        }
        if (args.length == 2 && sub.equals("mode")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return MODE_PRESETS.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        if (args.length == 2 && sub.equals("size")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return SIZE_PRESETS.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        if (args.length == 3 && sub.equals("size")
            && (args[1].equalsIgnoreCase("dm") || args[1].equalsIgnoreCase("deathmatch"))) {
            String prefix = args[2].toLowerCase(Locale.ROOT);
            return DM_SIZE_PRESETS.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        if (args.length == 2 && sub.equals("crate")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return List.of("addhand", "list", "remove", "spawn").stream().filter(s -> s.startsWith(prefix)).toList();
        }
        if (args.length == 3 && sub.equals("crate") && args[1].equalsIgnoreCase("remove")) {
            String prefix = args[2].toLowerCase(Locale.ROOT);
            return plugin.supplyCrates().listCustomEntries().stream()
                .map(dev.uhcroyale.world.SupplyCrateManager.LootEntry::id)
                .filter(id -> id.startsWith(prefix))
                .toList();
        }
        if (args.length == 2 && sub.equals("npc")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return List.of("create", "remove").stream().filter(s -> s.startsWith(prefix)).toList();
        }
        if (args.length == 2 && sub.equals("holo")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return List.of("create", "remove").stream().filter(s -> s.startsWith(prefix)).toList();
        }
        if (args.length == 3 && sub.equals("holo") && args[1].equalsIgnoreCase("create")) {
            String prefix = args[2].toLowerCase(Locale.ROOT);
            return Arrays.stream(StatsStore.LeaderboardCategory.values())
                .map(StatsStore.LeaderboardCategory::id)
                .filter(id -> id.startsWith(prefix))
                .toList();
        }
        if (args.length == 2 && sub.equals("resetstats")) {
            return "confirm".startsWith(args[1].toLowerCase(Locale.ROOT)) ? List.of("confirm") : List.of();
        }
        if (args.length == 2 && sub.equals("debug")) {
            return "prewarm".startsWith(args[1].toLowerCase(Locale.ROOT)) ? List.of("prewarm") : List.of();
        }
        if (args.length == 2 && sub.equals("stats")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            var list = new java.util.ArrayList<String>();
            if (sender.hasPermission("uhcroyale.admin") && "reset".startsWith(prefix)) {
                list.add("reset");
            }
            Bukkit.getOnlinePlayers().stream().map(Player::getName)
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix)).forEach(list::add);
            return list;
        }
        if (args.length == 3 && sub.equals("stats") && args[1].equalsIgnoreCase("reset")
            && sender.hasPermission("uhcroyale.admin")) {
            String prefix = args[2].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
        }
        return List.of();
    }
}
