package dev.uhcroyale.world;

import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.config.PluginConfig;
import dev.uhcroyale.match.GoldenHeadRecipe;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

/**
 * Spawns beacon-lit UHC supply crates (scattered in Overworld Meetup + contested center in Deathmatch)
 * and supports custom ItemEdit items saved directly via {@code /uhc crate addhand}.
 */
public final class SupplyCrateManager {

    public record LootEntry(String id, int weight, ItemStack item, boolean custom) {}

    public record CratePos(UUID worldUid, int x, int y, int z) {
        public static CratePos of(Block block) {
            return new CratePos(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        }
    }

    private static final class ActiveCrate {
        final CratePos chestPos;
        final boolean inDeathmatchArena;
        final List<CratePos> structureBlocks = new ArrayList<>();
        final Map<CratePos, BlockData> restoreData = new HashMap<>();

        ActiveCrate(CratePos chestPos, boolean inDeathmatchArena) {
            this.chestPos = chestPos;
            this.inDeathmatchArena = inDeathmatchArena;
        }
    }

    private final UHCRoyale plugin;
    private final DeathmatchArena deathmatchArena;
    private final GoldenHeadRecipe goldenHeadRecipe;

    private final List<LootEntry> customEntries = new ArrayList<>();
    private final Map<CratePos, ActiveCrate> cratesByChest = new ConcurrentHashMap<>();
    private final Set<CratePos> protectedBlocks = ConcurrentHashMap.newKeySet();
    private final AtomicLong dropGeneration = new AtomicLong(0L);

    public SupplyCrateManager(UHCRoyale plugin, DeathmatchArena deathmatchArena, GoldenHeadRecipe goldenHeadRecipe) {
        this.plugin = plugin;
        this.deathmatchArena = deathmatchArena;
        this.goldenHeadRecipe = goldenHeadRecipe;
        reloadLoot();
    }

    public synchronized void reloadLoot() {
        customEntries.clear();
        File file = lootFile();
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = yaml.getConfigurationSection("items");
        if (sec == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            int weight = Math.max(1, sec.getInt(id + ".weight", 10));
            ItemStack item = sec.getItemStack(id + ".item");
            if (item != null && !item.getType().isAir()) {
                customEntries.add(new LootEntry(id, weight, item.clone(), true));
            }
        }
    }

    public synchronized String addCustomItem(ItemStack heldItem, int weight) {
        File file = lootFile();
        YamlConfiguration yaml = file.exists() ? YamlConfiguration.loadConfiguration(file) : new YamlConfiguration();
        String id = nextCustomId(yaml);
        int safeWeight = Math.max(1, Math.min(1000, weight));
        yaml.set("items." + id + ".weight", safeWeight);
        yaml.set("items." + id + ".item", heldItem.clone());
        saveLootFile(yaml);
        reloadLoot();
        return id;
    }

