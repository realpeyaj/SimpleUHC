package dev.simpleuhc.world;

import dev.simpleuhc.config.PluginConfig;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.entity.SpawnCategory;
import org.bukkit.generator.structure.Structure;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.StructureSearchResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;
import java.util.logging.Level;
import java.util.stream.Stream;

/**
 * Manages zero-restart ephemeral match worlds using Canvas's region-safe world APIs.
 */
public final class MatchWorldManager {

    public record MatchWorlds(World overworld, World nether) {}

    private static final class GenerationHandle {
        final CompletableFuture<MatchWorlds> future = new CompletableFuture<>();
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final AtomicInteger progressPercent = new AtomicInteger(0);
        final AtomicReference<World> overworld = new AtomicReference<>();
        final AtomicReference<World> nether = new AtomicReference<>();
    }

    private static final Structure[] VILLAGE_STRUCTURES = {
        Structure.VILLAGE_PLAINS,
        Structure.VILLAGE_DESERT,
        Structure.VILLAGE_SAVANNA,
        Structure.VILLAGE_TAIGA,
        Structure.VILLAGE_SNOWY
    };

    private static final Structure[] BONUS_STRUCTURES = {
        Structure.RUINED_PORTAL,
        Structure.RUINED_PORTAL_DESERT,
        Structure.RUINED_PORTAL_JUNGLE,
        Structure.RUINED_PORTAL_MOUNTAIN,
        Structure.PILLAGER_OUTPOST,
        Structure.DESERT_PYRAMID,
        Structure.JUNGLE_PYRAMID,
        Structure.TRIAL_CHAMBERS
    };

    private final JavaPlugin plugin;
    private final AtomicInteger worldSequence = new AtomicInteger(1);
    private final AtomicBoolean structureLocatorUnsupported = new AtomicBoolean(false);
    private final Object standbyLock = new Object();
    private GenerationHandle standbyHandle;
    private volatile Location customLobbySpawn;
    private volatile java.util.UUID cachedLobbyWorldUid;

    public MatchWorldManager(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public World getLobbyWorld(PluginConfig config) {
        String configured = config.worlds().lobbyWorld();
        World lobby = Bukkit.getWorld(configured);
        if (lobby != null) {
            cachedLobbyWorldUid = lobby.getUID();
            return lobby;
        }
        NamespacedKey key = NamespacedKey.fromString(configured);
        if (key != null) {
            lobby = Bukkit.getWorld(key);
            if (lobby != null) {
                cachedLobbyWorldUid = lobby.getUID();
                return lobby;
            }
        }
        List<World> loaded = Bukkit.getWorlds();
        if (!loaded.isEmpty()) {
            // Do not cache fallback world UID so a late-loaded Worlds plugin lobby world is picked up automatically
            return loaded.getFirst();
        }
        return null;
    }

    public Location getLobbySpawn(PluginConfig config) {
        if (customLobbySpawn != null && customLobbySpawn.getWorld() != null
            && Bukkit.getWorld(customLobbySpawn.getWorld().getUID()) != null) {
            return customLobbySpawn.clone();
        }
        customLobbySpawn = null;
        var cfg = plugin.getConfig();
        if (cfg.isConfigurationSection("worlds.lobby-spawn")) {
            String worldName = cfg.getString("worlds.lobby-spawn.world", config.worlds().lobbyWorld());
            World w = worldName != null ? Bukkit.getWorld(worldName) : null;
            if (w == null && worldName != null) {
                NamespacedKey key = NamespacedKey.fromString(worldName);
                if (key != null) {
                    w = Bukkit.getWorld(key);
                }
            }
            if (w != null) {
                Location saved = new Location(
                    w,
                    cfg.getDouble("worlds.lobby-spawn.x"),
                    cfg.getDouble("worlds.lobby-spawn.y"),
                    cfg.getDouble("worlds.lobby-spawn.z"),
                    (float) cfg.getDouble("worlds.lobby-spawn.yaw"),
                    (float) cfg.getDouble("worlds.lobby-spawn.pitch")
                );
                customLobbySpawn = saved;
                cachedLobbyWorldUid = w.getUID();
                return saved.clone();
            }
        }
        World lobby = getLobbyWorld(config);
        return lobby != null ? lobby.getSpawnLocation().clone().add(0.5, 0.0, 0.5) : null;
    }

    public void setLobbySpawn(Location location) {
        this.customLobbySpawn = location.clone();
        this.cachedLobbyWorldUid = location.getWorld().getUID();
        var cfg = plugin.getConfig();
        cfg.set("worlds.lobby-world", location.getWorld().getName());
        cfg.set("worlds.lobby-spawn.world", location.getWorld().getName());
        cfg.set("worlds.lobby-spawn.x", location.getX());
        cfg.set("worlds.lobby-spawn.y", location.getY());
        cfg.set("worlds.lobby-spawn.z", location.getZ());
        cfg.set("worlds.lobby-spawn.yaw", location.getYaw());
        cfg.set("worlds.lobby-spawn.pitch", location.getPitch());
        plugin.saveConfig();
    }

    public void invalidateLobbyCache() {
        this.cachedLobbyWorldUid = null;
        this.customLobbySpawn = null;
    }

    public boolean isLobbyWorld(World world, PluginConfig config) {
        if (world == null) {
            return false;
        }
        java.util.UUID cached = this.cachedLobbyWorldUid;
        if (cached != null && Bukkit.getWorld(cached) != null) {
            return world.getUID().equals(cached);
        }
        this.cachedLobbyWorldUid = null;
        World lobby = getLobbyWorld(config);
        return lobby != null && world.getUID().equals(lobby.getUID());
    }

    /**
     * Removes orphaned match world directories left behind by an unclean server crash.
     */
    public void cleanupOrphanedWorlds(PluginConfig config) {
        String prefix = config.worlds().matchWorldPrefix();
        Path container = Bukkit.getWorldContainer().toPath();
        // Snapshot loaded world names on caller thread so async task never calls Bukkit.getWorld
        Set<String> loadedNames = new HashSet<>();
        for (World w : Bukkit.getWorlds()) {
            loadedNames.add(w.getName());
        }
        Bukkit.getAsyncScheduler().runNow(plugin, task -> {
            try (Stream<Path> entries = Files.list(container)) {
                entries.filter(Files::isDirectory)
                    .filter(p -> p.getFileName().toString().startsWith(prefix))
                    .filter(p -> !loadedNames.contains(p.getFileName().toString()))
                    .forEach(this::deleteDirectoryQuietly);
            } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Failed to scan for orphaned match worlds", e);
            }
        });
    }

