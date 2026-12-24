package dev.simpleuhc.world;

import io.canvasmc.canvas.WorldUnloadResult;
import org.bukkit.Bukkit;
import org.bukkit.World;

import java.util.function.BiConsumer;

/**
 * Isolated Canvas-only world unload bridge, loaded only when Canvas's unloadWorldAsync exists.
 * Standard Paper/Purpur servers fall back directly to Bukkit.unloadWorld(world, false).
 */
final class CanvasWorldUnloader {

    private CanvasWorldUnloader() {
    }

    static void unloadAsync(World world, BiConsumer<Boolean, String> callback) {
        Bukkit.getServer().unloadWorldAsync(world, false, result -> {
            if (result.isSuccess()) {
                callback.accept(true, null);
                return;
            }
            boolean retryable = result == WorldUnloadResult.FAIL_PLAYERS_PRESENT
                || result == WorldUnloadResult.FAIL_PLAYERS_JOINING;
            callback.accept(false, retryable ? "RETRY:" + result : String.valueOf(result));
        });
    }
}