    public synchronized boolean removeCustomItem(String id) {
        File file = lootFile();
        if (!file.exists()) {
            return false;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        if (!yaml.contains("items." + id)) {
            return false;
        }
        yaml.set("items." + id, null);
        saveLootFile(yaml);
        reloadLoot();
        return true;
    }

    public synchronized List<LootEntry> listCustomEntries() {
        return List.copyOf(customEntries);
    }

    /**
     * Animates a supply crate falling from the sky (BlockDisplay + trail particles) and materializes
     * the beacon-lit chest on touchdown. Completes with the resolved chest location upon landing.
     */
    public CompletableFuture<Location> spawnCrateAt(World world, int x, int z, boolean inDeathmatchArena, int referenceY) {
        CompletableFuture<Location> future = new CompletableFuture<>();
        if (world == null || !plugin.isEnabled()) {
            future.complete(null);
            return future;
        }
        int cx = x >> 4;
        int cz = z >> 4;
        world.getChunkAtAsync(cx, cz, true).whenComplete((chunk, err) -> {
            if (err != null || !plugin.isEnabled()) {
                future.complete(null);
                return;
            }
            Bukkit.getRegionScheduler().run(plugin, world, cx, cz, task -> {
                int[] drySpot = resolveDryCrateSpot(world, x, z, inDeathmatchArena, referenceY);
                if (drySpot == null) {
                    future.complete(null);
                    return;
                }
                animateSkyDrop(world, drySpot[0], drySpot[1], drySpot[2], inDeathmatchArena, future);
            });
        });
        return future;
    }

    private void animateSkyDrop(
        World world,
        int x,
        int groundY,
        int z,
        boolean inDeathmatchArena,
        CompletableFuture<Location> future
    ) {
        int chestY = groundY + 1;
        float dropHeight = 28.0f;
        int dropTicks = 30;
        long gen = dropGeneration.get();
        Location anchor = new Location(world, x, chestY, z);

        BlockDisplay display = world.spawn(anchor, BlockDisplay.class, bd -> {
            bd.setBlock(Material.CHEST.createBlockData());
            bd.setBrightness(new Display.Brightness(15, 15));
            bd.setViewRange(3.0f);
            bd.setTransformation(new Transformation(
                new Vector3f(0f, dropHeight, 0f),
                new Quaternionf(),
                new Vector3f(1f, 1f, 1f),
                new Quaternionf()
            ));
        });

        // Kick off smooth client-side 60fps glide on the next tick so clients receive the high start position first
        Bukkit.getRegionScheduler().runDelayed(plugin, world, x >> 4, z >> 4, t -> {
            if (display.isValid() && dropGeneration.get() == gen) {
                display.setInterpolationDelay(0);
                display.setInterpolationDuration(dropTicks);
                display.setTransformation(new Transformation(
                    new Vector3f(0f, 0f, 0f),
                    new Quaternionf(),
                    new Vector3f(1f, 1f, 1f),
                    new Quaternionf()
                ));
            }
        }, 1L);

        AtomicInteger step = new AtomicInteger(0);
        int totalSteps = dropTicks / 2;
        Bukkit.getRegionScheduler().runAtFixedRate(plugin, world, x >> 4, z >> 4, task -> {
            if (!plugin.isEnabled() || !display.isValid() || dropGeneration.get() != gen) {
                if (display.isValid()) {
                    display.remove();
                }
                task.cancel();
                if (!future.isDone()) {
                    future.complete(null);
                }
                return;
            }
            int current = step.incrementAndGet();
            double progress = Math.min(1.0, (double) current / totalSteps);
            double curY = chestY + 0.5 + (dropHeight * (1.0 - progress));
            Location trailLoc = new Location(world, x + 0.5, curY, z + 0.5);
            world.spawnParticle(Particle.CLOUD, trailLoc, 3, 0.25, 0.15, 0.25, 0.01);
            world.spawnParticle(Particle.END_ROD, trailLoc, 2, 0.2, 0.2, 0.2, 0.01);

            if (current >= totalSteps) {
                task.cancel();
                display.remove();
                Location chestLoc = placeBeaconCrate(world, x, groundY, z, inDeathmatchArena);
                world.spawnParticle(Particle.CLOUD, chestLoc, 24, 0.9, 0.35, 0.9, 0.06);
                world.spawnParticle(Particle.FIREWORK, chestLoc.clone().add(0, 0.5, 0), 16, 0.4, 0.8, 0.4, 0.08);
                world.playSound(chestLoc, Sound.BLOCK_ANVIL_LAND, SoundCategory.BLOCKS, 0.65f, 0.85f);
                world.playSound(chestLoc, Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.BLOCKS, 0.85f, 1.15f);
                future.complete(chestLoc);
            }
        }, 2L, 2L);
    }

    private int[] resolveDryCrateSpot(World world, int originX, int originZ, boolean inDeathmatchArena, int referenceY) {
        int minX = (originX >> 4) << 4;
        int minZ = (originZ >> 4) << 4;
        int maxX = minX + 15;
        int maxZ = minZ + 15;
        for (int radius = 0; radius <= 6; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (radius > 0 && Math.abs(dx) != radius && Math.abs(dz) != radius) {
                        continue;
                    }
                    int tx = originX + dx;
                    int tz = originZ + dz;
                    if (tx < minX || tx > maxX || tz < minZ || tz > maxZ) {
                        continue;
                    }
                    int gy = resolveGroundY(world, tx, tz, inDeathmatchArena, referenceY);
                    if (gy <= world.getMinHeight() + 2 || gy >= world.getMaxHeight() - 3) {
                        continue;
                    }
                    Block ground = world.getBlockAt(tx, gy, tz);
                    Block above = world.getBlockAt(tx, gy + 1, tz);
                    if (!ground.isLiquid() && !ground.isPassable() && !above.isLiquid()) {
                        return new int[]{tx, gy, tz};
                    }
                }
            }
        }
        return null;
    }

