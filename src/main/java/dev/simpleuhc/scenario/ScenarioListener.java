package dev.simpleuhc.scenario;

import dev.simpleuhc.match.MatchEngine;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class ScenarioListener implements Listener {

    private static final int MAX_TIMBER_LOGS = 96;

    private final MatchEngine matchEngine;
    private final ScenarioManager scenarioManager;

    public ScenarioListener(MatchEngine matchEngine, ScenarioManager scenarioManager) {
        this.matchEngine = matchEngine;
        this.scenarioManager = scenarioManager;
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
        if (!matchEngine.isMatchWorld(player.getWorld()) || !scenarioManager.isActive(Scenario.HASTEYBOYS)) {
            return;
        }
        ItemStack result = event.getInventory().getResult();
        if (result == null || !isHasteyTool(result.getType())) {
            return;
        }
        ItemStack enchanted = result.clone();
        enchanted.addUnsafeEnchantment(Enchantment.EFFICIENCY, 3);
        enchanted.addUnsafeEnchantment(Enchantment.UNBREAKING, 1);
        event.getInventory().setResult(enchanted);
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
                        if (visited.contains(neighbor) || !Tag.LOGS.isTagged(neighbor.getType())) {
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
