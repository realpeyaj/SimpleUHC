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

public final class Messages {

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final JavaPlugin plugin;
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
            }
        } catch (Exception ignored) {
        }
        prefix = config.getString("prefix", "<dark_red><bold>UHC</bold></dark_red> <dark_gray>│</dark_gray> ");
    }

    public String raw(String path) {
        return config.getString(path, "<red>Missing message: " + path + "</red>");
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
        return parse(prefix + raw(path), placeholders);
    }

    public Component prefixed(String path) {
        return parse(prefix + raw(path));
    }

    public void send(CommandSender target, String path) {
        target.sendMessage(prefixed(path));
    }

    public void send(CommandSender target, String path, Map<String, String> placeholders) {
        target.sendMessage(prefixed(path, placeholders));
    }
}