    private int resolveGroundY(World world, int x, int z, boolean inDeathmatchArena, int referenceY) {
        int highest = world.getHighestBlockYAt(x, z);
        if (inDeathmatchArena && Math.abs(highest - referenceY) > 32) {
            int y = referenceY;
            for (int up = 0; up < 16; up++) {
                if (world.getBlockAt(x, y, z).isPassable() && world.getBlockAt(x, y + 1, z).isPassable()) {
                    break;
                }
                y++;
            }
            for (int down = 0; down < 16 && y > world.getMinHeight() + 2; down++) {
                if (!world.getBlockAt(x, y - 1, z).isPassable()) {
                    break;
                }
                y--;
            }
            return y - 1;
        }
        int y = highest;
        while (y > world.getMinHeight() + 2) {
            Material mat = world.getBlockAt(x, y, z).getType();
            if (mat.isAir() || Tag.LEAVES.isTagged(mat) || mat == Material.VINE) {
                y--;
            } else {
                break;
            }
        }
        return y;
    }

    private Location placeBeaconCrate(World world, int x, int groundY, int z, boolean inDeathmatchArena) {
        int beaconY = groundY;
        int baseY = groundY - 1;
        int chestY = groundY + 1;

        Block chestBlock = world.getBlockAt(x, chestY, z);
        CratePos chestPos = CratePos.of(chestBlock);
        ActiveCrate crate = new ActiveCrate(chestPos, inDeathmatchArena);

        // 3x3 iron base directly beneath the beacon so the light beam activates immediately
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                Block base = world.getBlockAt(x + dx, baseY, z + dz);
                if (!Bukkit.isOwnedByCurrentRegion(base.getLocation())) {
                    continue;
                }
                recordCrateBlock(crate, base, inDeathmatchArena);
                base.setType(Material.IRON_BLOCK, false);
                protectedBlocks.add(CratePos.of(base));
            }
        }

        // Clear foliage directly above chest so the beacon light reaches open sky
        int topY = world.getHighestBlockYAt(x, z);
        for (int y = chestY + 1; y <= topY; y++) {
            Block above = world.getBlockAt(x, y, z);
            Material mat = above.getType();
            if (Tag.LEAVES.isTagged(mat) || mat == Material.VINE || Tag.LOGS.isTagged(mat)) {
                recordCrateBlock(crate, above, inDeathmatchArena);
                above.setType(Material.AIR, false);
            }
        }

        Block beacon = world.getBlockAt(x, beaconY, z);
        recordCrateBlock(crate, beacon, inDeathmatchArena);
        beacon.setType(Material.BEACON, false);
        protectedBlocks.add(CratePos.of(beacon));

        recordCrateBlock(crate, chestBlock, inDeathmatchArena);
        chestBlock.setType(Material.CHEST, false);

        BlockState state = chestBlock.getState();
        if (state instanceof Chest chest) {
            fillLoot(chest.getBlockInventory());
        }

        cratesByChest.put(chestPos, crate);
        return new Location(world, x + 0.5, chestY + 0.5, z + 0.5);
    }

    private void recordCrateBlock(ActiveCrate crate, Block block, boolean inDeathmatchArena) {
        CratePos pos = CratePos.of(block);
        BlockData original = block.getBlockData().clone();
        crate.structureBlocks.add(pos);
        crate.restoreData.put(pos, original);
        if (inDeathmatchArena) {
            deathmatchArena.recordOriginal(block, original, false);
        }
    }

    private void fillLoot(Inventory inv) {
        PluginConfig.SupplyCrates cfg = plugin.pluginConfig().supplyCrates();
        List<LootEntry> pool = buildEffectivePool(cfg);
        if (pool.isEmpty()) {
            return;
        }
        int minItems = cfg.minItems();
        int maxItems = Math.max(minItems, cfg.maxItems());
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int rolls = minItems + (maxItems > minItems ? rng.nextInt(maxItems - minItems + 1) : 0);

        List<LootEntry> remaining = new ArrayList<>(pool);
        List<Integer> slots = new ArrayList<>(27);
        for (int s = 0; s < inv.getSize(); s++) {
            slots.add(s);
        }

        for (int i = 0; i < rolls && !remaining.isEmpty() && !slots.isEmpty(); i++) {
            LootEntry picked = pickWeighted(remaining, rng);
            remaining.remove(picked);
            int slotIdx = rng.nextInt(slots.size());
            int slot = slots.remove(slotIdx);
            inv.setItem(slot, picked.item().clone());
        }
    }

    private List<LootEntry> buildEffectivePool(PluginConfig.SupplyCrates cfg) {
        List<LootEntry> pool = new ArrayList<>();
        synchronized (this) {
            pool.addAll(customEntries);
        }
        if (cfg.includeDefaultLoot() || pool.isEmpty()) {
            pool.addAll(defaultLootPool());
        }
        return pool;
    }

    private List<LootEntry> defaultLootPool() {
        List<LootEntry> defaults = new ArrayList<>();
        PluginConfig.GoldenHead headCfg = plugin.pluginConfig().rules().goldenHead();
        if (headCfg.enabled()) {
            defaults.add(new LootEntry("default_ghead", 12, goldenHeadRecipe.createGoldenHead(headCfg, plugin.messages()), false));
        }
        defaults.add(new LootEntry("default_gapples", 16, new ItemStack(Material.GOLDEN_APPLE, 2), false));
        defaults.add(new LootEntry("default_pearls", 12, new ItemStack(Material.ENDER_PEARL, 2), false));
        defaults.add(new LootEntry("default_heal_pot", 12, potion(Material.SPLASH_POTION, PotionType.STRONG_HEALING), false));
        defaults.add(new LootEntry("default_speed_pot", 10, potion(Material.POTION, PotionType.STRONG_SWIFTNESS), false));
        defaults.add(new LootEntry("default_sharp2", 8, enchantedBook(Enchantment.SHARPNESS, 2), false));
        defaults.add(new LootEntry("default_power2", 8, enchantedBook(Enchantment.POWER, 2), false));
        defaults.add(new LootEntry("default_prot2", 8, enchantedBook(Enchantment.PROTECTION, 2), false));
        defaults.add(new LootEntry("default_xp", 14, new ItemStack(Material.EXPERIENCE_BOTTLE, 8), false));
        defaults.add(new LootEntry("default_arrows", 14, new ItemStack(Material.ARROW, 24), false));
        defaults.add(new LootEntry("default_diamonds", 8, new ItemStack(Material.DIAMOND, 3), false));
        defaults.add(new LootEntry("default_gold", 12, new ItemStack(Material.GOLD_INGOT, 8), false));
        return defaults;
    }

    private static ItemStack potion(Material mat, PotionType type) {
        ItemStack stack = new ItemStack(mat, 1);
        if (stack.getItemMeta() instanceof PotionMeta meta) {
            meta.setBasePotionType(type);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private static ItemStack enchantedBook(Enchantment enchantment, int level) {
        ItemStack stack = new ItemStack(Material.ENCHANTED_BOOK, 1);
        if (stack.getItemMeta() instanceof EnchantmentStorageMeta meta) {
            meta.addStoredEnchant(enchantment, level, true);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private LootEntry pickWeighted(List<LootEntry> entries, ThreadLocalRandom rng) {
        int totalWeight = 0;
        for (LootEntry e : entries) {
            totalWeight += Math.max(1, e.weight());
        }
        int roll = rng.nextInt(Math.max(1, totalWeight));
        int cursor = 0;
        for (LootEntry e : entries) {
            cursor += Math.max(1, e.weight());
            if (roll < cursor) {
                return e;
            }
        }
        return entries.getLast();
    }

    public boolean isProtectedStructureBlock(Block block) {
        return block != null && !protectedBlocks.isEmpty() && protectedBlocks.contains(CratePos.of(block));
    }

    public boolean isAdjacentToCrateChest(Block block) {
        if (block == null || cratesByChest.isEmpty()) {
            return false;
        }
        UUID uid = block.getWorld().getUID();
        int x = block.getX();
        int y = block.getY();
        int z = block.getZ();
        return cratesByChest.containsKey(new CratePos(uid, x + 1, y, z))
            || cratesByChest.containsKey(new CratePos(uid, x - 1, y, z))
            || cratesByChest.containsKey(new CratePos(uid, x, y, z + 1))
            || cratesByChest.containsKey(new CratePos(uid, x, y, z - 1));
    }

    /**
     * When a player finishes looting a supply crate chest (empty on close), extinguish its beacon beam
     * and restore its structure blocks cleanly.
     */
    public void handleChestClose(Block chestBlock, Inventory inv) {
        if (cratesByChest.isEmpty() || chestBlock == null || !inv.isEmpty()) {
            return;
        }
        CratePos pos = CratePos.of(chestBlock);
        ActiveCrate crate = cratesByChest.remove(pos);
        if (crate == null) {
            return;
        }
        cleanupCrate(chestBlock.getWorld(), crate);
    }

    /**
     * If a player breaks the crate chest directly, clear its beacon beam once its drops spill out.
     */
    public void handleChestBreak(Block chestBlock) {
        if (cratesByChest.isEmpty() || chestBlock == null) {
            return;
        }
        ActiveCrate crate = cratesByChest.remove(CratePos.of(chestBlock));
        if (crate == null) {
            return;
        }
        // Delay 1 tick so chest contents drop normally before restoring base/beacon
        World world = chestBlock.getWorld();
        Bukkit.getRegionScheduler().runDelayed(
            plugin, world, chestBlock.getX() >> 4, chestBlock.getZ() >> 4,
            task -> cleanupCrate(world, crate), 1L
        );
    }

    private void cleanupCrate(World world, ActiveCrate crate) {
        for (CratePos pos : crate.structureBlocks) {
            protectedBlocks.remove(pos);
        }
        if (world == null || !plugin.isEnabled()) {
            return;
        }
        // Group by chunk so every modified block (even across chunk boundaries) restores its exact original BlockData
        Map<Long, List<CratePos>> byChunk = new HashMap<>();
        for (CratePos pos : crate.structureBlocks) {
            long key = (((long) (pos.x() >> 4)) << 32) ^ ((pos.z() >> 4) & 0xFFFFFFFFL);
            byChunk.computeIfAbsent(key, k -> new ArrayList<>()).add(pos);
        }
        for (var entry : byChunk.entrySet()) {
            int cx = (int) (entry.getKey() >> 32);
            int cz = (int) entry.getKey().longValue();
            List<CratePos> list = entry.getValue();
            Bukkit.getRegionScheduler().run(plugin, world, cx, cz, task -> {
                for (CratePos pos : list) {
                    Block b = world.getBlockAt(pos.x(), pos.y(), pos.z());
                    BlockData orig = crate.restoreData.get(pos);
                    if (orig != null) {
                        b.setBlockData(orig, false);
                    } else {
                        b.setType(Material.AIR, false);
                    }
                }
            });
        }
    }

    public void clearAll() {
        dropGeneration.incrementAndGet();
        cratesByChest.clear();
        protectedBlocks.clear();
    }

    private File lootFile() {
        return new File(plugin.getDataFolder(), "crates.yml");
    }

    private String nextCustomId(YamlConfiguration yaml) {
        int i = 1;
        while (yaml.contains("items.item_" + i)) {
            i++;
        }
        return "item_" + i;
    }

    private void saveLootFile(YamlConfiguration yaml) {
        try {
            if (!plugin.getDataFolder().exists()) {
                plugin.getDataFolder().mkdirs();
            }
            yaml.save(lootFile());
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Failed to save crates.yml", e);
        }
    }
}
