package dev.uhcroyale.listener;

import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import com.destroystokyo.paper.event.player.PlayerStartSpectatingEntityEvent;
import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.command.StaffCommand;
import dev.uhcroyale.config.PluginConfig;
import dev.uhcroyale.match.GoldenHeadRecipe;
import dev.uhcroyale.match.MatchEngine;
import dev.uhcroyale.match.MatchPhase;
import dev.uhcroyale.match.TeamManager;
import dev.uhcroyale.staff.StaffManager;
import dev.uhcroyale.storage.StatsStore;
import dev.uhcroyale.ui.HostMenu;
import dev.uhcroyale.ui.MatchHudService;
import dev.uhcroyale.ui.ScoreboardService;
import dev.uhcroyale.ui.SoundEffects;
import dev.uhcroyale.ui.SpectatorMenu;
import dev.uhcroyale.ui.TeamMenu;
import dev.uhcroyale.world.DeathmatchArena;
import dev.uhcroyale.world.MatchWorldManager;
import dev.uhcroyale.world.SupplyCrateManager;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.AreaEffectCloudApplyEvent;
import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

public final class MatchListener implements Listener {

    private final Map<UUID, Long> recentRespawnGuard = new ConcurrentHashMap<>();
    private final Map<UUID, Location> pendingSpectateTarget = new ConcurrentHashMap<>();
    private final Map<UUID, Long> spectatorBorderWarnCooldown = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lobbyItemClickCooldown = new ConcurrentHashMap<>();

    private final UHCRoyale plugin;
    private final MatchEngine matchEngine;
    private final MatchWorldManager worldManager;
    private final DeathmatchArena deathmatchArena;
    private final SupplyCrateManager supplyCrates;
    private final TeamManager teamManager;
    private final GoldenHeadRecipe goldenHeadRecipe;
    private final StaffManager staffManager;
    private final StatsStore statsStore;
    private final ScoreboardService scoreboardService;
    private final MatchHudService matchHudService;
    private final SpectatorMenu spectatorMenu;
    private final HostMenu hostMenu;
    private final TeamMenu teamMenu;

    public MatchListener(
        UHCRoyale plugin,
        MatchEngine matchEngine,
        MatchWorldManager worldManager,
        DeathmatchArena deathmatchArena,
        SupplyCrateManager supplyCrates,
        TeamManager teamManager,
        GoldenHeadRecipe goldenHeadRecipe,
        StaffManager staffManager,
        StatsStore statsStore,
        ScoreboardService scoreboardService,
        MatchHudService matchHudService,
        SpectatorMenu spectatorMenu,
        HostMenu hostMenu,
        TeamMenu teamMenu
    ) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.worldManager = worldManager;
        this.deathmatchArena = deathmatchArena;
        this.supplyCrates = supplyCrates;
        this.teamManager = teamManager;
        this.goldenHeadRecipe = goldenHeadRecipe;
        this.staffManager = staffManager;
        this.statsStore = statsStore;
        this.scoreboardService = scoreboardService;
        this.matchHudService = matchHudService;
        this.spectatorMenu = spectatorMenu;
        this.hostMenu = hostMenu;
        this.teamMenu = teamMenu;
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        statsStore.load(player.getUniqueId(), player.getName());
        staffManager.applyVanishToViewer(player);
        matchEngine.handleReconnect(player);
        scoreboardService.attach(player);
        matchHudService.attach(player);
        matchHudService.bumpVisibilityEpoch();
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        scoreboardService.detach(id);
        matchHudService.detach(id);
        matchHudService.bumpVisibilityEpoch();
        staffManager.handleQuit(player);
        if (teamManager.handleQuit(id, matchEngine.phase() == MatchPhase.LOBBY)) {
            teamMenu.refreshAllOpen();
        }
        matchEngine.handleDisconnect(player);
        if (!matchEngine.isDisconnectedParticipant(id)) {
            statsStore.evict(id);
        }
        recentRespawnGuard.remove(id);
        pendingSpectateTarget.remove(id);
        spectatorBorderWarnCooldown.remove(id);
        lobbyItemClickCooldown.remove(id);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        if (!matchEngine.isMatchWorld(victim.getWorld())) {
            return;
        }
        event.deathMessage(null);
        recentRespawnGuard.put(victim.getUniqueId(), System.currentTimeMillis() + 4_000L);

        PluginConfig.GoldenHead headCfg = plugin.pluginConfig().rules().goldenHead();
        if (headCfg.enabled()) {
            ItemStack headDrop;
            if (headCfg.dropDirectly()) {
                headDrop = goldenHeadRecipe.createGoldenHead(headCfg, plugin.messages());
            } else {
                headDrop = new ItemStack(Material.PLAYER_HEAD);
                if (headDrop.getItemMeta() instanceof SkullMeta meta) {
                    meta.setOwningPlayer(victim);
                    headDrop.setItemMeta(meta);
                }
            }
            event.getDrops().add(headDrop);
        }

        if (plugin.pluginConfig().lobby().deathLightning()) {
            victim.getWorld().strikeLightningEffect(victim.getLocation());
        }

        matchEngine.handleDeath(victim, victim.getKiller());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        handleRespawn(event.getPlayer(), event::setRespawnLocation);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerPostRespawn(PlayerPostRespawnEvent event) {
        handlePostRespawn(event.getPlayer());
    }

    void handleRespawn(Player player, Consumer<Location> setRespawnLocation) {
        UUID id = player.getUniqueId();
        PluginConfig cfg = plugin.pluginConfig();
        Location deathLoc = matchEngine.deathLocationOf(id);
        boolean returnToLobby = matchEngine.consumePendingLobbyReturn(id);
        recentRespawnGuard.put(id, System.currentTimeMillis() + 4_000L);

        if (!returnToLobby && matchEngine.isSpectator(id)) {
            Location safeSpectate = resolveValidSpectatorRespawn(deathLoc, cfg);
            if (safeSpectate != null) {
                pendingSpectateTarget.put(id, safeSpectate);
                setRespawnLocation.accept(safeSpectate);
                return;
            }
        }

        boolean shouldSendLobby = returnToLobby
            || deathLoc != null
            || matchEngine.isMatchWorld(player.getWorld())
            || deathmatchArena.isArenaWorld(player.getWorld(), cfg)
            || worldManager.isLobbyWorld(player.getWorld(), cfg);
        if (shouldSendLobby) {
            pendingSpectateTarget.remove(id);
            Location lobby = worldManager.getLobbySpawn(cfg);
            if (lobby != null) {
                setRespawnLocation.accept(lobby);
            }
        }
    }

