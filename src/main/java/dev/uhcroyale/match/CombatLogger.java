package dev.uhcroyale.match;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks disconnected match participants with a cumulative per-match offline grace budget
 * so players cannot reset their timer by briefly reconnecting.
 */
public final class CombatLogger {

    public record Entry(UUID uuid, String playerName, long disconnectedAtMillis, long expiresAtMillis) {}

    private final Map<UUID, Entry> disconnected = new ConcurrentHashMap<>();
    private final Map<UUID, Long> usedOfflineMillis = new ConcurrentHashMap<>();

    /**
     * Marks a player disconnected using their remaining cumulative grace budget.
     *
     * @return remaining grace seconds (> 0) if parked, or 0 if their total match budget is exhausted
     */
    public long markDisconnected(UUID uuid, String name, int totalGraceSeconds) {
        return markDisconnected(uuid, name, totalGraceSeconds, System.currentTimeMillis());
    }

    public long markDisconnected(UUID uuid, String name, int totalGraceSeconds, long nowMillis) {
        long budgetMs = Math.max(0, totalGraceSeconds) * 1000L;
        long usedMs = usedOfflineMillis.getOrDefault(uuid, 0L);
        long remainingMs = budgetMs - usedMs;
        if (remainingMs <= 0L) {
            return 0L;
        }
        disconnected.put(uuid, new Entry(uuid, name, nowMillis, nowMillis + remainingMs));
        return Math.max(1L, (remainingMs + 999L) / 1000L);
    }

    public boolean markReconnected(UUID uuid) {
        return markReconnected(uuid, System.currentTimeMillis());
    }

    public boolean markReconnected(UUID uuid, long nowMillis) {
        Entry entry = disconnected.remove(uuid);
        if (entry == null) {
            return false;
        }
        long elapsed = Math.max(0L, nowMillis - entry.disconnectedAtMillis());
        usedOfflineMillis.merge(uuid, elapsed, Long::sum);
        return true;
    }

    public boolean isDisconnected(UUID uuid) {
        return disconnected.containsKey(uuid);
    }

    public List<Entry> drainExpired(long nowMillis) {
        List<Entry> expired = new ArrayList<>();
        for (var entry : disconnected.entrySet()) {
            if (nowMillis >= entry.getValue().expiresAtMillis()) {
                if (disconnected.remove(entry.getKey(), entry.getValue())) {
                    long elapsed = Math.max(0L, nowMillis - entry.getValue().disconnectedAtMillis());
                    usedOfflineMillis.merge(entry.getKey(), elapsed, Long::sum);
                    expired.add(entry.getValue());
                }
            }
        }
        return expired;
    }

    public int count() {
        return disconnected.size();
    }

    public void clear() {
        disconnected.clear();
        usedOfflineMillis.clear();
    }
}
