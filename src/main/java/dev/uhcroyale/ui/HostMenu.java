package dev.uhcroyale.ui;

import dev.uhcroyale.UHCRoyale;
import dev.uhcroyale.config.PluginConfig;
import dev.uhcroyale.match.MatchEngine;
import dev.uhcroyale.match.MatchPhase;
import dev.uhcroyale.scenario.Scenario;
import dev.uhcroyale.scenario.ScenarioManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.List;

/**
 * Compact 27-slot native Paper GUI for hosts to configure mode, world/deathmatch size,
 * scenarios, crates, deathmatch toggle, and match controls without memorizing commands.
 */
public final class HostMenu {

    public static final class Holder implements InventoryHolder {
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final int SLOT_MODE = 10;
    private static final int SLOT_WORLD_SIZE = 11;
    private static final int SLOT_DM_SIZE = 12;
    private static final int SLOT_MAX_HEALTH = 13;
    private static final int SLOT_NAT_REGEN = 14;
    private static final int SLOT_HUNGER_DRAIN = 15;
    private static final int SLOT_CRATES = 16;

    private static final int SLOT_CUTCLEAN = 20;
    private static final int SLOT_HASTEY = 21;
    private static final int SLOT_OREBOOST = 22;
    private static final int SLOT_AUTOLAPIS = 23;
    private static final int SLOT_DM_TOGGLE = 24;

    private static final int SLOT_START_OR_SKIP = 30;
    private static final int SLOT_PAUSE = 31;
    private static final int SLOT_STOP = 32;

    private static final int[] WORLD_RADII = {350, 500, 650, 800};
    private static final int[] DM_RADII = {60, 80, 100, 120};
    private static final int[] TEAM_SIZES = {1, 2, 3, 4};
    private static final int[] MAX_HEALTH_PRESETS = {20, 30, 40, 60};

    private final UHCRoyale plugin;
    private final MatchEngine matchEngine;
    private final ScenarioManager scenarioManager;

    public HostMenu(UHCRoyale plugin, MatchEngine matchEngine, ScenarioManager scenarioManager) {
        this.plugin = plugin;
        this.matchEngine = matchEngine;
        this.scenarioManager = scenarioManager;
    }

    public void open(Player host) {
        Holder holder = new Holder();
        Component title = plugin.messages().parse("<dark_red><bold>UHC Host</bold></dark_red> <dark_gray>│</dark_gray> <gray>Match Controls</gray>");
        Inventory inv = Bukkit.createInventory(holder, 36, title);
        holder.inventory = inv;
        render(inv);
        host.getScheduler().run(plugin, task -> host.openInventory(inv), null);
    }

