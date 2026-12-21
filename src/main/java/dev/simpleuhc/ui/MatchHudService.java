package dev.simpleuhc.ui;

import dev.simpleuhc.SimpleUHC;
import dev.simpleuhc.config.PluginConfig;
import dev.simpleuhc.match.MatchEngine;
import dev.simpleuhc.match.MatchPhase;
import dev.simpleuhc.match.TeamManager;
import dev.simpleuhc.scenario.ScenarioManager;
import dev.simpleuhc.staff.StaffManager;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages arena-only Tablist overrides (leaving TAB untouched in lobby) and
 * non-redundant contextual ActionBars strictly on each player's EntityScheduler.
 */
public final class MatchHudService {

    private static final String[] ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};

    private final SimpleUHC plugin;
    private final MatchEngine matchEngine;
    private final TeamManager teamManager;
    private final ScenarioManager scenarioManager;
    private final StaffManager staffManager;

    private final Map<UUID, ScheduledTask> actionBarTasks = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> tabTasks = new ConcurrentHashMap<>();
    private final Set<UUID> tabOverridden = ConcurrentHashMap.newKeySet();

    public MatchHudService(
        SimpleUHC plugin,
        MatchEngine matchEngine,
        TeamManager teamManager,
        ScenarioManager scenarioManager,
        StaffManager staffManager
    ) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.teamManager = teamManager;
        this.scenarioManager = scenarioManager;
        this.staffManager = staffManager;
    }

    public void attach(Player player) {
        UUID id = player.getUniqueId();
        detach(id);

        PluginConfig cfg = plugin.pluginConfig();
        if (cfg.actionBar().enabled()) {
            ScheduledTask task = player.getScheduler().runAtFixedRate(
                plugin,
                t -> updateActionBar(player),
                () -> actionBarTasks.remove(id),
                5L,
                cfg.actionBar().updateIntervalTicks()
            );
            if (task != null) {
                actionBarTasks.put(id, task);
            }
        }

        if (cfg.tablist().enabled()) {
            ScheduledTask task = player.getScheduler().runAtFixedRate(
                plugin,
                t -> updateTablist(player),
                () -> {
                    tabTasks.remove(id);
                    tabOverridden.remove(id);
                },
                5L,
                cfg.tablist().updateIntervalTicks()
            );
            if (task != null) {
                tabTasks.put(id, task);
            }
        }
    }

    public void detach(UUID uuid) {
        ScheduledTask ab = actionBarTasks.remove(uuid);
        if (ab != null) {
            ab.cancel();
        }
        ScheduledTask tab = tabTasks.remove(uuid);
        if (tab != null) {
            tab.cancel();
        }
        tabOverridden.remove(uuid);
    }

    public void reattachAll() {
        detachAll();
        for (Player player : Bukkit.getOnlinePlayers()) {
            attach(player);
        }
    }

    public void detachAll() {
        for (ScheduledTask t : actionBarTasks.values()) {
            t.cancel();
        }
        for (ScheduledTask t : tabTasks.values()) {
            t.cancel();
        }
        actionBarTasks.clear();
        tabTasks.clear();
        tabOverridden.clear();
    }

    private void updateTablist(Player player) {
        PluginConfig cfg = plugin.pluginConfig();
        PluginConfig.Tablist tabCfg = cfg.tablist();
        if (!tabCfg.enabled()) {
            restoreLobbyTab(player);
            return;
        }

        boolean inMatchWorld = matchEngine.isMatchWorld(player.getWorld());
        if (!inMatchWorld) {
            restoreLobbyTab(player);
            return;
        }

        tabOverridden.add(player.getUniqueId());

        Map<String, String> headerVars = Map.of(
            "phase", matchEngine.phase().label(),
            "time", PluginConfig.formatDuration(matchEngine.phaseRemainingSeconds()),
            "alive", String.valueOf(matchEngine.alive().size()),
            "border_radius", String.valueOf((int) Math.round(matchEngine.currentBorderRadius())),
            "scenarios", scenarioManager.formatActiveList()
        );
        player.sendPlayerListHeaderAndFooter(
            plugin.messages().parse(tabCfg.header(), headerVars),
            plugin.messages().parse(tabCfg.footer(), headerVars)
        );

        String tag = formatTeamTag(player.getUniqueId(), cfg.nametags());
        int hp = (int) Math.ceil(player.getHealth());
        Component listName;
        if (matchEngine.isSpectator(player.getUniqueId())) {
            listName = plugin.messages().parse("<dark_gray>[Spec]</dark_gray> <gray>" + player.getName() + "</gray>");
        } else {
            listName = plugin.messages().parse(tabCfg.playerFormat(), Map.of(
                "tag", tag,
                "name", player.getName(),
                "hp", String.valueOf(Math.max(0, hp))
            ));
        }
        player.playerListName(listName);

        if (tabCfg.arenaOnly()) {
            syncArenaVisibility(player);
        }
    }

    private void syncArenaVisibility(Player viewer) {
        UUID viewerId = viewer.getUniqueId();
        boolean viewerIsStaff = viewer.hasPermission("simpleuhc.staff");
        for (Player other : Bukkit.getOnlinePlayers()) {
            UUID otherId = other.getUniqueId();
            if (otherId.equals(viewerId)) {
                continue;
            }
            if (staffManager.isVanished(otherId) && !viewerIsStaff) {
                viewer.hidePlayer(plugin, other);
                continue;
            }
            boolean otherInArena = matchEngine.isAlive(otherId) || matchEngine.isSpectator(otherId);
            if (otherInArena) {
                viewer.showPlayer(plugin, other);
            } else {
                viewer.hidePlayer(plugin, other);
            }
        }
    }

    private void restoreLobbyTab(Player player) {
        UUID id = player.getUniqueId();
        if (!tabOverridden.remove(id)) {
            return;
        }
        player.sendPlayerListHeaderAndFooter(Component.empty(), Component.empty());
        player.playerListName(null);

        boolean viewerIsStaff = player.hasPermission("simpleuhc.staff");
        for (Player other : Bukkit.getOnlinePlayers()) {
            UUID otherId = other.getUniqueId();
            if (otherId.equals(id)) {
                continue;
            }
            if (staffManager.isVanished(otherId) && !viewerIsStaff) {
                player.hidePlayer(plugin, other);
            } else {
                player.showPlayer(plugin, other);
            }
        }
    }

    private void updateActionBar(Player player) {
        PluginConfig.ActionBar abCfg = plugin.pluginConfig().actionBar();
        if (!abCfg.enabled()) {
            return;
        }

        UUID id = player.getUniqueId();
        MatchPhase phase = matchEngine.phase();

        if (matchEngine.isMatchWorld(player.getWorld()) && (phase.isActiveMatch() || phase == MatchPhase.ENDED)) {
            if (matchEngine.isSpectator(id)) {
                player.sendActionBar(plugin.messages().parse(abCfg.spectatorFormat(), Map.of(
                    "alive", String.valueOf(matchEngine.alive().size()),
                    "border_radius", String.valueOf((int) Math.round(matchEngine.currentBorderRadius()))
                )));
                return;
            }
            if (!matchEngine.isAlive(id)) {
                return;
            }

            Location loc = player.getLocation();
            int centerDist = (int) Math.round(Math.hypot(loc.getX(), loc.getZ()));
            String arrow = directionArrow(loc.getX(), loc.getZ(), loc.getYaw());
            double radius = matchEngine.currentBorderRadius();
            int borderEdge = Math.max(0, (int) Math.floor(radius - Math.max(Math.abs(loc.getX()), Math.abs(loc.getZ()))));
            String edgeColor = borderEdge <= abCfg.dangerEdgeDistance() ? "red" : "white";

            long noCleanSec = matchEngine.noCleanRemainingSeconds(id);
            Map<String, String> vars = new HashMap<>(8);
            vars.put("arrow", arrow);
            vars.put("center_dist", String.valueOf(centerDist));
            vars.put("border_edge", String.valueOf(borderEdge));
            vars.put("edge_color", edgeColor);
            vars.put("noclean", String.valueOf(noCleanSec));

            String template = noCleanSec > 0 ? abCfg.nocleanFormat() : abCfg.matchFormat();
            player.sendActionBar(plugin.messages().parse(template, vars));
            return;
        }

        if (phase == MatchPhase.LOBBY && matchEngine.queue().contains(id) && !abCfg.queuedFormat().isBlank()) {
            player.sendActionBar(plugin.messages().parse(abCfg.queuedFormat()));
        }
    }

    private String formatTeamTag(UUID uuid, PluginConfig.Nametags tagCfg) {
        return teamManager.badgeOf(uuid)
            .map(b -> tagCfg.format()
                .replace("{color}", b.colorName())
                .replace("{number}", String.valueOf(b.number())))
            .orElse("");
    }

    /**
     * Computes an 8-way relative arrow pointing from (playerX, playerZ) toward (0, 0) given Minecraft yaw.
     */
    public static String directionArrow(double playerX, double playerZ, float yaw) {
        double dx = -playerX;
        double dz = -playerZ;
        if (Math.abs(dx) < 1.0 && Math.abs(dz) < 1.0) {
            return "•";
        }
        // Minecraft yaw: 0 = +Z (south), 90 = -X (west), 180 = -Z (north), 270 = +X (east)
        double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
        double rel = ((targetYaw - yaw) % 360.0 + 360.0) % 360.0;
        int sector = (int) Math.floor((rel + 22.5) / 45.0) % 8;
        return ARROWS[sector];
    }
}
