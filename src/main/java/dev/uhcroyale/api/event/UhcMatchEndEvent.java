package dev.uhcroyale.api.event;

import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * Fired when a UHC match finishes with a winner or draw.
 */
public final class UhcMatchEndEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String mode;
    private final String winner;
    private final int winnerKills;
    private final int participants;
    private final long durationSeconds;

    public UhcMatchEndEvent(String mode, String winner, int winnerKills, int participants, long durationSeconds) {
        super(!Bukkit.isPrimaryThread());
        this.mode = mode;
        this.winner = winner;
        this.winnerKills = winnerKills;
        this.participants = participants;
        this.durationSeconds = durationSeconds;
    }

    public String mode() {
        return mode;
    }

    public String winner() {
        return winner;
    }

    public int winnerKills() {
        return winnerKills;
    }

    public int participants() {
        return participants;
    }

    public long durationSeconds() {
        return durationSeconds;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