    /**
     * Pre-generates one standby match world in the background so match starts are instant.
     */
    public void prewarmStandby(PluginConfig config) {
        if (!config.worlds().prewarmStandby()) {
            return;
        }
        synchronized (standbyLock) {
            if (isUsable(standbyHandle)) {
                return;
            }
            plugin.getLogger().info("Pre-warming standby match world in background...");
            standbyHandle = startGeneration(config, pct -> {
                if (pct == 100) {
                    plugin.getLogger().info("Standby match world ready.");
                }
            });
        }
    }

    /**
     * Returns the single standby world future (creating one if idle). Ownership stays in the
     * standby slot until {@link #consumeStandby(MatchWorlds)} is called so aborting PREPARING
     * never spawns a second concurrent world.
     */
    public CompletableFuture<MatchWorlds> acquireMatchWorlds(PluginConfig config, IntConsumer onProgressPercent) {
        synchronized (standbyLock) {
            if (isUsable(standbyHandle)) {
                return standbyHandle.future;
            }
            standbyHandle = startGeneration(config, onProgressPercent);
            return standbyHandle.future;
        }
    }

    public void consumeStandby(MatchWorlds worlds) {
        synchronized (standbyLock) {
            if (standbyHandle != null && standbyHandle.future.isDone()
                && !standbyHandle.future.isCompletedExceptionally()
                && standbyHandle.future.getNow(null) == worlds) {
                standbyHandle = null;
            }
        }
    }

    public void invalidateAndRewarmStandby(PluginConfig config) {
        GenerationHandle active;
        synchronized (standbyLock) {
            active = standbyHandle;
            standbyHandle = null;
        }
        if (active != null) {
            active.cancelled.set(true);
            active.future.cancel(false);
            unloadHandleWorlds(active);
        }
        if (config.worlds().prewarmStandby()) {
            prewarmStandby(config);
        }
    }

    public void cancelStandbyIfDisabled(PluginConfig config) {
        if (config.worlds().prewarmStandby()) {
            return;
        }
        GenerationHandle active;
        synchronized (standbyLock) {
            active = standbyHandle;
            standbyHandle = null;
        }
        if (active != null) {
            active.cancelled.set(true);
            active.future.cancel(false);
            unloadHandleWorlds(active);
        }
    }

    public void activateForMatch(MatchWorlds worlds, PluginConfig config, boolean naturalRegen) {
        if (worlds == null || !plugin.isEnabled()) {
            return;
        }
        World overworld = worlds.overworld();
        overworld.setGameRule(GameRules.SPAWN_MOBS, true);
        overworld.setGameRule(GameRules.LOCATOR_BAR, false);
        overworld.setGameRule(GameRules.NATURAL_HEALTH_REGENERATION, naturalRegen);
        overworld.setTime(config.worlds().fixedTime());
        overworld.setGameRule(GameRules.ADVANCE_TIME, !config.worlds().alwaysDay());
        overworld.setStorm(false);
        overworld.setThundering(false);
        overworld.setWeatherDuration(0);
        overworld.setGameRule(GameRules.ADVANCE_WEATHER, !config.worlds().alwaysClearWeather());
        if (worlds.nether() != null) {
            worlds.nether().setGameRule(GameRules.SPAWN_MOBS, true);
            worlds.nether().setGameRule(GameRules.LOCATOR_BAR, false);
            worlds.nether().setGameRule(GameRules.NATURAL_HEALTH_REGENERATION, naturalRegen);
        }
    }

    public void updateStandbyBorder(PluginConfig config) {
        GenerationHandle handle;
        synchronized (standbyLock) {
            handle = standbyHandle;
        }
        if (handle == null || handle.cancelled.get() || !plugin.isEnabled()) {
            return;
        }
        World overworld = handle.overworld.get();
        World nether = handle.nether.get();
        if (overworld != null) {
            Bukkit.getGlobalRegionScheduler().run(plugin, task -> {
                overworld.getWorldBorder().setSize(config.border().initialDiameter());
                if (nether != null) {
                    nether.getWorldBorder().setSize(Math.max(100.0, config.border().initialDiameter() / 4.0));
                }
            });
        }
    }

    public boolean isStandbyReady() {
        synchronized (standbyLock) {
            return isUsable(standbyHandle) && standbyHandle.future.isDone();
        }
    }

    public void forcePrewarmStandby(PluginConfig config) {
        synchronized (standbyLock) {
            if (standbyHandle != null && !isUsable(standbyHandle)) {
                standbyHandle = null;
            }
        }
        prewarmStandby(config);
    }

