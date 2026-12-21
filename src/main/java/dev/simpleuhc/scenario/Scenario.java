package dev.simpleuhc.scenario;

import org.bukkit.Material;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

public enum Scenario {
    CUTCLEAN("cutclean", "CutClean", "Ores drop smelted and food drops cooked.", Material.IRON_INGOT),
    HASTEYBOYS("hasteyboys", "HasteyBoys", "Crafted tools get Efficiency III and Unbreaking I.", Material.GOLDEN_PICKAXE),
    TIMBER("timber", "Timber", "Breaking a log chops down the entire tree.", Material.OAK_LOG);

    private final String id;
    private final String displayName;
    private final String description;
    private final Material icon;

    Scenario(String id, String displayName, String description, Material icon) {
        this.id = id;
        this.displayName = displayName;
        this.description = description;
        this.icon = icon;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }

    public Material icon() {
        return icon;
    }

    public static Optional<Scenario> byId(String input) {
        if (input == null) {
            return Optional.empty();
        }
        String normalized = input.trim().toLowerCase(Locale.ROOT);
        return Arrays.stream(values())
            .filter(s -> s.id.equals(normalized) || s.name().equalsIgnoreCase(normalized))
            .findFirst();
    }
}
