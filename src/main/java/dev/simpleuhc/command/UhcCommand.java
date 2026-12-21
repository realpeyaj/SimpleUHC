package dev.simpleuhc.command;

import dev.simpleuhc.SimpleUHC;
import dev.simpleuhc.config.Messages;
import dev.simpleuhc.config.PluginConfig;
import dev.simpleuhc.match.MatchEngine;
import dev.simpleuhc.match.MatchPhase;
import dev.simpleuhc.scenario.Scenario;
import dev.simpleuhc.scenario.ScenarioManager;
import dev.simpleuhc.storage.PlayerStats;
import dev.simpleuhc.storage.StatsStore;
import dev.simpleuhc.ui.ScenarioVoteMenu;
import dev.simpleuhc.ui.SoundEffects;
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
        "join", "leave", "toggle", "spectate", "start", "stop", "vote", "scenarios", "stats", "top", "setlobby", "spawnnpc", "reload", "debug"
    );

    private final SimpleUHC plugin;
    private final MatchEngine matchEngine;
    private final ScenarioManager scenarioManager;
    private final StatsStore statsStore;
    private final ScenarioVoteMenu voteMenu;

    public UhcCommand(
        SimpleUHC plugin,
        MatchEngine matchEngine,
        ScenarioManager scenarioManager,
        StatsStore statsStore,
        ScenarioVoteMenu voteMenu
    ) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.scenarioManager = scenarioManager;
        this.statsStore = statsStore;
        this.voteMenu = voteMenu;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        Messages msg = plugin.messages();
        if (args.length == 0) {
            sender.sendMessage(msg.parse("<dark_red><bold>SimpleUHC</bold></dark_red> <dark_gray>│</dark_gray> <gray>Usage: /uhc <join|leave|toggle|spectate|vote|scenarios|stats|top|start|stop|debug></gray>"));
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
                matchEngine.joinAsSpectator(player);
            }
            case "start" -> handleStart(sender, args, msg);
            case "stop" -> {
                if (!sender.hasPermission("simpleuhc.host")) {
                    msg.send(sender, "general.no-permission");
                    return true;
                }
                if (!matchEngine.forceStop()) {
                    sender.sendMessage(msg.parse("<gray>No active match to stop.</gray>"));
                }
            }
            case "vote" -> handleVote(sender, args, msg);
            case "scenarios" -> handleScenarios(sender, args, msg);
            case "stats" -> handleStats(sender, args, msg);
            case "top" -> handleTop(sender, msg);
            case "setlobby" -> {
                if (!sender.hasPermission("simpleuhc.admin")) {
                    msg.send(sender, "general.no-permission");
                    return true;
                }
                if (!(sender instanceof Player player)) {
                    msg.send(sender, "general.players-only");
                    return true;
                }
                plugin.worldManager().setLobbySpawn(player.getLocation());
                msg.send(player, "general.lobby-set");
            }
            case "spawnnpc" -> handleSpawnNpc(sender, args, msg);
            case "reload" -> {
                if (!sender.hasPermission("simpleuhc.admin")) {
                    msg.send(sender, "general.no-permission");
                    return true;
                }
                plugin.reloadPlugin();
                msg.send(sender, "general.reloaded");
            }
            case "debug" -> handleDebug(sender, msg);
            default -> sender.sendMessage(msg.parse("<red>Unknown subcommand.</red> <gray>Try /uhc join</gray>"));
        }
        return true;
    }

    private void handleStart(CommandSender sender, String[] args, Messages msg) {
        if (!sender.hasPermission("simpleuhc.host")) {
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

    private void handleVote(CommandSender sender, String[] args, Messages msg) {
        if (!(sender instanceof Player player)) {
            msg.send(sender, "general.players-only");
            return;
        }
        if (!player.hasPermission("simpleuhc.vote")) {
            msg.send(sender, "general.no-permission");
            return;
        }
        if (matchEngine.phase() != MatchPhase.LOBBY || !plugin.pluginConfig().scenarios().allowVoting()) {
            msg.send(sender, "scenarios.voting-closed");
            return;
        }
        if (args.length < 2) {
            voteMenu.open(player);
            return;
        }
        Optional<Scenario> opt = Scenario.byId(args[1]);
        if (opt.isEmpty()) {
            msg.send(sender, "scenarios.unknown", Map.of("name", args[1]));
            return;
        }
        Scenario scenario = opt.get();
        boolean added = scenarioManager.toggleVote(player.getUniqueId(), scenario);
        plugin.sounds().play(player, SoundEffects.Cue.VOTE);
        if (added) {
            msg.send(player, "scenarios.voted", Map.of(
                "scenario", scenario.displayName(),
                "votes", String.valueOf(scenarioManager.voteCount(scenario))
            ));
        } else {
            msg.send(player, "scenarios.unvoted", Map.of("scenario", scenario.displayName()));
        }
    }

    private void handleScenarios(CommandSender sender, String[] args, Messages msg) {
        if (args.length >= 3 && args[1].equalsIgnoreCase("toggle")) {
            if (!sender.hasPermission("simpleuhc.host")) {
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
            int votes = scenarioManager.voteCount(s);
            String voteSuffix = votes > 0 ? " <yellow>(" + votes + " votes)</yellow>" : "";
            sender.sendMessage(msg.parse(" " + marker + " <white>" + s.displayName() + "</white> <dark_gray>-</dark_gray> <gray>" + s.description() + "</gray>" + voteSuffix));
        }
    }

    private void handleStats(CommandSender sender, String[] args, Messages msg) {
        Player target = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player p ? p : null);
        if (target == null) {
            sender.sendMessage(msg.parse("<red>Player not found online.</red>"));
            return;
        }
        PlayerStats stats = statsStore.getCached(target.getUniqueId(), target.getName());
        sender.sendMessage(msg.parse(msg.raw("stats.header"), Map.of("player", stats.lastKnownName())));
        sender.sendMessage(msg.parse(msg.raw("stats.line"), Map.of(
            "elo", String.valueOf(stats.elo()),
            "wins", String.valueOf(stats.wins()),
            "kills", String.valueOf(stats.kills()),
            "deaths", String.valueOf(stats.deaths()),
            "kdr", String.format("%.2f", stats.kdr())
        )));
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

    private void handleSpawnNpc(CommandSender sender, String[] args, Messages msg) {
        if (!sender.hasPermission("simpleuhc.admin")) {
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

        String id = args.length >= 2 ? args[1].replaceAll("[^a-zA-Z0-9_-]", "") : "uhc_join";
        if (id.isEmpty()) {
            id = "uhc_join";
        }
        player.performCommand("npc create " + id);
        player.performCommand("npc displayName " + id + " <empty>");
        player.performCommand("npc turnToPlayer " + id + " true");
        player.performCommand("npc action " + id + " any_click add player_command uhc toggle");

        if (pm.isPluginEnabled("FancyHolograms")) {
            String holoId = id + "_holo";
            var loc = player.getLocation();
            String pos = String.format(Locale.ROOT, "%.2f %.2f %.2f", loc.getX(), loc.getY() + 2.35, loc.getZ());
            player.performCommand("holo create text " + holoId);
            player.performCommand("holo edit " + holoId + " teleport " + pos);
            player.performCommand("holo edit " + holoId + " setline 1 <dark_red><bold>SIMPLE UHC</bold></dark_red> <dark_gray>│</dark_gray> <aqua>%uhc_mode%</aqua>");
            player.performCommand("holo edit " + holoId + " addline <green>◆ %uhc_players%/%uhc_max%</green> <dark_gray>│</dark_gray> <yellow>%uhc_status%</yellow>");
            player.performCommand("holo edit " + holoId + " addline <gray>Click to Queue</gray>");
            player.performCommand("holo edit " + holoId + " updateTextInterval 20");
            player.performCommand("holo edit " + holoId + " background transparent");
        }
        player.sendMessage(msg.parse("<green>Created UHC NPC</green> <gold>" + id + "</gold> <gray>(customize skin with /npc skin " + id + " <skin>).</gray>"));
    }

    private void handleDebug(CommandSender sender, Messages msg) {
        if (!sender.hasPermission("simpleuhc.staff")) {
            msg.send(sender, "general.no-permission");
            return;
        }
        var worlds = matchEngine.matchWorlds();
        String matchWorldName = worlds == null ? "none" : worlds.overworld().getName();
        sender.sendMessage(msg.parse("<dark_red><bold>SimpleUHC Debug</bold></dark_red>"));
        sender.sendMessage(msg.parse("<gray>Phase:</gray> <white>" + matchEngine.phase() + "</white> <dark_gray>|</dark_gray> <gray>Timer:</gray> <yellow>" + PluginConfig.formatDuration(matchEngine.phaseRemainingSeconds()) + "</yellow>"));
        sender.sendMessage(msg.parse("<gray>Queue:</gray> <gold>" + matchEngine.queue().size() + "</gold> <dark_gray>|</dark_gray> <gray>Alive:</gray> <green>" + matchEngine.alive().size() + "</green> <dark_gray>|</dark_gray> <gray>Countdown:</gray> <white>" + matchEngine.lobbyCountdown() + "</white>"));
        sender.sendMessage(msg.parse("<gray>World:</gray> <aqua>" + matchWorldName + "</aqua> <dark_gray>|</dark_gray> <gray>Standby:</gray> <green>" + plugin.worldManager().standbyStatus() + "</green> <dark_gray>|</dark_gray> <gray>Border:</gray> <red>±" + Math.round(matchEngine.currentBorderRadius()) + "</red>"));
        sender.sendMessage(msg.parse("<gray>Scenarios:</gray> <white>" + scenarioManager.formatActiveList() + "</white>"));
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("vote")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return Arrays.stream(Scenario.values()).map(Scenario::id).filter(id -> id.startsWith(prefix)).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("scenarios")) {
            return List.of("toggle");
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("scenarios") && args[1].equalsIgnoreCase("toggle")) {
            String prefix = args[2].toLowerCase(Locale.ROOT);
            return Arrays.stream(Scenario.values()).map(Scenario::id).filter(id -> id.startsWith(prefix)).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("start")) {
            return List.of("force");
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("stats")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
        }
        return List.of();
    }
}
