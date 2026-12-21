package dev.simpleuhc.scenario;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

public enum Scenario {
    CUTCLEAN("cutclean", "CutClean", "Ores and food drop already smelted/cooked."),
    HASTEYBOYS("hasteyboys", "HasteyBoys", "Crafted tools receive Efficiency III and Unbreaking I."),
    TIMBER("timber", "Timber", "Breaking a log chops down the entire tree."),
    TIMEBOMB("timebomb", "Timebomb", "Drops loot in a chest that explodes after 30 seconds."),
    NOCLEAN("noclean", "NoClean", "Kills grant 20 seconds of invulnerability until you attack."),
    SAFELOOT("safeloot", "SafeLoot", "Only the killer and their team can open a Timebomb chest."),
    FIRELESS("fireless", "Fireless", "Disables fire and lava damage."),
    BOWLESS("bowless", "Bowless", "Bows cannot be crafted or fired.");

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
