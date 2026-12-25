package dev.uhcroyale.ui;

import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.match.MatchEngine;
import dev.uhcroyale.match.MatchPhase;
import dev.uhcroyale.match.TeamManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 36-slot Team Selector GUI combining colored banner slots with Open/Private party locks.
 */
public final class TeamMenu {

    public static final class Holder implements InventoryHolder {
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final int MAX_BANNER_SLOTS = 18;
    private static final int SLOT_PRIVACY = 30;
    private static final int SLOT_LEAVE = 31;
    private static final int SLOT_REFRESH = 32;

    private final UHCRoyale plugin;
    private final MatchEngine matchEngine;
    private final TeamManager teamManager;

    public TeamMenu(UHCRoyale plugin, MatchEngine matchEngine, TeamManager teamManager) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.teamManager = teamManager;
    }

    public void open(Player player) {
        if (plugin.pluginConfig().queue().teamSize() <= 1) {
            plugin.messages().send(player, "team.solo-mode");
            return;
        }
        Holder holder = new Holder();
        Component title = plugin.messages().parse("<red><bold>UHC Teams</bold></red> <dark_gray>│</dark_gray> <gray>Pick a Banner</gray>");
        Inventory inv = Bukkit.createInventory(holder, 36, title);
        holder.inventory = inv;
        render(player, inv);
        player.getScheduler().run(plugin, task -> player.openInventory(inv), null);
    }

    public void handleClick(Player player, Inventory inv, int rawSlot, boolean rightClick) {
        int maxTeamSize = plugin.pluginConfig().queue().teamSize();
        if (maxTeamSize <= 1) {
            player.closeInventory();
            plugin.messages().send(player, "team.solo-mode");
            return;
        }
        if (matchEngine.phase() != MatchPhase.LOBBY) {
            player.closeInventory();
            plugin.messages().send(player, "queue.match-running");
            return;
        }

        int slotCount = visibleSlotCount();
        if (rawSlot >= 0 && rawSlot < slotCount) {
            int slotNum = rawSlot + 1;
            if (rightClick) {
                Optional<TeamManager.UhcTeam> cur = teamManager.teamOf(player.getUniqueId());
                if (cur.isPresent() && cur.get().preferredSlot() == slotNum) {
                    handlePrivacyToggle(player);
                    refreshAllOpen();
                    return;
                }
            }
            TeamManager.SlotJoinResult res = teamManager.joinOrClaimSlot(player.getUniqueId(), slotNum, maxTeamSize);
            switch (res.status()) {
                case CREATED -> {
                    plugin.sounds().play(player, SoundEffects.Cue.QUEUE_JOIN);
                    plugin.messages().send(player, "team.created", Map.of("team", "Team #" + slotNum));
                    matchEngine.refreshQueuedLobbyItems(player);
                }
                case JOINED -> {
                    plugin.sounds().play(player, SoundEffects.Cue.QUEUE_JOIN);
                    plugin.messages().send(player, "team.joined", Map.of("team", "Team #" + slotNum));
                    matchEngine.syncTeammateToQueueIfLeaderQueued(player);
                    matchEngine.refreshQueuedLobbyItems(player);
                }
                case ALREADY_IN -> {
                    // Already in this banner slot
                }
                case LOCKED -> {
                    plugin.sounds().play(player, SoundEffects.Cue.QUEUE_LEAVE);
                    player.sendMessage(plugin.messages().prefixed("team.private-locked", Map.of("team", "Team #" + slotNum)));
                }
                case FULL -> {
                    plugin.sounds().play(player, SoundEffects.Cue.QUEUE_LEAVE);
                    plugin.messages().send(player, "team.full", Map.of("max", String.valueOf(maxTeamSize)));
                }
            }
            refreshAllOpen();
            return;
        }

        switch (rawSlot) {
            case SLOT_PRIVACY -> {
                handlePrivacyToggle(player);
                refreshAllOpen();
            }
            case SLOT_LEAVE -> {
                Optional<TeamManager.UhcTeam> left = teamManager.leave(player.getUniqueId());
                if (left.isEmpty()) {
                    plugin.messages().send(player, "team.not-in-team");
                } else {
                    plugin.sounds().play(player, SoundEffects.Cue.QUEUE_LEAVE);
                    plugin.messages().send(player, "team.left", Map.of("team", left.get().name()));
                    matchEngine.refreshQueuedLobbyItems(player);
                }
                refreshAllOpen();
            }
            case SLOT_REFRESH -> {
                render(player, inv);
                plugin.sounds().play(player, SoundEffects.Cue.QUEUE_JOIN);
            }
            default -> {
            }
        }
    }