    public int standbyProgressPercent() {
        synchronized (standbyLock) {
            if (standbyHandle == null || standbyHandle.cancelled.get()) {
                return 0;
            }
            return standbyHandle.future.isDone() ? 100 : standbyHandle.progressPercent.get();
        }
    }

    public String standbyStatus() {
        synchronized (standbyLock) {
            if (standbyHandle == null || standbyHandle.cancelled.get()) {
                return "Idle";
            }
            if (standbyHandle.future.isCompletedExceptionally()) {
                return "Failed";
            }
            return standbyHandle.future.isDone()
                ? "Ready"
                : "Warming (" + standbyHandle.progressPercent.get() + "%)";
        }
    }

    public void shutdownStandby() {
        GenerationHandle active;
        synchronized (standbyLock) {
            active = standbyHandle;
            standbyHandle = null;
        }
        if (active != null) {
            active.cancelled.set(true);
            active.future.cancel(false);
        }
    }

    private boolean isUsable(GenerationHandle handle) {
        return handle != null && !handle.cancelled.get() && !handle.future.isCompletedExceptionally();
    }

    private GenerationHandle startGeneration(PluginConfig config, IntConsumer onProgressPercent) {
        GenerationHandle handle = new GenerationHandle();
        handle.future.whenComplete((w, err) -> {
            if (err != null) {
                synchronized (standbyLock) {
                    if (standbyHandle == handle) {
                        standbyHandle = null;
                    }
                }
            }
        });
        createWithSeedFilter(config, 1, handle, onProgressPercent);
        return handle;
    }

    private void unloadHandleWorlds(GenerationHandle handle) {
        World ow = handle.overworld.getAndSet(null);
        World n = handle.nether.getAndSet(null);
        if (ow != null) {
            unloadAndDelete(ow);
        }
        if (n != null) {
            unloadAndDelete(n);
        }
    }

    private void createWithSeedFilter(
        PluginConfig config,
        int attempt,
        GenerationHandle handle,
        IntConsumer onProgressPercent
    ) {
        if (handle.cancelled.get() || !plugin.isEnabled()) {
            handle.future.cancel(false);
            return;
        }
        Bukkit.getGlobalRegionScheduler().run(plugin, task -> {
            if (handle.cancelled.get() || !plugin.isEnabled()) {
                handle.future.cancel(false);
                return;
            }
            String baseName = nextWorldName(config.worlds().matchWorldPrefix());
            List<Long> seedPool = config.worlds().seedPool();
            boolean curatedSeed = !seedPool.isEmpty();
            long seed = curatedSeed
                ? seedPool.get(ThreadLocalRandom.current().nextInt(seedPool.size()))
                : ThreadLocalRandom.current().nextLong();

            World overworld = Bukkit.createWorld(
                WorldCreator.name(baseName)
                    .environment(World.Environment.NORMAL)
                    .type(WorldType.NORMAL)
                    .generateStructures(true)
                    .seed(seed)
            );
            if (overworld == null) {
                handle.future.completeExceptionally(new IllegalStateException("createWorld returned null for " + baseName));
                return;
            }
            overworld.setAutoSave(false);
            handle.overworld.set(overworld);
            if (handle.cancelled.get() || !plugin.isEnabled()) {
                unloadHandleWorlds(handle);
                return;
            }

            if (curatedSeed) {
                plugin.getLogger().info("Using curated match seed " + seed + " for " + baseName);
                finalizeMatchWorldCreation(overworld, baseName, seed, config, handle, onProgressPercent);
                return;
            }

            validateCandidateWorld(overworld, config, handle).whenComplete((report, err) -> {
                if (handle.cancelled.get() || !plugin.isEnabled()) {
                    unloadHandleWorlds(handle);
                    return;
                }
                if (err != null) {
                    unloadHandleWorlds(handle);
                    handle.future.completeExceptionally(err);
                    return;
                }
                if (!report.accepted() && attempt < config.worlds().maxSeedAttempts()) {
                    plugin.getLogger().info("Rejected seed " + seed + " (attempt " + attempt + "/"
                        + config.worlds().maxSeedAttempts() + ": " + report.summary() + "), retrying...");
                    handle.overworld.compareAndSet(overworld, null);
                    unloadAndDelete(overworld);
                    createWithSeedFilter(config, attempt + 1, handle, onProgressPercent);
                    return;
                }
                plugin.getLogger().info((report.accepted() ? "Accepted" : "Using fallback")
                    + " match seed " + seed + " (" + report.summary() + ")");
                finalizeMatchWorldCreation(overworld, baseName, seed, config, handle, onProgressPercent);
            });
        });
    }

    private void finalizeMatchWorldCreation(
        World overworld,
        String baseName,
        long seed,
        PluginConfig config,
        GenerationHandle handle,
        IntConsumer onProgressPercent
    ) {
        Bukkit.getGlobalRegionScheduler().run(plugin, setupTask -> {
            if (handle.cancelled.get() || !plugin.isEnabled()) {
                unloadHandleWorlds(handle);
                return;
            }
            configureMatchWorld(overworld, config, false);

            World nether = null;
            if (config.worlds().netherEnabled()) {
                nether = Bukkit.createWorld(
                    WorldCreator.name(baseName + "_nether")
                        .environment(World.Environment.NETHER)
                        .generateStructures(true)
                        .seed(seed)
                );
                if (nether != null) {
                    handle.nether.set(nether);
                    configureMatchWorld(nether, config, true);
                }
            }

            MatchWorlds worlds = new MatchWorlds(overworld, nether);
            pregenerateChunks(overworld, config, handle, onProgressPercent)
                .whenComplete((ignored, pregenErr) -> {
                    if (handle.cancelled.get()) {
                        unloadHandleWorlds(handle);
                    } else if (pregenErr != null) {
                        unloadHandleWorlds(handle);
                        handle.future.completeExceptionally(pregenErr);
                    } else {
                        handle.future.complete(worlds);
                    }
                });
        });
    }

