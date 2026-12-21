package dev.simpleuhc.match;

import dev.simpleuhc.config.Messages;
import dev.simpleuhc.config.PluginConfig;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

public final class GoldenHeadRecipe {

    private final JavaPlugin plugin;
    private final NamespacedKey recipeKey;
    private final NamespacedKey itemTagKey;

    public GoldenHeadRecipe(JavaPlugin plugin) {
        this.plugin = plugin;
        this.recipeKey = new NamespacedKey(plugin, "golden_head");
        this.itemTagKey = new NamespacedKey(plugin, "golden_head_item");
    }

    public void register(PluginConfig.GoldenHead cfg, Messages messages) {
        Bukkit.removeRecipe(recipeKey);
        if (!cfg.enabled()) {
            return;
        }
        ItemStack result = createGoldenHead(cfg, messages);
        ShapedRecipe recipe = new ShapedRecipe(recipeKey, result);
        recipe.shape("GGG", "GHG", "GGG");
        recipe.setIngredient('G', Material.GOLD_INGOT);
        recipe.setIngredient('H', Material.PLAYER_HEAD);
        Bukkit.addRecipe(recipe);
    }

    public void unregister() {
        Bukkit.removeRecipe(recipeKey);
    }

    public ItemStack createGoldenHead(PluginConfig.GoldenHead cfg, Messages messages) {
        ItemStack item = new ItemStack(Material.GOLDEN_APPLE);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(messages.parse(cfg.name()).decoration(TextDecoration.ITALIC, false));
        meta.getPersistentDataContainer().set(itemTagKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    public boolean isGoldenHead(ItemStack item) {
        if (item == null || item.getType() != Material.GOLDEN_APPLE || !item.hasItemMeta()) {
            return false;
        }
        return item.getItemMeta().getPersistentDataContainer().has(itemTagKey, PersistentDataType.BYTE);
    }

    public void applyEffects(Player player, PluginConfig.GoldenHead cfg) {
        if (cfg.regenerationSeconds() > 0) {
            player.addPotionEffect(new PotionEffect(
                PotionEffectType.REGENERATION,
                cfg.regenerationSeconds() * 20,
                cfg.regenerationAmplifier(),
                false, true, true
            ));
        }
        if (cfg.absorptionSeconds() > 0) {
            player.addPotionEffect(new PotionEffect(
                PotionEffectType.ABSORPTION,
                cfg.absorptionSeconds() * 20,
                cfg.absorptionAmplifier(),
                false, true, true
            ));
        }
        if (cfg.speedSeconds() > 0) {
            player.addPotionEffect(new PotionEffect(
                PotionEffectType.SPEED,
                cfg.speedSeconds() * 20,
                cfg.speedAmplifier(),
                false, true, true
            ));
        }
    }
}
