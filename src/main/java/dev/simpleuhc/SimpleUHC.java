package dev.simpleuhc;

import dev.faststats.FastStatsContext;
import dev.faststats.Metrics;
import dev.faststats.bukkit.FastStatsBukkit;
import dev.simpleuhc.api.SimpleUhcApi;
import dev.simpleuhc.command.StaffCommand;
import dev.simpleuhc.command.TeamCommand;
import dev.simpleuhc.command.UhcCommand;
import dev.simpleuhc.config.Messages;
import dev.simpleuhc.config.PluginConfig;
import dev.simpleuhc.integration.DiscordWebhook;
import dev.simpleuhc.listener.MatchListener;
import dev.simpleuhc.match.CombatLogger;
import dev.simpleuhc.match.GoldenHeadRecipe;
import dev.simpleuhc.match.MatchEngine;
import dev.simpleuhc.match.TeamManager;
import dev.simpleuhc.scenario.ScenarioListener;
import dev.simpleuhc.scenario.ScenarioManager;
import dev.simpleuhc.staff.StaffListener;
import dev.simpleuhc.staff.StaffManager;
import dev.simpleuhc.storage.MysqlStatsStore;
import dev.simpleuhc.storage.PlayerStats;
import dev.simpleuhc.storage.SqliteStatsStore;
import dev.simpleuhc.storage.StatsStore;
import dev.simpleuhc.ui.HostMenu;
import dev.simpleuhc.ui.MatchHudService;
import dev.simpleuhc.ui.ScoreboardService;
import dev.simpleuhc.ui.SoundEffects;
import dev.simpleuhc.ui.SpectatorMenu;
import dev.simpleuhc.web.GistStatsSync;
import dev.simpleuhc.web.WebDashboardServer;
import dev.simpleuhc.world.DeathmatchArena;
import dev.simpleuhc.world.MatchWorldManager;
import dev.simpleuhc.world.SupplyCrateManager;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

public final class SimpleUHC extends JavaPlugin {

    private PluginConfig pluginConfig;
    private Messages messages;
    private StatsStore statsStore;
    private MatchWorldManager worldManager;
    private DeathmatchArena deathmatchArena;
    private SupplyCrateManager supplyCrateManager;
    private TeamManager teamManager;
    private ScenarioManager scenarioManager;
    private CombatLogger combatLogger;
    private GoldenHeadRecipe goldenHeadRecipe;
    private StaffManager staffManager;
    private MatchEngine matchEngine;
    private ScoreboardService scoreboardService;
    private MatchHudService matchHudService;
    private SpectatorMenu spectatorMenu;
    private HostMenu hostMenu;
    private dev.simpleuhc.ui.TeamMenu teamMenu;
    private DiscordWebhook discordWebhook;
    private SoundEffects soundEffects;
    private Runnable placeholderUnregister;
    private SimpleUhcApi publicApi;
    private WebDashboardServer webDashboardServer;
    private GistStatsSync gistStatsSync;
    private FastStatsContext fastStats;
    private io.papermc.paper.threadedregions.scheduler.ScheduledTask leaderboardRefreshTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        mergeMissingConfigDefaults();
        this.pluginConfig = PluginConfig.load(getConfig());
        this.messages = new Messages(this);

        if ("mysql".equalsIgnoreCase(pluginConfig.storage().type()) || "mariadb".equalsIgnoreCase(pluginConfig.storage().type())) {
            this.statsStore = new MysqlStatsStore(pluginConfig.storage(), pluginConfig.elo().starting(), getLogger());
        } else {
            Path dbPath = getDataFolder().toPath().resolve(pluginConfig.storageFile());
            this.statsStore = new SqliteStatsStore(dbPath, pluginConfig.elo().starting(), getLogger());
        }
        this.statsStore.init();

        this.worldManager = new MatchWorldManager(this);
        this.worldManager.cleanupOrphanedWorlds(pluginConfig);
        this.deathmatchArena = new DeathmatchArena(this);

        this.teamManager = new TeamManager();
        this.scenarioManager = new ScenarioManager(pluginConfig);
        this.combatLogger = new CombatLogger();
        this.goldenHeadRecipe = new GoldenHeadRecipe(this);
        this.goldenHeadRecipe.register(pluginConfig.rules().goldenHead(), messages);
        this.supplyCrateManager = new SupplyCrateManager(this, deathmatchArena, goldenHeadRecipe);

        this.staffManager = new StaffManager(this);
        this.soundEffects = new SoundEffects(this);
        this.discordWebhook = new DiscordWebhook(getLogger());
        this.matchEngine = new MatchEngine(this, worldManager, deathmatchArena, supplyCrateManager, teamManager, scenarioManager, combatLogger, statsStore, discordWebhook);
        this.scoreboardService = new ScoreboardService(this, matchEngine, teamManager, scenarioManager, statsStore);
        this.matchHudService = new MatchHudService(this, matchEngine, teamManager, scenarioManager, staffManager);
        this.spectatorMenu = new SpectatorMenu(this, matchEngine, teamManager);
        this.hostMenu = new HostMenu(this, matchEngine, scenarioManager);
        this.teamMenu = new dev.simpleuhc.ui.TeamMenu(this, matchEngine, teamManager);