    void handlePostRespawn(Player player) {
        UUID id = player.getUniqueId();
        PluginConfig cfg = plugin.pluginConfig();
        Location spectateTarget = pendingSpectateTarget.remove(id);
        Location deathLoc = matchEngine.consumeDeathLocation(id);

        player.getScheduler().runDelayed(plugin, t -> {
            if (!player.isOnline()) {
                return;
            }
            if (matchEngine.isSpectator(id)) {
                Location target = spectateTarget != null ? spectateTarget : resolveValidSpectatorRespawn(deathLoc, cfg);
                if (target != null && !player.getWorld().getUID().equals(target.getWorld().getUID())) {
                    matchEngine.safeTeleport(player, target, false);
                }
                player.setGameMode(GameMode.SPECTATOR);
                matchEngine.applySpectatorNightVision(player);
            } else if (!matchEngine.isParticipantOrSpectator(id)) {
                if (!worldManager.isLobbyWorld(player.getWorld(), cfg)) {
                    matchEngine.sendToLobby(player);
                } else if (cfg.lobby().resetPlayerOnJoin()) {
                    matchEngine.resetPlayerForLobby(player);
                }
            }
        }, null, 2L);
    }

    private boolean isRespawnGuarded(UUID id) {
        Long until = recentRespawnGuard.get(id);
        if (until == null) {
            return false;
        }
        if (System.currentTimeMillis() > until) {
            recentRespawnGuard.remove(id, until);
            return false;
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommandPreprocess(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        boolean inMatch = matchEngine.isParticipantOrSpectator(id) || matchEngine.isMatchWorld(player.getWorld());
        if (!inMatch) {
            return;
        }
        if (player.isOp() || player.hasPermission("uhcroyale.admin")) {
            return;
        }

        String raw = event.getMessage().trim();
        if (!raw.startsWith("/")) {
            return;
        }
        int space = raw.indexOf(' ');
        String firstToken = (space > 0 ? raw.substring(1, space) : raw.substring(1)).toLowerCase(java.util.Locale.ROOT);
        int colon = firstToken.indexOf(':');
        String baseCommand = colon >= 0 ? firstToken.substring(colon + 1) : firstToken;

        if (!plugin.pluginConfig().match().allowedCommands().contains(baseCommand)) {
            event.setCancelled(true);
            plugin.messages().send(player, "match.command-blocked");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        matchHudService.bumpVisibilityEpoch();
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        PluginConfig cfg = plugin.pluginConfig();
        if (matchEngine.isParticipantOrSpectator(id) && !matchEngine.isMatchWorld(player.getWorld())) {
            if (isRespawnGuarded(id)) {
                return;
            }
            boolean movedToLobby = worldManager.isLobbyWorld(player.getWorld(), cfg);
            boolean adminManualTp = player.isOp() || player.hasPermission("uhcroyale.admin");
            if (movedToLobby || adminManualTp) {
                matchEngine.handlePlayerLeftMatchWorld(id);
                if (movedToLobby && cfg.lobby().resetPlayerOnJoin()) {
                    matchEngine.resetPlayerForLobby(player);
                }
            } else {
                // Unexpected redirect (e.g. another plugin's respawn to vanilla world): pull back to lobby if match ended
                player.getScheduler().runDelayed(plugin, t -> {
                    if (!matchEngine.isMatchWorld(player.getWorld()) && !worldManager.isLobbyWorld(player.getWorld(), cfg)) {
                        matchEngine.handlePlayerLeftMatchWorld(id);
                        matchEngine.sendToLobby(player);
                    }
                }, null, 4L);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBorderEscapeTeleport(PlayerTeleportEvent event) {
        Location to = event.getTo();
        if (to == null || to.getWorld() == null || !matchEngine.isMatchWorld(to.getWorld())) {
            return;
        }
        PlayerTeleportEvent.TeleportCause cause = event.getCause();
        if (cause != PlayerTeleportEvent.TeleportCause.ENDER_PEARL
            && cause != PlayerTeleportEvent.TeleportCause.CONSUMABLE_EFFECT
            && cause != PlayerTeleportEvent.TeleportCause.SPECTATE) {
            return;
        }
        if (!to.getWorld().getWorldBorder().isInside(to)) {
            event.setCancelled(true);
            if (cause == PlayerTeleportEvent.TeleportCause.SPECTATE) {
                Player p = event.getPlayer();
                p.sendActionBar(plugin.messages().parse("<red>⚠ You cannot teleport outside the match border!</red>"));
                plugin.sounds().play(p, SoundEffects.Cue.QUEUE_LEAVE);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent event) {
        World fromWorld = event.getFrom().getWorld();
        if (!matchEngine.isMatchWorld(fromWorld)) {
            return;
        }
        if (event.getCause() == PlayerTeleportEvent.TeleportCause.END_PORTAL
            || event.getCause() == PlayerTeleportEvent.TeleportCause.END_GATEWAY) {
            event.setCancelled(true);
            return;
        }
        if (event.getCause() != PlayerTeleportEvent.TeleportCause.NETHER_PORTAL) {
            return;
        }

        PluginConfig cfg = plugin.pluginConfig();
        var worlds = matchEngine.matchWorlds();
        if (!cfg.worlds().netherEnabled() || worlds == null || worlds.nether() == null
            || (cfg.worlds().evacuateNetherBeforeMeetup()
                && (matchEngine.phase() == MatchPhase.MEETUP || matchEngine.phase() == MatchPhase.DEATHMATCH))) {
            event.setCancelled(true);
            return;
        }

        boolean goingToNether = fromWorld.getUID().equals(worlds.overworld().getUID());
        World destWorld = goingToNether ? worlds.nether() : worlds.overworld();
        double scale = goingToNether ? 0.125 : 8.0;
        double destRadius = destWorld.getWorldBorder().getSize() / 2.0;
        double maxCoord = Math.max(8.0, destRadius - 24.0);
        double x = Math.max(-maxCoord, Math.min(maxCoord, event.getFrom().getX() * scale));
        double z = Math.max(-maxCoord, Math.min(maxCoord, event.getFrom().getZ() * scale));
        double y = Math.max(10.0, Math.min(goingToNether ? 118.0 : 250.0, event.getFrom().getY()));
        event.setTo(new Location(destWorld, x, y, z, event.getFrom().getYaw(), event.getFrom().getPitch()));
        int safeMargin = Math.max(4, (int) Math.floor(destRadius - Math.max(Math.abs(x), Math.abs(z)) - 4.0));
        event.setSearchRadius(Math.min(16, safeMargin));
        event.setCreationRadius(Math.min(12, safeMargin));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPortal(EntityPortalEvent event) {
        World fromWorld = event.getFrom().getWorld();
        if (!matchEngine.isMatchWorld(fromWorld)) {
            return;
        }
        PluginConfig cfg = plugin.pluginConfig();
        if (event.getPortalType() == org.bukkit.PortalType.ENDER
            || !cfg.worlds().netherEnabled()
            || (cfg.worlds().evacuateNetherBeforeMeetup()
                && (matchEngine.phase() == MatchPhase.MEETUP || matchEngine.phase() == MatchPhase.DEATHMATCH))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        PluginConfig cfg = plugin.pluginConfig();
        if (cfg.lobby().protectWorld() && worldManager.isLobbyWorld(player.getWorld(), cfg)) {
            event.setCancelled(true);
            if (event.getCause() == EntityDamageEvent.DamageCause.VOID) {
                Location spawn = worldManager.getLobbySpawn(cfg);
                if (spawn != null) {
                    player.teleportAsync(spawn);
                }
            }
            return;
        }
        if (matchEngine.isMatchWorld(player.getWorld())
            && (matchEngine.isScatterProtected() || matchEngine.phase() == MatchPhase.ENDED)) {
            event.setCancelled(true);
            if (event.getCause() == EntityDamageEvent.DamageCause.VOID && matchEngine.isAlive(player.getUniqueId())) {
                Location center = matchEngine.activeBorderCenter();
                if (center != null && center.getWorld() != null) {
                    Location safe = center.clone().add(0.0, 2.0, 0.0);
                    player.getScheduler().run(plugin, t -> {
                        player.setFallDistance(0.0f);
                        player.teleportAsync(safe);
                    }, null);
                }
            }
            return;
        }
        if (matchEngine.isMatchWorld(player.getWorld())
            && (matchEngine.phase() == MatchPhase.GRACE || matchEngine.isDeathmatchFrozen())
            && event instanceof EntityDamageByEntityEvent edbe
            && edbe.getDamager() instanceof EnderCrystal) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        Player attacker = resolveAttacker(event);
        if (attacker == null || attacker.getUniqueId().equals(victim.getUniqueId())) {
            return;
        }
        if (!matchEngine.isMatchWorld(victim.getWorld())) {
            return;
        }

        PluginConfig cfg = plugin.pluginConfig();
        if (matchEngine.phase() == MatchPhase.GRACE || matchEngine.phase() == MatchPhase.SCATTERING || matchEngine.isDeathmatchFrozen()) {
            event.setCancelled(true);
            if (matchEngine.phase() == MatchPhase.GRACE) {
                plugin.messages().send(attacker, "match.pvp-blocked");
            }
            return;
        }

        if (!cfg.queue().friendlyFire() && teamManager.areTeammates(attacker.getUniqueId(), victim.getUniqueId())) {
            event.setCancelled(true);
            return;
        }

        if (cfg.rules().nerfStrengthTwo()) {
            PotionEffect strength = attacker.getPotionEffect(PotionEffectType.STRENGTH);
            if (strength != null && strength.getAmplifier() >= 1) {
                event.setDamage(Math.max(1.0, event.getDamage() - 3.0));
            }
        }
        matchEngine.recordCombatTag(victim.getUniqueId(), attacker.getUniqueId(), attacker.getName());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBowHitFeedback(EntityDamageByEntityEvent event) {
        if (!plugin.pluginConfig().rules().bowHitHealthFeedback()) {
            return;
        }
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        if (!(event.getDamager() instanceof AbstractArrow arrow) || !(arrow.getShooter() instanceof Player shooter)) {
            return;
        }
        if (shooter.getUniqueId().equals(victim.getUniqueId()) || !matchEngine.isMatchWorld(victim.getWorld())) {
            return;
        }
        double remaining = Math.max(0.0, victim.getHealth() - event.getFinalDamage());
        plugin.messages().send(shooter, "match.bow-hit", Map.of(
            "target", victim.getName(),
            "hp", String.format("%.1f", remaining)
        ));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onScatterFreezeJump(PlayerJumpEvent event) {
        Player player = event.getPlayer();
        if ((matchEngine.phase() == MatchPhase.SCATTERING || matchEngine.isDeathmatchFrozen())
            && matchEngine.isAlive(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onScatterFreeze(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        Location from = event.getFrom();
        Location to = event.getTo();

        if ((matchEngine.phase() == MatchPhase.SCATTERING || matchEngine.isDeathmatchFrozen())
            && matchEngine.isAlive(id)) {
            if (from.getX() != to.getX() || from.getZ() != to.getZ() || to.getY() > from.getY()) {
                event.setTo(from.setDirection(to.getDirection()));
                if (player.getVelocity().getY() > 0.0) {
                    player.setVelocity(new org.bukkit.util.Vector(0.0, 0.0, 0.0));
                }
            }
            return;
        }

        if (!event.hasChangedBlock() || !matchEngine.isSpectator(id) || to.getWorld() == null
            || !matchEngine.isMatchWorld(to.getWorld())) {
            return;
        }
        var border = to.getWorld().getWorldBorder();
        Location center = border.getCenter();
        double half = border.getSize() / 2.0;
        double dx = to.getX() - center.getX();
        double dz = to.getZ() - center.getZ();
        double maxAxis = Math.max(Math.abs(dx), Math.abs(dz));
        long now = System.currentTimeMillis();

        if (maxAxis > half + 1.5) {
            double clamp = Math.max(2.0, half - 2.0);
            double clampedX = center.getX() + Math.max(-clamp, Math.min(clamp, dx));
            double clampedZ = center.getZ() + Math.max(-clamp, Math.min(clamp, dz));
            double clampedY = Math.max(to.getY(), to.getWorld().getMinHeight() + 4.0);
            event.setTo(new Location(to.getWorld(), clampedX, clampedY, clampedZ, to.getYaw(), to.getPitch()));
            if (now >= spectatorBorderWarnCooldown.getOrDefault(id, 0L)) {
                spectatorBorderWarnCooldown.put(id, now + 2_500L);
                player.sendActionBar(plugin.messages().parse("<red>⚠ You cannot fly outside the match border!</red>"));
                player.sendMessage(plugin.messages().parse(
                    "<dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> <red>Stay inside the match border (±" + Math.round(half) + ").</red>"
                ));
                plugin.sounds().play(player, SoundEffects.Cue.QUEUE_LEAVE);
            }
        } else if (half > 24.0 && maxAxis >= half - 12.0) {
            if (now >= spectatorBorderWarnCooldown.getOrDefault(id, 0L)) {
                spectatorBorderWarnCooldown.put(id, now + 3_500L);
                player.sendActionBar(plugin.messages().parse(
                    "<yellow>⚠ Approaching match border — stay inside ±" + Math.round(half) + "!</yellow>"
                ));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFreezeProjectileLaunch(ProjectileLaunchEvent event) {
        if (!(event.getEntity().getShooter() instanceof Player shooter)) {
            return;
        }
        if ((matchEngine.phase() == MatchPhase.SCATTERING || matchEngine.isDeathmatchFrozen())
            && matchEngine.isAlive(shooter.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPotionSplash(PotionSplashEvent event) {
        if (!(event.getEntity().getShooter() instanceof Player thrower)) {
            return;
        }
        if (!matchEngine.isMatchWorld(thrower.getWorld()) || !hasNegativeEffect(event.getPotion().getEffects())) {
            return;
        }
        boolean graceOrFrozen = matchEngine.phase() == MatchPhase.GRACE
            || matchEngine.phase() == MatchPhase.SCATTERING
            || matchEngine.isDeathmatchFrozen();
        boolean friendlyFire = plugin.pluginConfig().queue().friendlyFire();
        for (var entity : event.getAffectedEntities()) {
            if (!(entity instanceof Player victim) || victim.getUniqueId().equals(thrower.getUniqueId())) {
                continue;
            }
            boolean teammate = teamManager.areTeammates(thrower.getUniqueId(), victim.getUniqueId());
            if (graceOrFrozen || (!friendlyFire && teammate)) {
                event.setIntensity(victim, 0.0);
            } else if (!teammate) {
                matchEngine.recordCombatTag(victim.getUniqueId(), thrower.getUniqueId(), thrower.getName());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLingeringCloudApply(AreaEffectCloudApplyEvent event) {
        if (!(event.getEntity().getSource() instanceof Player thrower)) {
            return;
        }
        if (!matchEngine.isMatchWorld(thrower.getWorld())) {
            return;
        }
        boolean negative = hasNegativeEffect(event.getEntity().getCustomEffects());
        if (!negative && event.getEntity().getBasePotionType() != null) {
            negative = hasNegativeEffect(event.getEntity().getBasePotionType().getPotionEffects());
        }
        if (!negative) {
            return;
        }
        boolean graceOrFrozen = matchEngine.phase() == MatchPhase.GRACE
            || matchEngine.phase() == MatchPhase.SCATTERING
            || matchEngine.isDeathmatchFrozen();
        boolean friendlyFire = plugin.pluginConfig().queue().friendlyFire();
        event.getAffectedEntities().removeIf(entity -> {
            if (!(entity instanceof Player victim) || victim.getUniqueId().equals(thrower.getUniqueId())) {
                return false;
            }
            boolean teammate = teamManager.areTeammates(thrower.getUniqueId(), victim.getUniqueId());
            return graceOrFrozen || (!friendlyFire && teammate);
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerFish(PlayerFishEvent event) {
        if (!(event.getCaught() instanceof Player victim)) {
            return;
        }
        Player fisher = event.getPlayer();
        if (fisher.getUniqueId().equals(victim.getUniqueId()) || !matchEngine.isMatchWorld(victim.getWorld())) {
            return;
        }
        if (matchEngine.phase() == MatchPhase.GRACE
            || matchEngine.phase() == MatchPhase.SCATTERING
            || matchEngine.isDeathmatchFrozen()) {
            event.setCancelled(true);
            if (matchEngine.phase() == MatchPhase.GRACE) {
                plugin.messages().send(fisher, "match.pvp-blocked");
            }
            return;
        }
        if (!plugin.pluginConfig().queue().friendlyFire()
            && teamManager.areTeammates(fisher.getUniqueId(), victim.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpectateTarget(PlayerStartSpectatingEntityEvent event) {
        if (!plugin.pluginConfig().rules().spectatorTeammatesOnly()) {
            return;
        }
        Player spectator = event.getPlayer();
        if (spectator.hasPermission("uhcroyale.staff") || !matchEngine.isSpectator(spectator.getUniqueId())) {
            return;
        }
        if (event.getNewSpectatorTarget() instanceof Player target
            && !teamManager.areTeammates(spectator.getUniqueId(), target.getUniqueId())) {
            event.setCancelled(true);
            plugin.messages().send(spectator, "match.spectator-teammates-only");
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuClick(InventoryClickEvent event) {
        if (matchEngine.isLobbyItem(event.getCurrentItem()) || matchEngine.isLobbyItem(event.getCursor())) {
            event.setCancelled(true);
            return;
        }
        if (event.getHotbarButton() >= 0 && event.getWhoClicked() instanceof Player p
            && matchEngine.isLobbyItem(p.getInventory().getItem(event.getHotbarButton()))) {
            event.setCancelled(true);
            return;
        }
        var holder = event.getInventory().getHolder();
        if (holder instanceof StaffCommand.SnapshotHolder) {
            event.setCancelled(true);
            return;
        }
        if (holder instanceof SpectatorMenu.Holder) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player spectator && event.getRawSlot() < event.getInventory().getSize()) {
                spectatorMenu.handleClick(spectator, event.getCurrentItem());
            }
            return;
        }
        if (holder instanceof HostMenu.Holder) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player host && event.getRawSlot() >= 0 && event.getRawSlot() < event.getInventory().getSize()) {
                hostMenu.handleClick(host, event.getInventory(), event.getRawSlot());
            }
            return;
        }
        if (holder instanceof TeamMenu.Holder) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player player && event.getRawSlot() >= 0 && event.getRawSlot() < event.getInventory().getSize()) {
                teamMenu.handleClick(player, event.getInventory(), event.getRawSlot(), event.isRightClick());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMenuDrag(InventoryDragEvent event) {
        if (matchEngine.isLobbyItem(event.getOldCursor())) {
            event.setCancelled(true);
            return;
        }
        var holder = event.getInventory().getHolder();
        if (holder instanceof StaffCommand.SnapshotHolder || holder instanceof SpectatorMenu.Holder || holder instanceof HostMenu.Holder || holder instanceof TeamMenu.Holder) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpectatorSwapShortcut(PlayerSwapHandItemsEvent event) {
        if (matchEngine.isLobbyItem(event.getMainHandItem()) || matchEngine.isLobbyItem(event.getOffHandItem())) {
            event.setCancelled(true);
            return;
        }
        Player player = event.getPlayer();
        if (player.getGameMode() == GameMode.SPECTATOR
            && (matchEngine.isSpectator(player.getUniqueId()) || staffManager.isInStaffMode(player.getUniqueId()))) {
            event.setCancelled(true);
            spectatorMenu.open(player);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onLobbyHotbarItemUse(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        String actionId = matchEngine.lobbyItemAction(event.getItem());
        if (actionId == null) {
            return;
        }
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        long now = System.currentTimeMillis();
        if (now < lobbyItemClickCooldown.getOrDefault(id, 0L)) {
            return;
        }
        lobbyItemClickCooldown.put(id, now + 250L);

        if (matchEngine.phase() != MatchPhase.LOBBY || !matchEngine.queue().contains(id)) {
            matchEngine.clearQueuedLobbyItems(player);
            return;
        }
        if (MatchEngine.LOBBY_ITEM_TEAM.equals(actionId)) {
            teamMenu.open(player);
        } else if (MatchEngine.LOBBY_ITEM_LEAVE.equals(actionId)) {
            matchEngine.leaveQueue(player);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLobbyItemEntityInteract(PlayerInteractEntityEvent event) {
        Player p = event.getPlayer();
        if (matchEngine.isLobbyItem(p.getInventory().getItemInMainHand())
            || matchEngine.isLobbyItem(p.getInventory().getItemInOffHand())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onGoldenHeadUse(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        ItemStack item = event.getItem();
        if (!goldenHeadRecipe.isGoldenHead(item)) {
            return;
        }
        event.setCancelled(true);
        PluginConfig.GoldenHead headCfg = plugin.pluginConfig().rules().goldenHead();
        if (!headCfg.enabled()) {
            return;
        }
        Player player = event.getPlayer();
        if (matchEngine.isMatchWorld(player.getWorld())
            && (matchEngine.phase() == MatchPhase.SCATTERING
                || matchEngine.isDeathmatchFrozen()
                || matchEngine.phase() == MatchPhase.ENDED)) {
            return;
        }
        if (player.getCooldown(Material.PLAYER_HEAD) > 0) {
            return;
        }
        EquipmentSlot hand = event.getHand();
        if (hand != EquipmentSlot.HAND && hand != EquipmentSlot.OFF_HAND) {
            return;
        }
        if (item.getAmount() > 1) {
            item.setAmount(item.getAmount() - 1);
        } else {
            player.getInventory().setItem(hand, null);
        }
        player.setCooldown(Material.PLAYER_HEAD, 20);
        goldenHeadRecipe.applyEffects(player, headCfg);
        plugin.sounds().play(player, SoundEffects.Cue.GOLDEN_HEAD);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPreventRecraftGoldenHead(PrepareItemCraftEvent event) {
        if (!goldenHeadRecipe.isGoldenHead(event.getInventory().getResult())) {
            return;
        }
        for (ItemStack slot : event.getInventory().getMatrix()) {
            if (goldenHeadRecipe.isGoldenHead(slot)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Block block = event.getBlock();
        PluginConfig cfg = plugin.pluginConfig();

        if (supplyCrates.isProtectedStructureBlock(block)) {
            event.setCancelled(true);
            return;
        }
        if (isProtectedLobbyAction(player, block.getWorld(), cfg)) {
            event.setCancelled(true);
            return;
        }
        if ((matchEngine.phase() == MatchPhase.SCATTERING || matchEngine.isDeathmatchFrozen())
            && matchEngine.isAlive(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (deathmatchArena.isArenaWorld(block.getWorld(), cfg)) {
            if (player.getGameMode() == GameMode.CREATIVE && player.hasPermission("uhcroyale.admin")) {
                return;
            }
            if (!deathmatchArena.isPlayerPlaced(block)) {
                event.setCancelled(true);
                plugin.messages().send(player, "match.deathmatch-protected");
                return;
            }
            deathmatchArena.removePlaced(block);
            return;
        }
        if (block.getType() == Material.CHEST) {
            supplyCrates.handleChestBreak(block);
        }
        if (!matchEngine.isMatchWorld(block.getWorld())) {
            return;
        }

        if (Tag.LEAVES.isTagged(block.getType()) && cfg.rules().appleDropRate() > 0.0) {
            if (ThreadLocalRandom.current().nextDouble() < cfg.rules().appleDropRate()) {
                block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), new ItemStack(Material.APPLE));
            }
        } else if (block.getType() == Material.GRAVEL && cfg.rules().flintDropRate() > 0.0) {
            if (ThreadLocalRandom.current().nextDouble() < cfg.rules().flintDropRate()) {
                event.setDropItems(false);
                block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), new ItemStack(Material.FLINT));
            }
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onLeavesDecay(LeavesDecayEvent event) {
        Block block = event.getBlock();
        if (!matchEngine.isMatchWorld(block.getWorld())) {
            return;
        }
        double rate = plugin.pluginConfig().rules().appleDropRate();
        if (rate > 0.0 && ThreadLocalRandom.current().nextDouble() < rate) {
            block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), new ItemStack(Material.APPLE));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        Block block = event.getBlock();
        PluginConfig cfg = plugin.pluginConfig();
        if (goldenHeadRecipe.isGoldenHead(event.getItemInHand()) || matchEngine.isLobbyItem(event.getItemInHand())) {
            event.setCancelled(true);
            return;
        }
        if ((block.getType() == Material.CHEST || block.getType() == Material.TRAPPED_CHEST)
            && supplyCrates.isAdjacentToCrateChest(block)) {
            event.setCancelled(true);
            return;
        }
        if (isProtectedLobbyAction(player, block.getWorld(), cfg)
            || ((matchEngine.phase() == MatchPhase.SCATTERING || matchEngine.isDeathmatchFrozen())
                && matchEngine.isAlive(player.getUniqueId()))) {
            event.setCancelled(true);
            return;
        }
        if (exceedsDeathmatchBuildHeight(player, block, cfg)) {
            event.setCancelled(true);
            plugin.messages().send(player, "match.deathmatch-height-limit");
            return;
        }
        if (deathmatchArena.isArenaWorld(block.getWorld(), cfg)) {
            if (!(player.getGameMode() == GameMode.CREATIVE && player.hasPermission("uhcroyale.admin"))) {
                if (matchEngine.isCustomDeathmatchActive()) {
                    deathmatchArena.recordOriginal(block, event.getBlockReplacedState().getBlockData(), true);
                } else {
                    event.setCancelled(true);
                }
            }
            return;
        }
        if (block.getType() == Material.TNT && isGraceIpvpHazard(player, block.getLocation())) {
            event.setCancelled(true);
            plugin.messages().send(player, "match.pvp-blocked");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        Player player = event.getPlayer();
        Block target = event.getBlock();
        PluginConfig cfg = plugin.pluginConfig();
        if (isProtectedLobbyAction(player, target.getWorld(), cfg)
            || ((matchEngine.phase() == MatchPhase.SCATTERING || matchEngine.isDeathmatchFrozen())
                && matchEngine.isAlive(player.getUniqueId()))) {
            event.setCancelled(true);
            return;
        }
        if (exceedsDeathmatchBuildHeight(player, target, cfg)) {
            event.setCancelled(true);
            plugin.messages().send(player, "match.deathmatch-height-limit");
            return;
        }
        if (deathmatchArena.isArenaWorld(target.getWorld(), cfg)) {
            if (!(player.getGameMode() == GameMode.CREATIVE && player.hasPermission("uhcroyale.admin"))) {
                if (matchEngine.isCustomDeathmatchActive()) {
                    deathmatchArena.recordBucketEmpty(target, event.getBlockClicked());
                } else {
                    event.setCancelled(true);
                }
            }
            return;
        }
        if (event.getBucket() == Material.LAVA_BUCKET && isGraceIpvpHazard(player, target.getLocation())) {
            event.setCancelled(true);
            plugin.messages().send(player, "match.pvp-blocked");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        Player player = event.getPlayer();
        Block block = event.getBlock();
        PluginConfig cfg = plugin.pluginConfig();
        if (isProtectedLobbyAction(player, block.getWorld(), cfg)) {
            event.setCancelled(true);
            return;
        }
        if (deathmatchArena.isArenaWorld(block.getWorld(), cfg)) {
            if (player.getGameMode() == GameMode.CREATIVE && player.hasPermission("uhcroyale.admin")) {
                return;
            }
            if (!deathmatchArena.isPlayerPlaced(block)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLiquidFlow(BlockFromToEvent event) {
        if (matchEngine.isCustomDeathmatchActive()
            && deathmatchArena.isArenaWorld(event.getBlock().getWorld(), plugin.pluginConfig())) {
            Block to = event.getToBlock();
            deathmatchArena.recordOriginal(to, to.getBlockData(), false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockForm(BlockFormEvent event) {
        if (matchEngine.isCustomDeathmatchActive()
            && deathmatchArena.isArenaWorld(event.getBlock().getWorld(), plugin.pluginConfig())) {
            Block block = event.getBlock();
            deathmatchArena.recordOriginal(block, block.getBlockData(), true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        if (!matchEngine.isCustomDeathmatchActive()) {
            return;
        }
        Block block = event.getBlock();
        if (!deathmatchArena.isArenaWorld(block.getWorld(), plugin.pluginConfig())) {
            return;
        }
        if (event.getEntity() instanceof FallingBlock) {
            deathmatchArena.recordOriginal(block, block.getBlockData(), true);
        } else {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        if (deathmatchArena.isArenaWorld(event.getBlock().getWorld(), plugin.pluginConfig())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        if (deathmatchArena.isArenaWorld(event.getBlock().getWorld(), plugin.pluginConfig())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent event) {
        if (deathmatchArena.isArenaWorld(event.getWorld(), plugin.pluginConfig())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockDispense(BlockDispenseEvent event) {
        if (!deathmatchArena.isArenaWorld(event.getBlock().getWorld(), plugin.pluginConfig())) {
            return;
        }
        Material mat = event.getItem().getType();
        if (mat == Material.LAVA_BUCKET || mat == Material.WATER_BUCKET
            || mat == Material.POWDER_SNOW_BUCKET || mat == Material.FLINT_AND_STEEL
            || mat == Material.FIRE_CHARGE || mat == Material.TNT) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCrateInventoryClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() instanceof Chest chest) {
            supplyCrates.handleChestClose(chest.getBlock(), event.getInventory());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(supplyCrates::isProtectedStructureBlock);
        if (matchEngine.isCustomDeathmatchActive()
            && deathmatchArena.isArenaWorld(event.getLocation().getWorld(), plugin.pluginConfig())) {
            event.blockList().removeIf(b -> !deathmatchArena.isPlayerPlaced(b));
            event.blockList().forEach(deathmatchArena::removePlaced);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(supplyCrates::isProtectedStructureBlock);
        if (matchEngine.isCustomDeathmatchActive()
            && deathmatchArena.isArenaWorld(event.getBlock().getWorld(), plugin.pluginConfig())) {
            event.blockList().removeIf(b -> !deathmatchArena.isPlayerPlaced(b));
            event.blockList().forEach(deathmatchArena::removePlaced);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBurn(BlockBurnEvent event) {
        if (!matchEngine.isCustomDeathmatchActive()) {
            return;
        }
        Block block = event.getBlock();
        if (deathmatchArena.isArenaWorld(block.getWorld(), plugin.pluginConfig())
            && !deathmatchArena.isPlayerPlaced(block)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockSpread(BlockSpreadEvent event) {
        if (!matchEngine.isCustomDeathmatchActive()) {
            return;
        }
        if (event.getNewState().getType() == Material.FIRE
            && deathmatchArena.isArenaWorld(event.getBlock().getWorld(), plugin.pluginConfig())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockIgnite(BlockIgniteEvent event) {
        Player player = event.getPlayer();
        Block block = event.getBlock();
        PluginConfig cfg = plugin.pluginConfig();
        if (player != null && isProtectedLobbyAction(player, block.getWorld(), cfg)) {
            event.setCancelled(true);
            return;
        }
        if (deathmatchArena.isArenaWorld(block.getWorld(), cfg)) {
            if (player == null || !(player.getGameMode() == GameMode.CREATIVE && player.hasPermission("uhcroyale.admin"))) {
                if (matchEngine.isCustomDeathmatchActive()) {
                    deathmatchArena.recordOriginal(block, block.getBlockData(), true);
                } else {
                    event.setCancelled(true);
                }
            }
            return;
        }
        if (player != null && isGraceIpvpHazard(player, block.getLocation())) {
            event.setCancelled(true);
            plugin.messages().send(player, "match.pvp-blocked");
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLobbyPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player
            && isProtectedLobbyAction(player, player.getWorld(), plugin.pluginConfig())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLobbyInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK
            && matchEngine.phase() == MatchPhase.GRACE
            && matchEngine.isMatchWorld(clicked.getWorld())) {
            Material type = clicked.getType();
            ItemStack hand = event.getItem();
            boolean crystalPlace = hand != null && hand.getType() == Material.END_CRYSTAL
                && (type == Material.OBSIDIAN || type == Material.BEDROCK);
            boolean explosiveUse = (Tag.BEDS.isTagged(type) && clicked.getWorld().getEnvironment() != World.Environment.NORMAL)
                || (type == Material.RESPAWN_ANCHOR && clicked.getWorld().getEnvironment() != World.Environment.NETHER);
            if ((crystalPlace || explosiveUse) && isGraceIpvpHazard(player, clicked.getLocation())) {
                event.setCancelled(true);
                plugin.messages().send(player, "match.pvp-blocked");
                return;
            }
        }
        if (!isProtectedLobbyAction(player, clicked.getWorld(), plugin.pluginConfig())) {
            return;
        }
        if (event.getAction() == Action.PHYSICAL) {
            event.setCancelled(true);
            return;
        }
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK) {
            Material type = clicked.getType();
            if (Tag.DOORS.isTagged(type) || Tag.TRAPDOORS.isTagged(type) || Tag.FENCE_GATES.isTagged(type)
                || Tag.BUTTONS.isTagged(type) || type == Material.LEVER) {
                event.setCancelled(true);
            }
        }
    }

    private boolean exceedsDeathmatchBuildHeight(Player player, Block block, PluginConfig cfg) {
        if (matchEngine.phase() != MatchPhase.DEATHMATCH) {
            return false;
        }
        int limitAbove = cfg.deathmatch().maxBuildHeightAboveCenter();
        if (limitAbove <= 0 || !matchEngine.isMatchWorld(block.getWorld())) {
            return false;
        }
        if (player.getGameMode() == GameMode.CREATIVE && player.hasPermission("uhcroyale.admin")) {
            return false;
        }
        Location center = matchEngine.activeBorderCenter();
        int baseY = center != null ? center.getBlockY() : 64;
        return block.getY() > baseY + limitAbove;
    }

    private boolean isGraceIpvpHazard(Player actor, Location loc) {
        if (matchEngine.phase() != MatchPhase.GRACE || !matchEngine.isMatchWorld(loc.getWorld())) {
            return false;
        }
        UUID actorId = actor.getUniqueId();
        for (Player nearby : loc.getWorld().getNearbyPlayers(loc, 6.0)) {
            UUID otherId = nearby.getUniqueId();
            if (!otherId.equals(actorId)
                && matchEngine.isAlive(otherId)
                && !teamManager.areTeammates(actorId, otherId)) {
                return true;
            }
        }
        return false;
    }

    private Location resolveValidSpectatorRespawn(Location deathLoc, PluginConfig cfg) {
        if (matchEngine.isCustomDeathmatchActive()) {
            Location center = deathmatchArena.getArenaCenter(cfg);
            if (deathLoc != null && deathLoc.getWorld() != null
                && Bukkit.getWorld(deathLoc.getWorld().getUID()) != null
                && deathmatchArena.isArenaWorld(deathLoc.getWorld(), cfg)) {
                double safeY = center != null
                    ? Math.max(deathLoc.getY(), center.getY() + 2.0)
                    : Math.max(deathLoc.getY(), deathLoc.getWorld().getMinHeight() + 10.0);
                return new Location(deathLoc.getWorld(), deathLoc.getX(), safeY, deathLoc.getZ(), deathLoc.getYaw(), deathLoc.getPitch());
            }
            return center != null ? center.clone().add(0.0, 10.0, 0.0) : null;
        }

        var worlds = matchEngine.matchWorlds();
        if (worlds == null) {
            return null;
        }
        if (deathLoc != null && deathLoc.getWorld() != null) {
            World w = Bukkit.getWorld(deathLoc.getWorld().getUID());
            boolean closedNether = worlds.nether() != null
                && w != null
                && w.getUID().equals(worlds.nether().getUID())
                && matchEngine.phase() == MatchPhase.MEETUP
                && cfg.worlds().evacuateNetherBeforeMeetup();
            if (w != null && !closedNether) {
                double safeY = Math.max(deathLoc.getY(), w.getMinHeight() + 10.0);
                return new Location(w, deathLoc.getX(), safeY, deathLoc.getZ(), deathLoc.getYaw(), deathLoc.getPitch());
            }
        }
        World overworld = worlds.overworld();
        return overworld != null ? new Location(overworld, 0.5, 100.0, 0.5) : null;
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onFoodChange(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player) {
            PluginConfig cfg = plugin.pluginConfig();
            if (cfg.lobby().protectWorld() && worldManager.isLobbyWorld(player.getWorld(), cfg)) {
                event.setCancelled(true);
                player.setFoodLevel(20);
                return;
            }
            if (matchEngine.isMatchWorld(player.getWorld())
                && matchEngine.phase().isActiveMatch()
                && !matchEngine.activeMatchHungerDrain()
                && event.getFoodLevel() < player.getFoodLevel()) {
                event.setCancelled(true);
                player.setFoodLevel(20);
                player.setSaturation(20.0f);
            }
        }
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onItemDrop(PlayerDropItemEvent event) {
        if (matchEngine.isLobbyItem(event.getItemDrop().getItemStack())
            || isProtectedLobbyAction(event.getPlayer(), event.getPlayer().getWorld(), plugin.pluginConfig())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player sender = event.getPlayer();
        UUID senderId = sender.getUniqueId();
        if (staffManager.isStaffChatEnabled(senderId) && sender.hasPermission("uhcroyale.staff")) {
            event.setCancelled(true);
            String plain = PlainTextComponentSerializer.plainText().serialize(event.message());
            staffManager.sendStaffChat(sender, plain);
            return;
        }
        if (teamManager.isTeamChatEnabled(senderId)) {
            Optional<TeamManager.UhcTeam> teamOpt = teamManager.teamOf(senderId);
            if (teamOpt.isPresent()) {
                event.setCancelled(true);
                var mm = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage();
                String plain = PlainTextComponentSerializer.plainText().serialize(event.message());
                var formatted = plugin.messages().parse(plugin.messages().raw("team.chat-format"), Map.of(
                    "player", mm.escapeTags(sender.getName()),
                    "message", mm.escapeTags(plain)
                ));
                for (UUID memberId : teamOpt.get().members()) {
                    Player member = Bukkit.getPlayer(memberId);
                    if (member != null && member.isOnline()) {
                        member.sendMessage(formatted);
                    }
                }
                return;
            }
        }

        PluginConfig.Lobby lobbyCfg = plugin.pluginConfig().lobby();
        if (lobbyCfg.isolateSpectatorChat()
            && matchEngine.isSpectator(senderId)
            && !sender.hasPermission("uhcroyale.staff")) {
            event.setCancelled(true);
            var mm = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage();
            String plain = PlainTextComponentSerializer.plainText().serialize(event.message());
            var formatted = plugin.messages().parse(plugin.messages().raw("match.spectator-chat-format"), Map.of(
                "player", mm.escapeTags(sender.getName()),
                "message", mm.escapeTags(plain)
            ));
            for (Player recipient : Bukkit.getOnlinePlayers()) {
                if (matchEngine.isSpectator(recipient.getUniqueId()) || recipient.hasPermission("uhcroyale.staff")) {
                    recipient.sendMessage(formatted);
                }
            }
            Bukkit.getConsoleSender().sendMessage(formatted);
            return;
        }

        if (lobbyCfg.isolateMatchChat()) {
            boolean senderInMatch = matchEngine.isParticipantOrSpectator(senderId);
            event.viewers().removeIf(viewer -> {
                if (!(viewer instanceof Player recipient)) {
                    return false;
                }
                boolean recipientInMatch = matchEngine.isParticipantOrSpectator(recipient.getUniqueId());
                return senderInMatch != recipientInMatch;
            });
        }

        if (matchEngine.isAlive(senderId) && plugin.pluginConfig().nametags().enabled()) {
            PluginConfig.Nametags tagCfg = plugin.pluginConfig().nametags();
            var badgeOpt = teamManager.badgeOf(senderId);
            if (badgeOpt.isPresent()) {
                TeamManager.MatchBadge badge = badgeOpt.get();
                String tag = tagCfg.format()
                    .replace("{color}", badge.colorName())
                    .replace("{number}", String.valueOf(badge.number()));
                String nameColor = tagCfg.colorPlayerName() ? badge.colorName() : "white";
                String fmt = plugin.messages().raw("match.chat-format");
                if (fmt == null || fmt.isBlank() || fmt.startsWith("<red>Missing message:")) {
                    fmt = "{tag}<{name_color}>{player}</{name_color}><dark_gray>:</dark_gray> <white>{message}</white>";
                }
                var mm = net.kyori.adventure.text.minimessage.MiniMessage.miniMessage();
                String plain = PlainTextComponentSerializer.plainText().serialize(event.message());
                var rendered = plugin.messages().parse(fmt, Map.of(
                    "tag", tag,
                    "name_color", nameColor,
                    "player", mm.escapeTags(sender.getName()),
                    "message", mm.escapeTags(plain)
                ));
                event.renderer((source, sourceDisplayName, message, viewer) -> rendered);
            }
        }
    }

    private boolean isProtectedLobbyAction(Player player, org.bukkit.World world, PluginConfig cfg) {
        if (!cfg.lobby().protectWorld() || !worldManager.isLobbyWorld(world, cfg)) {
            return false;
        }
        return !(player.getGameMode() == GameMode.CREATIVE && player.hasPermission("uhcroyale.admin"));
    }

    private static Player resolveAttacker(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player p) {
            return p;
        }
        if (event.getDamager() instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            return p;
        }
        if (event.getDamager() instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) {
            return p;
        }
        if (event.getDamager() instanceof AreaEffectCloud cloud && cloud.getSource() instanceof Player p) {
            return p;
        }
        return null;
    }

    private static boolean hasNegativeEffect(java.util.Collection<PotionEffect> effects) {
        if (effects == null) {
            return false;
        }
        for (PotionEffect effect : effects) {
            PotionEffectType type = effect.getType();
            if (type.equals(PotionEffectType.POISON)
                || type.equals(PotionEffectType.INSTANT_DAMAGE)
                || type.equals(PotionEffectType.WITHER)
                || type.equals(PotionEffectType.WEAKNESS)
                || type.equals(PotionEffectType.SLOWNESS)
                || type.equals(PotionEffectType.BLINDNESS)
                || type.equals(PotionEffectType.DARKNESS)
                || type.equals(PotionEffectType.HUNGER)
                || type.equals(PotionEffectType.NAUSEA)
                || type.equals(PotionEffectType.MINING_FATIGUE)
                || type.equals(PotionEffectType.LEVITATION)) {
                return true;
            }
        }
        return false;
    }
}
