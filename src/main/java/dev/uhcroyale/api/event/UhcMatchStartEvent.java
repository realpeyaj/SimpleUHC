package dev.uhcroyale.api.event;

import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * Fired when a UHC match finishes scattering and enters Grace.
 */
public final class UhcMatchStartEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String mode;
    private final int participantCount;
    private final double initialDiameter;

    public UhcMatchStartEvent(String mode, int participantCount, double initialDiameter) {
        super(!Bukkit.isPrimaryThread());
        this.mode = mode;
        this.participantCount = participantCount;
        this.initialDiameter = initialDiameter;
    }

    public String mode() {
        return mode;
    }

    public int participantCount() {
        return participantCount;
    }

    public double initialDiameter() {
        return initialDiameter;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