    private record SeedValidationReport(boolean accepted, String summary) {}

    private CompletableFuture<SeedValidationReport> validateCandidateWorld(
        World overworld,
        PluginConfig config,
        GenerationHandle handle
    ) {
        double borderRadius = config.border().initialDiameter() / 2.0;
        int ring = (int) Math.max(120, Math.min(borderRadius - 80, borderRadius * 0.55));
        int diag = (int) Math.round(ring * 0.7071);
        int[][] outerSamples = {
            {ring, 0}, {-ring, 0}, {0, ring}, {0, -ring},
            {diag, diag}, {-diag, diag}, {diag, -diag}, {-diag, -diag}
        };

        int totalSamples = 1 + outerSamples.length;
        int pregenRadius = config.worlds().pregenRadiusBlocks();
        List<String> rejectedPatterns = config.worlds().rejectedCenterBiomes();
        CompletableFuture<SeedValidationReport> result = new CompletableFuture<>();

        // Stage 1: check (0, 0) alone first so ocean/river center seeds fail fast without loading 8 outer chunks
        overworld.getChunkAtAsync(0, 0, true).whenComplete((centerChunk, centerErr) -> {
            if (centerErr != null) {
                result.completeExceptionally(centerErr);
                return;
            }
            if (handle.cancelled.get() || !plugin.isEnabled()) {
                result.complete(new SeedValidationReport(false, "cancelled"));
                return;
            }
            Bukkit.getRegionScheduler().run(plugin, overworld, 0, 0, centerTask -> {
                String centerKey;
                boolean centerWater;
                try {
                    int cy = overworld.getHighestBlockYAt(0, 0);
                    Biome centerBiome = overworld.getBiome(0, cy, 0);
                    centerKey = centerBiome.key().value().toLowerCase(Locale.ROOT);
                    centerWater = isRejectedBiome(centerBiome, rejectedPatterns);
                } catch (Throwable t) {
                    result.completeExceptionally(t);
                    return;
                }
                if (centerWater) {
                    result.complete(new SeedValidationReport(false, "center biome=" + centerKey));
                    return;
                }

                // Stage 2: sample 8 outer ring points in parallel
                AtomicInteger waterCount = new AtomicInteger(0);
                Set<String> landBiomes = ConcurrentHashMap.newKeySet();
                landBiomes.add(centerKey);

                CompletableFuture<?>[] biomeTasks = new CompletableFuture<?>[outerSamples.length];
                for (int i = 0; i < outerSamples.length; i++) {
                    final int sx = outerSamples[i][0];
                    final int sz = outerSamples[i][1];
                    final int cx = sx >> 4;
                    final int cz = sz >> 4;
                    CompletableFuture<Void> pointFuture = new CompletableFuture<>();
                    biomeTasks[i] = pointFuture;
                    overworld.getChunkAtAsync(cx, cz, true).whenComplete((chunk, err) -> {
                        if (err != null) {
                            pointFuture.completeExceptionally(err);
                            return;
                        }
                        if (handle.cancelled.get() || !plugin.isEnabled()) {
                            pointFuture.complete(null);
                            return;
                        }
                        Bukkit.getRegionScheduler().run(plugin, overworld, cx, cz, regionTask -> {
                            try {
                                int y = overworld.getHighestBlockYAt(sx, sz);
                                Biome biome = overworld.getBiome(sx, y, sz);
                                String key = biome.key().value().toLowerCase(Locale.ROOT);
                                if (isRejectedBiome(biome, rejectedPatterns)) {
                                    waterCount.incrementAndGet();
                                } else {
                                    landBiomes.add(key);
                                }
                                if (Math.abs(sx) > pregenRadius || Math.abs(sz) > pregenRadius) {
                                    overworld.unloadChunkRequest(cx, cz);
                                }
                                pointFuture.complete(null);
                            } catch (Throwable t) {
                                pointFuture.completeExceptionally(t);
                            }
                        });
                    });
                }

                CompletableFuture.allOf(biomeTasks).whenComplete((ignored, err) -> {
                    if (err != null) {
                        result.completeExceptionally(err);
                        return;
                    }
                    if (handle.cancelled.get() || !plugin.isEnabled()) {
                        result.complete(new SeedValidationReport(false, "cancelled"));
                        return;
                    }
                    int landPoints = totalSamples - waterCount.get();
                    if (waterCount.get() > config.worlds().maxWaterSamples()) {
                        result.complete(new SeedValidationReport(false,
                            "too much water (land=" + landPoints + "/" + totalSamples + ", biomes=" + landBiomes.size() + ")"));
                        return;
                    }
                    if (landBiomes.size() < config.worlds().minDistinctBiomes()) {
                        result.complete(new SeedValidationReport(false,
                            "low biome diversity (land=" + landPoints + "/" + totalSamples + ", biomes=" + landBiomes.size() + ")"));
                        return;
                    }

                    int minVillages = config.worlds().minVillages();
                    int minBonus = config.worlds().minBonusStructures();
                    if ((minVillages <= 0 && minBonus <= 0) || structureLocatorUnsupported.get()) {
                        result.complete(new SeedValidationReport(true,
                            "land=" + landPoints + "/" + totalSamples + ", biomes=" + landBiomes.size()));
                        return;
                    }

                    double usableRadius = Math.max(128.0, borderRadius - 48.0);
                    int q = (int) Math.max(160.0, Math.min(usableRadius - 100.0, usableRadius * 0.52));
                    int[][] quadrants = {{q, q}, {-q, q}, {q, -q}, {-q, -q}};
                    int searchChunks = Math.max(12, Math.min(24, (int) Math.ceil(usableRadius / 28.0)));

                    Set<String> foundVillages = new HashSet<>();
                    Set<String> foundBonus = new HashSet<>();
                    scanStructureQuadrant(
                        overworld, quadrants, 0, searchChunks, usableRadius,
                        minVillages, minBonus, landPoints, totalSamples, landBiomes.size(),
                        foundVillages, foundBonus, handle, result
                    );
                });
            });
        });
        return result;
    }

