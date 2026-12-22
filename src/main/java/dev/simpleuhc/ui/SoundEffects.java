package dev.simpleuhc.ui;

import dev.simpleuhc.SimpleUHC;
import dev.simpleuhc.config.PluginConfig;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Plays minimalist, layered sound cues strictly on each player's EntityScheduler.
 */
public final class SoundEffects {

    public enum Cue {
        QUEUE_JOIN("queue-join"),
        QUEUE_LEAVE("queue-leave"),
        COUNTDOWN("countdown"),
        MATCH_START("match-start"),
        FINAL_HEAL("final-heal"),
        PVP_ENABLED("pvp-enabled"),
        BORDER_SHRINK("border-shrink"),
        DEATHMATCH("deathmatch"),
        KILL("kill"),
        ELIMINATION("elimination"),
        VICTORY("victory"),
        GOLDEN_HEAD("golden-head"),
        CRATE_SPAWN("crate-spawn");

        private final String key;

        Cue(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    private final SimpleUHC plugin;
    private final Map<String, Optional<Sound>> soundCache = new ConcurrentHashMap<>();

    public SoundEffects(SimpleUHC plugin) {
        this.plugin = plugin;
    }

    public void play(Player player, Cue cue) {
        play(player, cue, 1.0f);
    }

    public void play(Player player, Cue cue, float pitchScale) {
        if (player == null || !player.isOnline()) {
            return;
        }
        List<PluginConfig.SoundNote> notes = notesFor(cue);
        if (notes.isEmpty()) {
            return;
        }
        scheduleNotes(player, notes, pitchScale);
    }

    public void playTo(Collection<UUID> recipients, Cue cue) {
        playTo(recipients, cue, 1.0f);
    }

    public void playTo(Collection<UUID> recipients, Cue cue, float pitchScale) {
        List<PluginConfig.SoundNote> notes = notesFor(cue);
        if (notes.isEmpty() || recipients.isEmpty()) {
            return;
        }
        for (UUID id : recipients) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                scheduleNotes(player, notes, pitchScale);
            }
        }
    }

    private List<PluginConfig.SoundNote> notesFor(Cue cue) {
        PluginConfig.Sounds cfg = plugin.pluginConfig().sounds();
        if (!cfg.enabled()) {
            return List.of();
        }
        return cfg.cues().getOrDefault(cue.key(), List.of());
    }

    private void scheduleNotes(Player player, List<PluginConfig.SoundNote> notes, float pitchScale) {
        if (!plugin.isEnabled()) {
            return;
        }
        for (PluginConfig.SoundNote note : notes) {
            Sound sound = resolveSound(note.soundKey());
            if (sound == null) {
                continue;
            }
            float finalPitch = Math.max(0.5f, Math.min(2.0f, note.pitch() * pitchScale));
            if (note.delayTicks() <= 0L) {
                player.getScheduler().run(plugin, task ->
                    player.playSound(player.getLocation(), sound, note.volume(), finalPitch),
                    null
                );
            } else {
                player.getScheduler().runDelayed(plugin, task ->
                    player.playSound(player.getLocation(), sound, note.volume(), finalPitch),
                    null,
                    note.delayTicks()
                );
            }
        }
    }

    private Sound resolveSound(String raw) {
        return soundCache.computeIfAbsent(raw, keyStr -> {
            String normalized = keyStr.trim().toLowerCase(Locale.ROOT);
            NamespacedKey key = normalized.contains(":")
                ? NamespacedKey.fromString(normalized)
                : NamespacedKey.minecraft(normalized);
            return Optional.ofNullable(key != null ? Registry.SOUNDS.get(key) : null);
        }).orElse(null);
    }
}
