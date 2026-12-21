package dev.simpleuhc.scenario;

import dev.simpleuhc.SimpleUHC;
import dev.simpleuhc.match.MatchEngine;
import dev.simpleuhc.match.TeamManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ScenarioListener implements Listener {

    private static final int MAX_TIMBER_LOGS = 96;
    private static final long TIMEBOMB_DELAY_TICKS = 30L * 20L;

    private record BlockKey(UUID worldId, int x, int y, int z) {
        static BlockKey of(Block block) {
            return new BlockKey(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        }
    }

    private final SimpleUHC plugin;
    private final MatchEngine matchEngine;
    private final ScenarioManager scenarioManager;
    private final TeamManager teamManager;
    private final Map<BlockKey, UUID> safeLootOwners = new ConcurrentHashMap<>();

    public ScenarioListener(
        SimpleUHC plugin,
        MatchEngine matchEngine,
        ScenarioManager scenarioManager,
        TeamManager teamManager
    ) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.scenarioManager = scenarioManager;
        this.teamManager = teamManager;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (!matchEngine.isMatchWorld(block.getWorld())) {
            return;
        }

        if (scenarioManager.isActive(Scenario.CUTCLEAN)) {
            Material smelted = smeltedOre(block.getType());
            if (smelted != null) {
                event.setDropItems(false);
                event.setExpToDrop(0);
                Location dropLoc = block.getLocation().add(0.5, 0.5, 0.5);
                block.getWorld().dropItemNaturally(dropLoc, new ItemStack(smelted, 1));
                block.getWorld().spawn(dropLoc, ExperienceOrb.class, orb -> orb.setExperience(2));
                return;
            }
        }

        if (scenarioManager.isActive(Scenario.TIMBER) && Tag.LOGS.isTagged(block.getType())) {
            chopTree(block);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onEntityDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof Player) {
            return;
        }
        if (!matchEngine.isMatchWorld(event.getEntity().getWorld()) || !scenarioManager.isActive(Scenario.CUTCLEAN)) {
            return;
        }
        List<ItemStack> drops = event.getDrops();
        for (int i = 0; i < drops.size(); i++) {
            ItemStack stack = drops.get(i);
            Material cooked = cookedFood(stack.getType());
            if (cooked != null) {
                drops.set(i, new ItemStack(cooked, stack.getAmount()));
            }
        }
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player)) {
            return;
        }
        if (!matchEngine.isMatchWorld(player.getWorld())) {
            return;
        }
        ItemStack result = event.getInventory().getResult();
        if (result == null) {
            return;
        }

        if (scenarioManager.isActive(Scenario.BOWLESS) && result.getType() == Material.BOW) {
            event.getInventory().setResult(null);
            return;
        }

        if (scenarioManager.isActive(Scenario.HASTEYBOYS) && isHasteyTool(result.getType())) {
            ItemStack enchanted = result.clone();
            enchanted.addUnsafeEnchantment(Enchantment.EFFICIENCY, 3);
            enchanted.addUnsafeEnchantment(Enchantment.UNBREAKING, 1);
            event.getInventory().setResult(enchanted);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onBowShoot(EntityShootBowEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (matchEngine.isMatchWorld(player.getWorld()) && scenarioManager.isActive(Scenario.BOWLESS)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onFireDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (!matchEngine.isMatchWorld(player.getWorld()) || !scenarioManager.isActive(Scenario.FIRELESS)) {
            return;
        }
        DamageType type = event.getDamageSource().getDamageType();
        if (type == DamageType.IN_FIRE
            || type == DamageType.ON_FIRE
            || type == DamageType.LAVA
            || type == DamageType.HOT_FLOOR
            || type == DamageType.CAMPFIRE) {
            event.setCancelled(true);
            player.setFireTicks(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerDeathTimebomb(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        if (!matchEngine.isMatchWorld(victim.getWorld()) || !scenarioManager.isActive(Scenario.TIMEBOMB)) {
            return;
        }
        List<ItemStack> loot = new ArrayList<>(event.getDrops());
        event.getDrops().clear();

        Location loc = victim.getLocation().toBlockLocation();
        Block primary = loc.getBlock();
        if (!Bukkit.isOwnedByCurrentRegion(primary.getLocation())) {
            return;
        }
        primary.setType(Material.CHEST, false);
        if (!(primary.getState() instanceof Chest chest)) {
            return;
        }

        Inventory inv = chest.getBlockInventory();
        for (ItemStack item : loot) {
            if (item == null || item.getType().isAir()) {
                continue;
            }
            Map<Integer, ItemStack> overflow = inv.addItem(item);
            for (ItemStack extra : overflow.values()) {
                loc.getWorld().dropItemNaturally(loc.clone().add(0.5, 1.0, 0.5), extra);
            }
        }

        BlockKey chestKey = BlockKey.of(primary);
        Player killer = victim.getKiller();
        if (scenarioManager.isActive(Scenario.SAFELOOT) && killer != null) {
            safeLootOwners.put(chestKey, killer.getUniqueId());
        }

        Bukkit.getRegionScheduler().runDelayed(plugin, loc, task -> {
            safeLootOwners.remove(chestKey);
            if (!matchEngine.isMatchWorld(loc.getWorld())) {
                return;
            }
            Block target = loc.getBlock();
            if (target.getType() == Material.CHEST && target.getState() instanceof Chest c) {
                c.getBlockInventory().clear();
                target.setType(Material.AIR, false);
                loc.getWorld().createExplosion(loc.clone().add(0.5, 0.5, 0.5), 4.0f, false, true);
            }
        }, TIMEBOMB_DELAY_TICKS);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChestOpen(PlayerInteractEvent event) {
        Block clicked = event.getClickedBlock();
        if (clicked == null || clicked.getType() != Material.CHEST) {
            return;
        }
        UUID owner = safeLootOwners.get(BlockKey.of(clicked));
        if (owner == null) {
            return;
        }
        Player player = event.getPlayer();
        if (player.getUniqueId().equals(owner) || teamManager.areTeammates(player.getUniqueId(), owner)) {
            return;
        }
        event.setCancelled(true);
        plugin.messages().send(player, "match.safeloot-blocked");
    }

    private void chopTree(Block origin) {
        Deque<Block> queue = new ArrayDeque<>();
        Set<Block> visited = new HashSet<>();
        queue.add(origin);
        visited.add(origin);
        int broken = 0;

        while (!queue.isEmpty() && broken < MAX_TIMBER_LOGS) {
            Block current = queue.poll();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = 0; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) {
                            continue;
                        }
                        Block neighbor = current.getRelative(dx, dy, dz);
                        if (visited.contains(neighbor)) {
                            continue;
                        }
                        if (!Tag.LOGS.isTagged(neighbor.getType())) {
                            continue;
                        }
                        if (!Bukkit.isOwnedByCurrentRegion(neighbor.getLocation())) {
                            continue;
                        }
                        visited.add(neighbor);
                        neighbor.breakNaturally();
                        broken++;
                        queue.add(neighbor);
                    }
                }
            }
        }
    }

    private static Material smeltedOre(Material type) {
        return switch (type) {
            case IRON_ORE, DEEPSLATE_IRON_ORE -> Material.IRON_INGOT;
            case GOLD_ORE, DEEPSLATE_GOLD_ORE -> Material.GOLD_INGOT;
            case COPPER_ORE, DEEPSLATE_COPPER_ORE -> Material.COPPER_INGOT;
            default -> null;
        };
    }

    private static Material cookedFood(Material type) {
        return switch (type) {
            case BEEF -> Material.COOKED_BEEF;
            case PORKCHOP -> Material.COOKED_PORKCHOP;
            case CHICKEN -> Material.COOKED_CHICKEN;
            case MUTTON -> Material.COOKED_MUTTON;
            case RABBIT -> Material.COOKED_RABBIT;
            case POTATO -> Material.BAKED_POTATO;
            default -> null;
        };
    }

    private static boolean isHasteyTool(Material type) {
        String name = type.name();
        return name.endsWith("_PICKAXE") || name.endsWith("_AXE") || name.endsWith("_SHOVEL") || name.endsWith("_HOE");
    }
}
