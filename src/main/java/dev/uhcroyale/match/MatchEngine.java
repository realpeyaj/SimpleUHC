package dev.uhcroyale.match;

import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.api.event.UhcMatchEndEvent;
import dev.uhcroyale.api.event.UhcMatchStartEvent;
import dev.uhcroyale.api.event.UhcPhaseChangeEvent;
import dev.uhcroyale.api.event.UhcPlayerEliminateEvent;
import dev.uhcroyale.config.Messages;
import dev.uhcroyale.config.PluginConfig;
import dev.uhcroyale.integration.DiscordWebhook;
import dev.uhcroyale.scenario.ScenarioManager;
import dev.uhcroyale.storage.EloCalculator;
import dev.uhcroyale.storage.PlayerStats;
import dev.uhcroyale.storage.StatsStore;
import dev.uhcroyale.ui.SoundEffects;
import dev.uhcroyale.ui.TeamMenu;
import dev.uhcroyale.world.DeathmatchArena;
import dev.uhcroyale.world.MatchWorldManager;
import dev.uhcroyale.world.ScatterPlanner;
import dev.uhcroyale.world.SupplyCrateManager;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Region-safe UHC state machine executed on Folia/Canvas's GlobalRegionScheduler.
 */
public final class MatchEngine {

    private final UHCRoyale plugin;
    private final MatchWorldManager worldManager;
    private final DeathmatchArena deathmatchArena;
    private final SupplyCrateManager supplyCrates;
    private final TeamManager teamManager;
    private final ScenarioManager scenarioManager;
    private final CombatLogger combatLogger;
    private final StatsStore statsStore;
    private final DiscordWebhook discordWebhook;
    private final Random random = new Random();

    private record CombatTag(UUID attackerId, String attackerName, long expiresAtMillis) {}

    public record PlayerCoords(UUID worldUid, double x, double z, String name) {}

    private final Set<UUID> queue = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> queueJoinedAt = new ConcurrentHashMap<>();
    private final Set<UUID> alive = ConcurrentHashMap.newKeySet();
    private final Set<UUID> spectators = ConcurrentHashMap.newKeySet();
    private final Set<UUID> eliminatedThisMatch = ConcurrentHashMap.newKeySet();
    private final Set<UUID> pendingLobbyReturn = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> matchKills = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> displayedHealth = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerCoords> playerCoords = new ConcurrentHashMap<>();
    private final Map<UUID, String> participantNames = new ConcurrentHashMap<>();
    private static final long QUEUE_COOLDOWN_MS = 1_500L;

    private final Map<UUID, CombatTag> combatTags = new ConcurrentHashMap<>();
    private final Map<UUID, Location> deathLocations = new ConcurrentHashMap<>();
    private final Map<UUID, Long> queueCooldowns = new ConcurrentHashMap<>();

    private final AtomicBoolean cleaningUp = new AtomicBoolean(false);
    private final AtomicLong preparationToken = new AtomicLong(0L);
    private final AtomicInteger healthVersion = new AtomicInteger(0);
    private volatile int cachedAliveTeams = 0;
    private volatile MatchPhase phase = MatchPhase.LOBBY;
    private volatile MatchWorldManager.MatchWorlds matchWorlds;
    private volatile int lobbyCountdown = -1;
    private volatile boolean countdownPaused = false;
    private volatile long phaseRemainingSeconds = 0L;
    private volatile long graceElapsedSeconds = 0L;
    private volatile long meetupElapsedSeconds = 0L;
    private volatile long deathmatchElapsedSeconds = 0L;
    private volatile int deathmatchFreezeSeconds = 0;
    private volatile boolean deathmatchGlowApplied = false;
    private volatile boolean overworldCratesSpawned = false;
    private volatile boolean deathmatchCrateSpawned = false;
    private volatile boolean finalHealApplied = false;
    private volatile boolean soloTestMatch = false;
    private volatile int initialParticipantCount = 0;
    private volatile long matchStartedAtMillis = 0L;
    private volatile long scatterImmunityUntilMillis = 0L;
    private volatile int borderStageIndex = 0;
    private volatile boolean borderPaused = false;
    private volatile boolean waitingForDeathmatch = false;
    private volatile boolean deathmatchUsedCustomArena = false;
    private volatile double displayedBorderDiameter;
    private volatile double borderStartDiameter;
    private volatile double borderTargetDiameter;
    private volatile long borderLerpStartMillis;
    private volatile long borderLerpDurationMillis;
    private volatile boolean activeMatchNaturalRegen = true;
    private volatile double activeMatchMaxHealth = 20.0;
    private volatile boolean activeMatchHungerDrain = true;

    public static final String LOBBY_ITEM_TEAM = "team_selector";
    public static final String LOBBY_ITEM_LEAVE = "leave_queue";

    private final NamespacedKey lobbyItemKey;
    private ScheduledTask tickerTask;

    public MatchEngine(
        UHCRoyale plugin,
        MatchWorldManager worldManager,
        DeathmatchArena deathmatchArena,
        SupplyCrateManager supplyCrates,
        TeamManager teamManager,
        ScenarioManager scenarioManager,
        CombatLogger combatLogger,
        StatsStore statsStore,
        DiscordWebhook discordWebhook
    ) {
        this.plugin = plugin;
        this.worldManager = worldManager;
        this.deathmatchArena = deathmatchArena;
        this.supplyCrates = supplyCrates;
        this.teamManager = teamManager;
        this.scenarioManager = scenarioManager;
        this.combatLogger = combatLogger;
        this.statsStore = statsStore;
        this.discordWebhook = discordWebhook;
        this.lobbyItemKey = new NamespacedKey(plugin, "lobby_item");
        this.displayedBorderDiameter = plugin.pluginConfig().border().initialDiameter();
    }

