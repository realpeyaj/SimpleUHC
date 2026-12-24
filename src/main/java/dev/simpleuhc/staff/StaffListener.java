package dev.simpleuhc.staff;

import dev.simpleuhc.SimpleUHC;
import dev.simpleuhc.match.MatchEngine;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;

public final class StaffListener implements Listener {

    private final SimpleUHC plugin;
    private final MatchEngine matchEngine;
    private final StaffManager staffManager;

    public StaffListener(SimpleUHC plugin, MatchEngine matchEngine, StaffManager staffManager) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.staffManager = staffManager;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOreMine(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (!matchEngine.isMatchWorld(block.getWorld())) {
            return;
        }
        if (!plugin.pluginConfig().staff().oreAlertMaterials().contains(block.getType())) {
            return;
        }
        staffManager.notifyOreMined(event.getPlayer(), block.getType(), block.getY());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenMove(PlayerMoveEvent event) {
        if (!staffManager.isFrozen(event.getPlayer().getUniqueId())) {
            return;
        }
        var from = event.getFrom();
        var to = event.getTo();
        if (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ()) {
            event.setTo(from.setDirection(to.getDirection()));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player p && staffManager.isFrozen(p.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenAttack(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player p && staffManager.isFrozen(p.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenBreak(BlockBreakEvent event) {
        if (staffManager.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenPlace(BlockPlaceEvent event) {
        if (staffManager.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenDrop(PlayerDropItemEvent event) {
        if (staffManager.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenInteract(PlayerInteractEvent event) {
        if (staffManager.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenProjectile(ProjectileLaunchEvent event) {
        if (event.getEntity().getShooter() instanceof Player p && staffManager.isFrozen(p.getUniqueId())) {
            event.setCancelled(true);
        }
    }
}
