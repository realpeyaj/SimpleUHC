package dev.simpleuhc.match;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import dev.simpleuhc.config.Messages;
import dev.simpleuhc.config.PluginConfig;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.List;
import java.util.UUID;

public final class GoldenHeadRecipe {

    // Fixed profile UUID so every crafted Golden Head has identical metadata and stacks to 64
    private static final UUID GOLDEN_HEAD_PROFILE_ID = UUID.fromString("9e7c6a10-4b88-4c4e-9c9a-5c9b0d1f3a77");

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
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        if (item.getItemMeta() instanceof SkullMeta meta) {
            meta.displayName(messages.parse(cfg.name()).decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(messages.parse("<gray>Right-click to consume</gray>").decoration(TextDecoration.ITALIC, false)));
            if (cfg.texture() != null && !cfg.texture().isBlank()) {
                PlayerProfile profile = Bukkit.createProfileExact(GOLDEN_HEAD_PROFILE_ID, "GoldenHead");
                profile.setProperty(new ProfileProperty("textures", cfg.texture()));
                meta.setPlayerProfile(profile);
            }
            meta.getPersistentDataContainer().set(itemTagKey, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    public boolean isGoldenHead(ItemStack item) {
        if (item == null || item.getType() != Material.PLAYER_HEAD || !item.hasItemMeta()) {
            return false;
        }
        return item.getItemMeta().getPersistentDataContainer().has(itemTagKey, PersistentDataType.BYTE);
    }

    public void applyEffects(Player player, PluginConfig.GoldenHead cfg) {
        int newFood = Math.min(20, player.getFoodLevel() + 4);
        player.setFoodLevel(newFood);
        player.setSaturation(Math.min(newFood, player.getSaturation() + 6.0f));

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
