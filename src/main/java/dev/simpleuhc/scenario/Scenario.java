package dev.simpleuhc.scenario;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

public enum Scenario {
    CUTCLEAN("cutclean", "CutClean", "Ores drop smelted and food drops cooked."),
    HASTEYBOYS("hasteyboys", "HasteyBoys", "Crafted tools get Efficiency III and Unbreaking I."),
    ORE_BOOST("oreboost", "OreBoost", "+75% boosted Iron, Gold, and Diamond cave veins."),
    AUTO_LAPIS("autolapis", "AutoLapis", "Enchanting tables automatically stay filled with Lapis Lazuli.");

    private final String id;
    private final String displayName;
    private final String description;

    Scenario(String id, String displayName, String description) {
        this.id = id;
        this.displayName = displayName;
        this.description = description;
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