    public void handleClick(Player host, Inventory inv, int rawSlot) {
        if (!host.hasPermission("uhcroyale.host")) {
            host.closeInventory();
            plugin.messages().send(host, "general.no-permission");
            return;
        }
        PluginConfig cfg = plugin.pluginConfig();
        boolean inLobby = matchEngine.phase() == MatchPhase.LOBBY;

        switch (rawSlot) {
            case SLOT_MODE -> {
                if (!inLobby) {
                    plugin.messages().send(host, "queue.match-running");
                    return;
                }
                int next = nextInCycle(TEAM_SIZES, cfg.queue().teamSize());
                plugin.getConfig().set("queue.team-size", next);
                plugin.saveConfig();
                if (next == 1) {
                    plugin.teamManager().clearAll();
                }
                plugin.reloadPlugin(false);
                matchEngine.refreshAllQueuedLobbyItems();
                plugin.sounds().play(host, SoundEffects.Cue.QUEUE_JOIN);
            }
            case SLOT_WORLD_SIZE -> {
                int curRadius = (int) Math.round(cfg.border().initialDiameter() / 2.0);
                int nextRadius = nextInCycle(WORLD_RADII, curRadius);
                int pregen = Math.min(nextRadius, 500);
                plugin.getConfig().set("border.initial-diameter", nextRadius * 2.0);
                plugin.getConfig().set("worlds.pregen-radius-blocks", pregen);
                plugin.saveConfig();
                plugin.reloadPlugin(false);
                plugin.worldManager().updateStandbyBorder(plugin.pluginConfig());
                plugin.sounds().play(host, SoundEffects.Cue.QUEUE_JOIN);
            }
            case SLOT_DM_SIZE -> {
                int curDmRadius = (int) Math.round(cfg.deathmatch().initialDiameter() / 2.0);
                int nextDmRadius = nextInCycle(DM_RADII, curDmRadius);
                double spawnR = Math.max(10.0, Math.round(nextDmRadius * 0.7));
                double minDist = Math.max(8.0, Math.round(spawnR * 0.35));
                plugin.getConfig().set("deathmatch.initial-diameter", nextDmRadius * 2.0);
                plugin.getConfig().set("deathmatch.spawn-radius", spawnR);
                plugin.getConfig().set("deathmatch.min-spawn-distance", minDist);
                plugin.saveConfig();
                plugin.reloadPlugin(false);
                plugin.sounds().play(host, SoundEffects.Cue.QUEUE_JOIN);
            }
            case SLOT_MAX_HEALTH -> {
                int curHp = (int) Math.round(cfg.rules().maxHealth());
                int nextHp = nextInCycle(MAX_HEALTH_PRESETS, curHp);
                plugin.getConfig().set("rules.max-health", (double) nextHp);
                plugin.saveConfig();
                plugin.reloadPlugin(false);
                plugin.sounds().play(host, SoundEffects.Cue.QUEUE_JOIN);
            }
            case SLOT_NAT_REGEN -> {
                plugin.getConfig().set("rules.natural-regeneration", !cfg.rules().naturalRegeneration());
                plugin.saveConfig();
                plugin.reloadPlugin(false);
                plugin.sounds().play(host, SoundEffects.Cue.QUEUE_JOIN);
            }
            case SLOT_HUNGER_DRAIN -> {
                plugin.getConfig().set("rules.hunger-drain", !cfg.rules().hungerDrain());
                plugin.saveConfig();
                plugin.reloadPlugin(false);
                plugin.sounds().play(host, SoundEffects.Cue.QUEUE_JOIN);
            }
            case SLOT_CUTCLEAN -> {
                scenarioManager.toggle(Scenario.CUTCLEAN);
                plugin.sounds().play(host, SoundEffects.Cue.QUEUE_JOIN);
            }
            case SLOT_HASTEY -> {
                scenarioManager.toggle(Scenario.HASTEYBOYS);
                plugin.sounds().play(host, SoundEffects.Cue.QUEUE_JOIN);
            }
            case SLOT_OREBOOST -> {
                scenarioManager.toggle(Scenario.ORE_BOOST);
                if (inLobby) {
                    plugin.worldManager().invalidateAndRewarmStandby(cfg);
                }
                plugin.sounds().play(host, SoundEffects.Cue.QUEUE_JOIN);
            }
            case SLOT_AUTOLAPIS -> {
                scenarioManager.toggle(Scenario.AUTO_LAPIS);
                plugin.sounds().play(host, SoundEffects.Cue.QUEUE_JOIN);
            }
            case SLOT_CRATES -> {
                plugin.getConfig().set("supply-crates.enabled", !cfg.supplyCrates().enabled());
                plugin.saveConfig();
                plugin.reloadPlugin(false);
                plugin.sounds().play(host, SoundEffects.Cue.QUEUE_JOIN);
            }
            case SLOT_DM_TOGGLE -> {
                plugin.getConfig().set("deathmatch.enabled", !cfg.deathmatch().enabled());
                plugin.saveConfig();
                plugin.reloadPlugin(false);
                plugin.sounds().play(host, SoundEffects.Cue.QUEUE_JOIN);
            }
            case SLOT_START_OR_SKIP -> {
                host.closeInventory();
                if (inLobby) {
                    if (!matchEngine.forceStart(true)) {
                        host.sendMessage(plugin.messages().parse("<red>At least 1 queued player is required to force-start.</red>"));
                    }
                } else {
                    MatchPhase next = matchEngine.skipPhase();
                    if (next == null) {
                        host.sendMessage(plugin.messages().parse("<gray>No skippable phase active.</gray>"));
                    } else {
                        plugin.messages().send(host, "match.phase-skipped", java.util.Map.of("phase", next.label()));
                    }
                }
                return;
            }
            case SLOT_PAUSE -> {
                if (!inLobby) {
                    plugin.messages().send(host, "queue.match-running");
                    return;
                }
                boolean paused = matchEngine.toggleCountdownPause();
                plugin.sounds().play(host, paused ? SoundEffects.Cue.QUEUE_LEAVE : SoundEffects.Cue.QUEUE_JOIN);
            }
            case SLOT_STOP -> {
                host.closeInventory();
                if (!matchEngine.forceStop()) {
                    host.sendMessage(plugin.messages().parse("<gray>No active match to stop.</gray>"));
                }
                return;
            }
            default -> {
                return;
            }
        }
        render(inv);
    }

