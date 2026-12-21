package dev.simpleuhc.scenario;

import dev.simpleuhc.config.PluginConfig;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

public final class ScenarioManager {

    private final Set<Scenario> active = ConcurrentHashMap.newKeySet();
    private final Map<Scenario, Set<UUID>> votes = new EnumMap<>(Scenario.class);

    public ScenarioManager(PluginConfig config) {
        for (Scenario scenario : Scenario.values()) {
            votes.put(scenario, ConcurrentHashMap.newKeySet());
        }
        resetToDefaults(config);
    }

    public void resetToDefaults(PluginConfig config) {
        active.clear();
        active.addAll(config.scenarios().defaultEnabled());
        clearVotes();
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

    /**
     * Toggles a player's vote for a scenario. Returns true if the vote was added, false if removed.
     */
    public boolean toggleVote(UUID playerId, Scenario scenario) {
        Set<UUID> voters = votes.get(scenario);
        if (voters.contains(playerId)) {
            voters.remove(playerId);
            return false;
        }
        voters.add(playerId);
        return true;
    }

    public boolean hasVoted(UUID playerId, Scenario scenario) {
        return votes.get(scenario).contains(playerId);
    }

    public int voteCount(Scenario scenario) {
        return votes.get(scenario).size();
    }

    /**
     * Applies top-voted scenarios on top of default-enabled scenarios when a match begins.
     */
    public void finalizeVotes(PluginConfig config) {
        if (!config.scenarios().allowVoting() || config.scenarios().maxVoted() <= 0) {
            return;
        }
        List<Scenario> ranked = new ArrayList<>();
        for (Scenario scenario : Scenario.values()) {
            if (voteCount(scenario) > 0 && !active.contains(scenario)) {
                ranked.add(scenario);
            }
        }
        ranked.sort(Comparator.comparingInt(this::voteCount).reversed());
        int limit = Math.min(config.scenarios().maxVoted(), ranked.size());
        for (int i = 0; i < limit; i++) {
            active.add(ranked.get(i));
        }
    }

    public void clearVotes() {
        for (Set<UUID> voters : votes.values()) {
            voters.clear();
        }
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