    public void refreshAllOpen() {
        for (Player online : Bukkit.getOnlinePlayers()) {
            online.getScheduler().run(plugin, task -> {
                if (!online.isOnline()) {
                    return;
                }
                Inventory top = online.getOpenInventory().getTopInventory();
                if (top.getHolder() instanceof Holder) {
                    render(online, top);
                }
            }, null);
        }
    }

    private void handlePrivacyToggle(Player player) {
        Optional<Boolean> nextOpen = teamManager.togglePrivacy(player.getUniqueId());
        if (nextOpen.isEmpty()) {
            player.sendMessage(plugin.messages().prefixed("team.leader-only"));
            return;
        }
        plugin.sounds().play(player, SoundEffects.Cue.QUEUE_JOIN);
        plugin.messages().send(player, "team.privacy-toggled", Map.of(
            "state", nextOpen.get() ? "<green>Open</green>" : "<red>Private (Invite Only)</red>"
        ));
    }

    private void render(Player viewer, Inventory inv) {
        ItemStack filler = item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, filler);
        }

        int maxTeamSize = plugin.pluginConfig().queue().teamSize();
        int slotCount = visibleSlotCount();
        UUID viewerId = viewer.getUniqueId();
        TeamManager.UhcTeam viewerTeam = teamManager.teamOf(viewerId).orElse(null);

        for (int i = 0; i < slotCount; i++) {
            int slotNum = i + 1;
            NamedTextColor color = TeamManager.colorForSlot(slotNum);
            String colorName = color.toString();
            Material banner = bannerForColor(color);
            TeamManager.UhcTeam team = teamManager.teamBySlot(slotNum).orElse(null);

            int count = team != null ? team.size() : 0;
            String title = "<" + colorName + "><bold>⚑ Team #" + slotNum + "</bold></" + colorName + "> <dark_gray>("
                + count + "/" + maxTeamSize + ")</dark_gray>";

            List<String> lore = new ArrayList<>();
            if (team == null) {
                lore.add("<green>● Open</green> <dark_gray>│</dark_gray> <gray>Empty slot</gray>");
                lore.add("");
                lore.add("<yellow>Click to claim banner</yellow>");
            } else {
                boolean isOwn = team == viewerTeam;
                boolean isLeader = team.leader().equals(viewerId);
                lore.add(team.isOpen()
                    ? "<green>● Open</green> <dark_gray>│</dark_gray> <gray>Anyone can join</gray>"
                    : "<red>● Private</red> <dark_gray>│</dark_gray> <gray>Invite only</gray>");
                lore.add("");
                for (UUID memberId : team.members()) {
                    Player p = Bukkit.getPlayer(memberId);
                    String name = p != null ? p.getName() : memberId.toString().substring(0, 8);
                    String leaderSuffix = memberId.equals(team.leader()) ? " <gold>★</gold>" : "";
                    lore.add(" <dark_gray>•</dark_gray> <white>" + name + "</white>" + leaderSuffix);
                }
                lore.add("");
                if (isOwn) {
                    lore.add(isLeader
                        ? "<yellow>Your Team</yellow> <dark_gray>│</dark_gray> <gray>Right-click to lock/unlock</gray>"
                        : "<yellow>Your Team</yellow>");
                } else if (!team.isOpen()) {
                    lore.add("<red>Private party</red> <dark_gray>│</dark_gray> <gray>Requires /team invite</gray>");
                } else if (count >= maxTeamSize) {
                    lore.add("<red>Team is full</red>");
                } else {
                    lore.add("<green>Click to join</green>");
                }
            }
            inv.setItem(i, team != null
                ? leaderHead(team.leader(), title, lore)
                : item(banner, title, lore));
        }

        if (viewerTeam != null) {
            boolean open = viewerTeam.isOpen();
            boolean isLeader = viewerTeam.leader().equals(viewerId);
            inv.setItem(SLOT_PRIVACY, item(
                open ? Material.LIME_DYE : Material.RED_DYE,
                "<white><bold>Party Privacy:</bold></white> " + (open ? "<green>Open</green>" : "<red>Private</red>"),
                List.of(
                    open ? "<gray>Anyone can click your banner to join.</gray>" : "<gray>Only invited friends can join.</gray>",
                    isLeader ? "<yellow>Click to toggle</yellow>" : "<dark_gray>Only the team leader can change this</dark_gray>"
                )
            ));
        } else {
            inv.setItem(SLOT_PRIVACY, item(
                Material.GRAY_DYE,
                "<gray><bold>Party Privacy</bold></gray>",
                List.of("<dark_gray>Claim a banner first to lock/unlock</dark_gray>")
            ));
        }

        inv.setItem(SLOT_LEAVE, item(
            Material.BARRIER,
            "<red><bold>Leave Team</bold></red>",
            List.of("<gray>Leave your current party/banner</gray>")
        ));

        inv.setItem(SLOT_REFRESH, item(
            Material.CLOCK,
            "<yellow><bold>Refresh</bold></yellow>",
            List.of("<gray>Update team rosters</gray>")
        ));
    }

    private int visibleSlotCount() {
        int maxPlayers = plugin.pluginConfig().queue().maxPlayers();
        int teamSize = Math.max(1, plugin.pluginConfig().queue().teamSize());
        int ideal = (int) Math.ceil((double) maxPlayers / teamSize);
        return Math.max(6, Math.min(MAX_BANNER_SLOTS, ideal));
    }

    public static Material bannerForColor(NamedTextColor color) {
        if (color == NamedTextColor.GOLD) return Material.ORANGE_BANNER;
        if (color == NamedTextColor.AQUA) return Material.LIGHT_BLUE_BANNER;
        if (color == NamedTextColor.GREEN) return Material.LIME_BANNER;
        if (color == NamedTextColor.LIGHT_PURPLE) return Material.MAGENTA_BANNER;
        if (color == NamedTextColor.RED) return Material.RED_BANNER;
        if (color == NamedTextColor.YELLOW) return Material.YELLOW_BANNER;
        if (color == NamedTextColor.BLUE) return Material.BLUE_BANNER;
        if (color == NamedTextColor.DARK_AQUA) return Material.CYAN_BANNER;
        if (color == NamedTextColor.DARK_GREEN) return Material.GREEN_BANNER;
        if (color == NamedTextColor.DARK_PURPLE) return Material.PURPLE_BANNER;
        if (color == NamedTextColor.DARK_RED) return Material.BROWN_BANNER;
        return Material.WHITE_BANNER;
    }

    private ItemStack leaderHead(UUID leaderId, String name, List<String> loreLines) {
        ItemStack stack = new ItemStack(Material.PLAYER_HEAD);
        if (stack.getItemMeta() instanceof SkullMeta meta) {
            Player online = Bukkit.getPlayer(leaderId);
            if (online != null) {
                meta.setPlayerProfile(online.getPlayerProfile());
            } else {
                meta.setOwningPlayer(Bukkit.getOfflinePlayer(leaderId));
            }
            meta.displayName(plugin.messages().parse(name).decoration(TextDecoration.ITALIC, false));
            if (!loreLines.isEmpty()) {
                meta.lore(loreLines.stream()
                    .map(line -> plugin.messages().parse(line).decoration(TextDecoration.ITALIC, false))
                    .toList());
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private ItemStack item(Material mat, String name, List<String> loreLines) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(plugin.messages().parse(name).decoration(TextDecoration.ITALIC, false));
            if (!loreLines.isEmpty()) {
                meta.lore(loreLines.stream()
                    .map(line -> plugin.messages().parse(line).decoration(TextDecoration.ITALIC, false))
                    .toList());
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }
}
