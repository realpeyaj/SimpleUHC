package dev.simpleuhc.ui;

import dev.simpleuhc.SimpleUHC;
import dev.simpleuhc.match.MatchEngine;
import dev.simpleuhc.match.MatchPhase;
import dev.simpleuhc.scenario.Scenario;
import dev.simpleuhc.scenario.ScenarioManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Minimalist 1-row scenario vote menu (CutClean, HasteyBoys, Timber).
 */
public final class ScenarioVoteMenu implements Listener {

    private static final int[] SLOTS = {2, 4, 6};

    private static final class Holder implements InventoryHolder {
        private Inventory inventory;

        @Override
        public @NotNull Inventory getInventory() {
            return inventory;
        }
    }

    private final SimpleUHC plugin;
    private final MatchEngine matchEngine;
    private final ScenarioManager scenarioManager;

    public ScenarioVoteMenu(SimpleUHC plugin, MatchEngine matchEngine, ScenarioManager scenarioManager) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.scenarioManager = scenarioManager;
    }

    public void open(Player player) {
        if (matchEngine.phase() != MatchPhase.LOBBY || !plugin.pluginConfig().scenarios().allowVoting()) {
            plugin.messages().send(player, "scenarios.voting-closed");
            return;
        }
        player.getScheduler().run(plugin, task -> {
            Holder holder = new Holder();
            Inventory inv = Bukkit.createInventory(holder, 9, plugin.messages().parse("<dark_red><bold>Vote Scenarios</bold></dark_red>"));
            holder.inventory = inv;
            populate(inv, player.getUniqueId());
            player.openInventory(inv);
        }, null);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Holder)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() != event.getView().getTopInventory()) {
            return;
        }

        Scenario[] scenarios = Scenario.values();
        int slot = event.getRawSlot();
        for (int i = 0; i < Math.min(scenarios.length, SLOTS.length); i++) {
            if (SLOTS[i] == slot) {
                Scenario scenario = scenarios[i];
                if (matchEngine.phase() != MatchPhase.LOBBY || !plugin.pluginConfig().scenarios().allowVoting()) {
                    player.closeInventory();
                    plugin.messages().send(player, "scenarios.voting-closed");
                    return;
                }
                boolean added = scenarioManager.toggleVote(player.getUniqueId(), scenario);
                plugin.sounds().play(player, SoundEffects.Cue.VOTE);
                if (added) {
                    plugin.messages().send(player, "scenarios.voted", Map.of(
                        "scenario", scenario.displayName(),
                        "votes", String.valueOf(scenarioManager.voteCount(scenario))
                    ));
                } else {
                    plugin.messages().send(player, "scenarios.unvoted", Map.of("scenario", scenario.displayName()));
                }
                populate(event.getView().getTopInventory(), player.getUniqueId());
                return;
            }
        }
    }

    private void populate(Inventory inv, UUID viewerId) {
        Scenario[] scenarios = Scenario.values();
        for (int i = 0; i < Math.min(scenarios.length, SLOTS.length); i++) {
            Scenario s = scenarios[i];
            boolean voted = scenarioManager.hasVoted(viewerId, s);
            int votes = scenarioManager.voteCount(s);

            ItemStack item = new ItemStack(s.icon());
            ItemMeta meta = item.getItemMeta();
            meta.displayName(plugin.messages().parse(
                (voted ? "<green>" : "<gold>") + "<bold>" + s.displayName() + "</bold>" + (voted ? "</green>" : "</gold>")
            ).decoration(TextDecoration.ITALIC, false));

            List<Component> lore = List.of(
                plugin.messages().parse("<gray>" + s.description() + "</gray>").decoration(TextDecoration.ITALIC, false),
                Component.empty(),
                plugin.messages().parse("<gray>Votes:</gray> <yellow>" + votes + "</yellow>").decoration(TextDecoration.ITALIC, false),
                plugin.messages().parse(voted ? "<green>● Voted (click to remove)</green>" : "<gray>○ Click to vote</gray>").decoration(TextDecoration.ITALIC, false)
            );
            meta.lore(lore);
            meta.setEnchantmentGlintOverride(voted);
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            item.setItemMeta(meta);
            inv.setItem(SLOTS[i], item);
        }
    }
}
