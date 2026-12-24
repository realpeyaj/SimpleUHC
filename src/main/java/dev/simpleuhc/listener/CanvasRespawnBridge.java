package dev.simpleuhc.listener;

import io.canvasmc.canvas.event.PlayerPostRespawnAsyncEvent;
import io.canvasmc.canvas.event.PlayerRespawnAsyncEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Isolated Canvas-only respawn listener, loaded only when Canvas async respawn events exist.
 * Standard Paper/Purpur servers never load this class and use Bukkit's PlayerRespawnEvent instead.
 */
public final class CanvasRespawnBridge implements Listener {

    private final MatchListener matchListener;

    public CanvasRespawnBridge(MatchListener matchListener) {
        this.matchListener = matchListener;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerRespawnAsync(PlayerRespawnAsyncEvent event) {
        matchListener.handleRespawn(event.getPlayer(), event::setRespawnLocation);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerPostRespawnAsync(PlayerPostRespawnAsyncEvent event) {
        matchListener.handlePostRespawn(event.getPlayer());
    }
}
