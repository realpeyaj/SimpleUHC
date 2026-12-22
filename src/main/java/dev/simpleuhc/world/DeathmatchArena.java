package dev.simpleuhc.world;

import dev.simpleuhc.config.PluginConfig;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Item;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Vehicle;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * Tracks original BlockData for player-made changes inside a custom Deathmatch arena
 * and restores it pixel-perfectly after matches or server crashes without restarts.
 */
public final class DeathmatchArena {

    public record BlockPos(int x, int y, int z) {
        public static BlockPos of(Block block) {
            return new BlockPos(block.getX(), block.getY(), block.getZ());
        }
    }

    private final JavaPlugin plugin;
    private final Map<BlockPos, BlockData> originalBlocks = new ConcurrentHashMap<>();
    private final Set<BlockPos> playerPlaced = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean recoveryDirty = new AtomicBoolean(false);
    private volatile Location customCenter;
    private volatile UUID cachedArenaWorldUid;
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
        World w = location.getWorld();
        if (w != null && plugin.isEnabled()) {
            Bukkit.getGlobalRegionScheduler().run(plugin, t -> w.setGameRule(GameRules.LOCATOR_BAR, false));
        }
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
        UUID uid = (center != null && center.getWorld() != null) ? center.getWorld().getUID() : null;
        cachedArenaWorldUid = uid;
        arenaWorldResolved = true;
        return uid != null && world.getUID().equals(uid);
    }

    /**
     * Records a block's original BlockData before modification (first write wins).
     */
    public void recordOriginal(Block block, BlockData originalData, boolean allowPlayerBreak) {
        BlockPos pos = BlockPos.of(block);
        if (originalBlocks.putIfAbsent(pos, originalData.clone()) == null) {
            recoveryDirty.set(true);
        }
        if (allowPlayerBreak) {
            playerPlaced.add(pos);
        }
    }

    public void recordBucketEmpty(Block target, Block clicked) {
        recordOriginal(target, target.getBlockData(), true);
        if (clicked != null && !clicked.equals(target) && clicked.getBlockData() instanceof Waterlogged) {
            // Preserve dry state of original slabs/stairs/fences without allowing players to break them
            recordOriginal(clicked, clicked.getBlockData(), false);
        }
    }

    public boolean isPlayerPlaced(Block block) {
        return playerPlaced.contains(BlockPos.of(block));
    }

    public void removePlaced(Block block) {
        playerPlaced.remove(BlockPos.of(block));
    }

    /**
     * Generates randomized spaced scatter points within spawnRadius around center, facing inward.
     */
    public static List<Location> scatterSpawns(Location center, int count, double spawnRadius, double minDistance, java.util.Random random) {
        List<Location> spawns = new ArrayList<>(count);
        if (count <= 0 || center == null || center.getWorld() == null) {
            return spawns;
        }
        double radius = Math.max(6.0, spawnRadius);
        List<ScatterPlanner.Point2D> offsets = ScatterPlanner.generatePoints(
            count,
            radius * 2.0,
            2,
            Math.max(4, (int) Math.round(minDistance)),
            random
        );
        for (ScatterPlanner.Point2D pt : offsets) {
            double x = center.getX() + pt.x();
            double z = center.getZ() + pt.z();
            float yaw = (float) Math.toDegrees(Math.atan2(center.getZ() - z, center.getX() - x)) - 90.0f;
            spawns.add(new Location(center.getWorld(), x, center.getY(), z, yaw, 0.0f));
        }
        return spawns;
    }

    /**
     * Resolves a safe standing Y inside the chunk's region, supporting uneven open-sky terrain
     * (e.g. hills/valleys around Y=101) as well as enclosed/roofed arenas.
     */
    public CompletableFuture<Location> resolveArenaSpawn(Location raw, Location fallbackCenter) {
        CompletableFuture<Location> future = new CompletableFuture<>();
        World world = raw.getWorld();
        if (world == null || !plugin.isEnabled()) {
            future.complete(raw);
            return future;
        }
        int bx = raw.getBlockX();
        int bz = raw.getBlockZ();
        int centerY = fallbackCenter != null ? fallbackCenter.getBlockY() : raw.getBlockY();
        world.getChunkAtAsync(bx >> 4, bz >> 4, true).whenComplete((chunk, err) -> {
            if (err != null || !plugin.isEnabled()) {
                future.complete(raw);
                return;
            }
            Bukkit.getRegionScheduler().run(plugin, world, bx >> 4, bz >> 4, task -> {
                int highest = world.getHighestBlockYAt(bx, bz);
                int y;
                if (highest > world.getMinHeight() + 1 && Math.abs(highest - centerY) <= 32) {
                    int surfaceY = highest;
                    while (surfaceY > world.getMinHeight() + 1) {
                        Material mat = world.getBlockAt(bx, surfaceY, bz).getType();
                        if (mat.isAir() || Tag.LEAVES.isTagged(mat) || mat == Material.VINE) {
                            surfaceY--;
                        } else {
                            break;
                        }
                    }
                    Material surface = world.getBlockAt(bx, surfaceY, bz).getType();
                    if (surface == Material.LAVA || surface == Material.MAGMA_BLOCK || surface == Material.CACTUS || surface.isAir()) {
                        future.complete(fallbackCenter != null ? fallbackCenter.clone() : raw);
                        return;
                    }
                    y = surfaceY + 1;
                } else {
                    y = centerY;
                    for (int up = 0; up < 24; up++) {
                        if (world.getBlockAt(bx, y, bz).isPassable() && world.getBlockAt(bx, y + 1, bz).isPassable()) {
                            break;
                        }
                        y++;
                    }
                    for (int down = 0; down < 24 && y > world.getMinHeight() + 1; down++) {
                        if (!world.getBlockAt(bx, y - 1, bz).isPassable()) {
                            break;
                        }
                        y--;
                    }
                }
                future.complete(new Location(world, bx + 0.5, y, bz + 0.5, raw.getYaw(), 0.0f));
            });
        });
        return future;
    }

    /**
     * Configures the custom arena's border at initialDiameter; call {@link #startBorderShrink}
     * once any pre-fight freeze finishes.
     */
    public void configureBorderForDeathmatch(Location center, PluginConfig config, boolean startShrinkNow) {
        World world = center.getWorld();
        if (world == null) {
            return;
        }
        // Enforce UHC gamerules on the custom Deathmatch world (disables XP-bar player locator, natural regen, random mobs)
        world.setGameRule(GameRules.LOCATOR_BAR, false);
        world.setGameRule(GameRules.NATURAL_HEALTH_REGENERATION, config.rules().naturalRegeneration());
        world.setGameRule(GameRules.IMMEDIATE_RESPAWN, true);
        world.setGameRule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
        world.setGameRule(GameRules.SPAWN_MOBS, false);
        world.setGameRule(GameRules.SPECTATORS_GENERATE_CHUNKS, false);
        if (config.worlds().alwaysDay()) {
            world.setTime(config.worlds().fixedTime());
            world.setGameRule(GameRules.ADVANCE_TIME, false);
        }
        if (config.worlds().alwaysClearWeather()) {
            world.setStorm(false);
            world.setThundering(false);
            world.setWeatherDuration(0);
            world.setGameRule(GameRules.ADVANCE_WEATHER, false);
        }

        WorldBorder border = world.getWorldBorder();
        border.reset();
        border.setCenter(center.getX(), center.getZ());
        border.setSize(config.deathmatch().initialDiameter());
        border.setDamageBuffer(config.border().damageBuffer());
        border.setDamageAmount(config.border().damageAmount());
        border.setWarningDistance(config.border().warningDistance());
        border.setWarningTimeTicks(config.border().warningTime() * 20);
        if (startShrinkNow && config.deathmatch().shrinkDurationSeconds() > 0) {
            border.changeSize(
                config.deathmatch().finalDiameter(),
                config.deathmatch().shrinkDurationSeconds() * 20L
            );
        }
    }

    public void startBorderShrink(Location center, PluginConfig config) {
        if (center == null || center.getWorld() == null || config.deathmatch().shrinkDurationSeconds() <= 0) {
            return;
        }
        center.getWorld().getWorldBorder().changeSize(
            config.deathmatch().finalDiameter(),
            config.deathmatch().shrinkDurationSeconds() * 20L
        );
    }

    /**
     * Restores all modified blocks to their exact original BlockData, clears stray arena entities,
     * deletes the crash-recovery journal, and resets the arena world border.
     */
    public void restoreArena(PluginConfig config) {
        Location center = getArenaCenter(config);
        Map<BlockPos, BlockData> snapshot = new HashMap<>(originalBlocks);
        originalBlocks.clear();
        playerPlaced.clear();
        recoveryDirty.set(false);

        if (!plugin.isEnabled()) {
            return;
        }
        Bukkit.getAsyncScheduler().runNow(plugin, task -> deleteRecoveryFileQuietly());

        if (center == null || center.getWorld() == null) {
            return;
        }
        World world = center.getWorld();
        restoreBlocksAndEntities(world, center, snapshot, config);

        Bukkit.getGlobalRegionScheduler().run(plugin, task -> {
            WorldBorder border = world.getWorldBorder();
            border.setCenter(center.getX(), center.getZ());
            border.setSize(config.deathmatch().initialDiameter());
        });
    }

    /**
     * Flushes dirty block snapshots asynchronously during Deathmatch so even an unclean crash
     * can restore the arena on the next startup.
     */
    public void flushRecoveryAsync(PluginConfig config) {
        if (!plugin.isEnabled() || originalBlocks.isEmpty() || !recoveryDirty.compareAndSet(true, false)) {
            return;
        }
        Location center = getArenaCenter(config);
        if (center == null || center.getWorld() == null) {
            return;
        }
        String worldName = center.getWorld().getName();
        Map<BlockPos, BlockData> snapshot = new HashMap<>(originalBlocks);
        Bukkit.getAsyncScheduler().runNow(plugin, task -> writeRecoveryFile(worldName, snapshot));
    }

    /**
     * Synchronous flush safe to call from {@code onDisable()} when the server stops mid-Deathmatch.
     */
    public void flushRecoverySync(PluginConfig config) {
        if (originalBlocks.isEmpty()) {
            return;
        }
        Location center = getArenaCenter(config);
        if (center == null || center.getWorld() == null) {
            return;
        }
        writeRecoveryFile(center.getWorld().getName(), new HashMap<>(originalBlocks));
    }

    /**
     * Restores any dirty Deathmatch blocks persisted before a previous server stop or crash.
     */
    public void recoverFromCrashIfNeeded(PluginConfig config) {
        Path file = recoveryFile();
        if (!Files.exists(file) || !plugin.isEnabled()) {
            return;
        }
        Bukkit.getAsyncScheduler().runNow(plugin, task -> {
            try {
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                if (lines.isEmpty()) {
                    deleteRecoveryFileQuietly();
                    return;
                }
                String worldName = lines.getFirst().trim();
                World world = resolveWorld(worldName);
                if (world == null) {
                    plugin.getLogger().warning("Arena crash-recovery skipped: world '" + worldName + "' is not loaded.");
                    return;
                }
                Map<BlockPos, BlockData> toRestore = new HashMap<>();
                for (int i = 1; i < lines.size(); i++) {
                    String[] parts = lines.get(i).split(" ", 4);
                    if (parts.length < 4) {
                        continue;
                    }
                    try {
                        int x = Integer.parseInt(parts[0]);
                        int y = Integer.parseInt(parts[1]);
                        int z = Integer.parseInt(parts[2]);
                        BlockData data = Bukkit.createBlockData(parts[3]);
                        toRestore.put(new BlockPos(x, y, z), data);
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                Location center = getArenaCenter(config);
                if (center == null || !world.getUID().equals(center.getWorld().getUID())) {
                    center = world.getSpawnLocation();
                }
                if (!toRestore.isEmpty()) {
                    plugin.getLogger().info("Restoring " + toRestore.size() + " Deathmatch arena block(s) from previous session...");
                    restoreBlocksAndEntities(world, center, toRestore, config);
                }
                deleteRecoveryFileQuietly();
            } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Failed to read Deathmatch arena recovery file", e);
            }
        });
    }

    public void clearTracking() {
        originalBlocks.clear();
        playerPlaced.clear();
        recoveryDirty.set(false);
    }

    private void restoreBlocksAndEntities(
        World world,
        Location center,
        Map<BlockPos, BlockData> blocks,
        PluginConfig config
    ) {
        // Group restorations by chunk so each chunk schedules only one region task
        Map<Long, List<Map.Entry<BlockPos, BlockData>>> byChunk = new HashMap<>();
        for (var entry : blocks.entrySet()) {
            BlockPos pos = entry.getKey();
            long chunkKey = (((long) (pos.x() >> 4)) << 32) ^ ((pos.z() >> 4) & 0xFFFFFFFFL);
            byChunk.computeIfAbsent(chunkKey, k -> new ArrayList<>()).add(entry);
        }
        for (var chunkEntry : byChunk.entrySet()) {
            long key = chunkEntry.getKey();
            int cx = (int) (key >> 32);
            int cz = (int) key;
            List<Map.Entry<BlockPos, BlockData>> list = chunkEntry.getValue();
            Bukkit.getRegionScheduler().run(plugin, world, cx, cz, task -> {
                for (var entry : list) {
                    BlockPos pos = entry.getKey();
                    world.getBlockAt(pos.x(), pos.y(), pos.z()).setBlockData(entry.getValue(), false);
                }
            });
        }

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
                        if (isTransientArenaEntity(entity)) {
                            entity.remove();
                        }
                    }
                });
            }
        }
    }

    private static boolean isTransientArenaEntity(Entity entity) {
        return entity instanceof Item
            || entity instanceof Projectile
            || entity instanceof ExperienceOrb
            || entity instanceof TNTPrimed
            || entity instanceof FallingBlock
            || entity instanceof Vehicle
            || entity instanceof Mob;
    }

    private Path recoveryFile() {
        return plugin.getDataFolder().toPath().resolve("arena-restore.dat");
    }

    private void writeRecoveryFile(String worldName, Map<BlockPos, BlockData> snapshot) {
        Path file = recoveryFile();
        Path tmp = file.resolveSibling("arena-restore.dat.tmp");
        try {
            Files.createDirectories(file.getParent());
            StringBuilder sb = new StringBuilder(snapshot.size() * 48 + 32);
            sb.append(worldName).append('\n');
            for (var entry : snapshot.entrySet()) {
                BlockPos p = entry.getKey();
                sb.append(p.x()).append(' ').append(p.y()).append(' ').append(p.z()).append(' ')
                    .append(entry.getValue().getAsString()).append('\n');
            }
            Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to write Deathmatch arena recovery file", e);
        }
    }

    private void deleteRecoveryFileQuietly() {
        try {
            Files.deleteIfExists(recoveryFile());
        } catch (IOException ignored) {
        }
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