    private void scanStructureQuadrant(
        World overworld,
        int[][] quadrants,
        int index,
        int searchChunks,
        double usableRadius,
        int minVillages,
        int minBonus,
        int landPoints,
        int totalSamples,
        int biomeCount,
        Set<String> foundVillages,
        Set<String> foundBonus,
        GenerationHandle handle,
        CompletableFuture<SeedValidationReport> out
    ) {
        if (handle.cancelled.get() || !plugin.isEnabled()) {
            out.complete(new SeedValidationReport(false, "cancelled"));
            return;
        }
        boolean enoughVillages = foundVillages.size() >= minVillages;
        boolean enoughBonus = foundBonus.size() >= minBonus;
        if ((enoughVillages && enoughBonus) || index >= quadrants.length) {
            boolean ok = enoughVillages && enoughBonus;
            String summary = "land=" + landPoints + "/" + totalSamples
                + ", biomes=" + biomeCount
                + ", villages=" + foundVillages.size()
                + ", structures=" + foundBonus.size();
            out.complete(new SeedValidationReport(ok, summary));
            return;
        }

        int qx = quadrants[index][0];
        int qz = quadrants[index][1];
        Bukkit.getRegionScheduler().run(plugin, overworld, qx >> 4, qz >> 4, task -> {
            if (handle.cancelled.get() || !plugin.isEnabled()) {
                out.complete(new SeedValidationReport(false, "cancelled"));
                return;
            }
            try {
                Location origin = new Location(overworld, qx, 64, qz);
                if (foundVillages.size() < minVillages) {
                    for (Structure s : VILLAGE_STRUCTURES) {
                        recordStructureIfInside(overworld, origin, s, searchChunks, usableRadius, foundVillages);
                    }
                }
                if (foundBonus.size() < minBonus) {
                    for (Structure s : BONUS_STRUCTURES) {
                        recordStructureIfInside(overworld, origin, s, searchChunks, usableRadius, foundBonus);
                    }
                }
            } catch (Throwable t) {
                if (structureLocatorUnsupported.compareAndSet(false, true)) {
                    plugin.getLogger().log(Level.WARNING,
                        "Structure pre-validation skipped on this server runtime; falling back to biome/land seed filter.", t);
                }
                out.complete(new SeedValidationReport(true,
                    "land=" + landPoints + "/" + totalSamples + ", biomes=" + biomeCount));
                return;
            }

            scanStructureQuadrant(
                overworld, quadrants, index + 1, searchChunks, usableRadius,
                minVillages, minBonus, landPoints, totalSamples, biomeCount,
                foundVillages, foundBonus, handle, out
            );
        });
    }

    private void recordStructureIfInside(
        World world,
        Location origin,
        Structure structure,
        int searchChunks,
        double usableRadius,
        Set<String> sink
    ) {
        StructureSearchResult found = world.locateNearestStructure(origin, structure, searchChunks, false);
        if (found == null) {
            return;
        }
        Location loc = found.getLocation();
        if (Math.abs(loc.getX()) <= usableRadius && Math.abs(loc.getZ()) <= usableRadius) {
            String key = System.identityHashCode(structure) + ":" + (loc.getBlockX() >> 5) + ":" + (loc.getBlockZ() >> 5);
            sink.add(key);
        }
    }

    private void configureMatchWorld(World world, PluginConfig config, boolean nether) {
        // Keep autoSave enabled so Moonrise flushes pre-generated chunks & entity slices to disk
        // when unloaded instead of discarding chunks and pinning worldgen entities in RAM.
        world.setAutoSave(true);
        world.setDifficulty(Difficulty.HARD);
        world.setTime(config.worlds().fixedTime());
        world.setStorm(false);
        world.setThundering(false);
        world.setWeatherDuration(0);

        world.setGameRule(GameRules.ADVANCE_TIME, !config.worlds().alwaysDay());
        world.setGameRule(GameRules.ADVANCE_WEATHER, !config.worlds().alwaysClearWeather());
        world.setGameRule(GameRules.NATURAL_HEALTH_REGENERATION, config.rules().naturalRegeneration());
        world.setGameRule(GameRules.LOCATOR_BAR, false);
        world.setGameRule(GameRules.IMMEDIATE_RESPAWN, true);
        world.setGameRule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
        world.setGameRule(GameRules.SPAWN_MOBS, false);
        world.setGameRule(GameRules.SPAWN_PATROLS, false);
        world.setGameRule(GameRules.SPAWN_WANDERING_TRADERS, false);
        world.setGameRule(GameRules.SPAWN_PHANTOMS, false);
        world.setGameRule(GameRules.SPECTATORS_GENERATE_CHUNKS, false);

        // Trim non-essential mob caps & simulation distance on ephemeral match worlds to keep MSPT low
        world.setSpawnLimit(SpawnCategory.MONSTER, 40);
        world.setSpawnLimit(SpawnCategory.ANIMAL, config.worlds().animalSpawnLimit());
        world.setSpawnLimit(SpawnCategory.WATER_AMBIENT, 4);
        world.setSpawnLimit(SpawnCategory.WATER_ANIMAL, 3);
        world.setSpawnLimit(SpawnCategory.WATER_UNDERGROUND_CREATURE, 2);
        world.setSpawnLimit(SpawnCategory.AMBIENT, 2);
        world.setSpawnLimit(SpawnCategory.AXOLOTL, 2);
        try {
            if (world.getSimulationDistance() > 5) {
                world.setSimulationDistance(5);
            }
            if (world.getViewDistance() > 8) {
                world.setViewDistance(8);
            }
        } catch (UnsupportedOperationException ignored) {
        }

        WorldBorder border = world.getWorldBorder();
        border.reset();
        border.setCenter(0.0, 0.0);
        double diameter = nether ? Math.max(100.0, config.border().initialDiameter() / 4.0) : config.border().initialDiameter();
        border.setSize(diameter);
        border.setDamageBuffer(config.border().damageBuffer());
        border.setDamageAmount(config.border().damageAmount());
        border.setWarningDistance(config.border().warningDistance());
        border.setWarningTimeTicks(config.border().warningTime() * 20);
    }

