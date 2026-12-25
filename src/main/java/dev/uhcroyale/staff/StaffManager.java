package dev.uhcroyale.staff;

import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.ui.SoundEffects;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class StaffManager {

    private final UHCRoyale plugin;
    private final Set<UUID> staffMode = ConcurrentHashMap.newKeySet();
    private final Set<UUID> vanished = ConcurrentHashMap.newKeySet();
    private final Set<UUID> oreAlertsDisabled = ConcurrentHashMap.newKeySet();
    private final Set<UUID> staffChatToggled = ConcurrentHashMap.newKeySet();
    private final Set<UUID> frozenPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> lastOreAlertMillis = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Integer>> matchOreCounts = new ConcurrentHashMap<>();

    public StaffManager(UHCRoyale plugin) {
        this.plugin = plugin;
    }

    public boolean isInStaffMode(UUID uuid) {
        return staffMode.contains(uuid);
    }

    public boolean isVanished(UUID uuid) {
        return vanished.contains(uuid);
    }

    public int vanishedCount() {
        return vanished.size();
    }

    public boolean isStaffChatEnabled(UUID uuid) {
        return staffChatToggled.contains(uuid);
    }

    public boolean isFrozen(UUID uuid) {
        return frozenPlayers.contains(uuid);
    }

    public boolean toggleStaffMode(Player player) {
        UUID id = player.getUniqueId();
        if (staffMode.remove(id)) {
            setVanished(player, false);
            plugin.matchEngine().sendToLobby(player);
            plugin.messages().send(player, "staff.mode-disabled");
            return false;
        }
        if (plugin.matchEngine().isAlive(id)) {
            player.sendMessage(plugin.messages().parse(
                "<dark_red><bold>UHC ROYALE</bold></dark_red> <dark_gray>│</dark_gray> <red>Leave or forfeit the match before entering staff mode.</red>"
            ));
            return false;
        }
        staffMode.add(id);
        plugin.matchEngine().removeFromQueueQuietly(id);
        setVanished(player, true);
        player.getScheduler().run(plugin, task -> {
            player.setGameMode(GameMode.SPECTATOR);
            player.getInventory().clear();
            plugin.matchEngine().applySpectatorNightVision(player);
        }, null);

        // If a match is live, warp staff straight into the active arena/world
        if (plugin.matchEngine().phase().isActiveMatch()) {
            Location center = plugin.matchEngine().activeBorderCenter();
            if (center != null && center.getWorld() != null
                && !player.getWorld().getUID().equals(center.getWorld().getUID())) {
                Location target = center.clone().add(0.0, 14.0, 0.0);
                if (!plugin.matchEngine().isCustomDeathmatchActive()) {
                    target.setY(100.0);
                }
                plugin.matchEngine().safeTeleport(player, target, false);
            }
        }
        plugin.messages().send(player, "staff.mode-enabled");
        return true;
    }

    public boolean toggleVanish(Player player) {
        boolean next = !vanished.contains(player.getUniqueId());
        setVanished(player, next);
        plugin.messages().send(player, "staff.vanish-toggled", Map.of("state", next ? "ON" : "OFF"));
        return next;
    }

    public void setVanished(Player target, boolean hide) {
        UUID id = target.getUniqueId();
        if (hide) {
            vanished.add(id);
        } else {
            vanished.remove(id);
        }
        if (!plugin.isEnabled()) {
            return;
        }
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer.getUniqueId().equals(id) || viewer.hasPermission("uhcroyale.staff")) {
                continue;
            }
            viewer.getScheduler().run(plugin, task -> {
                if (!target.isOnline()) {
                    return;
                }
                if (hide) {
                    if (viewer.canSee(target)) {
                        viewer.hidePlayer(plugin, target);
                    }
                } else if (!viewer.canSee(target)) {
                    viewer.showPlayer(plugin, target);
                }
            }, null);
        }
    }

    public void applyVanishToViewer(Player viewer) {
        if (vanished.isEmpty() || viewer.hasPermission("uhcroyale.staff") || !plugin.isEnabled()) {
            return;
        }
        viewer.getScheduler().run(plugin, task -> {
            for (UUID hiddenId : vanished) {
                Player hidden = Bukkit.getPlayer(hiddenId);
                if (hidden != null && hidden.isOnline() && viewer.canSee(hidden)) {
                    viewer.hidePlayer(plugin, hidden);
                }
            }
        }, null);
    }

    public boolean toggleOreAlerts(Player player) {
        UUID id = player.getUniqueId();
        boolean enabled;
        if (oreAlertsDisabled.remove(id)) {
            enabled = true;
        } else {
            oreAlertsDisabled.add(id);
            enabled = false;
        }
        plugin.messages().send(player, "staff.alerts-toggled", Map.of("state", enabled ? "ON" : "OFF"));
        return enabled;
    }

    public boolean toggleStaffChat(Player player) {
        UUID id = player.getUniqueId();
        boolean enabled;
        if (staffChatToggled.remove(id)) {
            enabled = false;
        } else {
            staffChatToggled.add(id);
            enabled = true;
        }
        plugin.messages().send(player, "staff.chat-toggled", Map.of("state", enabled ? "ON" : "OFF"));
        return enabled;
    }

    public void sendStaffChat(Player sender, String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        Component formatted = plugin.messages().parse(
            "<dark_gray>[</dark_gray><red>Staff</red><dark_gray>]</dark_gray> <white>"
                + sender.getName() + "</white><dark_gray>:</dark_gray> <aqua>" + escapeMiniMessage(message) + "</aqua>"
        );
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.hasPermission("uhcroyale.staff")) {
                online.sendMessage(formatted);
            }
        }
        Bukkit.getConsoleSender().sendMessage(formatted);
    }

    public boolean toggleFreeze(Player staff, Player target) {
        UUID targetId = target.getUniqueId();
        if (frozenPlayers.remove(targetId)) {
            target.getScheduler().run(plugin, t -> {
                target.clearTitle();
                target.sendMessage(plugin.messages().parse(
                    "<dark_red><bold>UHC ROYALE</bold></dark_red> <dark_gray>│</dark_gray> <green>You have been unfrozen.</green>"
                ));
            }, null);
            broadcastStaff("<green>" + staff.getName() + "</green> <gray>unfroze</gray> <white>" + target.getName() + "</white><gray>.</gray>");
            return false;
        }
        frozenPlayers.add(targetId);
        target.getScheduler().run(plugin, t -> {
            target.showTitle(Title.title(
                plugin.messages().parse("<red><bold>FROZEN</bold></red>"),
                plugin.messages().parse("<gray>Do not log out — check chat</gray>"),
                Title.Times.times(Duration.ofMillis(150), Duration.ofSeconds(10), Duration.ofMillis(400))
            ));
            target.sendMessage(plugin.messages().parse(
                "<dark_red><bold>UHC ROYALE</bold></dark_red> <dark_gray>│</dark_gray> <red><bold>You have been frozen by staff.</bold></red> <gray>Do not log out.</gray>"
            ));
            plugin.sounds().play(target, SoundEffects.Cue.ELIMINATION);
        }, null);
        broadcastStaff("<red>" + staff.getName() + "</red> <gray>froze</gray> <white>" + target.getName() + "</white><gray>.</gray>");
        return true;
    }

    public void notifyOreMined(Player miner, Material oreMaterial, int y) {
        var staffCfg = plugin.pluginConfig().staff();
        if (!staffCfg.oreAlertsEnabled()) {
            return;
        }
        String oreGroup = normalizeOreGroup(oreMaterial);
        int total = matchOreCounts
            .computeIfAbsent(miner.getUniqueId(), k -> new ConcurrentHashMap<>())
            .merge(oreGroup, 1, Integer::sum);

        long now = System.currentTimeMillis();
        long cooldownMs = staffCfg.oreAlertCooldownSeconds() * 1000L;
        Long previous = lastOreAlertMillis.get(miner.getUniqueId());
        if (previous != null && (now - previous) < cooldownMs) {
            return;
        }
        lastOreAlertMillis.put(miner.getUniqueId(), now);

        Component base = plugin.messages().parse(
            "<dark_gray>[</dark_gray><aqua>Ore</aqua><dark_gray>]</dark_gray> <white>" + miner.getName()
                + "</white> <gray>mined</gray> <gold>" + oreGroup + "</gold> <dark_gray>(</dark_gray><gray>Y:" + y
                + " · " + total + " total</gray><dark_gray>)</dark_gray> <aqua>[TP]</aqua>"
        ).clickEvent(ClickEvent.runCommand("/staff tp " + miner.getName()))
            .hoverEvent(HoverEvent.showText(plugin.messages().parse("<gray>Click to teleport to</gray> <white>" + miner.getName() + "</white>")));

        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.hasPermission("uhcroyale.staff") && !oreAlertsDisabled.contains(online.getUniqueId())) {
                online.sendMessage(base);
            }
        }
    }

    public void resetMatchCounters() {
        matchOreCounts.clear();
        lastOreAlertMillis.clear();
        if (!frozenPlayers.isEmpty()) {
            var remaining = java.util.List.copyOf(frozenPlayers);
            frozenPlayers.clear();
            for (UUID frozenId : remaining) {
                Player target = Bukkit.getPlayer(frozenId);
                if (target != null && target.isOnline()) {
                    target.getScheduler().run(plugin, t -> {
                        target.clearTitle();
                        target.sendMessage(plugin.messages().parse(
                            "<dark_red><bold>UHC ROYALE</bold></dark_red> <dark_gray>│</dark_gray> <green>You have been unfrozen (match ended).</green>"
                        ));
                    }, null);
                    broadcastStaff("<yellow>Auto-unfroze</yellow> <white>" + target.getName() + "</white> <gray>(match ended).</gray>");
                }
            }
        }
    }

    public void handleQuit(Player player) {
        UUID uuid = player.getUniqueId();
        staffMode.remove(uuid);
        vanished.remove(uuid);
        staffChatToggled.remove(uuid);
        lastOreAlertMillis.remove(uuid);
        if (frozenPlayers.remove(uuid)) {
            broadcastStaff("<red><bold>ALERT:</bold></red> <white>" + player.getName() + "</white> <red>logged out while FROZEN!</red>");
        }
    }

    private void broadcastStaff(String miniMessage) {
        Component comp = plugin.messages().parse("<dark_gray>[</dark_gray><red>Staff</red><dark_gray>]</dark_gray> " + miniMessage);
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.hasPermission("uhcroyale.staff")) {
                online.sendMessage(comp);
            }
        }
        Bukkit.getConsoleSender().sendMessage(comp);
    }

    private static String normalizeOreGroup(Material mat) {
        return switch (mat) {
            case DIAMOND_ORE, DEEPSLATE_DIAMOND_ORE -> "diamond ore";
            case GOLD_ORE, DEEPSLATE_GOLD_ORE -> "gold ore";
            case IRON_ORE, DEEPSLATE_IRON_ORE -> "iron ore";
            case EMERALD_ORE, DEEPSLATE_EMERALD_ORE -> "emerald ore";
            case ANCIENT_DEBRIS -> "ancient debris";
            default -> mat.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        };
    }

    private static String escapeMiniMessage(String raw) {
        return raw.replace("\\", "\\\\").replace("<", "\\<");
    }
}
