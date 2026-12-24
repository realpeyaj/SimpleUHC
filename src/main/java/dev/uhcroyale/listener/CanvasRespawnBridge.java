package dev.uhcroyale.listener;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;

/**
 * Runtime bridge for Canvas's async respawn events so the plugin compiles cleanly against
 * Paper 1.21.11 (Java 21 bytecode) while natively supporting Haybale / Canvas 26.x.
 */
public final class CanvasRespawnBridge implements Listener {

    private CanvasRespawnBridge() {
    }

    @SuppressWarnings("unchecked")
    public static boolean registerIfPresent(Plugin plugin, MatchListener matchListener) {
        try {
            Class<? extends Event> respawnClass = (Class<? extends Event>)
                Class.forName("io.canvasmc.canvas.event.PlayerRespawnAsyncEvent");
            Class<? extends Event> postRespawnClass = (Class<? extends Event>)
                Class.forName("io.canvasmc.canvas.event.PlayerPostRespawnAsyncEvent");

            Method getPlayerRespawn = respawnClass.getMethod("getPlayer");
            Method setRespawnLoc = respawnClass.getMethod("setRespawnLocation", Location.class);
            Method getPlayerPost = postRespawnClass.getMethod("getPlayer");

            Listener dummy = new CanvasRespawnBridge();
            var pm = Bukkit.getPluginManager();

            pm.registerEvent(respawnClass, dummy, EventPriority.HIGHEST, (l, event) -> {
                if (!respawnClass.isInstance(event)) {
                    return;
                }
                try {
                    Player player = (Player) getPlayerRespawn.invoke(event);
                    matchListener.handleRespawn(player, loc -> {
                        try {
                            setRespawnLoc.invoke(event, loc);
                        } catch (ReflectiveOperationException ignored) {
                        }
                    });
                } catch (ReflectiveOperationException ignored) {
                }
            }, plugin, false);

            pm.registerEvent(postRespawnClass, dummy, EventPriority.MONITOR, (l, event) -> {
                if (!postRespawnClass.isInstance(event)) {
                    return;
                }
                try {
                    Player player = (Player) getPlayerPost.invoke(event);
                    matchListener.handlePostRespawn(player);
                } catch (ReflectiveOperationException ignored) {
                }
            }, plugin, false);

            return true;
        } catch (ClassNotFoundException e) {
            return false;
        } catch (ReflectiveOperationException e) {
            plugin.getLogger().warning("Canvas respawn bridge unavailable: " + e.getMessage());
            return false;
        }
    }
}
