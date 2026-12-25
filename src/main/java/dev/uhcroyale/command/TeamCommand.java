package dev.uhcroyale.command;

import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.config.Messages;
import dev.uhcroyale.match.MatchPhase;
import dev.uhcroyale.match.TeamManager;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

public final class TeamCommand implements CommandExecutor, TabCompleter {

    private static final List<String> SUBCOMMANDS = List.of("gui", "lock", "coords", "create", "invite", "accept", "leave", "chat", "info");

    private final UHCRoyale plugin;
    private final TeamManager teamManager;
    private final dev.uhcroyale.ui.TeamMenu teamMenu;

    public TeamCommand(UHCRoyale plugin, TeamManager teamManager, dev.uhcroyale.ui.TeamMenu teamMenu) {
        this.plugin = plugin;
        this.teamManager = teamManager;
        this.teamMenu = teamMenu;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        Messages msg = plugin.messages();
        if (!(sender instanceof Player player)) {
            msg.send(sender, "general.players-only");
            return true;
        }
        int maxTeamSize = plugin.pluginConfig().queue().teamSize();
        if (maxTeamSize <= 1) {
            msg.send(player, "team.solo-mode");
            return true;
        }
        if (args.length == 0) {
            if (plugin.matchEngine().phase() != MatchPhase.LOBBY) {
                msg.send(player, "queue.match-running");
                return true;
            }
            teamMenu.open(player);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        boolean locked = plugin.matchEngine().phase() != MatchPhase.LOBBY;
        if (locked && (sub.equals("gui") || sub.equals("menu") || sub.equals("lock") || sub.equals("private") || sub.equals("open")
            || sub.equals("create") || sub.equals("invite") || sub.equals("accept") || sub.equals("leave"))) {
            msg.send(player, "queue.match-running");
            return true;
        }

        switch (sub) {
            case "gui", "menu" -> teamMenu.open(player);
            case "lock", "private", "open" -> {
                Optional<Boolean> nextOpen = teamManager.togglePrivacy(player.getUniqueId());
                if (nextOpen.isEmpty()) {
                    msg.send(player, "team.leader-only");
                } else {
                    msg.send(player, "team.privacy-toggled", Map.of(
                        "state", nextOpen.get() ? "<green>Open</green>" : "<red>Private (Invite Only)</red>"
                    ));
                    teamMenu.refreshAllOpen();
                }
            }
            case "create" -> {
                String name = args.length >= 2 ? args[1] : player.getName();
                Optional<TeamManager.UhcTeam> created = teamManager.createTeam(player.getUniqueId(), name);
                if (created.isEmpty()) {
                    msg.send(player, "team.already-in-team");
                } else {
                    msg.send(player, "team.created", Map.of("team", created.get().name()));
                    plugin.matchEngine().refreshQueuedLobbyItems(player);
                    teamMenu.refreshAllOpen();
                }
            }
            case "invite" -> {
                Optional<TeamManager.UhcTeam> teamOpt = teamManager.teamOf(player.getUniqueId());
                if (teamOpt.isEmpty()) {
                    msg.send(player, "team.not-in-team");
                    return true;
                }
                if (teamOpt.get().size() >= maxTeamSize) {
                    msg.send(player, "team.full", Map.of("max", String.valueOf(maxTeamSize)));
                    return true;
                }
                if (args.length < 2) {
                    player.sendMessage(msg.parse("<gray>Usage: /team invite <player></gray>"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    player.sendMessage(msg.parse("<red>Player not found.</red>"));
                    return true;
                }
                if (!teamManager.invite(target.getUniqueId(), teamOpt.get())) {
                    player.sendMessage(msg.parse("<red>That player is already in a team.</red>"));
                    return true;
                }
                msg.send(player, "team.invited", Map.of("player", target.getName()));
                msg.send(target, "team.invite-received", Map.of(
                    "sender", player.getName(),
                    "team", teamOpt.get().name()
                ));
            }
            case "accept" -> {
                if (args.length < 2) {
                    player.sendMessage(msg.parse("<gray>Usage: /team accept <team></gray>"));
                    return true;
                }
                Optional<TeamManager.UhcTeam> joined = teamManager.acceptInvite(player.getUniqueId(), args[1], maxTeamSize);
                if (joined.isEmpty()) {
                    msg.send(player, "team.no-invite");
                } else {
                    msg.send(player, "team.joined", Map.of("team", joined.get().name()));
                    plugin.matchEngine().syncTeammateToQueueIfLeaderQueued(player);
                    plugin.matchEngine().refreshQueuedLobbyItems(player);
                    teamMenu.refreshAllOpen();
                }
            }
            case "leave" -> {
                Optional<TeamManager.UhcTeam> left = teamManager.leave(player.getUniqueId());
                if (left.isEmpty()) {
                    msg.send(player, "team.not-in-team");
                } else {
                    msg.send(player, "team.left", Map.of("team", left.get().name()));
                    plugin.matchEngine().refreshQueuedLobbyItems(player);
                    teamMenu.refreshAllOpen();
                }
            }
            case "chat" -> {
                if (teamManager.teamOf(player.getUniqueId()).isEmpty()) {
                    msg.send(player, "team.not-in-team");
                    return true;
                }
                boolean enabled = teamManager.toggleTeamChat(player.getUniqueId());
                msg.send(player, "team.chat-toggled", Map.of("state", enabled ? "ON" : "OFF"));
            }
            case "coords", "c", "pos" -> {
                Optional<TeamManager.UhcTeam> teamOpt = teamManager.teamOf(player.getUniqueId());
                if (teamOpt.isEmpty()) {
                    msg.send(player, "team.not-in-team");
                    return true;
                }
                var loc = player.getLocation();
                int hp = Math.max(0, (int) Math.ceil(player.getHealth() + player.getAbsorptionAmount()));
                var ping = msg.parse(
                    "<aqua>[Team]</aqua> <white>" + player.getName() + "</white> <gray>is at</gray> <yellow>"
                        + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ()
                        + "</yellow> <dark_gray>(</dark_gray><red>" + hp + " HP</red><dark_gray>)</dark_gray>"
                );
                for (UUID memberId : teamOpt.get().members()) {
                    Player member = Bukkit.getPlayer(memberId);
                    if (member != null && member.isOnline()) {
                        member.sendMessage(ping);
                    }
                }
            }
            case "info" -> {
                Optional<TeamManager.UhcTeam> teamOpt = teamManager.teamOf(player.getUniqueId());
                if (teamOpt.isEmpty()) {
                    msg.send(player, "team.not-in-team");
                    return true;
                }
                TeamManager.UhcTeam team = teamOpt.get();
                String members = team.members().stream()
                    .map(id -> {
                        Player p = Bukkit.getPlayer(id);
                        return p != null ? p.getName() : id.toString().substring(0, 8);
                    })
                    .collect(Collectors.joining(", "));
                player.sendMessage(msg.parse("<gold><bold>" + team.name() + "</bold></gold> <dark_gray>│</dark_gray> <white>" + members + "</white>"));
            }
            default -> player.sendMessage(msg.parse("<gray>Usage: /team <gui|lock|coords|create|invite|accept|leave|chat|info></gray>"));
        }
        return true;
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("invite")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
        }
        return List.of();
    }
}
