package dev.simpleuhc.scenario;

import dev.simpleuhc.config.PluginConfig;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public final class ScenarioManager {

    private final Set<Scenario> active = ConcurrentHashMap.newKeySet();

    public ScenarioManager(PluginConfig config) {
        resetToDefaults(config);
    }

    public void resetToDefaults(PluginConfig config) {
        active.clear();
        active.addAll(config.scenarios().defaultEnabled());
    }

    public boolean isActive(Scenario scenario) {
        return active.contains(scenario);
    }

    public Set<Scenario> activeScenarios() {
        return active.isEmpty() ? Set.of() : EnumSet.copyOf(active);
    }

    public boolean toggle(Scenario scenario) {
        if (active.contains(scenario)) {
            active.remove(scenario);
            return false;
        }
        active.add(scenario);
        return true;
    }

    public String formatActiveList() {
        if (active.isEmpty()) {
            return "None";
        }
        return active.stream()
            .sorted(Comparator.comparing(Scenario::displayName))
            .map(Scenario::displayName)
            .collect(Collectors.joining(", "));
    }
}
