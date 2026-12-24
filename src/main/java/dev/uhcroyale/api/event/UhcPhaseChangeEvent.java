package dev.uhcroyale.api.event;

import dev.uhcroyale.match.MatchPhase;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * Fired whenever the match transitions from one {@link MatchPhase} to another.
 */
public final class UhcPhaseChangeEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final MatchPhase previousPhase;
    private final MatchPhase newPhase;

    public UhcPhaseChangeEvent(MatchPhase previousPhase, MatchPhase newPhase) {
        super(!Bukkit.isPrimaryThread());
        this.previousPhase = previousPhase;
        this.newPhase = newPhase;
    }

    public MatchPhase previousPhase() {
        return previousPhase;
    }

    public MatchPhase newPhase() {
        return newPhase;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
