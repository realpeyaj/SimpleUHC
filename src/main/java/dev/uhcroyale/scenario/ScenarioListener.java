package dev.uhcroyale.scenario;

import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.match.MatchEngine;
import dev.uhcroyale.world.OreBoostPopulator;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.world.WorldInitEvent;
import org.bukkit.inventory.EnchantingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

public final class ScenarioListener implements Listener {

    private final UHCRoyale plugin;
    private final MatchEngine matchEngine;
    private final ScenarioManager scenarioManager;
    private final OreBoostPopulator oreBoostPopulator;
    private final NamespacedKey autoLapisKey;

    public ScenarioListener(UHCRoyale plugin, MatchEngine matchEngine, ScenarioManager scenarioManager) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.scenarioManager = scenarioManager;
        this.oreBoostPopulator = new OreBoostPopulator(scenarioManager);
        this.autoLapisKey = new NamespacedKey(plugin, "auto_lapis");
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onWorldInit(WorldInitEvent event) {
        World world = event.getWorld();
        if (world.getEnvironment() != World.Environment.NORMAL) {
            return;
        }
        String prefix = plugin.pluginConfig().worlds().matchWorldPrefix();
        if (world.getName().startsWith(prefix) && !world.getPopulators().contains(oreBoostPopulator)) {
            world.getPopulators().add(oreBoostPopulator);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (!matchEngine.isMatchWorld(block.getWorld()) || !scenarioManager.isActive(Scenario.CUTCLEAN)) {
            return;
        }
        Material smelted = smeltedOre(block.getType());
        if (smelted != null) {
            Player player = event.getPlayer();
            ItemStack tool = player.getInventory().getItemInMainHand();
            var naturalDrops = block.getDrops(tool, player);
            if (naturalDrops.isEmpty() || tool.containsEnchantment(Enchantment.SILK_TOUCH)) {
                return;
            }
            int amount = 0;
            for (ItemStack drop : naturalDrops) {
                amount += drop.getAmount();
            }
            event.setDropItems(false);
            event.setExpToDrop(0);
            Location dropLoc = block.getLocation().add(0.5, 0.5, 0.5);
            block.getWorld().dropItemNaturally(dropLoc, new ItemStack(smelted, Math.max(1, amount)));
            block.getWorld().spawn(dropLoc, ExperienceOrb.class, orb -> orb.setExperience(2));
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

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onEnchantOpen(InventoryOpenEvent event) {
        if (!(event.getInventory() instanceof EnchantingInventory inv)) {
            return;
        }
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        if (!matchEngine.isMatchWorld(player.getWorld()) || !scenarioManager.isActive(Scenario.AUTO_LAPIS)) {
            return;
        }
        if (inv.getSecondary() == null || inv.getSecondary().getType().isAir()) {
            inv.setSecondary(createAutoLapis());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEnchantClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory() instanceof EnchantingInventory inv)) {
            return;
        }
        if (!isAutoLapis(inv.getSecondary())) {
            return;
        }
        if (event.getRawSlot() == 1 || isAutoLapis(event.getCurrentItem()) || isAutoLapis(event.getCursor())) {
            event.setCancelled(true);
            return;
        }
        if (event.getAction() == InventoryAction.COLLECT_TO_CURSOR
            && event.getCursor() != null
            && event.getCursor().getType() == Material.LAPIS_LAZULI) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEnchantDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory() instanceof EnchantingInventory inv
            && isAutoLapis(inv.getSecondary())
            && event.getRawSlots().contains(1)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEnchantItem(EnchantItemEvent event) {
        if (!(event.getInventory() instanceof EnchantingInventory inv)) {
            return;
        }
        if (!isAutoLapis(inv.getSecondary())) {
            return;
        }
        Player enchanter = event.getEnchanter();
        enchanter.getScheduler().run(plugin, task -> {
            if (enchanter.isOnline() && enchanter.getOpenInventory().getTopInventory() == inv) {
                inv.setSecondary(createAutoLapis());
            }
        }, null);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onEnchantClose(InventoryCloseEvent event) {
        if (event.getInventory() instanceof EnchantingInventory inv && isAutoLapis(inv.getSecondary())) {
            inv.setSecondary(null);
        }
    }

    private ItemStack createAutoLapis() {
        ItemStack stack = new ItemStack(Material.LAPIS_LAZULI, 64);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.getPersistentDataContainer().set(autoLapisKey, PersistentDataType.BYTE, (byte) 1);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private boolean isAutoLapis(ItemStack stack) {
        if (stack == null || stack.getType() != Material.LAPIS_LAZULI || !stack.hasItemMeta()) {
            return false;
        }
        return stack.getItemMeta().getPersistentDataContainer().has(autoLapisKey, PersistentDataType.BYTE);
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
