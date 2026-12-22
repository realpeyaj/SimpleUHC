package dev.simpleuhc.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class Messages {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final JavaPlugin plugin;
    private final Map<String, Component> staticPrefixedCache = new ConcurrentHashMap<>();
    private YamlConfiguration config;
    private String prefix;

    public Messages(JavaPlugin plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(file);
        try (var stream = plugin.getResource("messages.yml")) {
            if (stream != null) {
                var defaults = YamlConfiguration.loadConfiguration(new InputStreamReader(stream, StandardCharsets.UTF_8));
                config.setDefaults(defaults);
                boolean missingAny = false;
                for (String key : defaults.getKeys(true)) {
                    if (!defaults.isConfigurationSection(key) && !config.isSet(key)) {
                        config.set(key, defaults.get(key));
                        missingAny = true;
                    }
                }
                if (missingAny) {
                    config.save(file);
                }
            }
        } catch (Exception ignored) {
        }
        String loadedPrefix = config.getString("prefix");
        prefix = loadedPrefix != null ? loadedPrefix : "<dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> ";
        staticPrefixedCache.clear();
    }

    public String raw(String path) {
        String value = config.getString(path);
        return value != null ? value : "<red>Missing message: " + path + "</red>";
    }

    public Component parse(String template, Map<String, String> placeholders) {
        String rendered = template;
        for (var entry : placeholders.entrySet()) {
            rendered = rendered.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return MM.deserialize(rendered);
    }

    public Component parse(String template) {
        return MM.deserialize(template);
    }

    public Component prefixed(String path, Map<String, String> placeholders) {
        if (placeholders.isEmpty()) {
            return prefixed(path);
        }
        return parse(prefix + raw(path), placeholders);
    }

    public Component prefixed(String path) {
        return staticPrefixedCache.computeIfAbsent(path, key -> parse(prefix + raw(key)));
    }

    public void send(CommandSender target, String path) {
        target.sendMessage(prefixed(path));
    }

    public void send(CommandSender target, String path, Map<String, String> placeholders) {
        target.sendMessage(prefixed(path, placeholders));
    }
}
