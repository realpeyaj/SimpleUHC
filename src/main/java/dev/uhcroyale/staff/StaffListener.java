package dev.uhcroyale.staff;

import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.match.MatchEngine;
import org.bukkit.block.Block;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.Locale;
import java.util.Set;

public final class StaffListener implements Listener {

    private static final Set<String> FROZEN_ALLOWED_COMMANDS = Set.of("msg", "tell", "w", "r", "reply");

    private final UHCRoyale plugin;
    private final MatchEngine matchEngine;
    private final StaffManager staffManager;

    public StaffListener(UHCRoyale plugin, MatchEngine matchEngine, StaffManager staffManager) {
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
    public void onFrozenJump(PlayerJumpEvent event) {
        if (staffManager.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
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
        Player attacker = resolveAttacker(event);
        if (attacker != null && staffManager.isFrozen(attacker.getUniqueId())) {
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
    public void onFrozenConsume(PlayerItemConsumeEvent event) {
        if (staffManager.isFrozen(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player p && staffManager.isFrozen(p.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenInventoryDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player p && staffManager.isFrozen(p.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenTeleport(PlayerTeleportEvent event) {
        if (!staffManager.isFrozen(event.getPlayer().getUniqueId())) {
            return;
        }
        var cause = event.getCause();
        if (cause == PlayerTeleportEvent.TeleportCause.ENDER_PEARL
            || cause == PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (!staffManager.isFrozen(player.getUniqueId())) {
            return;
        }
        String raw = event.getMessage().trim();
        if (!raw.startsWith("/")) {
            return;
        }
        int space = raw.indexOf(' ');
        String first = (space > 0 ? raw.substring(1, space) : raw.substring(1)).toLowerCase(Locale.ROOT);
        int colon = first.indexOf(':');
        String base = colon >= 0 ? first.substring(colon + 1) : first;
        if (!FROZEN_ALLOWED_COMMANDS.contains(base)) {
            event.setCancelled(true);
            player.sendMessage(plugin.messages().parse(
                "<dark_red><bold>UHC ROYALE</bold></dark_red> <dark_gray>│</dark_gray> <red>You cannot run commands while frozen.</red>"
            ));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onFrozenProjectile(ProjectileLaunchEvent event) {
        if (event.getEntity().getShooter() instanceof Player p && staffManager.isFrozen(p.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    private static Player resolveAttacker(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player p) {
            return p;
        }
        if (event.getDamager() instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            return p;
        }
        if (event.getDamager() instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) {
            return p;
        }
        if (event.getDamager() instanceof AreaEffectCloud cloud && cloud.getSource() instanceof Player p) {
            return p;
        }
        return null;
    }
}
