package dev.simpleuhc.world;

import dev.simpleuhc.config.PluginConfig;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.HeightMap;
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
        if (customCenter != null && customCenter.getWorld() != null
            && Bukkit.getWorld(customCenter.getWorld().getUID()) != null) {
            return customCenter.clone();
        }
        customCenter = null;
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
        if (arenaWorldResolved && cachedArenaWorldUid != null && Bukkit.getWorld(cachedArenaWorldUid) != null) {
            return world.getUID().equals(cachedArenaWorldUid);
        }
        Location center = getArenaCenter(config);
        UUID uid = (center != null && center.getWorld() != null) ? center.getWorld().getUID() : null;
        if (uid != null) {
            cachedArenaWorldUid = uid;
            arenaWorldResolved = true;
            return world.getUID().equals(uid);
        }
        return false;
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
     * Resolves a safe standing Y inside the chunk's region, rejecting custom trees, leaves, logs,
     * enclosed pockets, and hazards, and retrying alternate in-arena spots before falling back to center.
     */
    public CompletableFuture<Location> resolveArenaSpawn(Location raw, Location fallbackCenter) {
        double inferredRadius = (fallbackCenter != null && raw != null && raw.getWorld() == fallbackCenter.getWorld())
            ? Math.max(16.0, Math.hypot(raw.getX() - fallbackCenter.getX(), raw.getZ() - fallbackCenter.getZ()))
            : 24.0;
        return resolveArenaSpawn(raw, fallbackCenter, inferredRadius);
    }

    public CompletableFuture<Location> resolveArenaSpawn(Location raw, Location fallbackCenter, double spawnRadius) {
        CompletableFuture<Location> future = new CompletableFuture<>();
        if (raw == null || raw.getWorld() == null || !plugin.isEnabled()) {
            future.complete(fallbackCenter != null ? fallbackCenter.clone() : raw);
            return future;
        }
        attemptArenaSpawn(raw, fallbackCenter, Math.max(12.0, spawnRadius), 6, future);
        return future;
    }

    private void attemptArenaSpawn(
        Location candidate,
        Location fallbackCenter,
        double spawnRadius,
        int retriesLeft,
        CompletableFuture<Location> future
    ) {
        World world = candidate.getWorld();
        if (world == null || !plugin.isEnabled()) {
            future.complete(fallbackCenter != null ? fallbackCenter.clone() : candidate);
            return;
        }
        int bx = candidate.getBlockX();
        int bz = candidate.getBlockZ();
        int chunkX = bx >> 4;
        int chunkZ = bz >> 4;
        int centerY = fallbackCenter != null ? fallbackCenter.getBlockY() : candidate.getBlockY();

        world.getChunkAtAsync(chunkX, chunkZ, true).whenComplete((chunk, err) -> {
            if (err != null || !plugin.isEnabled()) {
                future.complete(fallbackCenter != null ? fallbackCenter.clone() : candidate);
                return;
            }
            Bukkit.getRegionScheduler().run(plugin, world, chunkX, chunkZ, task -> {
                Location found = findSafeSpotInChunk(world, bx, bz, centerY, candidate.getYaw(), true);
                if (found == null) {
                    found = findSafeSpotInChunk(world, bx, bz, centerY, candidate.getYaw(), false);
                }
                if (found != null) {
                    future.complete(found);
                    return;
                }
                if (retriesLeft > 0 && fallbackCenter != null && fallbackCenter.getWorld() != null) {
                    double angle = java.util.concurrent.ThreadLocalRandom.current().nextDouble(Math.PI * 2.0);
                    double dist = spawnRadius * (0.25 + 0.70 * Math.sqrt(java.util.concurrent.ThreadLocalRandom.current().nextDouble()));
                    double nx = fallbackCenter.getX() + Math.cos(angle) * dist;
                    double nz = fallbackCenter.getZ() + Math.sin(angle) * dist;
                    float yaw = (float) Math.toDegrees(Math.atan2(fallbackCenter.getZ() - nz, fallbackCenter.getX() - nx)) - 90.0f;
                    Location next = new Location(world, nx, centerY, nz, yaw, 0.0f);
                    attemptArenaSpawn(next, fallbackCenter, spawnRadius, retriesLeft - 1, future);
                } else {
                    future.complete(fallbackCenter != null ? fallbackCenter.clone() : candidate);
                }
            });
        });
    }

    private Location findSafeSpotInChunk(World world, int originX, int originZ, int centerY, float yaw, boolean requireOpenSky) {
        int minChunkX = (originX >> 4) << 4;
        int minChunkZ = (originZ >> 4) << 4;
        int maxChunkX = minChunkX + 15;
        int maxChunkZ = minChunkZ + 15;
        // Keep 1-block interior margin inside the loaded chunk so cardinal neighbor checks stay in-chunk
        int safeMinX = minChunkX + 1;
        int safeMaxX = maxChunkX - 1;
        int safeMinZ = minChunkZ + 1;
        int safeMaxZ = maxChunkZ - 1;

        int clampedX = Math.max(safeMinX, Math.min(safeMaxX, originX));
        int clampedZ = Math.max(safeMinZ, Math.min(safeMaxZ, originZ));

        for (int radius = 0; radius <= 7; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (radius > 0 && Math.abs(dx) != radius && Math.abs(dz) != radius) {
                        continue;
                    }
                    int x = clampedX + dx;
                    int z = clampedZ + dz;
                    if (x < safeMinX || x > safeMaxX || z < safeMinZ || z > safeMaxZ) {
                        continue;
                    }
                    int standY = requireOpenSky
                        ? findOpenSkyArenaY(world, x, z, centerY)
                        : findCoveredArenaY(world, x, z, centerY);
                    if (standY > world.getMinHeight()) {
                        return new Location(world, x + 0.5, standY, z + 0.5, yaw, 0.0f);
                    }
                }
            }
        }
        return null;
    }

    private int findOpenSkyArenaY(World world, int x, int z, int centerY) {
        int highest = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING);
        if (highest <= world.getMinHeight() + 1 || Math.abs(highest - centerY) > 32) {
            return Integer.MIN_VALUE;
        }
        // Reject any column topped by leaves, logs, wood, vines, fences, or hazards (e.g. custom trees)
        Block top = world.getBlockAt(x, highest, z);
        if (!isSafeArenaFloor(top)) {
            return Integer.MIN_VALUE;
        }
        int y = highest + 1;
        if (!hasClearArenaHeadroom(world, x, y, z)) {
            return Integer.MIN_VALUE;
        }
        if (touchesTreeBlock(world, x, y, z)) {
            return Integer.MIN_VALUE;
        }
        return countWalkableExits(world, x, y, z) >= 3 ? y : Integer.MIN_VALUE;
    }

    private int findCoveredArenaY(World world, int x, int z, int centerY) {
        int minY = Math.max(world.getMinHeight() + 2, centerY - 24);
        int maxY = Math.min(world.getMaxHeight() - 4, centerY + 24);
        for (int dy = 0; dy <= 24; dy++) {
            int[] candidates = dy == 0 ? new int[] { centerY } : new int[] { centerY + dy, centerY - dy };
            for (int y : candidates) {
                if (y < minY || y > maxY) {
                    continue;
                }
                if (isSafeArenaFloor(world.getBlockAt(x, y - 1, z))
                    && hasClearArenaHeadroom(world, x, y, z)
                    && !touchesTreeBlock(world, x, y, z)
                    && countWalkableExits(world, x, y, z) >= 2) {
                    return y;
                }
            }
        }
        return Integer.MIN_VALUE;
    }

    private static boolean isSafeArenaFloor(Block block) {
        Material mat = block.getType();
        if (mat.isAir() || block.isPassable() || block.isLiquid()) {
            return false;
        }
        if (isTreeMaterial(mat) || Tag.FENCES.isTagged(mat) || Tag.WALLS.isTagged(mat) || Tag.FENCE_GATES.isTagged(mat)) {
            return false;
        }
        return !isHazardMaterial(mat)
            && mat != Material.BAMBOO
            && mat != Material.SCAFFOLDING
            && mat != Material.BARRIER;
    }

    private static boolean hasClearArenaHeadroom(World world, int x, int y, int z) {
        return isClearStandBlock(world.getBlockAt(x, y, z))
            && isClearStandBlock(world.getBlockAt(x, y + 1, z))
            && isClearStandBlock(world.getBlockAt(x, y + 2, z));
    }

    private static boolean isClearStandBlock(Block block) {
        Material mat = block.getType();
        return block.isPassable()
            && !block.isLiquid()
            && !isTreeMaterial(mat)
            && !isHazardMaterial(mat)
            && mat != Material.VINE
            && mat != Material.COBWEB;
    }

    private static boolean touchesTreeBlock(World world, int x, int y, int z) {
        int[][] dirs = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
        for (int[] d : dirs) {
            if (isTreeMaterial(world.getBlockAt(x + d[0], y, z + d[1]).getType())
                || isTreeMaterial(world.getBlockAt(x + d[0], y + 1, z + d[1]).getType())) {
                return true;
            }
        }
        return false;
    }

    private static int countWalkableExits(World world, int x, int y, int z) {
        int[][] dirs = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
        int exits = 0;
        for (int[] d : dirs) {
            int nx = x + d[0];
            int nz = z + d[1];
            // Check stepping 1 block up, flat, or 1 block down onto solid non-hazard ground
            for (int step = 1; step >= -1; step--) {
                int ny = y + step;
                if (isClearStandBlock(world.getBlockAt(nx, ny, nz))
                    && isClearStandBlock(world.getBlockAt(nx, ny + 1, nz))
                    && hasSafeSupportWithin(world, nx, ny - 1, nz, 2)) {
                    exits++;
                    break;
                }
            }
        }
        return exits;
    }

    private static boolean hasSafeSupportWithin(World world, int x, int startY, int z, int depth) {
        for (int i = 0; i <= depth; i++) {
            int y = startY - i;
            if (y <= world.getMinHeight()) {
                return false;
            }
            Block b = world.getBlockAt(x, y, z);
            if (!b.isPassable()) {
                return !b.isLiquid() && !isHazardMaterial(b.getType());
            }
            if (b.isLiquid() || isHazardMaterial(b.getType())) {
                return false;
            }
        }
        return false;
    }

    private static boolean isTreeMaterial(Material mat) {
        return Tag.LEAVES.isTagged(mat)
            || Tag.LOGS.isTagged(mat)
            || mat == Material.MANGROVE_ROOTS
            || mat == Material.MUDDY_MANGROVE_ROOTS
            || mat == Material.MOSS_CARPET
            || mat == Material.VINE
            || mat.name().endsWith("_WOOD");
    }

    private static boolean isHazardMaterial(Material mat) {
        return mat == Material.LAVA
            || mat == Material.MAGMA_BLOCK
            || mat == Material.CACTUS
            || mat == Material.FIRE
            || mat == Material.SOUL_FIRE
            || mat == Material.CAMPFIRE
            || mat == Material.SOUL_CAMPFIRE
            || mat == Material.SWEET_BERRY_BUSH
            || mat == Material.POWDER_SNOW
            || mat == Material.POINTED_DRIPSTONE
            || mat == Material.WITHER_ROSE
            || mat == Material.COBWEB;
    }

    /**
     * Configures the custom arena's border at initialDiameter; call {@link #startBorderShrink}
     * once any pre-fight freeze finishes.
     */
    public void configureBorderForDeathmatch(Location center, PluginConfig config, boolean startShrinkNow) {
        configureBorderForDeathmatch(center, config, startShrinkNow, config.rules().naturalRegeneration());
    }

    public void configureBorderForDeathmatch(Location center, PluginConfig config, boolean startShrinkNow, boolean naturalRegen) {
        World world = center.getWorld();
        if (world == null) {
            return;
        }
        // Enforce UHC gamerules on the custom Deathmatch world (disables XP-bar player locator, random mobs)
        world.setGameRule(GameRules.LOCATOR_BAR, false);
        world.setGameRule(GameRules.NATURAL_HEALTH_REGENERATION, naturalRegen);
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