    private CompletableFuture<Void> pregenerateChunks(
        World world,
        PluginConfig config,
        GenerationHandle handle,
        IntConsumer onProgressPercent
    ) {
        int chunkRadius = Math.max(2, config.worlds().pregenRadiusBlocks() >> 4);
        int side = (chunkRadius * 2) + 1;
        int total = side * side;
        if (total == 0) {
            return CompletableFuture.completedFuture(null);
        }
        // Flat primitive array avoids allocating thousands of tiny long[] objects
        int[] coords = new int[total * 2];
        int writeIdx = 0;
        for (int cx = -chunkRadius; cx <= chunkRadius; cx++) {
            for (int cz = -chunkRadius; cz <= chunkRadius; cz++) {
                coords[writeIdx++] = cx;
                coords[writeIdx++] = cz;
            }
        }

        CompletableFuture<Void> done = new CompletableFuture<>();
        AtomicInteger cursor = new AtomicInteger(0);
        AtomicInteger completed = new AtomicInteger(0);
        AtomicInteger inFlight = new AtomicInteger(0);
        AtomicInteger lastReportedBucket = new AtomicInteger(-1);
        int maxInFlight = Math.max(1, config.worlds().pregenChunksPerBatch());
        long interval = config.worlds().pregenBatchIntervalTicks();
        String worldName = world.getName();

        Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> {
            if (done.isDone() || handle.cancelled.get()) {
                task.cancel();
                done.cancel(false);
                return;
            }
            if (!plugin.isEnabled() || Bukkit.getWorld(worldName) == null) {
                task.cancel();
                done.completeExceptionally(new IllegalStateException("World unloaded during pre-generation: " + worldName));
                return;
            }
            if (cursor.get() >= total) {
                task.cancel();
                return;
            }
            // Strict backpressure: never queue more chunks than maxInFlight at once
            while (inFlight.get() < maxInFlight) {
                int idx = cursor.getAndIncrement();
                if (idx >= total) {
                    break;
                }
                int cx = coords[idx * 2];
                int cz = coords[(idx * 2) + 1];
                inFlight.incrementAndGet();
                world.getChunkAtAsync(cx, cz, true).whenComplete((chunk, err) -> {
                    inFlight.decrementAndGet();
                    if (chunk != null && !handle.cancelled.get() && plugin.isEnabled() && Bukkit.getWorld(worldName) != null) {
                        Bukkit.getRegionScheduler().run(plugin, world, cx, cz, t -> world.unloadChunkRequest(cx, cz));
                    }
                    int now = completed.incrementAndGet();
                    int pct = Math.min(100, (int) ((now * 100L) / total));
                    handle.progressPercent.set(pct);
                    int bucket = pct / 25;
                    if (onProgressPercent != null) {
                        int prev;
                        while (bucket > (prev = lastReportedBucket.get())) {
                            if (lastReportedBucket.compareAndSet(prev, bucket)) {
                                onProgressPercent.accept(pct);
                                break;
                            }
                        }
                    }
                    if (now >= total && !done.isDone()) {
                        done.complete(null);
                    }
                });
            }
        }, 1L, interval);