        var pm = Bukkit.getPluginManager();
        MatchListener matchListener = new MatchListener(
            this, matchEngine, worldManager, deathmatchArena, supplyCrateManager, teamManager,
            goldenHeadRecipe, staffManager, statsStore, scoreboardService, matchHudService, spectatorMenu, hostMenu, teamMenu
        );
        pm.registerEvents(matchListener, this);
        boolean canvasMode = dev.simpleuhc.listener.CanvasRespawnBridge.registerIfPresent(this, matchListener);
        pm.registerEvents(new ScenarioListener(this, matchEngine, scenarioManager), this);
        pm.registerEvents(new StaffListener(this, matchEngine, staffManager), this);

        registerCommand("uhc", new UhcCommand(this, matchEngine, scenarioManager, statsStore));
        registerCommand("team", new TeamCommand(this, teamManager, teamMenu));
        StaffCommand staffCommand = new StaffCommand(this, staffManager);
        registerCommand("staff", staffCommand);
        registerCommand("sc", staffCommand);

        if (pm.isPluginEnabled("PlaceholderAPI")
            && hasClass("me.clip.placeholderapi.expansion.PlaceholderExpansion")) {
            try {
                this.placeholderUnregister = dev.simpleuhc.ui.PlaceholderHook.registerBridge(
                    this, matchEngine, teamManager, scenarioManager, statsStore
                );
            } catch (LinkageError | RuntimeException e) {
                getLogger().warning("PlaceholderAPI hook skipped: " + e.getMessage());
            }
        }

        this.publicApi = createPublicApi();
        Bukkit.getServicesManager().register(SimpleUhcApi.class, publicApi, this, ServicePriority.Normal);

        this.webDashboardServer = new WebDashboardServer(this, matchEngine, statsStore);
        this.webDashboardServer.applyConfig(pluginConfig.webDashboard());
        this.gistStatsSync = new GistStatsSync(this, matchEngine, statsStore);
        this.gistStatsSync.applyConfig(pluginConfig.webDashboard());