    public void startTicker() {
        tickerTask = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> tickOneSecond(), 20L, 20L);
    }

    public void shutdown() {
        if (tickerTask != null) {
            tickerTask.cancel();
            tickerTask = null;
        }
        this.matchWorlds = null;
        queueJoinedAt.clear();
        queueCooldowns.clear();
        pendingLobbyReturn.clear();
        clearMatchState();
    }

    public MatchPhase phase() {
        return phase;
    }

    public Set<UUID> queue() {
        return Collections.unmodifiableSet(queue);
    }

    public Set<UUID> alive() {
        return Collections.unmodifiableSet(alive);
    }

    public int aliveTeamCount() {
        if (plugin.pluginConfig().queue().teamSize() <= 1) {
            return alive.size();
        }
        return cachedAliveTeams;
    }

    private void refreshAliveTeamCount() {
        if (plugin.pluginConfig().queue().teamSize() <= 1) {
            cachedAliveTeams = alive.size();
            return;
        }
        Set<TeamManager.UhcTeam> teams = new HashSet<>();
        int soloCount = 0;
        for (UUID id : alive) {
            var opt = teamManager.teamOf(id);
            if (opt.isPresent()) {
                teams.add(opt.get());
            } else {
                soloCount++;
            }
        }
        cachedAliveTeams = teams.size() + soloCount;
    }

    public boolean isAlive(UUID uuid) {
        return alive.contains(uuid);
    }

    public boolean isSpectator(UUID uuid) {
        return spectators.contains(uuid);
    }

    public boolean isParticipantOrSpectator(UUID uuid) {
        return alive.contains(uuid) || spectators.contains(uuid);
    }

    public boolean isDisconnectedParticipant(UUID uuid) {
        return combatLogger.isDisconnected(uuid);
    }

    public boolean isDeathmatchFrozen() {
        return phase == MatchPhase.DEATHMATCH && deathmatchFreezeSeconds > 0;
    }

    public boolean isScatterProtected() {
        return phase == MatchPhase.SCATTERING || isDeathmatchFrozen() || System.currentTimeMillis() < scatterImmunityUntilMillis;
    }

    public boolean isMatchWorld(World world) {
        if (world == null) {
            return false;
        }
        if ((phase == MatchPhase.DEATHMATCH || phase == MatchPhase.ENDED)
            && deathmatchUsedCustomArena
            && deathmatchArena.isArenaWorld(world, plugin.pluginConfig())) {
            return true;
        }
        MatchWorldManager.MatchWorlds worlds = this.matchWorlds;
        if (worlds == null) {
            return false;
        }
        return world.getUID().equals(worlds.overworld().getUID())
            || (worlds.nether() != null && world.getUID().equals(worlds.nether().getUID()));
    }

    public boolean isCustomDeathmatchActive() {
        return (phase == MatchPhase.DEATHMATCH || phase == MatchPhase.ENDED) && deathmatchUsedCustomArena;
    }

    public Location activeBorderCenter() {
        if (isCustomDeathmatchActive()) {
            Location center = deathmatchArena.getArenaCenter(plugin.pluginConfig());
            if (center != null) {
                return center;
            }
        }
        MatchWorldManager.MatchWorlds worlds = this.matchWorlds;
        return worlds != null ? new Location(worlds.overworld(), 0.0, 64.0, 0.0) : null;
    }

    public MatchWorldManager.MatchWorlds matchWorlds() {
        return matchWorlds;
    }

    public int killsOf(UUID uuid) {
        return matchKills.getOrDefault(uuid, 0);
    }

    public int teamKillsOf(UUID uuid) {
        var teamOpt = teamManager.teamOf(uuid);
        if (teamOpt.isEmpty()) {
            return killsOf(uuid);
        }
        int total = 0;
        for (UUID member : teamOpt.get().members()) {
            total += matchKills.getOrDefault(member, 0);
        }
        return total;
    }

    public boolean isWaitingForDeathmatch() {
        return waitingForDeathmatch;
    }

    public void setDisplayedHealth(UUID uuid, int hp) {
        int clamped = Math.max(0, hp);
        Integer prev = displayedHealth.put(uuid, clamped);
        if (prev == null || prev != clamped) {
            healthVersion.incrementAndGet();
        }
    }

    public int healthVersion() {
        return healthVersion.get();
    }

    public int displayedHealthOf(UUID uuid) {
        return displayedHealth.getOrDefault(uuid, (int) Math.round(activeMatchMaxHealth));
    }

    public void updatePlayerCoords(UUID uuid, UUID worldUid, double x, double z, String name) {
        playerCoords.put(uuid, new PlayerCoords(worldUid, x, z, name));
    }

    public PlayerCoords playerCoordsOf(UUID uuid) {
        return playerCoords.get(uuid);
    }

    public long phaseRemainingSeconds() {
        return phaseRemainingSeconds;
    }

    public int lobbyCountdown() {
        return lobbyCountdown;
    }

    public boolean isCountdownPaused() {
        return countdownPaused;
    }

    public boolean toggleCountdownPause() {
        if (phase != MatchPhase.LOBBY) {
            return countdownPaused;
        }
        countdownPaused = !countdownPaused;
        if (!countdownPaused) {
            evaluateCountdown();
        }
        return countdownPaused;
    }

    public double currentBorderRadius() {
        return currentBorderDiameter() / 2.0;
    }

    public void syncLobbyBorderDisplay() {
        if (phase == MatchPhase.LOBBY) {
            this.displayedBorderDiameter = plugin.pluginConfig().border().initialDiameter();
        }
    }

    public double currentBorderDiameter() {
        if ((phase == MatchPhase.MEETUP || phase == MatchPhase.DEATHMATCH) && !borderPaused && borderLerpDurationMillis > 0L) {
            double progress = Math.min(1.0, Math.max(0.0,
                (double) (System.currentTimeMillis() - borderLerpStartMillis) / borderLerpDurationMillis));
            return borderStartDiameter + (borderTargetDiameter - borderStartDiameter) * progress;
        }
        return displayedBorderDiameter;
    }

    private boolean isOnQueueCooldown(UUID uuid) {
        long now = System.currentTimeMillis();
        Long until = queueCooldowns.get(uuid);
        if (until != null && now < until) {
            return true;
        }
        queueCooldowns.put(uuid, now + QUEUE_COOLDOWN_MS);
        return false;
    }

    public boolean joinQueue(Player player) {
        PluginConfig cfg = plugin.pluginConfig();
        Messages msg = plugin.messages();
        UUID id = player.getUniqueId();
        if (phase != MatchPhase.LOBBY) {
            msg.send(player, "queue.match-running");
            return false;
        }
        if (queue.contains(id)) {
            msg.send(player, "queue.already-in");
            return false;
        }
        if (isOnQueueCooldown(id)) {
            return false;
        }
        if (!ensureQueueCapacity(player, cfg)) {
            msg.send(player, "queue.full");
            return false;
        }
        queue.add(id);
        queueJoinedAt.put(id, System.nanoTime());
        giveQueuedLobbyItems(player);
        plugin.sounds().play(player, SoundEffects.Cue.QUEUE_JOIN);
        broadcastLobbyRaw("queue.broadcast-joined", Map.of(
            "player", player.getName(),
            "count", String.valueOf(queue.size()),
            "max", String.valueOf(cfg.queue().maxPlayers())
        ));

        // Party / team auto-queue when the team leader queues in team mode
        if (cfg.queue().teamSize() > 1) {
            teamManager.teamOf(id).ifPresent(team -> {
                if (!team.leader().equals(id)) {
                    return;
                }
                for (UUID memberId : team.members()) {
                    if (memberId.equals(id) || queue.contains(memberId) || plugin.staffManager().isInStaffMode(memberId)) {
                        continue;
                    }
                    Player member = Bukkit.getPlayer(memberId);
                    if (member == null || !member.isOnline()) {
                        continue;
                    }
                    if (!ensureQueueCapacity(member, cfg)) {
                        break;
                    }
                    queue.add(memberId);
                    queueJoinedAt.put(memberId, System.nanoTime());
                    giveQueuedLobbyItems(member);
                    plugin.sounds().play(member, SoundEffects.Cue.QUEUE_JOIN);
                    broadcastLobbyRaw("queue.broadcast-joined", Map.of(
                        "player", member.getName(),
                        "count", String.valueOf(queue.size()),
                        "max", String.valueOf(cfg.queue().maxPlayers())
                    ));
                }
            });
        }

        evaluateCountdown();
        return true;
    }

    /**
     * Auto-queues a teammate who joins a party/banner while the party leader is already queued.
     */
    public void syncTeammateToQueueIfLeaderQueued(Player member) {
        PluginConfig cfg = plugin.pluginConfig();
        if (phase != MatchPhase.LOBBY || cfg.queue().teamSize() <= 1) {
            return;
        }
        UUID id = member.getUniqueId();
        if (queue.contains(id) || plugin.staffManager().isInStaffMode(id)) {
            return;
        }
        teamManager.teamOf(id).ifPresent(team -> {
            if (team.leader().equals(id) || !queue.contains(team.leader())) {
                return;
            }
            if (!ensureQueueCapacity(member, cfg)) {
                plugin.messages().send(member, "queue.full");
                return;
            }
            queue.add(id);
            queueJoinedAt.put(id, System.nanoTime());
            giveQueuedLobbyItems(member);
            plugin.sounds().play(member, SoundEffects.Cue.QUEUE_JOIN);
            broadcastLobbyRaw("queue.broadcast-joined", Map.of(
                "player", member.getName(),
                "count", String.valueOf(queue.size()),
                "max", String.valueOf(cfg.queue().maxPlayers())
            ));
            evaluateCountdown();
        });
    }

    private boolean ensureQueueCapacity(Player incoming, PluginConfig cfg) {
        int max = cfg.queue().maxPlayers();
        if (queue.size() < max) {
            return true;
        }
        if (!incoming.hasPermission("uhcroyale.queue.priority")) {
            return false;
        }
        // Bump the most recently joined non-priority player to make room
        UUID bumpCandidate = null;
        long latestJoined = Long.MIN_VALUE;
        for (UUID queuedId : queue) {
            Player queued = Bukkit.getPlayer(queuedId);
            if (queued != null && queued.hasPermission("uhcroyale.queue.priority")) {
                continue;
            }
            long joinedAt = queueJoinedAt.getOrDefault(queuedId, 0L);
            if (joinedAt >= latestJoined) {
                latestJoined = joinedAt;
                bumpCandidate = queuedId;
            }
        }
        if (bumpCandidate == null) {
            return false;
        }
        queue.remove(bumpCandidate);
        queueJoinedAt.remove(bumpCandidate);
        Player bumped = Bukkit.getPlayer(bumpCandidate);
        if (bumped != null && bumped.isOnline()) {
            clearQueuedLobbyItems(bumped);
            plugin.sounds().play(bumped, SoundEffects.Cue.QUEUE_LEAVE);
            plugin.messages().send(bumped, "queue.bumped");
        }
        return true;
    }

    public boolean leaveQueue(Player player) {
        Messages msg = plugin.messages();
        UUID id = player.getUniqueId();

        if (queue.contains(id)) {
            if (isOnQueueCooldown(id)) {
                return false;
            }
            if (queue.remove(id)) {
                queueJoinedAt.remove(id);
                clearQueuedLobbyItems(player);
                PluginConfig cfg = plugin.pluginConfig();
                plugin.sounds().play(player, SoundEffects.Cue.QUEUE_LEAVE);
                broadcastLobbyRaw("queue.broadcast-left", Map.of(
                    "player", player.getName(),
                    "count", String.valueOf(queue.size()),
                    "max", String.valueOf(cfg.queue().maxPlayers())
                ));

                // Party leave sync: when the team leader leaves queue in team mode, pull queued teammates out too
                if (cfg.queue().teamSize() > 1) {
                    teamManager.teamOf(id).ifPresent(team -> {
                        if (!team.leader().equals(id)) {
                            return;
                        }
                        for (UUID memberId : team.members()) {
                            if (memberId.equals(id) || !queue.remove(memberId)) {
                                continue;
                            }
                            queueJoinedAt.remove(memberId);
                            Player member = Bukkit.getPlayer(memberId);
                            if (member != null && member.isOnline()) {
                                clearQueuedLobbyItems(member);
                                plugin.sounds().play(member, SoundEffects.Cue.QUEUE_LEAVE);
                                broadcastLobbyRaw("queue.broadcast-left", Map.of(
                                    "player", member.getName(),
                                    "count", String.valueOf(queue.size()),
                                    "max", String.valueOf(cfg.queue().maxPlayers())
                                ));
                            }
                        }
                    });
                }

                evaluateCountdown();
                return true;
            }
        }

        if (spectators.remove(id)) {
            plugin.sounds().play(player, SoundEffects.Cue.QUEUE_LEAVE);
            sendToLobby(player);
            msg.send(player, "match.spectating-left");
            return true;
        }

        if (alive.contains(id) && phase.isActiveMatch()) {
            forfeitMatch(player);
            return true;
        }

        msg.send(player, "queue.not-in");
        return false;
    }

    private void forfeitMatch(Player player) {
        UUID id = player.getUniqueId();
        if (!alive.remove(id)) {
            return;
        }
        eliminatedThisMatch.add(id);
        displayedHealth.remove(id);
        playerCoords.remove(id);
        combatLogger.markReconnected(id);
        CombatTag tag = combatTags.remove(id);
        PluginConfig cfg = plugin.pluginConfig();
        boolean taggedKill = tag != null && System.currentTimeMillis() <= tag.expiresAtMillis() && !tag.attackerId().equals(id);

        // Drop inventory (and head if combat-tagged) on forfeit so players cannot deny loot
        player.getScheduler().run(plugin, task -> {
            if (isMatchWorld(player.getWorld())) {
                Location dropLoc = player.getLocation();
                notifyTeammatesDeathCoords(id, player.getName(), dropLoc);
                World world = dropLoc.getWorld();
                for (ItemStack item : player.getInventory().getContents()) {
                    if (item != null && !item.getType().isAir()) {
                        world.dropItemNaturally(dropLoc, item.clone());
                    }
                }
                if (taggedKill && cfg.rules().goldenHead().enabled()) {
                    ItemStack headDrop;
                    if (cfg.rules().goldenHead().dropDirectly()) {
                        headDrop = plugin.goldenHeadRecipe().createGoldenHead(cfg.rules().goldenHead(), plugin.messages());
                    } else {
                        headDrop = new ItemStack(Material.PLAYER_HEAD);
                        if (headDrop.getItemMeta() instanceof SkullMeta meta) {
                            meta.setOwningPlayer(player);
                            headDrop.setItemMeta(meta);
                        }
                    }
                    world.dropItemNaturally(dropLoc, headDrop);
                }
                player.getInventory().clear();
            }
            sendToLobby(player);
        }, null);

        if (taggedKill) {
            matchKills.merge(tag.attackerId(), 1, Integer::sum);
            applyKillElo(tag.attackerId(), tag.attackerName(), id, player.getName(), cfg);
            Player killerOnline = Bukkit.getPlayer(tag.attackerId());
            if (killerOnline != null) {
                plugin.sounds().play(killerOnline, SoundEffects.Cue.KILL);
            }
            broadcastMatch("match.eliminated-by", Map.of(
                "victim", player.getName(),
                "killer", tag.attackerName(),
                "alive", String.valueOf(alive.size())
            ));
        } else {
            PlayerStats stats = statsStore.getCached(id, player.getName());
            int newElo = Math.max(cfg.elo().minElo(), stats.elo() - (cfg.elo().kFactor() / 4));
            statsStore.update(stats.withDeath(newElo));
            statsStore.flush(id);
            broadcastMatch("match.eliminated", Map.of(
                "victim", player.getName(),
                "alive", String.valueOf(alive.size())
            ));
        }

        plugin.sounds().play(player, SoundEffects.Cue.QUEUE_LEAVE);
        plugin.messages().send(player, "match.forfeited");
        fireEvent(new UhcPlayerEliminateEvent(
            id, player.getName(),
            taggedKill ? tag.attackerId() : null,
            taggedKill ? tag.attackerName() : null,
            alive.size()
        ));
        announceTeamEliminationIfWiped(id);
        scheduleWinConditionCheck();
    }

    public void handlePlayerLeftMatchWorld(UUID uuid) {
        spectators.remove(uuid);
        if (phase.isActiveMatch() && phase != MatchPhase.SCATTERING && alive.remove(uuid)) {
            displayedHealth.remove(uuid);
            playerCoords.remove(uuid);
            combatLogger.markReconnected(uuid);
            combatTags.remove(uuid);
            announceTeamEliminationIfWiped(uuid);
            scheduleWinConditionCheck();
        }
    }

    public void removeFromQueueQuietly(UUID uuid) {
        if (queue.remove(uuid)) {
            queueJoinedAt.remove(uuid);
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                clearQueuedLobbyItems(player);
            }
            evaluateCountdown();
        }
    }

    public boolean forceStart(boolean ignoreMinPlayers) {
        PluginConfig cfg = plugin.pluginConfig();
        if (phase != MatchPhase.LOBBY) {
            return false;
        }
        if (!ignoreMinPlayers && queue.size() < cfg.queue().minPlayers()) {
            return false;
        }
        if (queue.isEmpty()) {
            return false;
        }
        beginMatchPreparation();
        return true;
    }

    public MatchPhase skipPhase() {
        PluginConfig cfg = plugin.pluginConfig();
        switch (phase) {
            case GRACE -> {
                if (!finalHealApplied && cfg.match().finalHealSeconds() > 0) {
                    finalHealApplied = true;
                    applyFinalHeal();
                }
                endGracePhase(cfg);
                return phase;
            }
            case PVP -> {
                enterMeetup(cfg, false);
                return phase;
            }
            case MEETUP -> {
                if (cfg.deathmatch().enabled()) {
                    enterDeathmatch(cfg);
                    return phase;
                }
                return null;
            }
            default -> {
                return null;
            }
        }
    }

    public boolean forceStop() {
        if (phase == MatchPhase.LOBBY) {
            return false;
        }
        if (phase == MatchPhase.PREPARING) {
            broadcastQueue("match.stopped", Map.of());
        } else {
            broadcastMatch("match.stopped", Map.of());
        }
        endMatchCleanupNow();
        return true;
    }

    private void evaluateCountdown() {
        PluginConfig cfg = plugin.pluginConfig();
        if (phase != MatchPhase.LOBBY || !cfg.queue().autoStart()) {
            return;
        }
        if (queue.size() < cfg.queue().minPlayers()) {
            if (lobbyCountdown >= 0) {
                lobbyCountdown = -1;
                broadcastQueue("queue.countdown-cancelled", Map.of());
            }
            return;
        }
        if (lobbyCountdown < 0) {
            lobbyCountdown = cfg.queue().countdownSeconds();
        }
        if (queue.size() >= cfg.queue().fastStartPlayers() && lobbyCountdown > cfg.queue().fastStartSeconds()) {
            lobbyCountdown = cfg.queue().fastStartSeconds();
        }
    }

    private void tickOneSecond() {
        PluginConfig cfg = plugin.pluginConfig();
        long now = System.currentTimeMillis();

        switch (phase) {
            case LOBBY -> tickLobby();
            case GRACE -> tickGrace(cfg);
            case PVP -> tickPvp(cfg);
            case MEETUP -> tickMeetup(cfg);
            case DEATHMATCH -> tickDeathmatch();
            case ENDED -> tickEnded();
            default -> {
            }
        }

        if (phase.isActiveMatch() && phase != MatchPhase.SCATTERING) {
            refreshAliveTeamCount();
            for (CombatLogger.Entry expired : combatLogger.drainExpired(now)) {
                eliminateOffline(expired.uuid(), expired.playerName());
            }
        }
    }

    private void tickLobby() {
        if (lobbyCountdown < 0 || countdownPaused) {
            return;
        }
        if (lobbyCountdown <= 5 && lobbyCountdown >= 1) {
            showCountdownTitle(queue, lobbyCountdown, "<gray>Match starting...</gray>");
            float pitchScale = 0.85f + ((6 - lobbyCountdown) * 0.12f);
            plugin.sounds().playTo(queue, SoundEffects.Cue.COUNTDOWN, pitchScale);
        }
        if (lobbyCountdown == 0) {
            lobbyCountdown = -1;
            beginMatchPreparation();
            return;
        }
        lobbyCountdown--;
    }

    private void beginMatchPreparation() {
        PluginConfig cfg = plugin.pluginConfig();
        long token = preparationToken.incrementAndGet();
        setPhase(MatchPhase.PREPARING);
        lobbyCountdown = -1;
        countdownPaused = false;
        displayedBorderDiameter = cfg.border().initialDiameter();
        activeMatchNaturalRegen = cfg.rules().naturalRegeneration();
        activeMatchMaxHealth = cfg.rules().maxHealth();
        activeMatchHungerDrain = cfg.rules().hungerDrain();

        boolean instant = worldManager.isStandbyReady();
        if (!instant) {
            broadcastQueue("match.preparing-world", Map.of());
        }

        worldManager.acquireMatchWorlds(cfg, pct -> {
            if (pct == 50 || pct == 100) {
                plugin.getLogger().info("Match world pre-generation: " + pct + "%");
            }
        }).whenComplete((worlds, err) -> {
            if (err != null) {
                if (preparationToken.get() != token) {
                    return;
                }
                plugin.getLogger().severe("Failed to prepare match world: " + err.getMessage());
                Bukkit.getGlobalRegionScheduler().run(plugin, t -> {
                    if (preparationToken.get() != token || phase != MatchPhase.PREPARING) {
                        return;
                    }
                    setPhase(MatchPhase.LOBBY);
                    evaluateCountdown();
                });
                return;
            }
            Bukkit.getGlobalRegionScheduler().run(plugin, t -> {
                if (phase != MatchPhase.PREPARING || preparationToken.get() != token) {
                    return;
                }
                worldManager.consumeStandby(worlds);
                worldManager.activateForMatch(worlds, plugin.pluginConfig(), activeMatchNaturalRegen);
                this.matchWorlds = worlds;
                broadcastQueue("match.world-ready", Map.of());
                beginScatter(worlds.overworld());
            });
        });
    }

    private void beginScatter(World overworld) {
        PluginConfig cfg = plugin.pluginConfig();
        setPhase(MatchPhase.SCATTERING);

        List<UUID> readyPlayers = new ArrayList<>();
        for (UUID id : queue) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline() && !plugin.staffManager().isInStaffMode(id)) {
                readyPlayers.add(id);
                participantNames.put(id, p.getName());
            }
        }
        queue.clear();
        queueJoinedAt.clear();

        if (readyPlayers.isEmpty()) {
            endMatchCleanupNow();
            return;
        }
        soloTestMatch = readyPlayers.size() == 1;
        initialParticipantCount = readyPlayers.size();

        List<List<UUID>> groups = teamManager.buildMatchGroups(readyPlayers, cfg.queue().teamSize());
        teamManager.assignMatchBadges(groups);
        List<ScatterPlanner.Point2D> points = ScatterPlanner.generatePoints(
            groups.size(),
            cfg.border().initialDiameter(),
            cfg.match().scatterMarginFromBorder(),
            cfg.match().scatterMinDistance(),
            random
        );

        int scatterHalfRadius = Math.max(16, (int) Math.floor(cfg.border().initialDiameter() / 2.0) - cfg.match().scatterMarginFromBorder());
        List<CompletableFuture<Location>> surfaceFutures = new ArrayList<>(points.size());
        for (ScatterPlanner.Point2D point : points) {
            surfaceFutures.add(worldManager.resolveSafeLandSurface(
                overworld, point.x(), point.z(), scatterHalfRadius, cfg.worlds().rejectedCenterBiomes()
            ));
        }

        CompletableFuture.allOf(surfaceFutures.toArray(CompletableFuture[]::new)).whenComplete((ignored, err) ->
            Bukkit.getGlobalRegionScheduler().run(plugin, task -> {
                if (phase != MatchPhase.SCATTERING) {
                    return;
                }
                List<ScatterAssignment> assignments = new ArrayList<>();
                for (int i = 0; i < groups.size(); i++) {
                    Location target = surfaceFutures.get(i).getNow(overworld.getSpawnLocation());
                    for (UUID member : groups.get(i)) {
                        assignments.add(new ScatterAssignment(member, target));
                    }
                }
                scatterInBatches(assignments, cfg);
            })
        );
    }

    private record ScatterAssignment(UUID uuid, Location target) {}

    private void scatterInBatches(List<ScatterAssignment> assignments, PluginConfig cfg) {
        AtomicInteger cursor = new AtomicInteger(0);
        int batchSize = cfg.match().scatterBatchSize();
        long interval = cfg.match().scatterBatchIntervalTicks();

        Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> {
            if (phase != MatchPhase.SCATTERING) {
                task.cancel();
                return;
            }
            int start = cursor.getAndAdd(batchSize);
            if (start >= assignments.size()) {
                task.cancel();
                enterGracePhase(cfg);
                return;
            }
            int end = Math.min(assignments.size(), start + batchSize);
            for (int i = start; i < end; i++) {
                ScatterAssignment a = assignments.get(i);
                Player player = Bukkit.getPlayer(a.uuid());
                if (player == null || !player.isOnline()) {
                    continue;
                }
                alive.add(a.uuid());
                matchKills.put(a.uuid(), 0);
                player.getScheduler().run(plugin, t ->
                    teleportWithRetry(player, a.target(), true, 6).thenAccept(ok -> {
                        if (Boolean.TRUE.equals(ok)) {
                            resetPlayerForMatch(player);
                        }
                    }), null);
            }
        }, 1L, interval);
    }

    private void enterGracePhase(PluginConfig cfg) {
        setPhase(MatchPhase.GRACE);
        refreshAliveTeamCount();
        healthVersion.incrementAndGet();
        matchStartedAtMillis = System.currentTimeMillis();
        phaseRemainingSeconds = cfg.match().graceSeconds();
        graceElapsedSeconds = 0L;
        scatterImmunityUntilMillis = System.currentTimeMillis() + 5_000L;
        finalHealApplied = cfg.match().finalHealSeconds() <= 0 || cfg.match().finalHealSeconds() > cfg.match().graceSeconds();
        broadcastMatch("match.started", Map.of("grace", PluginConfig.formatDuration(phaseRemainingSeconds)));
        showMatchTitle("<red><bold>UHC ROYALE</bold></red>", "<gray>Grace ends in</gray> <yellow>" + PluginConfig.formatDuration(phaseRemainingSeconds) + "</yellow>");
        plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.MATCH_START);
        if (!soloTestMatch) {
            String mode = cfg.queue().teamSize() <= 1 ? "Solo" : "To" + cfg.queue().teamSize();
            discordWebhook.announceMatchStart(
                cfg.discord(), mode, initialParticipantCount,
                (int) Math.round(cfg.border().initialDiameter() / 2.0),
                scenarioManager.formatActiveList()
            );
            fireEvent(new UhcMatchStartEvent(mode, initialParticipantCount, cfg.border().initialDiameter()));
        }
        if (soloTestMatch) {
            for (UUID id : alive) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) {
                    p.sendMessage(plugin.messages().parse("<gray>Solo test mode active. Run</gray> <white>/uhc stop</white> <gray>when finished.</gray>"));
                }
            }
        }
        checkWinCondition();
    }

    private void tickGrace(PluginConfig cfg) {
        graceElapsedSeconds++;
        if (!finalHealApplied && graceElapsedSeconds >= cfg.match().finalHealSeconds()) {
            finalHealApplied = true;
            applyFinalHeal();
        }
        if (phaseRemainingSeconds <= 5 && phaseRemainingSeconds >= 1) {
            showCountdownTitle(matchAudience(), phaseRemainingSeconds, "<gray>PvP enables soon...</gray>");
            float pitch = 0.85f + ((6 - phaseRemainingSeconds) * 0.12f);
            plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.COUNTDOWN, pitch);
        }
        if (phaseRemainingSeconds <= 0) {
            endGracePhase(cfg);
            return;
        }
        phaseRemainingSeconds--;
    }

    private void endGracePhase(PluginConfig cfg) {
        if (cfg.match().pvpSeconds() <= 0) {
            enterMeetup(cfg, true);
            return;
        }
        setPhase(MatchPhase.PVP);
        phaseRemainingSeconds = cfg.match().pvpSeconds();
        broadcastMatch("match.pvp-enabled", Map.of("meetup", PluginConfig.formatDuration(phaseRemainingSeconds)));
        showMatchTitle("<red><bold>PVP ENABLED</bold></red>", "<gray>Border shrinks in</gray> <yellow>" + PluginConfig.formatDuration(phaseRemainingSeconds) + "</yellow>");
        plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.PVP_ENABLED);
    }

    private void applyFinalHeal() {
        for (UUID id : alive) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                player.getScheduler().run(plugin, task -> {
                    var maxHealth = player.getAttribute(Attribute.MAX_HEALTH);
                    if (maxHealth != null) {
                        player.setHealth(maxHealth.getValue());
                    }
                    player.setFoodLevel(20);
                    player.setSaturation(20.0f);
                }, null);
            }
        }
        broadcastMatch("match.final-heal", Map.of());
        showMatchTitle("<green><bold>FINAL HEAL</bold></green>", "<gray>All players healed to full</gray>");
        plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.FINAL_HEAL);
    }

    private void tickPvp(PluginConfig cfg) {
        if (phaseRemainingSeconds <= 5 && phaseRemainingSeconds >= 1) {
            showCountdownTitle(matchAudience(), phaseRemainingSeconds, "<gray>Border shrinking soon...</gray>");
            float pitch = 0.85f + ((6 - phaseRemainingSeconds) * 0.12f);
            plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.COUNTDOWN, pitch);
        }
        if (phaseRemainingSeconds <= 0) {
            enterMeetup(cfg, false);
            return;
        }
        phaseRemainingSeconds--;
    }

    private void enterMeetup(PluginConfig cfg, boolean pvpJustEnabled) {
        setPhase(MatchPhase.MEETUP);
        borderStageIndex = 0;
        borderPaused = false;
        meetupElapsedSeconds = 0L;
        overworldCratesSpawned = false;

        if (cfg.worlds().netherEnabled() && cfg.worlds().evacuateNetherBeforeMeetup()) {
            evacuateNether();
        }
        startBorderStage(cfg, 0, pvpJustEnabled);
    }

    private void startBorderStage(PluginConfig cfg, int index, boolean pvpJustEnabled) {
        List<PluginConfig.BorderStage> stages = cfg.border().stages();
        if (index >= stages.size() || matchWorlds == null) {
            phaseRemainingSeconds = 0;
            borderPaused = true;
            return;
        }

        World overworld = matchWorlds.overworld();
        WorldBorder border = overworld.getWorldBorder();
        double currentDiameter = border.getSize();
        // Skip stages wider than or equal to the current border (e.g. smaller /uhc size presets)
        while (index < stages.size() && stages.get(index).targetDiameter() >= currentDiameter) {
            index++;
        }
        if (index >= stages.size()) {
            borderStageIndex = stages.size();
            borderPaused = true;
            if (cfg.deathmatch().enabled()) {
                waitingForDeathmatch = true;
                phaseRemainingSeconds = cfg.deathmatch().delayAfterBorderSeconds();
                showMatchTitle("<dark_red><bold>DEATHMATCH SOON</bold></dark_red>", "<gray>Starting in</gray> <yellow>" + phaseRemainingSeconds + "s</yellow>");
            }
            return;
        }

        PluginConfig.BorderStage stage = stages.get(index);
        double targetDiameter = stage.targetDiameter();

        borderPaused = false;
        borderStageIndex = index;
        borderStartDiameter = currentDiameter;
        borderTargetDiameter = targetDiameter;
        borderLerpStartMillis = System.currentTimeMillis();
        borderLerpDurationMillis = stage.durationSeconds() * 1000L;
        phaseRemainingSeconds = stage.durationSeconds();

        // Native smooth interpolation across clients (ticks)
        border.changeSize(targetDiameter, stage.durationSeconds() * 20L);

        long targetRadius = Math.round(targetDiameter / 2.0);
        if (pvpJustEnabled) {
            broadcastMatch("match.pvp-enabled-shrinking", Map.of(
                "radius", String.valueOf(targetRadius),
                "duration", PluginConfig.formatDuration(stage.durationSeconds())
            ));
            showMatchTitle("<red><bold>PVP ENABLED</bold></red>", "<gray>Border shrinking to</gray> <red>±" + targetRadius + "</red>");
            plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.PVP_ENABLED);
        } else {
            broadcastMatch("match.border-shrinking", Map.of(
                "radius", String.valueOf(targetRadius),
                "duration", PluginConfig.formatDuration(stage.durationSeconds())
            ));
            showMatchTitle("<dark_red><bold>MEETUP</bold></dark_red>", "<gray>Border shrinking to</gray> <red>±" + targetRadius + "</red>");
            plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.BORDER_SHRINK);
        }
    }

    private void tickMeetup(PluginConfig cfg) {
        meetupElapsedSeconds++;
        PluginConfig.SupplyCrates crates = cfg.supplyCrates();
        if (!overworldCratesSpawned && crates.enabled() && crates.overworldCount() > 0
            && meetupElapsedSeconds >= crates.overworldDelaySeconds()) {
            overworldCratesSpawned = true;
            spawnOverworldCrates(cfg);
        }

        if (waitingForDeathmatch) {
            if (phaseRemainingSeconds <= 5 && phaseRemainingSeconds >= 1) {
                showCountdownTitle(matchAudience(), phaseRemainingSeconds, "<gray>Deathmatch starting...</gray>");
                float pitch = 0.85f + ((6 - phaseRemainingSeconds) * 0.12f);
                plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.COUNTDOWN, pitch);
            }
            if (phaseRemainingSeconds <= 0) {
                waitingForDeathmatch = false;
                enterDeathmatch(cfg);
                return;
            }
            phaseRemainingSeconds--;
            return;
        }

        // Optional early Deathmatch trigger only when enabled (> 0) and the match started large enough
        if (cfg.deathmatch().enabled() && !soloTestMatch) {
            int trigger = cfg.deathmatch().triggerAtPlayers();
            if (trigger > 0 && initialParticipantCount >= trigger * 3 && alive.size() <= trigger && alive.size() > 1) {
                waitingForDeathmatch = true;
                phaseRemainingSeconds = Math.min(30L, cfg.deathmatch().delayAfterBorderSeconds());
                showMatchTitle("<dark_red><bold>DEATHMATCH SOON</bold></dark_red>", "<gray>Starting in</gray> <yellow>" + phaseRemainingSeconds + "s</yellow>");
                return;
            }
        }

        List<PluginConfig.BorderStage> stages = cfg.border().stages();
        if (borderStageIndex >= stages.size()) {
            return;
        }
        if (phaseRemainingSeconds > 0) {
            phaseRemainingSeconds--;
            return;
        }
        PluginConfig.BorderStage current = stages.get(borderStageIndex);
        if (!borderPaused) {
            displayedBorderDiameter = current.targetDiameter();
            if (current.pauseSeconds() > 0 && borderStageIndex + 1 < stages.size()) {
                borderPaused = true;
                phaseRemainingSeconds = current.pauseSeconds();
                broadcastMatch("match.border-paused", Map.of(
                    "radius", String.valueOf((int) Math.round(current.targetDiameter() / 2.0)),
                    "duration", PluginConfig.formatDuration(current.pauseSeconds())
                ));
                return;
            }
        }
        int next = borderStageIndex + 1;
        if (next < stages.size()) {
            startBorderStage(cfg, next, false);
        } else {
            borderStageIndex = stages.size();
            borderPaused = true;
            if (cfg.deathmatch().enabled()) {
                waitingForDeathmatch = true;
                phaseRemainingSeconds = cfg.deathmatch().delayAfterBorderSeconds();
                showMatchTitle("<dark_red><bold>DEATHMATCH SOON</bold></dark_red>", "<gray>Starting in</gray> <yellow>" + phaseRemainingSeconds + "s</yellow>");
            }
        }
    }

    private void enterDeathmatch(PluginConfig cfg) {
        setPhase(MatchPhase.DEATHMATCH);
        waitingForDeathmatch = false;
        borderPaused = false;
        deathmatchElapsedSeconds = 0L;
        deathmatchGlowApplied = false;
        PluginConfig.Deathmatch dm = cfg.deathmatch();

        List<UUID> survivors = new ArrayList<>(alive);
        List<List<UUID>> groups = teamManager.buildMatchGroups(survivors, cfg.queue().teamSize());
        boolean useCustom = deathmatchArena.isCustomArenaConfigured(cfg);
        deathmatchUsedCustomArena = useCustom;

        deathmatchFreezeSeconds = dm.freezeSeconds();
        boolean startShrinkNow = deathmatchFreezeSeconds <= 0 && dm.shrinkDurationSeconds() > 0;
        borderStartDiameter = dm.initialDiameter();
        borderTargetDiameter = dm.shrinkDurationSeconds() > 0 ? dm.finalDiameter() : dm.initialDiameter();
        displayedBorderDiameter = dm.initialDiameter();
        borderPaused = !startShrinkNow;
        borderLerpStartMillis = System.currentTimeMillis();
        borderLerpDurationMillis = startShrinkNow ? dm.shrinkDurationSeconds() * 1000L : 0L;
        phaseRemainingSeconds = dm.shrinkDurationSeconds();
        scatterImmunityUntilMillis = System.currentTimeMillis() + (deathmatchFreezeSeconds * 1000L) + 1_500L;

        if (useCustom) {
            Location center = deathmatchArena.getArenaCenter(cfg);
            deathmatchArena.clearTracking();
            deathmatchArena.configureBorderForDeathmatch(center, cfg, startShrinkNow, activeMatchNaturalRegen);

            List<Location> spawns = DeathmatchArena.scatterSpawns(
                center, Math.max(1, groups.size()), dm.spawnRadius(), dm.minSpawnDistance(), random
            );
            for (int i = 0; i < groups.size(); i++) {
                List<UUID> group = groups.get(i);
                deathmatchArena.resolveArenaSpawn(spawns.get(i), center, dm.spawnRadius()).thenAccept(safe -> {
                    for (UUID memberId : group) {
                        Player p = Bukkit.getPlayer(memberId);
                        if (p != null && p.isOnline()) {
                            safeTeleport(p, safe, true);
                        }
                    }
                });
            }
            Location specLoc = center.clone().add(0.0, 12.0, 0.0);
            for (UUID specId : spectators) {
                Player s = Bukkit.getPlayer(specId);
                if (s != null && s.isOnline()) {
                    safeTeleport(s, specLoc, false);
                }
            }
        } else if (matchWorlds != null) {
            World overworld = matchWorlds.overworld();
            WorldBorder border = overworld.getWorldBorder();
            border.setCenter(0.0, 0.0);
            border.setSize(dm.initialDiameter());
            if (startShrinkNow) {
                border.changeSize(dm.finalDiameter(), dm.shrinkDurationSeconds() * 20L);
            }

            Location origin = new Location(overworld, 0.5, 64.0, 0.5);
            List<Location> spawns = DeathmatchArena.scatterSpawns(
                origin, Math.max(1, groups.size()), dm.spawnRadius(), dm.minSpawnDistance(), random
            );
            for (int i = 0; i < groups.size(); i++) {
                List<UUID> group = groups.get(i);
                Location target = spawns.get(i);
                worldManager.resolveSafeSurface(overworld, target.getBlockX(), target.getBlockZ())
                    .thenAccept(safe -> {
                        safe.setYaw(target.getYaw());
                        for (UUID memberId : group) {
                            Player p = Bukkit.getPlayer(memberId);
                            if (p != null && p.isOnline()) {
                                safeTeleport(p, safe, true);
                            }
                        }
                    });
            }
            worldManager.resolveSafeSurface(overworld, 0, 0).thenAccept(safe -> {
                Location specLoc = safe.clone().add(0.0, 12.0, 0.0);
                for (UUID specId : spectators) {
                    Player s = Bukkit.getPlayer(specId);
                    if (s != null && s.isOnline()) {
                        safeTeleport(s, specLoc, false);
                    }
                }
            });
        }

        if (deathmatchFreezeSeconds <= 0) {
            announceDeathmatchFight(dm);
        } else {
            showMatchTitle("<dark_red><bold>DEATHMATCH</bold></dark_red>", "<yellow>Fight in " + deathmatchFreezeSeconds + "s...</yellow>");
            plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.COUNTDOWN, 0.9f);
        }
    }

    private void announceDeathmatchFight(PluginConfig.Deathmatch dm) {
        broadcastMatch("match.deathmatch-started", Map.of(
            "radius", String.valueOf((int) Math.round(dm.finalDiameter() / 2.0))
        ));
        showMatchTitle("<dark_red><bold>FIGHT!</bold></dark_red>", "<gray>Border shrinking to</gray> <red>±" + Math.round(dm.finalDiameter() / 2.0) + "</red>");
        plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.DEATHMATCH);
    }

    private void tickDeathmatch() {
        PluginConfig cfg = plugin.pluginConfig();
        PluginConfig.Deathmatch dm = cfg.deathmatch();

        if (deathmatchFreezeSeconds > 0) {
            deathmatchFreezeSeconds--;
            if (deathmatchFreezeSeconds > 0) {
                showMatchTitle("<dark_red><bold>DEATHMATCH</bold></dark_red>", "<yellow>Fight in " + deathmatchFreezeSeconds + "s...</yellow>");
                float pitch = 0.85f + ((6 - Math.min(5, deathmatchFreezeSeconds)) * 0.12f);
                plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.COUNTDOWN, pitch);
                return;
            }
            // Freeze finished: unlock PvP and begin smooth arena border shrink
            if (dm.shrinkDurationSeconds() > 0) {
                borderPaused = false;
                borderLerpStartMillis = System.currentTimeMillis();
                borderLerpDurationMillis = dm.shrinkDurationSeconds() * 1000L;
                if (deathmatchUsedCustomArena) {
                    deathmatchArena.startBorderShrink(deathmatchArena.getArenaCenter(cfg), cfg);
                } else if (matchWorlds != null) {
                    matchWorlds.overworld().getWorldBorder().changeSize(dm.finalDiameter(), dm.shrinkDurationSeconds() * 20L);
                }
            }
            announceDeathmatchFight(dm);
            return;
        }

        deathmatchElapsedSeconds++;
        if (deathmatchUsedCustomArena && deathmatchElapsedSeconds % 5 == 0) {
            deathmatchArena.flushRecoveryAsync(cfg);
        }
        PluginConfig.SupplyCrates crates = cfg.supplyCrates();
        if (!deathmatchCrateSpawned && crates.enabled() && crates.deathmatchEnabled()
            && deathmatchElapsedSeconds >= crates.deathmatchDelaySeconds()) {
            deathmatchCrateSpawned = true;
            spawnDeathmatchCrate(cfg);
        }
        if (phaseRemainingSeconds > 0) {
            phaseRemainingSeconds--;
        } else {
            displayedBorderDiameter = borderTargetDiameter;
            borderPaused = true;
            if (dm.glowAtFinalBorder() && !deathmatchGlowApplied) {
                deathmatchGlowApplied = true;
                applyDeathmatchGlow();
                broadcastMatch("match.deathmatch-glowing", Map.of());
            }
        }
    }

    private void applyDeathmatchGlow() {
        PotionEffect glow = new PotionEffect(PotionEffectType.GLOWING, 20 * 600, 0, false, false, false);
        for (UUID id : alive) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                p.getScheduler().run(plugin, task -> p.addPotionEffect(glow), null);
            }
        }
    }

    private void spawnOverworldCrates(PluginConfig cfg) {
        MatchWorldManager.MatchWorlds worlds = this.matchWorlds;
        if (worlds == null) {
            return;
        }
        World overworld = worlds.overworld();
        PluginConfig.SupplyCrates crateCfg = cfg.supplyCrates();
        double scatterDiameter = Math.max(120.0, currentBorderDiameter() * 0.72);
        List<ScatterPlanner.Point2D> points = ScatterPlanner.generatePoints(
            crateCfg.overworldCount(),
            scatterDiameter,
            24,
            crateCfg.minDistance(),
            random
        );
        for (ScatterPlanner.Point2D pt : points) {
            supplyCrates.spawnCrateAt(overworld, pt.x(), pt.z(), false, 64).thenAccept(loc -> {
                if (loc == null || phase != MatchPhase.MEETUP) {
                    return;
                }
                broadcastMatch("match.crate-spawned", Map.of(
                    "x", String.valueOf(loc.getBlockX()),
                    "y", String.valueOf(loc.getBlockY()),
                    "z", String.valueOf(loc.getBlockZ())
                ));
                plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.CRATE_SPAWN);
            });
        }
    }

    private void spawnDeathmatchCrate(PluginConfig cfg) {
        Location center = activeBorderCenter();
        if (center == null || center.getWorld() == null) {
            return;
        }
        int offsetX = random.nextInt(9) - 4;
        int offsetZ = random.nextInt(9) - 4;
        supplyCrates.spawnCrateAt(
            center.getWorld(),
            center.getBlockX() + offsetX,
            center.getBlockZ() + offsetZ,
            deathmatchUsedCustomArena,
            center.getBlockY()
        ).thenAccept(loc -> {
            if (loc == null || phase != MatchPhase.DEATHMATCH) {
                return;
            }
            broadcastMatch("match.crate-deathmatch", Map.of(
                "x", String.valueOf(loc.getBlockX()),
                "y", String.valueOf(loc.getBlockY()),
                "z", String.valueOf(loc.getBlockZ())
            ));
            plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.CRATE_SPAWN);
        });
    }

    private void evacuateNether() {
        MatchWorldManager.MatchWorlds worlds = this.matchWorlds;
        if (worlds == null || worlds.nether() == null) {
            return;
        }
        World nether = worlds.nether();
        World overworld = worlds.overworld();
        double safeDiameter = Math.max(100.0, currentBorderDiameter() * 0.6);
        java.util.concurrent.atomic.AtomicBoolean evacuated = new java.util.concurrent.atomic.AtomicBoolean(false);

        for (Player player : Bukkit.getOnlinePlayers()) {
            player.getScheduler().run(plugin, task -> {
                if (!player.getWorld().getUID().equals(nether.getUID())) {
                    return;
                }
                if (evacuated.compareAndSet(false, true)) {
                    broadcastMatch("match.nether-evacuated", Map.of());
                }
                ScatterPlanner.Point2D point = ScatterPlanner.generatePoints(1, safeDiameter, 20, 16, random).getFirst();
                int half = Math.max(16, (int) Math.floor(safeDiameter / 2.0) - 20);
                worldManager.resolveSafeLandSurface(overworld, point.x(), point.z(), half, plugin.pluginConfig().worlds().rejectedCenterBiomes())
                    .thenAccept(safe -> safeTeleport(player, safe, true));
            }, null);
        }
    }

    public void recordCombatTag(UUID victimId, UUID attackerId, String attackerName) {
        int seconds = plugin.pluginConfig().match().combatTagSeconds();
        if (seconds <= 0 || victimId.equals(attackerId)) {
            return;
        }
        combatTags.put(victimId, new CombatTag(attackerId, attackerName, System.currentTimeMillis() + (seconds * 1000L)));
    }

    public boolean joinAsSpectator(Player player) {
        PluginConfig cfg = plugin.pluginConfig();
        MatchWorldManager.MatchWorlds worlds = this.matchWorlds;
        if (!cfg.rules().allowSpectators() || worlds == null || !phase.isActiveMatch() || phase == MatchPhase.SCATTERING) {
            plugin.messages().send(player, "match.spectating-unavailable");
            return false;
        }
        UUID id = player.getUniqueId();
        if (alive.contains(id) || spectators.contains(id)) {
            return false;
        }
        boolean wasQueued = queue.remove(id);
        queueJoinedAt.remove(id);
        if (wasQueued) {
            clearQueuedLobbyItems(player);
            broadcastLobbyRaw("queue.broadcast-left", Map.of(
                "player", player.getName(),
                "count", String.valueOf(queue.size()),
                "max", String.valueOf(plugin.pluginConfig().queue().maxPlayers())
            ));
            evaluateCountdown();
        }
        if (isCustomDeathmatchActive()) {
            Location center = deathmatchArena.getArenaCenter(cfg);
            if (center != null) {
                player.teleportAsync(center.clone().add(0, 10, 0)).thenAccept(ok -> {
                    if (Boolean.TRUE.equals(ok)) {
                        makeSpectator(player);
                        plugin.messages().send(player, "match.spectating-joined");
                    }
                });
                return true;
            }
        }
        worldManager.resolveSafeSurface(worlds.overworld(), 0, 0).thenAccept(loc ->
            player.teleportAsync(loc.clone().add(0, 12, 0)).thenAccept(ok -> {
                if (Boolean.TRUE.equals(ok)) {
                    makeSpectator(player);
                    plugin.messages().send(player, "match.spectating-joined");
                }
            })
        );
        return true;
    }

    public Location deathLocationOf(UUID uuid) {
        return deathLocations.get(uuid);
    }

    public Location consumeDeathLocation(UUID uuid) {
        return deathLocations.remove(uuid);
    }

    public boolean consumePendingLobbyReturn(UUID uuid) {
        return pendingLobbyReturn.remove(uuid);
    }

    public void handleDeath(Player victim, Player directKiller) {
        UUID victimId = victim.getUniqueId();
        if (!alive.remove(victimId)) {
            return;
        }
        eliminatedThisMatch.add(victimId);
        displayedHealth.remove(victimId);
        playerCoords.remove(victimId);
        deathLocations.put(victimId, victim.getLocation().clone());
        notifyTeammatesDeathCoords(victimId, victim.getName(), victim.getLocation());
        combatLogger.markReconnected(victimId);
        CombatTag tag = combatTags.remove(victimId);
        PluginConfig cfg = plugin.pluginConfig();

        UUID killerId = null;
        String killerName = null;
        if (directKiller != null && !directKiller.getUniqueId().equals(victimId)) {
            killerId = directKiller.getUniqueId();
            killerName = directKiller.getName();
        } else if (tag != null && System.currentTimeMillis() <= tag.expiresAtMillis() && !tag.attackerId().equals(victimId)) {
            killerId = tag.attackerId();
            killerName = tag.attackerName();
        }

        if (killerId != null) {
            matchKills.merge(killerId, 1, Integer::sum);
            applyKillElo(killerId, killerName, victimId, victim.getName(), cfg);

            Player killerOnline = Bukkit.getPlayer(killerId);
            if (killerOnline != null) {
                plugin.sounds().play(killerOnline, SoundEffects.Cue.KILL);
            }
            plugin.sounds().play(victim, SoundEffects.Cue.ELIMINATION);
            broadcastMatch("match.eliminated-by", Map.of(
                "victim", victim.getName(),
                "killer", killerName,
                "alive", String.valueOf(alive.size())
            ));
        } else {
            PlayerStats victimStats = statsStore.getCached(victimId, victim.getName());
            int newElo = Math.max(cfg.elo().minElo(), victimStats.elo() - (cfg.elo().kFactor() / 4));
            statsStore.update(victimStats.withDeath(newElo));
            statsStore.flush(victimId);
            plugin.sounds().play(victim, SoundEffects.Cue.ELIMINATION);
            broadcastMatch("match.eliminated", Map.of(
                "victim", victim.getName(),
                "alive", String.valueOf(alive.size())
            ));
        }

        if (cfg.rules().allowSpectators()) {
            makeSpectator(victim);
        } else {
            pendingLobbyReturn.add(victimId);
            if (!victim.isDead()) {
                sendToLobby(victim);
            }
        }
        fireEvent(new UhcPlayerEliminateEvent(victimId, victim.getName(), killerId, killerName, alive.size()));
        announceTeamEliminationIfWiped(victimId);
        scheduleWinConditionCheck();
    }

    public void handleDisconnect(Player player) {
        UUID id = player.getUniqueId();
        queueCooldowns.remove(id);
        pendingLobbyReturn.remove(id);
        spectators.remove(id);
        boolean wasQueued = queue.remove(id);
        queueJoinedAt.remove(id);
        if (wasQueued) {
            clearQueuedLobbyItems(player);
            broadcastLobbyRaw("queue.broadcast-left", Map.of(
                "player", player.getName(),
                "count", String.valueOf(queue.size()),
                "max", String.valueOf(plugin.pluginConfig().queue().maxPlayers())
            ));
            evaluateCountdown();
        }
        if (!alive.contains(id) || !phase.isActiveMatch()) {
            return;
        }
        PluginConfig cfg = plugin.pluginConfig();
        long now = System.currentTimeMillis();
        CombatTag tag = combatTags.get(id);
        boolean combatTagged = tag != null && now <= tag.expiresAtMillis() && !tag.attackerId().equals(id);

        // Combat-logging or disconnecting during Deathmatch causes instant elimination with full drops
        if (combatTagged || phase == MatchPhase.DEATHMATCH) {
            eliminateCombatLogger(player, combatTagged ? tag : null, cfg);
            return;
        }

        int grace = cfg.match().reconnectGraceSeconds();
        long remainingSeconds = grace > 0 ? combatLogger.markDisconnected(id, player.getName(), grace, now) : 0L;
        if (remainingSeconds <= 0L) {
            eliminateCombatLogger(player, null, cfg);
            return;
        }
        broadcastMatch("match.disconnect-grace", Map.of(
            "player", player.getName(),
            "seconds", String.valueOf(remainingSeconds)
        ));
    }

    private void eliminateCombatLogger(Player player, CombatTag activeTag, PluginConfig cfg) {
        UUID id = player.getUniqueId();
        if (!alive.remove(id)) {
            return;
        }
        eliminatedThisMatch.add(id);
        displayedHealth.remove(id);
        playerCoords.remove(id);
        combatLogger.markReconnected(id);
        combatTags.remove(id);

        // PlayerQuitEvent runs on the player's owning region thread: drop loot + clear inventory before save
        if (isMatchWorld(player.getWorld())) {
            Location dropLoc = player.getLocation();
            notifyTeammatesDeathCoords(id, player.getName(), dropLoc);
            World world = dropLoc.getWorld();
            for (ItemStack item : player.getInventory().getContents()) {
                if (item != null && !item.getType().isAir()) {
                    world.dropItemNaturally(dropLoc, item.clone());
                }
            }
            if (cfg.rules().goldenHead().enabled()) {
                ItemStack headDrop;
                if (cfg.rules().goldenHead().dropDirectly()) {
                    headDrop = plugin.goldenHeadRecipe().createGoldenHead(cfg.rules().goldenHead(), plugin.messages());
                } else {
                    headDrop = new ItemStack(Material.PLAYER_HEAD);
                    if (headDrop.getItemMeta() instanceof SkullMeta meta) {
                        meta.setOwningPlayer(player);
                        headDrop.setItemMeta(meta);
                    }
                }
                world.dropItemNaturally(dropLoc, headDrop);
            }
            if (cfg.lobby().deathLightning()) {
                world.strikeLightningEffect(dropLoc);
            }
            player.getInventory().clear();
        }

        if (activeTag != null) {
            matchKills.merge(activeTag.attackerId(), 1, Integer::sum);
            applyKillElo(activeTag.attackerId(), activeTag.attackerName(), id, player.getName(), cfg);
            Player killerOnline = Bukkit.getPlayer(activeTag.attackerId());
            if (killerOnline != null) {
                plugin.sounds().play(killerOnline, SoundEffects.Cue.KILL);
            }
            broadcastMatch("match.combat-logged", Map.of(
                "victim", player.getName(),
                "killer", activeTag.attackerName(),
                "alive", String.valueOf(alive.size())
            ));
        } else {
            PlayerStats stats = statsStore.getCached(id, player.getName());
            int newElo = Math.max(cfg.elo().minElo(), stats.elo() - (cfg.elo().kFactor() / 2));
            statsStore.update(stats.withDeath(newElo));
            statsStore.evict(id);
            broadcastMatch("match.eliminated", Map.of(
                "victim", player.getName(),
                "alive", String.valueOf(alive.size())
            ));
        }
        fireEvent(new UhcPlayerEliminateEvent(
            id, player.getName(),
            activeTag != null ? activeTag.attackerId() : null,
            activeTag != null ? activeTag.attackerName() : null,
            alive.size()
        ));
        announceTeamEliminationIfWiped(id);
        scheduleWinConditionCheck();
    }

    public void handleReconnect(Player player) {
        UUID id = player.getUniqueId();
        PluginConfig cfg = plugin.pluginConfig();
        if (combatLogger.markReconnected(id) && alive.contains(id) && phase.isActiveMatch()) {
            broadcastMatch("match.reconnected", Map.of("player", player.getName()));
            teamManager.bumpBadgeVersion();
            reconcileReconnectedParticipant(player, cfg);
            return;
        }
        if (phase.isActiveMatch() && phase != MatchPhase.SCATTERING
            && cfg.rules().allowSpectators() && cfg.rules().spectatorReconnect()
            && !alive.contains(id) && eliminatedThisMatch.contains(id)) {
            rejoinAsSpectator(player, cfg);
            return;
        }
        if (phase == MatchPhase.LOBBY || !alive.contains(id)) {
            player.getScheduler().runDelayed(plugin, task -> {
                if (!player.isOnline()) {
                    return;
                }
                if (player.getGameMode() == GameMode.CREATIVE && player.hasPermission("uhcroyale.admin")) {
                    return;
                }
                boolean outsideLobby = !worldManager.isLobbyWorld(player.getWorld(), cfg);
                if (outsideLobby) {
                    sendToLobby(player);
                } else if (cfg.lobby().teleportOnJoin()) {
                    Location spawn = worldManager.getLobbySpawn(cfg);
                    if (spawn != null && player.getLocation().distanceSquared(spawn) > 9.0) {
                        sendToLobby(player);
                    } else if (cfg.lobby().resetPlayerOnJoin()) {
                        resetPlayerForLobby(player);
                    }
                } else if (cfg.lobby().resetPlayerOnJoin()) {
                    resetPlayerForLobby(player);
                } else if (!queue.contains(id)) {
                    clearQueuedLobbyItems(player);
                }
            }, null, 5L);
        }
    }

    private void rejoinAsSpectator(Player player, PluginConfig cfg) {
        UUID id = player.getUniqueId();
        spectators.add(id);
        player.getScheduler().runDelayed(plugin, task -> {
            if (!phase.isActiveMatch() || alive.contains(id)) {
                return;
            }
            if (isMatchWorld(player.getWorld())) {
                makeSpectator(player);
                plugin.messages().send(player, "match.spectating-joined");
                return;
            }
            if (isCustomDeathmatchActive()) {
                Location center = deathmatchArena.getArenaCenter(cfg);
                if (center != null) {
                    teleportWithRetry(player, center.clone().add(0, 10, 0), false, 6).thenAccept(ok -> {
                        if (Boolean.TRUE.equals(ok)) {
                            makeSpectator(player);
                            plugin.messages().send(player, "match.spectating-joined");
                        }
                    });
                    return;
                }
            }
            MatchWorldManager.MatchWorlds worlds = this.matchWorlds;
            if (worlds != null) {
                worldManager.resolveSafeSurface(worlds.overworld(), 0, 0).thenAccept(loc ->
                    player.teleportAsync(loc.clone().add(0, 12, 0)).thenAccept(ok -> {
                        if (Boolean.TRUE.equals(ok)) {
                            makeSpectator(player);
                            plugin.messages().send(player, "match.spectating-joined");
                        }
                    })
                );
            }
        }, null, 1L);
    }

    /**
     * Prevents reconnect exploits (login invincibility frames, dodging Deathmatch teleport,
     * staying in evacuated Nether or Lobby, or logging back in outside a shrunk border).
     */
    private void reconcileReconnectedParticipant(Player player, PluginConfig cfg) {
        player.getScheduler().runDelayed(plugin, task -> {
            if (!alive.contains(player.getUniqueId()) || !phase.isActiveMatch()) {
                return;
            }
            // Strip vanilla 3-second login invulnerability so players cannot relog-spam for immunity
            player.setNoDamageTicks(0);

            if (player.getGameMode() == GameMode.ADVENTURE) {
                resetPlayerForMatch(player);
            } else {
                var maxHealthAttr = player.getAttribute(Attribute.MAX_HEALTH);
                if (maxHealthAttr != null && Math.abs(maxHealthAttr.getBaseValue() - activeMatchMaxHealth) > 0.01) {
                    maxHealthAttr.setBaseValue(activeMatchMaxHealth);
                }
            }

            if (phase == MatchPhase.DEATHMATCH) {
                if (deathmatchGlowApplied) {
                    player.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 20 * 600, 0, false, false, false));
                }
                if (deathmatchUsedCustomArena) {
                    Location center = deathmatchArena.getArenaCenter(cfg);
                    boolean needsTp = !deathmatchArena.isArenaWorld(player.getWorld(), cfg)
                        || !player.getWorld().getWorldBorder().isInside(player.getLocation());
                    if (needsTp && center != null) {
                        Location raw = DeathmatchArena.scatterSpawns(
                            center, 1, cfg.deathmatch().spawnRadius(), cfg.deathmatch().minSpawnDistance(), random
                        ).getFirst();
                        deathmatchArena.resolveArenaSpawn(raw, center, cfg.deathmatch().spawnRadius())
                            .thenAccept(safe -> safeTeleport(player, safe, true));
                    }
                    return;
                }
            }

            MatchWorldManager.MatchWorlds worlds = this.matchWorlds;
            if (worlds == null) {
                return;
            }
            World overworld = worlds.overworld();
            World currentWorld = player.getWorld();
            boolean inEvacuatedNether = worlds.nether() != null
                && currentWorld.getUID().equals(worlds.nether().getUID())
                && (phase == MatchPhase.MEETUP || phase == MatchPhase.DEATHMATCH)
                && cfg.worlds().evacuateNetherBeforeMeetup();
            boolean inWrongWorld = !isMatchWorld(currentWorld) || inEvacuatedNether;

            if (inWrongWorld) {
                double safeDiameter = Math.max(60.0, currentBorderDiameter() * 0.6);
                ScatterPlanner.Point2D pt = ScatterPlanner.generatePoints(1, safeDiameter, 16, 8, random).getFirst();
                int half = Math.max(16, (int) Math.floor(safeDiameter / 2.0) - 16);
                worldManager.resolveSafeLandSurface(overworld, pt.x(), pt.z(), half, cfg.worlds().rejectedCenterBiomes())
                    .thenAccept(safe -> safeTeleport(player, safe, true));
                return;
            }

            Location loc = player.getLocation();
            if (!currentWorld.getWorldBorder().isInside(loc)) {
                double safeRadius = Math.max(8.0, (currentWorld.getWorldBorder().getSize() / 2.0) - 8.0);
                Location center = currentWorld.getWorldBorder().getCenter();
                int clampedX = (int) Math.round(center.getX() + Math.max(-safeRadius, Math.min(safeRadius, loc.getX() - center.getX())));
                int clampedZ = (int) Math.round(center.getZ() + Math.max(-safeRadius, Math.min(safeRadius, loc.getZ() - center.getZ())));
                worldManager.resolveSafeSurface(currentWorld, clampedX, clampedZ)
                    .thenAccept(safe -> safeTeleport(player, safe, true));
            }
        }, null, 1L);
    }

    private void eliminateOffline(UUID uuid, String name) {
        if (!alive.remove(uuid)) {
            return;
        }
        eliminatedThisMatch.add(uuid);
        displayedHealth.remove(uuid);
        playerCoords.remove(uuid);
        PluginConfig cfg = plugin.pluginConfig();
        PlayerStats stats = statsStore.getCached(uuid, name);
        int newElo = Math.max(cfg.elo().minElo(), stats.elo() - (cfg.elo().kFactor() / 2));
        statsStore.update(stats.withDeath(newElo));
        statsStore.evict(uuid);
        broadcastMatch("match.eliminated", Map.of(
            "victim", name,
            "alive", String.valueOf(alive.size())
        ));
        fireEvent(new UhcPlayerEliminateEvent(uuid, name, null, null, alive.size()));
        announceTeamEliminationIfWiped(uuid);
        checkWinCondition();
    }

    private void notifyTeammatesDeathCoords(UUID victimId, String victimName, Location loc) {
        if (loc == null || plugin.pluginConfig().queue().teamSize() <= 1) {
            return;
        }
        teamManager.teamOf(victimId).ifPresent(team -> {
            Map<String, String> vars = Map.of(
                "victim", victimName,
                "x", String.valueOf(loc.getBlockX()),
                "y", String.valueOf(loc.getBlockY()),
                "z", String.valueOf(loc.getBlockZ())
            );
            for (UUID memberId : team.members()) {
                if (memberId.equals(victimId) || !alive.contains(memberId)) {
                    continue;
                }
                Player mate = Bukkit.getPlayer(memberId);
                if (mate != null && mate.isOnline()) {
                    plugin.messages().send(mate, "match.teammate-death-coords", vars);
                }
            }
        });
    }

    private void announceTeamEliminationIfWiped(UUID eliminatedPlayerId) {
        if (plugin.pluginConfig().queue().teamSize() <= 1) {
            return;
        }
        teamManager.teamOf(eliminatedPlayerId).ifPresent(team -> {
            for (UUID memberId : team.members()) {
                if (alive.contains(memberId)) {
                    return;
                }
            }
            broadcastMatch("match.team-eliminated", Map.of(
                "team", team.name(),
                "teams", String.valueOf(aliveTeamCount())
            ));
        });
    }

    private void applyKillElo(UUID killerId, String killerName, UUID victimId, String victimName, PluginConfig cfg) {
        PlayerStats killerStats = statsStore.getCached(killerId, killerName);
        PlayerStats victimStats = statsStore.getCached(victimId, victimName);
        EloCalculator.Result res = EloCalculator.onKill(
            killerStats.elo(), victimStats.elo(), cfg.elo().kFactor(), cfg.elo().minElo()
        );
        statsStore.update(killerStats.withKill(res.newKillerElo()));
        statsStore.update(victimStats.withDeath(res.newVictimElo()));
        statsStore.flush(killerId);
        statsStore.flush(victimId);
    }

    /**
     * Ensures win-condition checks and phase transitions into ENDED always execute on the
     * GlobalRegionScheduler, avoiding cross-thread phase races with region-thread deaths/quits.
     */
    private void scheduleWinConditionCheck() {
        if (!plugin.isEnabled()) {
            return;
        }
        Bukkit.getGlobalRegionScheduler().run(plugin, task -> checkWinCondition());
    }

    private void checkWinCondition() {
        if (!phase.isActiveMatch() || phase == MatchPhase.SCATTERING) {
            return;
        }
        PluginConfig cfg = plugin.pluginConfig();
        if (alive.isEmpty()) {
            broadcastMatch("match.draw", Map.of());
            recordCompletedMatch(cfg, "Draw", "Draw", 0, List.of());
            enterEndedPhase(cfg);
            return;
        }

        if (cfg.queue().teamSize() <= 1) {
            if (alive.size() == 1 && !soloTestMatch) {
                UUID winnerId = alive.iterator().next();
                String winnerName = participantNames.getOrDefault(winnerId, "Winner");
                int winnerKills = killsOf(winnerId);
                awardWin(winnerId, winnerName, cfg);
                broadcastMatch("match.winner-solo", Map.of(
                    "winner", winnerName,
                    "kills", String.valueOf(winnerKills)
                ));
                showMatchTitle("<gold><bold>VICTORY</bold></gold>", "<white>" + winnerName + "</white> <gray>won the UHC</gray>");
                plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.VICTORY);
                List<DiscordWebhook.WinnerMember> members = List.of(
                    new DiscordWebhook.WinnerMember(winnerName, winnerKills, true)
                );
                recordCompletedMatch(cfg, winnerName, winnerName, winnerKills, members);
                enterEndedPhase(cfg);
            }
            return;
        }

        Set<TeamManager.UhcTeam> remainingTeams = new HashSet<>();
        for (UUID id : alive) {
            teamManager.teamOf(id).ifPresent(remainingTeams::add);
        }
        refreshAliveTeamCount();
        healthVersion.incrementAndGet();
        if (cachedAliveTeams <= 1 && !soloTestMatch) {
            TeamManager.UhcTeam winningTeam = remainingTeams.isEmpty() ? null : remainingTeams.iterator().next();
            UUID anyAlive = alive.iterator().next();
            String badgeLabel = teamManager.badgeOf(anyAlive)
                .map(b -> "Team #" + b.number())
                .orElse(winningTeam != null ? winningTeam.name() : "Survivors");
            String teamLabel = (winningTeam != null && !winningTeam.name().matches("Team\\d+x*"))
                ? winningTeam.name() + " (" + badgeLabel + ")"
                : badgeLabel;

            Set<UUID> rosterIds = new java.util.LinkedHashSet<>(alive);
            if (winningTeam != null) {
                for (UUID memberId : winningTeam.members()) {
                    if (participantNames.containsKey(memberId)) {
                        rosterIds.add(memberId);
                    }
                }
            }

            List<DiscordWebhook.WinnerMember> members = new ArrayList<>(rosterIds.size());
            int teamKills = 0;
            for (UUID memberId : rosterIds) {
                String memberName = participantNames.getOrDefault(memberId, "Winner");
                int k = killsOf(memberId);
                boolean survived = alive.contains(memberId);
                teamKills += k;
                members.add(new DiscordWebhook.WinnerMember(memberName, k, survived));
                awardWin(memberId, memberName, cfg);
            }
            members.sort((a, b) -> {
                int cmp = Integer.compare(b.kills(), a.kills());
                if (cmp != 0) return cmp;
                return Boolean.compare(b.alive(), a.alive());
            });

            StringBuilder historyWinner = new StringBuilder(badgeLabel).append(": ");
            for (int i = 0; i < members.size(); i++) {
                DiscordWebhook.WinnerMember m = members.get(i);
                if (i > 0) {
                    historyWinner.append(", ");
                }
                historyWinner.append(m.name()).append(" (").append(m.kills()).append(')');
            }

            broadcastMatch("match.winner-team", Map.of("team", historyWinner.toString()));
            showMatchTitle("<gold><bold>VICTORY</bold></gold>", "<white>" + teamLabel + "</white> <gray>won the UHC</gray>");
            plugin.sounds().playTo(matchAudience(), SoundEffects.Cue.VICTORY);
            recordCompletedMatch(cfg, historyWinner.toString(), teamLabel, teamKills, members);
            enterEndedPhase(cfg);
        }
    }

    private void recordCompletedMatch(
        PluginConfig cfg,
        String historyWinner,
        String webhookWinnerLabel,
        int winnerKills,
        List<DiscordWebhook.WinnerMember> winningMembers
    ) {
        if (soloTestMatch) {
            return;
        }
        long now = System.currentTimeMillis();
        long duration = matchStartedAtMillis > 0L ? Math.max(0L, (now - matchStartedAtMillis) / 1000L) : 0L;
        String mode = cfg.queue().teamSize() <= 1 ? "Solo" : "To" + cfg.queue().teamSize();
        statsStore.recordMatch(new StatsStore.MatchRecord(
            0L, now, mode, historyWinner, winnerKills, initialParticipantCount, duration
        )).thenCompose(v -> statsStore.refreshLeaderboards()).thenRun(() -> {
            if (plugin.gistStatsSync() != null) {
                plugin.gistStatsSync().pushNow();
            }
        });
        List<DiscordWebhook.TopKiller> topKillers = matchKills.entrySet().stream()
            .filter(e -> e.getValue() > 0)
            .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
            .limit(3)
            .map(e -> new DiscordWebhook.TopKiller(participantNames.getOrDefault(e.getKey(), "Player"), e.getValue()))
            .toList();
        discordWebhook.announceMatchEnd(
            cfg.discord(), mode, webhookWinnerLabel, winnerKills, initialParticipantCount, duration, winningMembers, topKillers
        );
        broadcastMatchSummary(historyWinner, duration, topKillers);
        fireEvent(new UhcMatchEndEvent(mode, historyWinner, winnerKills, initialParticipantCount, duration));
    }

    private void broadcastMatchSummary(String winnerDisplay, long durationSeconds, List<DiscordWebhook.TopKiller> topKillers) {
        Messages msg = plugin.messages();
        var header = msg.parse("<dark_red><bold>UHC ROYALE</bold></dark_red> <dark_gray>│</dark_gray> <gray>Match Summary</gray>");
        var line1 = msg.parse(
            "<gray>Winner:</gray> <gold><bold>" + winnerDisplay + "</bold></gold>"
                + " <dark_gray>│</dark_gray> <gray>Duration:</gray> <white>" + PluginConfig.formatDuration(durationSeconds) + "</white>"
        );
        net.kyori.adventure.text.Component line2 = null;
        if (topKillers != null && !topKillers.isEmpty()) {
            StringBuilder sb = new StringBuilder("<gray>Top Killers:</gray> ");
            for (int i = 0; i < topKillers.size(); i++) {
                DiscordWebhook.TopKiller tk = topKillers.get(i);
                if (i > 0) {
                    sb.append(" <dark_gray>·</dark_gray> ");
                }
                sb.append("<white>").append(i + 1).append(". ").append(tk.name())
                    .append("</white> <dark_gray>(</dark_gray><gold>").append(tk.kills()).append("</gold><dark_gray>)</dark_gray>");
            }
            line2 = msg.parse(sb.toString());
        }
        for (UUID id : matchAudience()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                p.sendMessage(header);
                p.sendMessage(line1);
                if (line2 != null) {
                    p.sendMessage(line2);
                }
            }
        }
    }

    private void setPhase(MatchPhase next) {
        MatchPhase prev = this.phase;
        if (prev == next) {
            return;
        }
        this.phase = next;
        fireEvent(new UhcPhaseChangeEvent(prev, next));
    }

    private void fireEvent(org.bukkit.event.Event event) {
        if (plugin.isEnabled()) {
            Bukkit.getPluginManager().callEvent(event);
        }
    }

    private void awardWin(UUID uuid, String name, PluginConfig cfg) {
        PlayerStats current = statsStore.getCached(uuid, name);
        int newElo = EloCalculator.onWin(current.elo(), cfg.elo().winBonus());
        statsStore.update(current.withWin(newElo));
        statsStore.flush(uuid);
    }

    private void enterEndedPhase(PluginConfig cfg) {
        setPhase(MatchPhase.ENDED);
        phaseRemainingSeconds = cfg.match().endDelaySeconds();
    }

    private void tickEnded() {
        if (phaseRemainingSeconds > 0) {
            phaseRemainingSeconds--;
            return;
        }
        endMatchCleanupNow();
    }

    private void endMatchCleanupNow() {
        if (!cleaningUp.compareAndSet(false, true)) {
            return;
        }
        preparationToken.incrementAndGet();
        boolean restoreCustomArena = this.deathmatchUsedCustomArena;
        MatchWorldManager.MatchWorlds oldWorlds = this.matchWorlds;
        Set<UUID> matchPlayers = matchAudience();
        this.matchWorlds = null;
        clearMatchState();
        if (oldWorlds == null) {
            worldManager.cancelStandbyIfDisabled(plugin.pluginConfig());
        }

        List<CompletableFuture<Boolean>> teleports = new ArrayList<>();
        if (oldWorlds != null || restoreCustomArena || !matchPlayers.isEmpty()) {
            PluginConfig cfgSnapshot = plugin.pluginConfig();
            for (Player player : Bukkit.getOnlinePlayers()) {
                CompletableFuture<Boolean> moveFuture = new CompletableFuture<>();
                teleports.add(moveFuture);
                UUID pid = player.getUniqueId();
                boolean wasInMatch = matchPlayers.contains(pid);
                var scheduled = player.getScheduler().run(plugin, task -> {
                    World w = player.getWorld();
                    boolean inOld = wasInMatch
                        || (oldWorlds != null && isWorldOf(w, oldWorlds))
                        || (restoreCustomArena && deathmatchArena.isArenaWorld(w, cfgSnapshot));
                    if (inOld) {
                        if (player.isDead()) {
                            pendingLobbyReturn.add(pid);
                            moveFuture.complete(true);
                        } else {
                            sendToLobby(player).whenComplete((ok, err) -> moveFuture.complete(Boolean.TRUE.equals(ok)));
                        }
                    } else {
                        moveFuture.complete(true);
                    }
                }, () -> moveFuture.complete(true));
                if (scheduled == null) {
                    moveFuture.complete(true);
                }
            }
        }

        CompletableFuture.allOf(teleports.toArray(CompletableFuture[]::new)).whenComplete((ignored, err) -> {
            if (restoreCustomArena) {
                deathmatchArena.restoreArena(plugin.pluginConfig());
            }
            Runnable finish = () -> Bukkit.getGlobalRegionScheduler().run(plugin, t -> {
                setPhase(MatchPhase.LOBBY);
                cleaningUp.set(false);
                scenarioManager.resetToDefaults(plugin.pluginConfig());
                displayedBorderDiameter = plugin.pluginConfig().border().initialDiameter();
                statsStore.refreshLeaderboards();
                // Allow GC/off-heap buffers from the unloaded world to settle before pre-warming next slot
                Bukkit.getGlobalRegionScheduler().runDelayed(
                    plugin,
                    warmTask -> {
                        if (phase == MatchPhase.LOBBY && matchWorlds == null) {
                            worldManager.prewarmStandby(plugin.pluginConfig());
                        }
                    },
                    200L
                );
                evaluateCountdown();
            });
            if (oldWorlds != null) {
                worldManager.unloadAndDelete(oldWorlds).whenComplete((u, uErr) -> finish.run());
            } else {
                finish.run();
            }
        });
    }

    private boolean isWorldOf(World world, MatchWorldManager.MatchWorlds worlds) {
        return world.getUID().equals(worlds.overworld().getUID())
            || (worlds.nether() != null && world.getUID().equals(worlds.nether().getUID()));
    }

    private void clearMatchState() {
        for (UUID id : alive) {
            if (Bukkit.getPlayer(id) == null) {
                statsStore.evict(id);
            }
        }
        alive.clear();
        spectators.clear();
        eliminatedThisMatch.clear();
        matchKills.clear();
        displayedHealth.clear();
        healthVersion.incrementAndGet();
        cachedAliveTeams = 0;
        playerCoords.clear();
        participantNames.clear();
        combatTags.clear();
        deathLocations.clear();
        combatLogger.clear();
        supplyCrates.clearAll();
        teamManager.clearAutoFilledTeams();
        plugin.staffManager().resetMatchCounters();
        lobbyCountdown = -1;
        countdownPaused = false;
        phaseRemainingSeconds = 0L;
        graceElapsedSeconds = 0L;
        meetupElapsedSeconds = 0L;
        deathmatchElapsedSeconds = 0L;
        deathmatchFreezeSeconds = 0;
        deathmatchGlowApplied = false;
        overworldCratesSpawned = false;
        deathmatchCrateSpawned = false;
        finalHealApplied = false;
        soloTestMatch = false;
        initialParticipantCount = 0;
        matchStartedAtMillis = 0L;
        scatterImmunityUntilMillis = 0L;
        borderStageIndex = 0;
        borderPaused = false;
        waitingForDeathmatch = false;
        deathmatchUsedCustomArena = false;
        borderLerpDurationMillis = 0L;
    }

    public CompletableFuture<Boolean> sendToLobby(Player player) {
        Location spawn = worldManager.getLobbySpawn(plugin.pluginConfig());
        if (spawn == null) {
            return CompletableFuture.completedFuture(false);
        }
        spectators.remove(player.getUniqueId());
        return teleportWithRetry(player, spawn, true, 6).thenApply(ok -> {
            if (Boolean.TRUE.equals(ok) && plugin.pluginConfig().lobby().resetPlayerOnJoin()) {
                resetPlayerForLobby(player);
            }
            return ok;
        });
    }

    public void resetPlayerForLobby(Player player) {
        player.getScheduler().run(plugin, task -> {
            if (player.getGameMode() == GameMode.CREATIVE && player.hasPermission("uhcroyale.admin")) {
                return;
            }
            if (!plugin.staffManager().isInStaffMode(player.getUniqueId())) {
                player.setGameMode(GameMode.ADVENTURE);
            }
            var maxHealthAttr = player.getAttribute(Attribute.MAX_HEALTH);
            if (maxHealthAttr != null && Math.abs(maxHealthAttr.getBaseValue() - 20.0) > 0.01) {
                maxHealthAttr.setBaseValue(20.0);
            }
            resetVitals(player);
            player.getInventory().clear();
        }, null);
    }

    public void safeTeleport(Player player, Location destination, boolean resetMotion) {
        teleportWithRetry(player, destination, resetMotion, 6);
    }

    /**
     * Canvas-safe async teleport that retries cleanly if another plugin (e.g. an auth plugin
     * on PlayerJoinEvent) currently has an in-flight region handoff on the player.
     */
    private CompletableFuture<Boolean> teleportWithRetry(
        Player player,
        Location destination,
        boolean resetMotion,
        int attemptsRemaining
    ) {
        if (player == null || destination == null || !plugin.isEnabled()) {
            return CompletableFuture.completedFuture(false);
        }
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        attemptTeleport(player, destination, resetMotion, attemptsRemaining, result);
        return result;
    }

    private void attemptTeleport(
        Player player,
        Location destination,
        boolean resetMotion,
        int attemptsRemaining,
        CompletableFuture<Boolean> out
    ) {
        if (!plugin.isEnabled() || !player.isOnline()) {
            out.complete(false);
            return;
        }
        player.getScheduler().run(plugin, task -> {
            if (!player.isOnline() || !plugin.isEnabled()) {
                out.complete(false);
                return;
            }
            if (player.isInsideVehicle()) {
                player.leaveVehicle();
            }
            if (resetMotion) {
                player.setFallDistance(0.0f);
                player.setVelocity(new org.bukkit.util.Vector(0.0, 0.0, 0.0));
            }
            try {
                player.teleportAsync(destination).whenComplete((ok, err) -> {
                    if (err != null) {
                        if (attemptsRemaining > 0 && isConcurrentHandoff(err)) {
                            scheduleTeleportRetry(player, destination, resetMotion, attemptsRemaining - 1, out);
                        } else {
                            out.complete(false);
                        }
                    } else {
                        out.complete(Boolean.TRUE.equals(ok));
                    }
                });
            } catch (IllegalStateException ex) {
                if (attemptsRemaining > 0 && isConcurrentHandoff(ex)) {
                    scheduleTeleportRetry(player, destination, resetMotion, attemptsRemaining - 1, out);
                } else {
                    out.complete(false);
                }
            }
        }, () -> out.complete(false));
    }

    private void scheduleTeleportRetry(
        Player player,
        Location destination,
        boolean resetMotion,
        int nextAttempts,
        CompletableFuture<Boolean> out
    ) {
        if (!plugin.isEnabled() || !player.isOnline()) {
            out.complete(false);
            return;
        }
        player.getScheduler().runDelayed(
            plugin,
            retry -> attemptTeleport(player, destination, resetMotion, nextAttempts, out),
            () -> out.complete(false),
            5L
        );
    }

    private static boolean isConcurrentHandoff(Throwable err) {
        for (Throwable cur = err; cur != null; cur = cur.getCause()) {
            String msg = cur.getMessage();
            if (msg != null && msg.contains("region handoff")) {
                return true;
            }
        }
        return false;
    }

    public boolean activeMatchHungerDrain() {
        return activeMatchHungerDrain;
    }

    public double activeMatchMaxHealth() {
        return activeMatchMaxHealth;
    }

    private void resetPlayerForMatch(Player player) {
        List<PluginConfig.StarterItem> starters = plugin.pluginConfig().match().starterItems();
        double targetMaxHealth = activeMatchMaxHealth;
        player.getScheduler().run(plugin, task -> {
            player.setGameMode(GameMode.SURVIVAL);
            var maxHealthAttr = player.getAttribute(Attribute.MAX_HEALTH);
            if (maxHealthAttr != null) {
                maxHealthAttr.setBaseValue(targetMaxHealth);
            }
            resetVitals(player);
            player.getInventory().clear();
            for (PluginConfig.StarterItem item : starters) {
                player.getInventory().addItem(new ItemStack(item.material(), item.amount()));
            }
        }, null);
    }

    private void makeSpectator(Player player) {
        spectators.add(player.getUniqueId());
        player.getScheduler().run(plugin, task -> {
            player.setGameMode(GameMode.SPECTATOR);
            if (!player.isDead()) {
                resetVitals(player);
                applySpectatorNightVision(player);
            }
        }, null);
    }

    public void applySpectatorNightVision(Player player) {
        player.addPotionEffect(new PotionEffect(
            PotionEffectType.NIGHT_VISION, PotionEffect.INFINITE_DURATION, 0, false, false, false
        ));
    }

    public String lobbyItemAction(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !stack.hasItemMeta()) {
            return null;
        }
        return stack.getItemMeta().getPersistentDataContainer().get(lobbyItemKey, PersistentDataType.STRING);
    }

    public boolean isLobbyItem(ItemStack stack) {
        return lobbyItemAction(stack) != null;
    }

    public void giveQueuedLobbyItems(Player player) {
        UUID id = player.getUniqueId();
        player.getScheduler().run(plugin, task -> {
            if (!player.isOnline() || !queue.contains(id) || phase != MatchPhase.LOBBY
                || plugin.staffManager().isInStaffMode(id)) {
                return;
            }
            stripLobbyItemsNow(player);
            PluginConfig cfg = plugin.pluginConfig();
            if (cfg.queue().teamSize() > 1) {
                Material bannerMat = teamManager.teamOf(id)
                    .map(TeamManager.UhcTeam::preferredSlot)
                    .filter(slot -> slot > 0)
                    .map(TeamManager::colorForSlot)
                    .map(TeamMenu::bannerForColor)
                    .orElse(Material.RED_BANNER);
                player.getInventory().setItem(0, buildLobbyItem(
                    bannerMat,
                    "<gold><bold>Team Selector</bold></gold> <dark_gray>(Right-Click)</dark_gray>",
                    List.of("<gray>Pick a banner or manage your party</gray>"),
                    LOBBY_ITEM_TEAM
                ));
            }
            player.getInventory().setItem(8, buildLobbyItem(
                Material.RED_BED,
                "<red><bold>Leave Queue</bold></red> <dark_gray>(Right-Click)</dark_gray>",
                List.of("<gray>Leave the UHC match queue</gray>"),
                LOBBY_ITEM_LEAVE
            ));
        }, null);
    }

    public void clearQueuedLobbyItems(Player player) {
        player.getScheduler().run(plugin, task -> {
            if (player.isOnline()) {
                stripLobbyItemsNow(player);
            }
        }, null);
    }

    public void refreshQueuedLobbyItems(Player player) {
        if (queue.contains(player.getUniqueId()) && phase == MatchPhase.LOBBY) {
            giveQueuedLobbyItems(player);
        }
    }

    public void refreshAllQueuedLobbyItems() {
        for (UUID id : queue) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()) {
                giveQueuedLobbyItems(p);
            }
        }
    }

    private void stripLobbyItemsNow(Player player) {
        var inv = player.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (isLobbyItem(inv.getItem(i))) {
                inv.setItem(i, null);
            }
        }
        ItemStack[] armor = inv.getArmorContents();
        boolean armorChanged = false;
        for (int i = 0; i < armor.length; i++) {
            if (isLobbyItem(armor[i])) {
                armor[i] = null;
                armorChanged = true;
            }
        }
        if (armorChanged) {
            inv.setArmorContents(armor);
        }
        if (isLobbyItem(inv.getItemInOffHand())) {
            inv.setItemInOffHand(null);
        }
        if (isLobbyItem(player.getItemOnCursor())) {
            player.setItemOnCursor(null);
        }
    }

    private ItemStack buildLobbyItem(Material mat, String title, List<String> loreLines, String actionId) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(plugin.messages().parse(title).decoration(TextDecoration.ITALIC, false));
            meta.lore(loreLines.stream()
                .map(l -> plugin.messages().parse(l).decoration(TextDecoration.ITALIC, false))
                .toList());
            meta.getPersistentDataContainer().set(lobbyItemKey, PersistentDataType.STRING, actionId);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private void showCountdownTitle(Collection<UUID> recipients, long seconds, String subtitleRaw) {
        if (!plugin.pluginConfig().lobby().titlesEnabled()) {
            return;
        }
        String color = seconds <= 1 ? "<red>" : (seconds <= 3 ? "<gold>" : "<yellow>");
        Title title = Title.title(
            plugin.messages().parse(color + "<bold>" + seconds + "</bold>"),
            plugin.messages().parse(subtitleRaw),
            Title.Times.times(Duration.ZERO, Duration.ofMillis(850), Duration.ofMillis(150))
        );
        for (UUID id : recipients) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                player.showTitle(title);
            }
        }
    }

    private void resetVitals(Player player) {
        var maxHealth = player.getAttribute(Attribute.MAX_HEALTH);
        if (maxHealth != null) {
            player.setHealth(maxHealth.getValue());
        }
        player.setFoodLevel(20);
        player.setSaturation(20.0f);
        player.setFireTicks(0);
        player.setFallDistance(0.0f);
        player.setVelocity(new org.bukkit.util.Vector(0.0, 0.0, 0.0));
        player.setLevel(0);
        player.setExp(0.0f);
        player.getActivePotionEffects().forEach(effect -> player.removePotionEffect(effect.getType()));
    }

    private void showMatchTitle(String titleRaw, String subtitleRaw) {
        if (!plugin.pluginConfig().lobby().titlesEnabled()) {
            return;
        }
        Title title = Title.title(
            plugin.messages().parse(titleRaw),
            plugin.messages().parse(subtitleRaw),
            Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(1600), Duration.ofMillis(400))
        );
        for (UUID id : matchAudience()) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                player.showTitle(title);
            }
        }
    }

    public int spectatorCount() {
        return spectators.size();
    }

    public Set<UUID> matchAudience() {
        Set<UUID> recipients = new HashSet<>(alive.size() + spectators.size());
        recipients.addAll(alive);
        recipients.addAll(spectators);
        return recipients;
    }

    public void broadcastQueue(String messageKey, Map<String, String> placeholders) {
        sendToAudience(queue, messageKey, placeholders);
    }

    public void broadcastMatch(String messageKey, Map<String, String> placeholders) {
        sendToAudience(matchAudience(), messageKey, placeholders);
    }

    private void broadcastLobbyRaw(String messageKey, Map<String, String> placeholders) {
        String raw = plugin.messages().raw(messageKey);
        if (raw == null || raw.isBlank()) {
            return;
        }
        var comp = plugin.messages().parse(raw, placeholders);
        PluginConfig cfg = plugin.pluginConfig();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (queue.contains(p.getUniqueId()) || worldManager.isLobbyWorld(p.getWorld(), cfg)) {
                p.sendMessage(comp);
            }
        }
    }

    private void sendToAudience(Set<UUID> recipients, String messageKey, Map<String, String> placeholders) {
        var component = plugin.messages().prefixed(messageKey, placeholders);
        for (UUID id : recipients) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                player.sendMessage(component);
            }
        }
        Bukkit.getConsoleSender().sendMessage(component);
    }
}
