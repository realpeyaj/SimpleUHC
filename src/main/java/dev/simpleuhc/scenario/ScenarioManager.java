package dev.simpleuhc.scenario;

import dev.simpleuhc.config.PluginConfig;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public final class ScenarioManager {

    private final Set<Scenario> active = ConcurrentHashMap.newKeySet();
    private volatile String cachedFormattedList = "None";

    public ScenarioManager(PluginConfig config) {
        resetToDefaults(config);
    }

    public void resetToDefaults(PluginConfig config) {
        active.clear();
        active.addAll(config.scenarios().defaultEnabled());
        rebuildFormattedCache();
    }

    public boolean isActive(Scenario scenario) {
        return active.contains(scenario);
    }

    public Set<Scenario> activeScenarios() {
        return active.isEmpty() ? Set.of() : EnumSet.copyOf(active);
    }

    public boolean toggle(Scenario scenario) {
        boolean enabled;
        if (active.remove(scenario)) {
            enabled = false;
        } else {
            active.add(scenario);
            enabled = true;
        }
        rebuildFormattedCache();
        return enabled;
    }

    public String formatActiveList() {
        return cachedFormattedList;
    }

    private void rebuildFormattedCache() {
        if (active.isEmpty()) {
            cachedFormattedList = "None";
            return;
        }
        cachedFormattedList = active.stream()
            .sorted(Comparator.comparing(Scenario::displayName))
            .map(Scenario::displayName)
            .collect(Collectors.joining(", "));
    }
}