    private void render(Inventory inv) {
        PluginConfig cfg = plugin.pluginConfig();
        ItemStack filler = item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, filler);
        }

        int teamSize = cfg.queue().teamSize();
        String modeLabel = teamSize <= 1 ? "Solo" : "To" + teamSize;
        inv.setItem(SLOT_MODE, item(
            Material.IRON_HELMET,
            "<aqua><bold>Mode:</bold></aqua> <white>" + modeLabel + "</white>",
            List.of("<gray>Click to cycle Solo / To2 / To3 / To4</gray>")
        ));

        int worldR = (int) Math.round(cfg.border().initialDiameter() / 2.0);
        inv.setItem(SLOT_WORLD_SIZE, item(
            Material.GRASS_BLOCK,
            "<green><bold>World Size:</bold></green> <white>±" + worldR + "</white>",
            List.of(
                "<gray>Pre-gen radius:</gray> <white>±" + cfg.worlds().pregenRadiusBlocks() + "</white>",
                "<gray>Click to cycle 350 / 500 / 650 / 800</gray>"
            )
        ));

        int dmR = (int) Math.round(cfg.deathmatch().initialDiameter() / 2.0);
        inv.setItem(SLOT_DM_SIZE, item(
            Material.DIAMOND_SWORD,
            "<red><bold>Deathmatch Size:</bold></red> <white>±" + dmR + "</white>",
            List.of(
                "<gray>Scatter radius:</gray> <white>±" + Math.round(cfg.deathmatch().spawnRadius()) + "</white>",
                "<gray>Click to cycle 60 / 80 / 100 / 120</gray>"
            )
        ));

        boolean ongoing = matchEngine.phase() != MatchPhase.LOBBY;
        String nextMatchHint = ongoing ? "<yellow>Applies to next match</yellow>" : "<gray>Click to change</gray>";

        int maxHp = (int) Math.round(cfg.rules().maxHealth());
        int hearts = maxHp / 2;
        inv.setItem(SLOT_MAX_HEALTH, item(
            Material.GOLDEN_APPLE,
            "<red><bold>Max Health:</bold></red> <white>" + maxHp + " HP</white> <dark_gray>(" + hearts + "❤)</dark_gray>",
            List.of("<gray>Click to cycle 20 / 30 / 40 / 60 HP</gray>", nextMatchHint)
        ));

        boolean natRegen = cfg.rules().naturalRegeneration();
        inv.setItem(SLOT_NAT_REGEN, item(
            Material.GLISTERING_MELON_SLICE,
            "<green><bold>Natural Regen:</bold></green> " + stateTag(natRegen),
            List.of("<gray>Vanilla health regeneration from hunger</gray>", nextMatchHint)
        ));

        boolean hungerDrain = cfg.rules().hungerDrain();
        inv.setItem(SLOT_HUNGER_DRAIN, item(
            Material.COOKED_BEEF,
            "<gold><bold>Hunger Drain:</bold></gold> " + stateTag(hungerDrain),
            List.of("<gray>Toggle hunger loss during matches</gray>", nextMatchHint)
        ));

        boolean cutClean = scenarioManager.isActive(Scenario.CUTCLEAN);
        inv.setItem(SLOT_CUTCLEAN, item(
            Material.IRON_INGOT,
            "<gold><bold>CutClean:</bold></gold> " + stateTag(cutClean),
            List.of("<gray>Auto-smelt ores & cook food</gray>", "<gray>Click to toggle</gray>")
        ));

