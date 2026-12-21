package dev.simpleuhc.staff;

import dev.simpleuhc.SimpleUHC;
import dev.simpleuhc.match.MatchEngine;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;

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
        String prettyName = block.getType().name().toLowerCase().replace('_', ' ');
        staffManager.notifyOreMined(event.getPlayer(), prettyName, block.getY());
    }
}