        return done;
    }

    /**
     * Resolves a safe, dry, solid-land surface spawn near {@code (initialX, initialZ)}.
     * Rejects oceans, rivers, lakes, lava, hazards, and 1-block spires by nudging inside the chunk
     * and retrying alternative in-border coordinates before falling back to {@code (0, 0)}.
     */
    public CompletableFuture<Location> resolveSafeLandSurface(
        World world,
        int initialX,
        int initialZ,
        int searchHalfRadius,
        List<String> rejectedBiomes
    ) {
        CompletableFuture<Location> future = new CompletableFuture<>();
        int safeHalf = Math.max(16, searchHalfRadius);
        attemptResolveLandSurface(world, initialX, initialZ, safeHalf, rejectedBiomes, 0, future);
        return future;
    }

    private void attemptResolveLandSurface(
        World world,
        int x,
        int z,
        int safeHalf,
        List<String> rejectedBiomes,
        int attempt,
        CompletableFuture<Location> future
    ) {
        if (!plugin.isEnabled()) {
            future.complete(new Location(world, x + 0.5, 80.0, z + 0.5));
            return;
        }
        int cx = x >> 4;
        int cz = z >> 4;
        world.getChunkAtAsync(cx, cz, true).whenComplete((chunk, err) -> {
            if (err != null) {
                if (attempt < 10) {
                    retryLandSurface(world, safeHalf, rejectedBiomes, attempt + 1, future);
                } else {
                    resolveSafeSurface(world, 0, 0).whenComplete((loc, e2) -> {
                        if (e2 != null) future.completeExceptionally(e2);
                        else future.complete(loc);
                    });
                }
                return;
            }
            Bukkit.getRegionScheduler().run(plugin, world, cx, cz, task -> {
                Location found = findSafeLandInChunk(world, x, z, cx, cz, rejectedBiomes);
                if (found != null) {
                    future.complete(found);
                    return;
                }
                if (attempt < 10) {
                    retryLandSurface(world, safeHalf, rejectedBiomes, attempt + 1, future);
                } else {
                    resolveSafeSurface(world, 0, 0).whenComplete((loc, e2) -> {
                        if (e2 != null) future.completeExceptionally(e2);
                        else future.complete(loc);
                    });
                }
            });
        });
    }

    private void retryLandSurface(
        World world,
        int safeHalf,
        List<String> rejectedBiomes,
        int nextAttempt,
        CompletableFuture<Location> future
    ) {
        int nx = ThreadLocalRandom.current().nextInt(-safeHalf, safeHalf + 1);
        int nz = ThreadLocalRandom.current().nextInt(-safeHalf, safeHalf + 1);
        attemptResolveLandSurface(world, nx, nz, safeHalf, rejectedBiomes, nextAttempt, future);
    }

    private Location findSafeLandInChunk(World world, int prefX, int prefZ, int cx, int cz, List<String> rejectedBiomes) {
        int baseX = cx << 4;
        int baseZ = cz << 4;
        int[][] candidates = {
            {prefX, prefZ},
            {baseX + 4, baseZ + 4},
            {baseX + 11, baseZ + 11},
            {baseX + 4, baseZ + 11},
            {baseX + 11, baseZ + 4}
        };
        for (int[] c : candidates) {
            int bx = c[0];
            int bz = c[1];
            int y = descendToSurfaceY(world, bx, bz);
            if (y <= world.getMinHeight() + 1) {
                continue;
            }
            Biome biome = world.getBiome(bx, y, bz);
            if (isRejectedBiome(biome, rejectedBiomes)) {
                continue;
            }
            Block surface = world.getBlockAt(bx, y, bz);
            if (!isSafeLandMaterial(surface.getType())) {
                continue;
            }
            Block feet = world.getBlockAt(bx, y + 1, bz);
            Block head = world.getBlockAt(bx, y + 2, bz);
            if (feet.isLiquid() || head.isLiquid()) {
                continue;
            }
            if (!isClearableHeadroom(feet.getType()) || !isClearableHeadroom(head.getType())) {
                continue;
            }
            if (!hasStableNeighbors(world, bx, y, bz)) {
                continue;
            }
            if (!feet.getType().isAir()) {
                feet.setType(Material.AIR, false);
            }
            if (!head.getType().isAir()) {
                head.setType(Material.AIR, false);
            }
            return new Location(world, bx + 0.5, y + 1.05, bz + 0.5);
        }
        return null;
    }

    private int descendToSurfaceY(World world, int x, int z) {
        int y = world.getHighestBlockYAt(x, z);
        while (y > world.getMinHeight() + 1) {
            Block b = world.getBlockAt(x, y, z);
            Material current = b.getType();
            if (current.isAir() || Tag.LEAVES.isTagged(current) || current == Material.VINE
                || (!b.isLiquid() && b.isPassable())) {
                y--;
            } else {
                break;
            }
        }
        return y;
    }

    private boolean hasStableNeighbors(World world, int bx, int y, int bz) {
        int[][] offsets = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        int checked = 0;
        int solidNeighbors = 0;
        for (int[] off : offsets) {
            int nx = bx + off[0];
            int nz = bz + off[1];
            if (!Bukkit.isOwnedByCurrentRegion(world, nx >> 4, nz >> 4)) {
                continue;
            }
            checked++;
            boolean foundSupport = false;
            for (int dy = 1; dy >= -2; dy--) {
                int checkY = y + dy;
                if (checkY <= world.getMinHeight()) {
                    continue;
                }
                Block neighbor = world.getBlockAt(nx, checkY, nz);
                if (neighbor.isLiquid()) {
                    break;
                }
                if (isSafeLandMaterial(neighbor.getType())) {
                    foundSupport = true;
                    break;
                }
            }
            if (foundSupport) {
                solidNeighbors++;
            }
        }
        return checked == 0 || solidNeighbors >= Math.min(2, checked);
    }

    static boolean isSafeLandMaterial(Material type) {
        if (type == null || !type.isSolid()) {
            return false;
        }
        return switch (type) {
            case WATER, LAVA, MAGMA_BLOCK, CACTUS, POWDER_SNOW,
                 ICE, PACKED_ICE, BLUE_ICE, FROSTED_ICE,
                 CAMPFIRE, SOUL_CAMPFIRE, SWEET_BERRY_BUSH, POINTED_DRIPSTONE,
                 FIRE, SOUL_FIRE, LILY_PAD, BAMBOO -> false;
            default -> !Tag.LEAVES.isTagged(type);
        };
    }

    private static boolean isClearableHeadroom(Material type) {
        return type.isAir() || !type.isSolid() || Tag.LEAVES.isTagged(type) || type == Material.VINE;
    }

    /**
     * Resolves a safe surface spawn location inside the owning chunk's region thread.
     */
    public CompletableFuture<Location> resolveSafeSurface(World world, int x, int z) {
        CompletableFuture<Location> future = new CompletableFuture<>();
        int cx = x >> 4;
        int cz = z >> 4;
        world.getChunkAtAsync(cx, cz, true).whenComplete((chunk, err) -> {
            if (err != null) {
                future.completeExceptionally(err);
                return;
            }
            Bukkit.getRegionScheduler().run(plugin, world, cx, cz, task -> {
                int y = descendToSurfaceY(world, x, z);

                Block surface = world.getBlockAt(x, y, z);
                if (!isSafeLandMaterial(surface.getType())) {
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            Block pad = world.getBlockAt(x + dx, y, z + dz);
                            if (Bukkit.isOwnedByCurrentRegion(pad.getLocation())) {
                                pad.setType(Material.STONE, false);
                            }
                        }
                    }
                }
                // Clear headroom so players never suffocate in foliage or fluids
                Block feet = world.getBlockAt(x, y + 1, z);
                Block head = world.getBlockAt(x, y + 2, z);
                if (!feet.getType().isAir()) {
                    feet.setType(Material.AIR, false);
                }
                if (!head.getType().isAir()) {
                    head.setType(Material.AIR, false);
                }
                future.complete(new Location(world, x + 0.5, y + 1.05, z + 0.5));
            });
        });
        return future;
    }

    /**
     * Unloads a world without saving using Canvas's async unload API (with retries if players
     * are still detaching), then deletes its folder off-thread.
     */
    public CompletableFuture<Boolean> unloadAndDelete(World world) {
        if (world == null) {
            return CompletableFuture.completedFuture(true);
        }
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        attemptUnload(world, world.getName(), world.getWorldFolder().toPath(), 1, future);
        return future;
    }

    private static final boolean HAS_CANVAS_UNLOAD = detectCanvasUnload();

    private static boolean detectCanvasUnload() {
        try {
            Class.forName("io.canvasmc.canvas.WorldUnloadResult");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private void attemptUnload(World world, String name, Path folder, int attempt, CompletableFuture<Boolean> future) {
        if (!plugin.isEnabled()) {
            future.complete(false);
            return;
        }
        Bukkit.getGlobalRegionScheduler().run(plugin, task -> {
            if (Bukkit.getWorld(name) == null) {
                deleteAsync(folder, future);
                return;
            }
            if (HAS_CANVAS_UNLOAD) {
                CanvasWorldUnloader.unloadAsync(world, (ok, reason) -> {
                    if (ok) {
                        deleteAsync(folder, future);
                        return;
                    }
                    boolean retryable = reason != null && reason.startsWith("RETRY:");
                    if (retryable && attempt < 4 && plugin.isEnabled()) {
                        Bukkit.getGlobalRegionScheduler().runDelayed(
                            plugin,
                            retryTask -> attemptUnload(world, name, folder, attempt + 1, future),
                            20L
                        );
                        return;
                    }
                    plugin.getLogger().warning("unloadWorldAsync failed for " + name + " after " + attempt + " attempt(s): " + reason);
                    future.complete(false);
                });
                return;
            }
            // Standard Paper / Purpur synchronous unload on GlobalRegionScheduler (main thread)
            if (Bukkit.unloadWorld(world, false)) {
                deleteAsync(folder, future);
                return;
            }
            if (attempt < 4 && plugin.isEnabled()) {
                Bukkit.getGlobalRegionScheduler().runDelayed(
                    plugin,
                    retryTask -> attemptUnload(world, name, folder, attempt + 1, future),
                    20L
                );
                return;
            }
            plugin.getLogger().warning("unloadWorld failed for " + name + " after " + attempt + " attempt(s).");
            future.complete(false);
        });
    }

    public CompletableFuture<Void> unloadAndDelete(MatchWorlds worlds) {
        if (worlds == null) {
            return CompletableFuture.completedFuture(null);
        }
        CompletableFuture<Boolean> overworld = unloadAndDelete(worlds.overworld());
        CompletableFuture<Boolean> nether = unloadAndDelete(worlds.nether());
        return CompletableFuture.allOf(overworld, nether);
    }

    private void deleteAsync(Path folder, CompletableFuture<Boolean> future) {
        if (!plugin.isEnabled()) {
            future.complete(false);
            return;
        }
        Bukkit.getAsyncScheduler().runNow(plugin, task -> {
            boolean ok = deleteDirectoryQuietly(folder);
            future.complete(ok);
        });
    }

    private boolean deleteDirectoryQuietly(Path dir) {
        if (!Files.exists(dir)) {
            return true;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                }
            });
            return !Files.exists(dir);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to delete world folder " + dir.getFileName(), e);
            return false;
        }
    }

    private String nextWorldName(String prefix) {
        String slotA = prefix + "a";
        String slotB = prefix + "b";
        int seq = worldSequence.getAndIncrement();
        String first = (seq % 2 == 1) ? slotA : slotB;
        String second = (seq % 2 == 1) ? slotB : slotA;

        Path container = Bukkit.getWorldContainer().toPath();
        if (Bukkit.getWorld(first) == null && !Files.exists(container.resolve(first))) {
            return first;
        }
        if (Bukkit.getWorld(second) == null && !Files.exists(container.resolve(second))) {
            return second;
        }
        return prefix + seq;
    }

    private boolean isRejectedBiome(Biome biome, List<String> rejectedPatterns) {
        String key = biome.key().value().toLowerCase(Locale.ROOT);
        for (String pattern : rejectedPatterns) {
            if (key.contains(pattern)) {
                return true;
            }
        }
        return false;
    }
}