        boolean hastey = scenarioManager.isActive(Scenario.HASTEYBOYS);
        inv.setItem(SLOT_HASTEY, item(
            Material.DIAMOND_PICKAXE,
            "<gold><bold>HasteyBoys:</bold></gold> " + stateTag(hastey),
            List.of("<gray>Crafted tools get Eff III + Unbr I</gray>", "<gray>Click to toggle</gray>")
        ));

        boolean oreBoost = scenarioManager.isActive(Scenario.ORE_BOOST);
        inv.setItem(SLOT_OREBOOST, item(
            Material.DIAMOND_ORE,
            "<aqua><bold>OreBoost:</bold></aqua> " + stateTag(oreBoost),
            List.of("<gray>+75% Iron, Gold & Diamond cave veins</gray>", "<gray>Click to toggle (applies to new chunks)</gray>")
        ));

        boolean crates = cfg.supplyCrates().enabled();
        inv.setItem(SLOT_CRATES, item(
            Material.BEACON,
            "<yellow><bold>Supply Crates:</bold></yellow> " + stateTag(crates),
            List.of("<gray>Beacon drops in Meetup & Deathmatch</gray>", "<gray>Click to toggle</gray>")
        ));

        boolean autoLapis = scenarioManager.isActive(Scenario.AUTO_LAPIS);
        inv.setItem(SLOT_AUTOLAPIS, item(
            Material.LAPIS_LAZULI,
            "<blue><bold>AutoLapis:</bold></blue> " + stateTag(autoLapis),
            List.of("<gray>Enchanting tables auto-fill Lapis</gray>", "<gray>Click to toggle</gray>")
        ));

        boolean dmEnabled = cfg.deathmatch().enabled();
        inv.setItem(SLOT_DM_TOGGLE, item(
            Material.ENDER_EYE,
            "<dark_red><bold>Deathmatch:</bold></dark_red> " + stateTag(dmEnabled),
            List.of("<gray>Arena finale after border timer</gray>", "<gray>Click to toggle</gray>")
        ));

        if (matchEngine.phase() == MatchPhase.LOBBY) {
            inv.setItem(SLOT_START_OR_SKIP, item(
                Material.LIME_DYE,
                "<green><bold>Force Start Match</bold></green>",
                List.of("<gray>Queued:</gray> <white>" + matchEngine.queue().size() + "</white>", "<gray>Click to start now</gray>")
            ));
        } else {
            inv.setItem(SLOT_START_OR_SKIP, item(
                Material.YELLOW_DYE,
                "<yellow><bold>Skip Phase</bold></yellow>",
                List.of("<gray>Current:</gray> <white>" + matchEngine.phase().label() + "</white>", "<gray>Click to advance phase</gray>")
            ));
        }

        if (matchEngine.phase() == MatchPhase.LOBBY) {
            boolean paused = matchEngine.isCountdownPaused();
            inv.setItem(SLOT_PAUSE, item(
                paused ? Material.REDSTONE_TORCH : Material.CLOCK,
                "<yellow><bold>Countdown:</bold></yellow> " + (paused ? "<red>PAUSED</red>" : "<green>ACTIVE</green>"),
                List.of(paused ? "<gray>Click to resume lobby countdown</gray>" : "<gray>Click to pause lobby countdown</gray>")
            ));
        } else {
            inv.setItem(SLOT_PAUSE, item(
                Material.GRAY_DYE,
                "<gray><bold>Countdown Pause</bold></gray>",
                List.of("<dark_gray>Lobby only</dark_gray>")
            ));
        }

        inv.setItem(SLOT_STOP, item(
            Material.RED_DYE,
            "<red><bold>Stop Match</bold></red>",
            List.of("<gray>Phase:</gray> <white>" + matchEngine.phase().label() + "</white>", "<gray>Click to end & reset</gray>")
        ));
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

    private static String stateTag(boolean enabled) {
        return enabled ? "<green>ON</green>" : "<red>OFF</red>";
    }

    private static int nextInCycle(int[] values, int current) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) {
                return values[(i + 1) % values.length];
            }
        }
        return values[0];
    }
}
