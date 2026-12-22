package dev.simpleuhc.staff;

import dev.simpleuhc.SimpleUHC;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class StaffManager {

    private final SimpleUHC plugin;
    private final Set<UUID> staffMode = ConcurrentHashMap.newKeySet();
    private final Set<UUID> vanished = ConcurrentHashMap.newKeySet();
    private final Set<UUID> oreAlertsDisabled = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> lastOreAlertMillis = new ConcurrentHashMap<>();

    public StaffManager(SimpleUHC plugin) {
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

    public boolean toggleStaffMode(Player player) {
        UUID id = player.getUniqueId();
        if (staffMode.remove(id)) {
            setVanished(player, false);
            plugin.matchEngine().sendToLobby(player);
            plugin.messages().send(player, "staff.mode-disabled");
            return false;
        }
        staffMode.add(id);
        plugin.matchEngine().removeFromQueueQuietly(id);
        setVanished(player, true);
        player.getScheduler().run(plugin, task -> {
            player.setGameMode(GameMode.SPECTATOR);
            player.getInventory().clear();
        }, null);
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
            if (viewer.getUniqueId().equals(id) || viewer.hasPermission("simpleuhc.staff")) {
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
        if (vanished.isEmpty() || viewer.hasPermission("simpleuhc.staff") || !plugin.isEnabled()) {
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

    public void notifyOreMined(Player miner, org.bukkit.Material oreMaterial, int y) {
        var staffCfg = plugin.pluginConfig().staff();
        if (!staffCfg.oreAlertsEnabled()) {
            return;
        }
        long now = System.currentTimeMillis();
        long cooldownMs = staffCfg.oreAlertCooldownSeconds() * 1000L;
        Long previous = lastOreAlertMillis.get(miner.getUniqueId());
        if (previous != null && (now - previous) < cooldownMs) {
            return;
        }
        lastOreAlertMillis.put(miner.getUniqueId(), now);

        String oreName = oreMaterial.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        var message = plugin.messages().prefixed("staff.ore-alert", Map.of(
            "player", miner.getName(),
            "ore", oreName,
            "y", String.valueOf(y)
        ));
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (online.hasPermission("simpleuhc.staff") && !oreAlertsDisabled.contains(online.getUniqueId())) {
                online.sendMessage(message);
            }
        }
    }

    public void handleQuit(UUID uuid) {
        staffMode.remove(uuid);
        vanished.remove(uuid);
        lastOreAlertMillis.remove(uuid);
    }
}
