package dev.simpleuhc.world;

import dev.simpleuhc.config.PluginConfig;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Tracks player-made changes inside a custom Deathmatch arena and restores it
 * cleanly without server restarts or modifying original map blocks.
 */
public final class DeathmatchArena {

    public record BlockPos(int x, int y, int z) {
        public static BlockPos of(Block block) {
            return new BlockPos(block.getX(), block.getY(), block.getZ());
        }
    }

    private final JavaPlugin plugin;
    private final Set<BlockPos> placedBlocks = ConcurrentHashMap.newKeySet();
    private volatile Location customCenter;
    private volatile java.util.UUID cachedArenaWorldUid;
    private volatile boolean arenaWorldResolved;

    public DeathmatchArena(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public Location getArenaCenter(PluginConfig config) {
        if (customCenter != null && customCenter.getWorld() != null) {
            return customCenter.clone();
        }
        var cfg = plugin.getConfig();
        if (cfg.isConfigurationSection("deathmatch.center")) {
            String worldName = cfg.getString("deathmatch.center.world", config.deathmatch().world());
            World w = resolveWorld(worldName);
            if (w != null) {
                Location saved = new Location(
                    w,
                    cfg.getDouble("deathmatch.center.x"),
                    cfg.getDouble("deathmatch.center.y"),
                    cfg.getDouble("deathmatch.center.z"),
                    (float) cfg.getDouble("deathmatch.center.yaw"),
                    (float) cfg.getDouble("deathmatch.center.pitch")
                );
                customCenter = saved;
                return saved.clone();
            }
        }
        if (!config.deathmatch().world().isBlank()) {
            World w = resolveWorld(config.deathmatch().world());
            if (w != null) {
                return w.getSpawnLocation().clone().add(0.5, 0.0, 0.5);
            }
        }
        return null;
    }

    public void setArenaCenter(Location location) {
        this.customCenter = location.clone();
        this.cachedArenaWorldUid = location.getWorld().getUID();
        this.arenaWorldResolved = true;
        var cfg = plugin.getConfig();
        cfg.set("deathmatch.mode", "WORLD");
        cfg.set("deathmatch.world", location.getWorld().getName());
        cfg.set("deathmatch.center.world", location.getWorld().getName());
        cfg.set("deathmatch.center.x", location.getX());
        cfg.set("deathmatch.center.y", location.getY());
        cfg.set("deathmatch.center.z", location.getZ());
        cfg.set("deathmatch.center.yaw", location.getYaw());
        cfg.set("deathmatch.center.pitch", location.getPitch());
        plugin.saveConfig();
    }

    public void invalidateCache() {
        this.customCenter = null;
        this.cachedArenaWorldUid = null;
        this.arenaWorldResolved = false;
    }

    public boolean isCustomArenaConfigured(PluginConfig config) {
        return "WORLD".equalsIgnoreCase(config.deathmatch().mode()) && getArenaCenter(config) != null;
    }

    public boolean isArenaWorld(World world, PluginConfig config) {
        if (world == null || !"WORLD".equalsIgnoreCase(config.deathmatch().mode())) {
            return false;
        }
        if (arenaWorldResolved) {
            return cachedArenaWorldUid != null && world.getUID().equals(cachedArenaWorldUid);
        }
        Location center = getArenaCenter(config);
        java.util.UUID uid = (center != null && center.getWorld() != null) ? center.getWorld().getUID() : null;
        cachedArenaWorldUid = uid;
        arenaWorldResolved = true;
        return uid != null && world.getUID().equals(uid);
    }

    public void recordPlaced(Block block) {
        placedBlocks.add(BlockPos.of(block));
    }

    public boolean isPlayerPlaced(Block block) {
        return placedBlocks.contains(BlockPos.of(block));
    }

    public void removePlaced(Block block) {
        placedBlocks.remove(BlockPos.of(block));
    }

    /**
     * Generates evenly spaced ring coordinates around center for Deathmatch teleport.
     */
    public static List<Location> ringSpawns(Location center, int count, double spawnRadius) {
        List<Location> spawns = new ArrayList<>(count);
        if (count <= 0 || center == null || center.getWorld() == null) {
            return spawns;
        }
        double radius = Math.max(4.0, spawnRadius);
        for (int i = 0; i < count; i++) {
            double angle = (2.0 * Math.PI * i) / count;
            double x = center.getX() + Math.cos(angle) * radius;
            double z = center.getZ() + Math.sin(angle) * radius;
            float yaw = (float) Math.toDegrees(Math.atan2(center.getZ() - z, center.getX() - x)) - 90.0f;
            spawns.add(new Location(center.getWorld(), x, center.getY(), z, yaw, 0.0f));
        }
        return spawns;
    }

    /**
     * Adjusts a ring spawn inside its owning region so players never land inside arena terrain
     * or floating over a drop, while staying beneath any arena roof.
     */
    public java.util.concurrent.CompletableFuture<Location> resolveArenaSpawn(Location raw) {
        java.util.concurrent.CompletableFuture<Location> future = new java.util.concurrent.CompletableFuture<>();
        World world = raw.getWorld();
        if (world == null || !plugin.isEnabled()) {
            future.complete(raw);
            return future;
        }
        int bx = raw.getBlockX();
        int bz = raw.getBlockZ();
        world.getChunkAtAsync(bx >> 4, bz >> 4, true).whenComplete((chunk, err) -> {
            if (err != null || !plugin.isEnabled()) {
                future.complete(raw);
                return;
            }
            Bukkit.getRegionScheduler().run(plugin, world, bx >> 4, bz >> 4, task -> {
                int y = raw.getBlockY();
                // Nudge up if obstructed (capped at +10 so roofed arenas stay indoors)
                for (int up = 0; up < 10; up++) {
                    if (world.getBlockAt(bx, y, bz).isPassable() && world.getBlockAt(bx, y + 1, bz).isPassable()) {
                        break;
                    }
                    y++;
                }
                // Drop down onto solid floor if spawning in mid-air
                for (int down = 0; down < 10 && y > world.getMinHeight() + 1; down++) {
                    if (!world.getBlockAt(bx, y - 1, bz).isPassable()) {
                        break;
                    }
                    y--;
                }
                future.complete(new Location(world, raw.getX(), y, raw.getZ(), raw.getYaw(), 0.0f));
            });
        });
        return future;
    }

    /**
     * Configures the custom arena's border for Deathmatch and starts its smooth shrink.
     */
    public void configureBorderForDeathmatch(Location center, PluginConfig config) {
        World world = center.getWorld();
        if (world == null) {
            return;
        }
        WorldBorder border = world.getWorldBorder();
        border.reset();
        border.setCenter(center.getX(), center.getZ());
        border.setSize(config.deathmatch().initialDiameter());
        border.setDamageBuffer(config.border().damageBuffer());
        border.setDamageAmount(config.border().damageAmount());
        border.setWarningDistance(config.border().warningDistance());
        border.setWarningTimeTicks(config.border().warningTime() * 20);
        border.changeSize(
            config.deathmatch().finalDiameter(),
            config.deathmatch().shrinkDurationSeconds() * 20L
        );
    }

    /**
     * Restores all tracked player-placed blocks/liquids back to AIR, removes stray arena drops/arrows,
     * and resets the Deathmatch world's border cleanly on region threads.
     */
    public void restoreArena(PluginConfig config) {
        Location center = getArenaCenter(config);
        List<BlockPos> toClear = new ArrayList<>(placedBlocks);
        placedBlocks.clear();

        if (center == null || center.getWorld() == null || !plugin.isEnabled()) {
            return;
        }
        World world = center.getWorld();

        for (BlockPos pos : toClear) {
            int cx = pos.x() >> 4;
            int cz = pos.z() >> 4;
            Bukkit.getRegionScheduler().run(plugin, world, cx, cz, task -> {
                Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
                if (!block.getType().isAir()) {
                    block.setType(Material.AIR, false);
                }
            });
        }

        // Clean stray dropped items, arrows, and XP orbs around the arena center
        int cleanRadiusChunks = Math.max(2, ((int) Math.ceil(config.deathmatch().initialDiameter() / 2.0) >> 4) + 1);
        int centerCx = center.getBlockX() >> 4;
        int centerCz = center.getBlockZ() >> 4;
        for (int cx = centerCx - cleanRadiusChunks; cx <= centerCx + cleanRadiusChunks; cx++) {
            for (int cz = centerCz - cleanRadiusChunks; cz <= centerCz + cleanRadiusChunks; cz++) {
                final int chunkX = cx;
                final int chunkZ = cz;
                Bukkit.getRegionScheduler().run(plugin, world, chunkX, chunkZ, task -> {
                    if (!world.isChunkLoaded(chunkX, chunkZ)) {
                        return;
                    }
                    for (Entity entity : world.getChunkAt(chunkX, chunkZ).getEntities()) {
                        if (entity instanceof Item || entity instanceof Arrow || entity instanceof ExperienceOrb) {
                            entity.remove();
                        }
                    }
                });
            }
        }

        Bukkit.getGlobalRegionScheduler().run(plugin, task -> {
            WorldBorder border = world.getWorldBorder();
            border.setCenter(center.getX(), center.getZ());
            border.setSize(config.deathmatch().initialDiameter());
        });
    }

    public void clearTracking() {
        placedBlocks.clear();
    }

    private static World resolveWorld(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        World w = Bukkit.getWorld(name);
        if (w != null) {
            return w;
        }
        NamespacedKey key = NamespacedKey.fromString(name);
        return key != null ? Bukkit.getWorld(key) : null;
    }
}
