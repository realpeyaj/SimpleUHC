package dev.uhcroyale.ui;

import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.config.PluginConfig;
import dev.uhcroyale.match.MatchEngine;
import dev.uhcroyale.match.MatchPhase;
import dev.uhcroyale.match.TeamManager;
import dev.uhcroyale.scenario.ScenarioManager;
import dev.uhcroyale.staff.StaffManager;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages arena-only Tablist overrides (leaving TAB untouched in lobby) and
 * diff-cached contextual ActionBars strictly on each player's EntityScheduler.
 */
public final class MatchHudService {

    private static final String[] ARROWS = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};

    private record TabHeaderSnapshot(
        long computedAtMillis,
        String headerTemplate,
        String footerTemplate,
        String headerRaw,
        String footerRaw,
        Component header,
        Component footer
    ) {}

    private static final class HudCache {
        String lastHeader;
        String lastFooter;
        String lastListName;
        String lastActionBarRaw;
        Component lastActionBarComponent;
        int lastVisSignature = Integer.MIN_VALUE;
        int visResyncCounter = 0;
    }

    private final UHCRoyale plugin;
    private final MatchEngine matchEngine;
    private final TeamManager teamManager;
    private final ScenarioManager scenarioManager;
    private final StaffManager staffManager;

    private final Map<UUID, ScheduledTask> actionBarTasks = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> tabTasks = new ConcurrentHashMap<>();
    private final Map<UUID, HudCache> caches = new ConcurrentHashMap<>();
    private final Set<UUID> tabOverridden = ConcurrentHashMap.newKeySet();
    private final java.util.concurrent.atomic.AtomicInteger visibilityEpoch = new java.util.concurrent.atomic.AtomicInteger(0);
    private volatile TabHeaderSnapshot tabHeaderSnapshot;

    public MatchHudService(
        UHCRoyale plugin,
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
        caches.put(id, new HudCache());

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
                    caches.remove(id);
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
        caches.remove(uuid);
    }

    public void reattachAll() {
        detachAll();
        for (Player player : Bukkit.getOnlinePlayers()) {
            attach(player);
        }
    }

    public void bumpVisibilityEpoch() {
        visibilityEpoch.incrementAndGet();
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
        caches.clear();
    }

    private void updateTablist(Player player) {
        PluginConfig cfg = plugin.pluginConfig();
        PluginConfig.Tablist tabCfg = cfg.tablist();
        if (!tabCfg.enabled() || !matchEngine.isMatchWorld(player.getWorld())) {
            restoreLobbyTab(player);
            if (tabCfg.enabled() && tabCfg.arenaOnly()) {
                syncLobbyVisibilityIfNeeded(player);
            }
            return;
        }

        UUID id = player.getUniqueId();
        tabOverridden.add(id);
        HudCache cache = caches.computeIfAbsent(id, k -> new HudCache());

        TabHeaderSnapshot headerSnap = getOrRefreshTabHeader(tabCfg);
        if (!Objects.equals(cache.lastHeader, headerSnap.headerRaw()) || !Objects.equals(cache.lastFooter, headerSnap.footerRaw())) {
            cache.lastHeader = headerSnap.headerRaw();
            cache.lastFooter = headerSnap.footerRaw();
            player.sendPlayerListHeaderAndFooter(headerSnap.header(), headerSnap.footer());
        }

        String listNameRaw;
        if (matchEngine.isSpectator(id)) {
            listNameRaw = "<dark_gray>[Spec]</dark_gray> <gray>" + player.getName() + "</gray>";
        } else {
            int hp = Math.max(0, (int) Math.ceil(player.getHealth() + player.getAbsorptionAmount()));
            matchEngine.setDisplayedHealth(id, hp);
            String tag = formatTeamTag(id, cfg.nametags());
            String nameColor = cfg.nametags().colorPlayerName()
                ? teamManager.badgeOf(id).map(TeamManager.MatchBadge::colorName).orElse("white")
                : "white";
            listNameRaw = substitute(tabCfg.playerFormat(), Map.of(
                "tag", tag,
                "name", player.getName(),
                "name_color", nameColor,
                "hp", String.valueOf(hp)
            ));
        }
        if (!Objects.equals(cache.lastListName, listNameRaw)) {
            cache.lastListName = listNameRaw;
            player.playerListName(plugin.messages().parse(listNameRaw));
        }

        if (tabCfg.arenaOnly()) {
            int sig = visibilityEpoch.get() * 131
                + Bukkit.getOnlinePlayers().size() * 997
                + matchEngine.alive().size() * 31
                + staffManager.vanishedCount() * 7
                + (matchEngine.isParticipantOrSpectator(id) ? 1 : 0);
            if (sig != cache.lastVisSignature || ++cache.visResyncCounter >= 30) {
                cache.lastVisSignature = sig;
                cache.visResyncCounter = 0;
                syncArenaVisibility(player);
            }
        }
    }

    private TabHeaderSnapshot getOrRefreshTabHeader(PluginConfig.Tablist tabCfg) {
        long now = System.currentTimeMillis();
        TabHeaderSnapshot snap = this.tabHeaderSnapshot;
        if (snap != null
            && (now - snap.computedAtMillis()) < 500L
            && Objects.equals(snap.headerTemplate(), tabCfg.header())
            && Objects.equals(snap.footerTemplate(), tabCfg.footer())) {
            return snap;
        }
        Map<String, String> headerVars = Map.of(
            "phase", matchEngine.phase().label(),
            "time", PluginConfig.formatDuration(matchEngine.phaseRemainingSeconds()),
            "alive", String.valueOf(matchEngine.alive().size()),
            "alive_teams", String.valueOf(matchEngine.aliveTeamCount()),
            "border_radius", String.valueOf((int) Math.round(matchEngine.currentBorderRadius())),
            "scenarios", scenarioManager.formatActiveList()
        );
        String headerRaw = substitute(tabCfg.header(), headerVars);
        String footerRaw = substitute(tabCfg.footer(), headerVars);
        Component header = (snap != null && Objects.equals(snap.headerRaw(), headerRaw))
            ? snap.header()
            : plugin.messages().parse(headerRaw);
        Component footer = (snap != null && Objects.equals(snap.footerRaw(), footerRaw))
            ? snap.footer()
            : plugin.messages().parse(footerRaw);
        TabHeaderSnapshot updated = new TabHeaderSnapshot(
            now, tabCfg.header(), tabCfg.footer(), headerRaw, footerRaw, header, footer
        );
        this.tabHeaderSnapshot = updated;
        return updated;
    }

    private void syncLobbyVisibilityIfNeeded(Player viewer) {
        UUID viewerId = viewer.getUniqueId();
        HudCache cache = caches.computeIfAbsent(viewerId, k -> new HudCache());
        int sig = visibilityEpoch.get() * 131
            + Bukkit.getOnlinePlayers().size() * 997
            + matchEngine.alive().size() * 31
            + matchEngine.spectatorCount() * 17
            + staffManager.vanishedCount() * 7
            + (staffManager.isInStaffMode(viewerId) ? 3 : 2);
        if (sig == cache.lastVisSignature && ++cache.visResyncCounter < 30) {
            return;
        }
        cache.lastVisSignature = sig;
        cache.visResyncCounter = 0;

        boolean viewerIsStaff = viewer.hasPermission("uhcroyale.staff");
        boolean viewerInStaffMode = staffManager.isInStaffMode(viewerId);
        for (Player other : Bukkit.getOnlinePlayers()) {
            UUID otherId = other.getUniqueId();
            if (otherId.equals(viewerId)) {
                continue;
            }
            boolean otherInMatch = matchEngine.isAlive(otherId) || matchEngine.isSpectator(otherId);
            boolean shouldSee = (!staffManager.isVanished(otherId) || viewerIsStaff)
                && (!otherInMatch || viewerInStaffMode);
            if (shouldSee) {
                if (!viewer.canSee(other)) {
                    viewer.showPlayer(plugin, other);
                }
            } else {
                if (viewer.canSee(other)) {
                    viewer.hidePlayer(plugin, other);
                }
            }
        }
    }

    private void syncArenaVisibility(Player viewer) {
        UUID viewerId = viewer.getUniqueId();
        boolean viewerIsStaff = viewer.hasPermission("uhcroyale.staff");
        for (Player other : Bukkit.getOnlinePlayers()) {
            UUID otherId = other.getUniqueId();
            if (otherId.equals(viewerId)) {
                continue;
            }
            boolean shouldSee = (!staffManager.isVanished(otherId) || viewerIsStaff)
                && (matchEngine.isAlive(otherId) || matchEngine.isSpectator(otherId));
            if (shouldSee) {
                if (!viewer.canSee(other)) {
                    viewer.showPlayer(plugin, other);
                }
            } else {
                if (viewer.canSee(other)) {
                    viewer.hidePlayer(plugin, other);
                }
            }
        }
    }

    private void restoreLobbyTab(Player player) {
        UUID id = player.getUniqueId();
        if (!tabOverridden.remove(id)) {
            return;
        }
        HudCache cache = caches.get(id);
        if (cache != null) {
            cache.lastHeader = null;
            cache.lastFooter = null;
            cache.lastListName = null;
        }
        player.sendPlayerListHeaderAndFooter(Component.empty(), Component.empty());
        player.playerListName(null);

        boolean viewerIsStaff = player.hasPermission("uhcroyale.staff");
        boolean viewerInStaffMode = staffManager.isInStaffMode(id);
        boolean arenaOnly = plugin.pluginConfig().tablist().arenaOnly();
        for (Player other : Bukkit.getOnlinePlayers()) {
            UUID otherId = other.getUniqueId();
            if (otherId.equals(id)) {
                continue;
            }
            boolean otherInMatch = arenaOnly && (matchEngine.isAlive(otherId) || matchEngine.isSpectator(otherId));
            boolean shouldSee = (!staffManager.isVanished(otherId) || viewerIsStaff)
                && (!otherInMatch || viewerInStaffMode);
            if (shouldSee && !player.canSee(other)) {
                player.showPlayer(plugin, other);
            } else if (!shouldSee && player.canSee(other)) {
                player.hidePlayer(plugin, other);
            }
        }
        if (cache != null) {
            cache.lastVisSignature = Integer.MIN_VALUE;
        }
    }

    private void updateActionBar(Player player) {
        PluginConfig.ActionBar abCfg = plugin.pluginConfig().actionBar();
        if (!abCfg.enabled()) {
            return;
        }

        UUID id = player.getUniqueId();
        MatchPhase phase = matchEngine.phase();
        HudCache cache = caches.computeIfAbsent(id, k -> new HudCache());

        if (staffManager.isFrozen(id)) {
            sendActionBar(player, cache, "<red><bold>⚠ FROZEN</bold></red> <dark_gray>│</dark_gray> <gray>Do not log out — check chat</gray>");
            return;
        }

        if (staffManager.isInStaffMode(id) && !matchEngine.isAlive(id)) {
            String vanishTag = staffManager.isVanished(id) ? "<green>ON</green>" : "<red>OFF</red>";
            String staffBar = "<dark_gray>[</dark_gray><red><bold>STAFF</bold></red><dark_gray>]</dark_gray> <gray>Vanish:</gray> " + vanishTag;
            if (matchEngine.isMatchWorld(player.getWorld()) && (phase.isActiveMatch() || phase == MatchPhase.ENDED)) {
                staffBar += " <dark_gray>│</dark_gray> <gray>Alive:</gray> <white>" + matchEngine.alive().size()
                    + "</white> <dark_gray>│</dark_gray> <gray>Border:</gray> <red>±" + Math.round(matchEngine.currentBorderRadius())
                    + "</red> <dark_gray>│</dark_gray> <yellow>Press F</yellow>";
            } else {
                staffBar += " <dark_gray>│</dark_gray> <gray>Press</gray> <yellow>F</yellow> <gray>to Teleport</gray>";
            }
            sendActionBar(player, cache, staffBar);
            return;
        }

        if (matchEngine.isMatchWorld(player.getWorld()) && (phase.isActiveMatch() || phase == MatchPhase.ENDED)) {
            if (matchEngine.isSpectator(id)) {
                clampSpectatorToBorder(player);
                sendActionBar(player, cache, substitute(abCfg.spectatorFormat(), Map.of(
                    "alive", String.valueOf(matchEngine.alive().size()),
                    "alive_teams", String.valueOf(matchEngine.aliveTeamCount()),
                    "border_radius", String.valueOf((int) Math.round(matchEngine.currentBorderRadius()))
                )));
                return;
            }
            if (!matchEngine.isAlive(id)) {
                return;
            }

            Location loc = player.getLocation();
            UUID worldUid = loc.getWorld().getUID();
            matchEngine.updatePlayerCoords(id, worldUid, loc.getX(), loc.getZ(), player.getName());

            Location center = matchEngine.activeBorderCenter();
            double cx = center != null ? center.getX() : 0.0;
            double cz = center != null ? center.getZ() : 0.0;
            double dx = loc.getX() - cx;
            double dz = loc.getZ() - cz;

            int centerDist = (int) Math.round(Math.hypot(dx, dz));
            String arrow = directionArrow(dx, dz, loc.getYaw());
            double radius = matchEngine.currentBorderRadius();
            int borderEdge = Math.max(0, (int) Math.floor(radius - Math.max(Math.abs(dx), Math.abs(dz))));
            String edgeColor = borderEdge <= abCfg.dangerEdgeDistance() ? "red" : "white";

            String rendered = abCfg.matchFormat()
                .replace("{arrow}", arrow)
                .replace("{center_dist}", String.valueOf(centerDist))
                .replace("{border_edge}", String.valueOf(borderEdge))
                .replace("{edge_color}", edgeColor);

            if (plugin.pluginConfig().queue().teamSize() > 1 && !abCfg.teammateSuffix().isBlank()) {
                String mateInfo = buildNearestTeammateSuffix(id, worldUid, loc.getX(), loc.getZ(), loc.getYaw(), abCfg.teammateSuffix());
                if (!mateInfo.isEmpty()) {
                    rendered = rendered + mateInfo;
                }
            }
            sendActionBar(player, cache, rendered);
            return;
        }

        if (phase == MatchPhase.PREPARING && matchEngine.queue().contains(id) && !abCfg.preparingFormat().isBlank()) {
            sendActionBar(player, cache, substitute(abCfg.preparingFormat(), Map.of(
                "percent", String.valueOf(plugin.worldManager().standbyProgressPercent())
            )));
        } else if (phase == MatchPhase.LOBBY && matchEngine.queue().contains(id) && !abCfg.queuedFormat().isBlank()) {
            sendActionBar(player, cache, abCfg.queuedFormat());
        } else {
            cache.lastActionBarRaw = null;
            cache.lastActionBarComponent = null;
        }
    }

    private String buildNearestTeammateSuffix(UUID selfId, UUID worldUid, double selfX, double selfZ, float yaw, String template) {
        var teamOpt = teamManager.teamOf(selfId);
        if (teamOpt.isEmpty()) {
            return "";
        }
        MatchEngine.PlayerCoords nearest = null;
        double nearestDistSq = Double.MAX_VALUE;
        for (UUID memberId : teamOpt.get().members()) {
            if (memberId.equals(selfId) || !matchEngine.isAlive(memberId)) {
                continue;
            }
            MatchEngine.PlayerCoords coords = matchEngine.playerCoordsOf(memberId);
            if (coords == null || !worldUid.equals(coords.worldUid())) {
                continue;
            }
            double dx = selfX - coords.x();
            double dz = selfZ - coords.z();
            double distSq = (dx * dx) + (dz * dz);
            if (distSq < nearestDistSq) {
                nearestDistSq = distSq;
                nearest = coords;
            }
        }
        if (nearest == null) {
            return "";
        }
        String arrow = directionArrow(selfX - nearest.x(), selfZ - nearest.z(), yaw);
        int dist = (int) Math.round(Math.sqrt(nearestDistSq));
        return template
            .replace("{mate_arrow}", arrow)
            .replace("{mate_name}", nearest.name())
            .replace("{mate_dist}", String.valueOf(dist));
    }

    private void clampSpectatorToBorder(Player spectator) {
        Location loc = spectator.getLocation();
        if (loc.getWorld() == null) {
            return;
        }
        var border = loc.getWorld().getWorldBorder();
        Location center = border.getCenter();
        double half = border.getSize() / 2.0;
        double dx = loc.getX() - center.getX();
        double dz = loc.getZ() - center.getZ();
        if (Math.max(Math.abs(dx), Math.abs(dz)) <= half + 2.0) {
            return;
        }
        double clamp = Math.max(2.0, half - 2.0);
        double clampedX = center.getX() + Math.max(-clamp, Math.min(clamp, dx));
        double clampedZ = center.getZ() + Math.max(-clamp, Math.min(clamp, dz));
        double clampedY = Math.max(loc.getY(), loc.getWorld().getMinHeight() + 4.0);
        Location inside = new Location(loc.getWorld(), clampedX, clampedY, clampedZ, loc.getYaw(), loc.getPitch());
        spectator.teleportAsync(inside);
    }

    private void sendActionBar(Player player, HudCache cache, String raw) {
        if (!Objects.equals(cache.lastActionBarRaw, raw) || cache.lastActionBarComponent == null) {
            cache.lastActionBarRaw = raw;
            cache.lastActionBarComponent = plugin.messages().parse(raw);
        }
        player.sendActionBar(cache.lastActionBarComponent);
    }

    private String formatTeamTag(UUID uuid, PluginConfig.Nametags tagCfg) {
        return teamManager.badgeOf(uuid)
            .map(b -> tagCfg.format()
                .replace("{color}", b.colorName())
                .replace("{number}", String.valueOf(b.number())))
            .orElse("");
    }

    private static String substitute(String template, Map<String, String> vars) {
        if (template.isEmpty() || template.indexOf('{') < 0) {
            return template;
        }
        String out = template;
        for (var entry : vars.entrySet()) {
            out = out.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return out;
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
        double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
        double rel = ((targetYaw - yaw) % 360.0 + 360.0) % 360.0;
        int sector = (int) Math.floor((rel + 22.5) / 45.0) % 8;
        return ARROWS[sector];
    }
}
