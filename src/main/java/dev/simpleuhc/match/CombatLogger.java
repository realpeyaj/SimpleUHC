package dev.simpleuhc.match;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks disconnected match participants during their reconnect grace window.
 */
public final class CombatLogger {

    public record Entry(UUID uuid, String playerName, long expiresAtMillis) {}

    private final Map<UUID, Entry> disconnected = new ConcurrentHashMap<>();

    public void markDisconnected(UUID uuid, String name, int graceSeconds) {
        long expires = System.currentTimeMillis() + (Math.max(0, graceSeconds) * 1000L);
        disconnected.put(uuid, new Entry(uuid, name, expires));
    }

    public boolean markReconnected(UUID uuid) {
        return disconnected.remove(uuid) != null;
    }

    public boolean isDisconnected(UUID uuid) {
        return disconnected.containsKey(uuid);
    }

    public List<Entry> drainExpired(long nowMillis) {
        List<Entry> expired = new ArrayList<>();
        for (var entry : disconnected.entrySet()) {
            if (nowMillis >= entry.getValue().expiresAtMillis()) {
                if (disconnected.remove(entry.getKey(), entry.getValue())) {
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
    }
}
