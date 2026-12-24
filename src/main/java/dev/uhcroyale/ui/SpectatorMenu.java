package dev.uhcroyale.ui;

import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.config.PluginConfig;
import dev.uhcroyale.match.MatchEngine;
import dev.uhcroyale.match.TeamManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Lightweight native Paper teleport menu for spectators (zero external GUI dependencies,
 * region-safe cross-region teleport via EntityScheduler + teleportAsync).
 */
public final class SpectatorMenu {

    public static final class Holder implements InventoryHolder {
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final UHCRoyale plugin;
    private final MatchEngine matchEngine;
    private final TeamManager teamManager;
    private final NamespacedKey targetKey;

    public SpectatorMenu(UHCRoyale plugin, MatchEngine matchEngine, TeamManager teamManager) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.teamManager = teamManager;
        this.targetKey = new NamespacedKey(plugin, "spec_target");
    }

    public void open(Player spectator) {
        UUID specId = spectator.getUniqueId();
        PluginConfig cfg = plugin.pluginConfig();
        boolean teammatesOnly = cfg.rules().spectatorTeammatesOnly() && !spectator.hasPermission("uhcroyale.staff");

        List<Player> targets = new ArrayList<>();
        for (UUID aliveId : matchEngine.alive()) {
            Player target = Bukkit.getPlayer(aliveId);
            if (target == null || !target.isOnline()) {
                continue;
            }
            if (teammatesOnly && !teamManager.areTeammates(specId, aliveId)) {
                continue;
            }
            targets.add(target);
        }

        if (targets.isEmpty()) {
            plugin.messages().send(spectator, "match.spectator-menu-empty");
            return;
        }

        int size = Math.min(54, ((targets.size() + 8) / 9) * 9);
        Holder holder = new Holder();
        Component title = plugin.messages().parse("<dark_red><bold>Spectate</bold></dark_red> <dark_gray>│</dark_gray> <gray>Click to Teleport</gray>");
        Inventory inv = Bukkit.createInventory(holder, size, title);
        holder.inventory = inv;

        PluginConfig.Nametags tagCfg = cfg.nametags();
        int limit = Math.min(size, targets.size());
        for (int i = 0; i < limit; i++) {
            inv.setItem(i, buildTargetHead(targets.get(i), tagCfg));
        }

        spectator.getScheduler().run(plugin, task -> spectator.openInventory(inv), null);
    }

    public void handleClick(Player spectator, ItemStack clicked) {
        if (clicked == null || clicked.getType() != Material.PLAYER_HEAD || !clicked.hasItemMeta()) {
            return;
        }
        String rawId = clicked.getItemMeta().getPersistentDataContainer().get(targetKey, PersistentDataType.STRING);
        if (rawId == null) {
            return;
        }
        UUID targetId;
        try {
            targetId = UUID.fromString(rawId);
        } catch (IllegalArgumentException e) {
            return;
        }

        Player target = Bukkit.getPlayer(targetId);
        if (target == null || !target.isOnline() || !matchEngine.isAlive(targetId)) {
            spectator.closeInventory();
            plugin.messages().send(spectator, "match.spectator-target-unavailable");
            return;
        }

        if (plugin.pluginConfig().rules().spectatorTeammatesOnly()
            && !spectator.hasPermission("uhcroyale.staff")
            && !teamManager.areTeammates(spectator.getUniqueId(), targetId)) {
            spectator.closeInventory();
            plugin.messages().send(spectator, "match.spectator-teammates-only");
            return;
        }

        spectator.closeInventory();
        target.getScheduler().run(plugin, task -> {
            if (!target.isOnline()) {
                return;
            }
            matchEngine.safeTeleport(spectator, target.getLocation().clone(), false);
        }, null);
    }

    private ItemStack buildTargetHead(Player target, PluginConfig.Nametags tagCfg) {
        UUID id = target.getUniqueId();
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        if (head.getItemMeta() instanceof SkullMeta meta) {
            meta.setPlayerProfile(target.getPlayerProfile());
            String prefix = teamManager.badgeOf(id)
                .map(b -> tagCfg.format()
                    .replace("{color}", b.colorName())
                    .replace("{number}", String.valueOf(b.number())))
                .orElse("");
            String nameColor = tagCfg.colorPlayerName()
                ? teamManager.badgeOf(id).map(TeamManager.MatchBadge::colorName).orElse("white")
                : "white";
            meta.displayName(plugin.messages().parse(prefix + "<" + nameColor + ">" + target.getName() + "</" + nameColor + ">")
                .decoration(TextDecoration.ITALIC, false));

            int hp = matchEngine.displayedHealthOf(id);
            int kills = matchEngine.killsOf(id);
            meta.lore(List.of(
                plugin.messages().parse("<red>♥ " + hp + " HP</red> <dark_gray>│</dark_gray> <gold>⚔ " + kills + " Kills</gold>")
                    .decoration(TextDecoration.ITALIC, false),
                plugin.messages().parse("<gray>Click to teleport</gray>")
                    .decoration(TextDecoration.ITALIC, false)
            ));
            meta.getPersistentDataContainer().set(targetKey, PersistentDataType.STRING, id.toString());
            head.setItemMeta(meta);
        }
        return head;
    }
}
