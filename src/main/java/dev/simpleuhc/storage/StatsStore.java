package dev.simpleuhc.storage;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public interface StatsStore extends AutoCloseable {

    void init();

    PlayerStats getCached(UUID uuid, String fallbackName);

    CompletableFuture<PlayerStats> load(UUID uuid, String name);

    void update(PlayerStats stats);

    CompletableFuture<Void> reset(UUID uuid, String name);

    CompletableFuture<Void> flush(UUID uuid);

    CompletableFuture<List<PlayerStats>> topByElo(int limit);

    void evict(UUID uuid);

    @Override
    void close();
}
