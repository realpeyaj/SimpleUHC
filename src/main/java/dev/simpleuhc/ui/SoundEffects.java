package dev.simpleuhc.ui;

import dev.simpleuhc.SimpleUHC;
import dev.simpleuhc.config.PluginConfig;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.Locale;

/**
 * Plays minimalist, configurable sound cues strictly on each player's EntityScheduler.
 */
public final class SoundEffects {

    public enum Cue {
        QUEUE_JOIN("queue-join"),
        QUEUE_LEAVE("queue-leave"),
        COUNTDOWN("countdown"),
        MATCH_START("match-start"),
        PVP_ENABLED("pvp-enabled"),
        BORDER_SHRINK("border-shrink"),
        KILL("kill"),
        ELIMINATION("elimination"),
        VICTORY("victory"),
        VOTE("vote"),
        GOLDEN_HEAD("golden-head");

        private final String key;

        Cue(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    private final SimpleUHC plugin;

    public SoundEffects(SimpleUHC plugin) {
        this.plugin = plugin;
    }

    public void play(Player player, Cue cue) {
        if (player == null || !player.isOnline()) {
            return;
        }
        PluginConfig.Sounds cfg = plugin.pluginConfig().sounds();
        if (!cfg.enabled()) {
            return;
        }
        PluginConfig.SoundSpec spec = cfg.cues().get(cue.key());
        if (spec == null || spec.soundKey().isBlank()) {
            return;
        }
        Sound sound = resolveSound(spec.soundKey());
        if (sound == null) {
            return;
        }
        player.getScheduler().run(plugin, task ->
            player.playSound(player.getLocation(), sound, spec.volume(), spec.pitch()),
            null
        );
    }

    public void broadcast(Cue cue) {
        PluginConfig.Sounds cfg = plugin.pluginConfig().sounds();
        if (!cfg.enabled()) {
            return;
        }
        PluginConfig.SoundSpec spec = cfg.cues().get(cue.key());
        if (spec == null || spec.soundKey().isBlank()) {
            return;
        }
        Sound sound = resolveSound(spec.soundKey());
        if (sound == null) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.getScheduler().run(plugin, task ->
                player.playSound(player.getLocation(), sound, spec.volume(), spec.pitch()),
                null
            );
        }
    }

    private static Sound resolveSound(String raw) {
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        NamespacedKey key = normalized.contains(":")
            ? NamespacedKey.fromString(normalized)
            : NamespacedKey.minecraft(normalized);
        return key != null ? Registry.SOUNDS.get(key) : null;
    }
}