        matchEngine.startTicker();
        scoreboardService.reattachAll();
        matchHudService.reattachAll();
        Bukkit.getGlobalRegionScheduler().runDelayed(this, task -> {
            deathmatchArena.recoverFromCrashIfNeeded(pluginConfig);
            worldManager.prewarmStandby(pluginConfig);
        }, 40L);
        this.leaderboardRefreshTask = Bukkit.getAsyncScheduler().runAtFixedRate(
            this, task -> statsStore.refreshLeaderboards(), 30L, 30L, TimeUnit.SECONDS
        );
        try {
            this.fastStats = FastStatsBukkit.builder(this)
                .token("2b6d1080400642fc95ebb8d7059a2746")
                .metrics(Metrics.Factory::create)
                .build();
            this.fastStats.ready();
        } catch (Throwable t) {
            getLogger().warning("FastStats metrics skipped: " + t.getMessage());
        }
        String runtimeLabel = canvasMode
            ? "Canvas/Folia region-threaded"
            : (hasClass("io.papermc.paper.threadedregions.RegionizedServer") ? "Folia region-threaded" : "Paper");
        getLogger().info("UHCRoyale enabled (" + runtimeLabel + " mode).");
    }

    private static boolean hasClass(String className) {
        try {
            Class.forName(className);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    @Override
    public void onDisable() {
        if (fastStats != null) {
            try {
                fastStats.shutdown();
            } catch (Throwable ignored) {
            }
            fastStats = null;
        }
        if (leaderboardRefreshTask != null) {
            leaderboardRefreshTask.cancel();
            leaderboardRefreshTask = null;
        }
        if (webDashboardServer != null) {
            webDashboardServer.stop();
            webDashboardServer = null;
        }
        if (gistStatsSync != null) {
            gistStatsSync.stop();
            gistStatsSync = null;
        }
        if (publicApi != null) {
            Bukkit.getServicesManager().unregister(SimpleUhcApi.class, publicApi);
            publicApi = null;
        }
        if (placeholderUnregister != null) {
            try {
                placeholderUnregister.run();
            } catch (LinkageError | RuntimeException ignored) {
            }
            placeholderUnregister = null;
        }
        if (scoreboardService != null) {
            scoreboardService.detachAll();
        }
        if (matchHudService != null) {
            matchHudService.detachAll();
        }
        if (deathmatchArena != null && pluginConfig != null) {
            deathmatchArena.flushRecoverySync(pluginConfig);
            deathmatchArena.clearTracking();
        }
        if (supplyCrateManager != null) {
            supplyCrateManager.clearAll();
        }
        if (matchEngine != null) {
            matchEngine.shutdown();
        }
        if (worldManager != null) {
            worldManager.shutdownStandby();
        }
        if (goldenHeadRecipe != null) {
            goldenHeadRecipe.unregister();
        }
        if (statsStore != null) {
            statsStore.close();
        }
    }

    public void reloadPlugin() {
        reloadConfig();
        mergeMissingConfigDefaults();
        this.pluginConfig = PluginConfig.load(getConfig());
        this.messages.reload();
        this.worldManager.invalidateLobbyCache();
        this.deathmatchArena.invalidateCache();
        this.goldenHeadRecipe.register(pluginConfig.rules().goldenHead(), messages);
        this.supplyCrateManager.reloadLoot();
        if (matchEngine.phase() == dev.simpleuhc.match.MatchPhase.LOBBY) {
            this.scenarioManager.resetToDefaults(pluginConfig);
            this.matchEngine.syncLobbyBorderDisplay();
            this.worldManager.prewarmStandby(pluginConfig);
        }
        this.scoreboardService.reattachAll();
        this.matchHudService.reattachAll();
        if (this.webDashboardServer != null) {
            this.webDashboardServer.applyConfig(pluginConfig.webDashboard());
        }
        if (this.gistStatsSync != null) {
            this.gistStatsSync.applyConfig(pluginConfig.webDashboard());
        }
    }

    public PluginConfig pluginConfig() {
        return pluginConfig;
    }

    public Messages messages() {
        return messages;
    }

    public MatchWorldManager worldManager() {
        return worldManager;
    }

    public DeathmatchArena deathmatchArena() {
        return deathmatchArena;
    }

    public SupplyCrateManager supplyCrates() {
        return supplyCrateManager;
    }

    public MatchEngine matchEngine() {
        return matchEngine;
    }

    public StaffManager staffManager() {
        return staffManager;
    }

    public SoundEffects sounds() {
        return soundEffects;
    }

    public GoldenHeadRecipe goldenHeadRecipe() {
        return goldenHeadRecipe;
    }

    public SpectatorMenu spectatorMenu() {
        return spectatorMenu;
    }

    public HostMenu hostMenu() {
        return hostMenu;
    }

    public dev.simpleuhc.ui.TeamMenu teamMenu() {
        return teamMenu;
    }

    public GistStatsSync gistStatsSync() {
        return gistStatsSync;
    }

    public TeamManager teamManager() {
        return teamManager;
    }

    private SimpleUhcApi createPublicApi() {
        return new SimpleUhcApi() {
            @Override
            public dev.simpleuhc.match.MatchPhase phase() {
                return matchEngine.phase();
            }

            @Override
            public java.util.Set<java.util.UUID> alivePlayers() {
                return matchEngine.alive();
            }

            @Override
            public java.util.Set<java.util.UUID> queuedPlayers() {
                return matchEngine.queue();
            }

            @Override
            public int aliveTeamCount() {
                return matchEngine.aliveTeamCount();
            }

            @Override
            public boolean isParticipantOrSpectator(java.util.UUID uuid) {
                return matchEngine.isParticipantOrSpectator(uuid);
            }

            @Override
            public int matchKillsOf(java.util.UUID uuid) {
                return matchEngine.killsOf(uuid);
            }

            @Override
            public double currentBorderRadius() {
                return matchEngine.currentBorderRadius();
            }

            @Override
            public PlayerStats cachedStats(java.util.UUID uuid, String fallbackName) {
                return statsStore.getCached(uuid, fallbackName);
            }

            @Override
            public java.util.concurrent.CompletableFuture<java.util.List<PlayerStats>> topByElo(int limit) {
                return statsStore.topByElo(limit);
            }

            @Override
            public java.util.List<PlayerStats> cachedLeaderboard(StatsStore.LeaderboardCategory category) {
                return statsStore.getCachedTop(category);
            }

            @Override
            public java.util.concurrent.CompletableFuture<java.util.List<StatsStore.MatchRecord>> recentMatches(int limit) {
                return statsStore.recentMatches(limit);
            }
        };
    }

    private void mergeMissingConfigDefaults() {
        var cfg = getConfig();
        var defaults = cfg.getDefaults();
        if (defaults == null) {
            return;
        }
        boolean missing = false;
        for (String key : defaults.getKeys(true)) {
            if (!defaults.isConfigurationSection(key) && !cfg.isSet(key)) {
                cfg.set(key, defaults.get(key));
                missing = true;
            }
        }
        if (missing) {
            saveConfig();
        }
    }

    private void registerCommand(String name, Object handler) {
        PluginCommand cmd = getCommand(name);
        if (cmd == null) {
            return;
        }
        if (handler instanceof org.bukkit.command.CommandExecutor executor) {
            cmd.setExecutor(executor);
        }
        if (handler instanceof org.bukkit.command.TabCompleter completer) {
            cmd.setTabCompleter(completer);
        }
    }
}
