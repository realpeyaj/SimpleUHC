package dev.uhcroyale.api.event;

import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Fired when a participant is eliminated (death, combat-log, forfeit, or offline timeout).
 */
public final class UhcPlayerEliminateEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID victimId;
    private final String victimName;
    private final @Nullable UUID killerId;
    private final @Nullable String killerName;
    private final int remainingAlive;

    public UhcPlayerEliminateEvent(
        UUID victimId,
        String victimName,
        @Nullable UUID killerId,
        @Nullable String killerName,
        int remainingAlive
    ) {
        super(!Bukkit.isPrimaryThread());
        this.victimId = victimId;
        this.victimName = victimName;
        this.killerId = killerId;
        this.killerName = killerName;
        this.remainingAlive = remainingAlive;
    }

    public UUID victimId() {
        return victimId;
    }

    public String victimName() {
        return victimName;
    }

    public @Nullable UUID killerId() {
        return killerId;
    }

    public @Nullable String killerName() {
        return killerName;
    }

    public int remainingAlive() {
        return remainingAlive;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
