package dev.simpleuhc.command;

import dev.simpleuhc.SimpleUHC;
import dev.simpleuhc.config.Messages;
import dev.simpleuhc.staff.StaffManager;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Locale;

public final class StaffCommand implements CommandExecutor, TabCompleter {

    public static final class SnapshotHolder implements InventoryHolder {
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final List<String> SUBCOMMANDS = List.of("vanish", "alerts", "tp", "inv", "freeze", "chat");

    private final SimpleUHC plugin;
    private final StaffManager staffManager;

    public StaffCommand(SimpleUHC plugin, StaffManager staffManager) {
        this.plugin = plugin;
        this.staffManager = staffManager;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        Messages msg = plugin.messages();
        if (!(sender instanceof Player player)) {
            msg.send(sender, "general.players-only");
            return true;
        }
        if (!player.hasPermission("uhcroyale.staff")) {
            msg.send(player, "general.no-permission");
            return true;
        }

        // Handle /sc or /staffchat directly
        if (command.getName().equalsIgnoreCase("sc")) {
            if (args.length == 0) {
                staffManager.toggleStaffChat(player);
            } else {
                staffManager.sendStaffChat(player, String.join(" ", args));
            }
            return true;
        }

        if (args.length == 0) {
            staffManager.toggleStaffMode(player);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "vanish" -> staffManager.toggleVanish(player);
            case "alerts" -> staffManager.toggleOreAlerts(player);
            case "chat" -> {
                if (args.length < 2) {
                    staffManager.toggleStaffChat(player);
                } else {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 1; i < args.length; i++) {
                        if (i > 1) sb.append(' ');
                        sb.append(args[i]);
                    }
                    staffManager.sendStaffChat(player, sb.toString());
                }
            }
            case "freeze" -> {
                if (args.length < 2) {
                    player.sendMessage(msg.parse("<gray>Usage: /staff freeze <player></gray>"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    player.sendMessage(msg.parse("<red>Player not found.</red>"));
                    return true;
                }
                if (target.getUniqueId().equals(player.getUniqueId()) || target.hasPermission("uhcroyale.staff")) {
                    player.sendMessage(msg.parse("<red>Cannot freeze a staff member.</red>"));
                    return true;
                }
                staffManager.toggleFreeze(player, target);
            }
            case "tp" -> {
                if (args.length < 2) {
                    player.sendMessage(msg.parse("<gray>Usage: /staff tp <player></gray>"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    player.sendMessage(msg.parse("<red>Player not found.</red>"));
                    return true;
                }
                target.getScheduler().run(plugin, t -> {
                    if (!target.isOnline()) {
                        return;
                    }
                    plugin.matchEngine().safeTeleport(player, target.getLocation().clone(), false);
                }, null);
            }
            case "inv" -> {
                if (args.length < 2) {
                    player.sendMessage(msg.parse("<gray>Usage: /staff inv <player></gray>"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    player.sendMessage(msg.parse("<red>Player not found.</red>"));
                    return true;
                }
                target.getScheduler().run(plugin, t -> {
                    if (!target.isOnline()) {
                        return;
                    }
                    SnapshotHolder holder = new SnapshotHolder();
                    Inventory snapshot = Bukkit.createInventory(holder, 45, msg.parse("<gold>" + target.getName() + "</gold> <gray>(Read-Only)</gray>"));
                    holder.inventory = snapshot;
                    var contents = target.getInventory().getStorageContents();
                    for (int i = 0; i < Math.min(36, contents.length); i++) {
                        if (contents[i] != null) {
                            snapshot.setItem(i, contents[i].clone());
                        }
                    }
                    var armor = target.getInventory().getArmorContents();
                    for (int i = 0; i < Math.min(4, armor.length); i++) {
                        if (armor[i] != null) {
                            snapshot.setItem(36 + i, armor[i].clone());
                        }
                    }
                    var offhand = target.getInventory().getItemInOffHand();
                    if (!offhand.getType().isAir()) {
                        snapshot.setItem(40, offhand.clone());
                    }
                    player.getScheduler().run(plugin, pt -> player.openInventory(snapshot), null);
                }, null);
            }
            default -> player.sendMessage(msg.parse("<gray>Usage: /staff [vanish|alerts|tp <player>|inv <player>|freeze <player>|chat [msg]]</gray>"));
        }
        return true;
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("uhcroyale.staff")) {
            return List.of();
        }
        if (command.getName().equalsIgnoreCase("sc")) {
            return List.of();
        }
        if (args.length == 1) {
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(prefix)).toList();
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("tp") || args[0].equalsIgnoreCase("inv") || args[0].equalsIgnoreCase("freeze"))) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
        }
        return List.of();
    }
}
