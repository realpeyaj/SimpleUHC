package dev.simpleuhc.world;

import org.bukkit.Bukkit;
import org.bukkit.World;

import java.lang.reflect.Method;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Runtime bridge for Canvas's Server#unloadWorldAsync so the plugin compiles cleanly against
 * Paper 1.21.11 (Java 21 bytecode) while using async world unloading on Haybale / Canvas 26.x.
 */
final class CanvasWorldUnloader {

    private static final Method UNLOAD_ASYNC;
    private static final Method IS_SUCCESS;

    static {
        Method unload = null;
        Method success = null;
        try {
            Class<?> resultClass = Class.forName("io.canvasmc.canvas.WorldUnloadResult");
            unload = Bukkit.getServer().getClass().getMethod("unloadWorldAsync", World.class, boolean.class, Consumer.class);
            success = resultClass.getMethod("isSuccess");
        } catch (ReflectiveOperationException | NullPointerException ignored) {
            unload = null;
            success = null;
        }
        UNLOAD_ASYNC = unload;
        IS_SUCCESS = success;
    }

    private CanvasWorldUnloader() {
    }

    static boolean isSupported() {
        return UNLOAD_ASYNC != null && IS_SUCCESS != null;
    }

    static void unloadAsync(World world, BiConsumer<Boolean, String> callback) {
        if (!isSupported()) {
            callback.accept(false, "UNSUPPORTED");
            return;
        }
        Consumer<Object> resultConsumer = result -> {
            try {
                boolean ok = Boolean.TRUE.equals(IS_SUCCESS.invoke(result));
                if (ok) {
                    callback.accept(true, null);
                    return;
                }
                String name = String.valueOf(result);
                boolean retryable = "FAIL_PLAYERS_PRESENT".equals(name) || "FAIL_PLAYERS_JOINING".equals(name);
                callback.accept(false, retryable ? "RETRY:" + name : name);
            } catch (ReflectiveOperationException e) {
                callback.accept(false, e.getMessage());
            }
        };
        try {
            UNLOAD_ASYNC.invoke(Bukkit.getServer(), world, false, resultConsumer);
        } catch (ReflectiveOperationException e) {
            callback.accept(false, e.getMessage());
        }
    }
}
